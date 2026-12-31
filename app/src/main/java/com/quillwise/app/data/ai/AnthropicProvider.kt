package com.quillwise.app.data.ai

import com.quillwise.app.data.local.NoOpUsageRepository
import com.quillwise.app.data.local.UsageRepository
import com.quillwise.app.data.prompt.PromptEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Streaming SSE client for Anthropic's Claude Messages API (`POST /v1/messages`).
 * Never logs API keys or user text.
 */
class AnthropicProvider(
    private val client: OkHttpClient,
    private val baseUrl: String = AiProviderType.CLAUDE.defaultBaseUrl,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val usageRepository: UsageRepository = NoOpUsageRepository,
    private val dualStackDns: SmartDualStackDns? = null,
) : AiProvider {

    private val testClient: OkHttpClient by lazy {
        client.newBuilder()
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
            .connectTimeout(TEST_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(TEST_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TEST_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(TEST_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    override fun transform(request: TransformRequest, apiKey: String): Flow<TransformEvent> =
        callbackFlow {
            val trimmedKey = apiKey.trim()
            if (trimmedKey.isEmpty()) {
                close(AiError.MissingProviderKey(AiProviderType.CLAUDE.label))
                return@callbackFlow
            }

            val modelId = request.effectiveModelId.trim().ifBlank { AiProviderType.CLAUDE.defaultModelId() }
            if (modelId.isEmpty()) {
                close(AiError.MissingModelId)
                return@callbackFlow
            }

            val payload = PromptEngine.build(request)
            val bodyJson = buildJsonObject {
                put("model", modelId)
                put("max_tokens", DEFAULT_MAX_TOKENS)
                put("system", payload.systemInstruction)
                put("stream", true)
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "user")
                        put("content", payload.userInput)
                    }
                }
            }

            val httpRequest = try {
                Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/v1/messages")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Accept", "text/event-stream")
                    .addHeader("x-api-key", trimmedKey)
                    .addHeader("anthropic-version", ANTHROPIC_VERSION)
                    .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                    .build()
            } catch (_: IllegalArgumentException) {
                close(AiError.InvalidOrRestrictedKey)
                return@callbackFlow
            }

            val tracker = PhaseTracker()
            val trackedClient = client.newBuilder()
                .eventListener(PhaseEventListener(tracker))
                .build()
            val call = trackedClient.newCall(httpRequest)
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (call.isCanceled()) {
                        close()
                    } else {
                        val mapped = mapIoError(e, tracker, client)
                        recordIoDiagnostic(AiProviderType.CLAUDE, mapped, tracker)
                        close(mapped)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        captureRateLimits(res)
                        if (!res.isSuccessful) {
                            recordHttpDiagnostic(res.code, tracker)
                            close(mapHttpError(res.code))
                            return
                        }
                        val source = res.body?.source()
                        if (source == null) {
                            recordHttpDiagnostic(res.code, tracker)
                            close(AiError.UpstreamError(res.code))
                            return
                        }
                        try {
                            var emittedCompleted = false
                            var outputTokens: Int? = null
                            while (!call.isCanceled()) {
                                val line = source.readUtf8Line() ?: break
                                when (val event = parseSseLine(line)) {
                                    is AnthropicEvent.Delta -> {
                                        tracker.phase = RequestPhase.STREAMING
                                        trySend(TransformEvent.Delta(event.text))
                                    }
                                    is AnthropicEvent.Usage -> outputTokens = event.outputTokens ?: outputTokens
                                    AnthropicEvent.Stopped -> {
                                        if (!emittedCompleted) {
                                            emittedCompleted = true
                                            trySend(TransformEvent.Completed(outputTokens))
                                        }
                                    }
                                    null -> Unit
                                }
                            }
                            if (!call.isCanceled()) {
                                val elapsed = tracker.elapsedMs()
                                if (!emittedCompleted) {
                                    trySend(TransformEvent.Completed(outputTokens))
                                }
                                usageRepository.recordRequestCompleted(
                                    provider = AiProviderType.CLAUDE,
                                    tokens = outputTokens,
                                    latencyMs = elapsed,
                                )
                                usageRepository.recordDiagnostic(
                                    RequestDiagnostic(
                                        providerName = AiProviderType.CLAUDE.name,
                                        outcome = DiagnosticOutcome.SUCCESS,
                                        elapsedMs = elapsed,
                                        statusCode = res.code,
                                        recordedAtEpochMs = System.currentTimeMillis(),
                                    ),
                                )
                            }
                            close()
                        } catch (aiError: AiError) {
                            close(aiError)
                        } catch (e: IOException) {
                            if (call.isCanceled()) {
                                close()
                            } else {
                                val mapped = mapIoError(e, tracker, client)
                                recordIoDiagnostic(AiProviderType.CLAUDE, mapped, tracker)
                                close(mapped)
                            }
                        }
                    }
                }
            })

            awaitClose { call.cancel() }
        }.flowOn(Dispatchers.IO)

    override suspend fun testConnection(apiKey: String, model: GeminiModel): Result<Unit> =
        testConnection(apiKey, AiProviderType.CLAUDE, AiProviderType.CLAUDE.defaultModelId(), null)

    override suspend fun testConnection(
        apiKey: String,
        provider: AiProviderType,
        modelId: String,
        customBaseUrl: String?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext Result.failure(AiError.MissingProviderKey(AiProviderType.CLAUDE.label))
        }

        val resolvedModel = modelId.trim().ifBlank { AiProviderType.CLAUDE.defaultModelId() }
        val bodyJson = buildJsonObject {
            put("model", resolvedModel)
            put("max_tokens", 16)
            put("stream", true)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    put("content", "Reply OK")
                }
            }
        }

        val httpRequest = try {
            Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/messages")
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "text/event-stream")
                .addHeader("x-api-key", trimmedKey)
                .addHeader("anthropic-version", ANTHROPIC_VERSION)
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
        } catch (_: IllegalArgumentException) {
            return@withContext Result.failure(AiError.InvalidOrRestrictedKey)
        }

        val tracker = PhaseTracker()
        val trackedTestClient = testClient.newBuilder()
            .eventListener(PhaseEventListener(tracker))
            .build()

        suspendCancellableCoroutine { continuation ->
            val call = trackedTestClient.newCall(httpRequest)
            continuation.invokeOnCancellation { call.cancel() }

            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        val mapped = mapIoError(e, tracker, testClient)
                        recordIoDiagnostic(AiProviderType.CLAUDE, mapped, tracker)
                        continuation.resume(Result.failure(mapped))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        captureRateLimits(res)
                        if (!res.isSuccessful) {
                            recordHttpDiagnostic(res.code, tracker)
                            if (continuation.isActive) {
                                continuation.resume(Result.failure(mapHttpError(res.code)))
                            }
                            return
                        }
                        try {
                            val source = res.body?.source()
                            if (source != null) {
                                while (!call.isCanceled()) {
                                    val line = source.readUtf8Line() ?: break
                                    val trimmed = line.trim()
                                    if (trimmed.isEmpty() || trimmed.startsWith(":") || trimmed.startsWith("event:")) {
                                        continue
                                    }
                                    parseSseLine(trimmed)
                                    break
                                }
                            }
                            usageRepository.recordDiagnostic(
                                RequestDiagnostic(
                                    providerName = AiProviderType.CLAUDE.name,
                                    outcome = DiagnosticOutcome.SUCCESS,
                                    elapsedMs = tracker.elapsedMs(),
                                    statusCode = res.code,
                                    recordedAtEpochMs = System.currentTimeMillis(),
                                ),
                            )
                            if (continuation.isActive) {
                                continuation.resume(Result.success(Unit))
                            }
                        } catch (aiError: AiError) {
                            if (continuation.isActive) {
                                continuation.resume(Result.failure(aiError))
                            }
                        } catch (e: IOException) {
                            if (continuation.isActive) {
                                val mapped = mapIoError(e, tracker, testClient)
                                recordIoDiagnostic(AiProviderType.CLAUDE, mapped, tracker)
                                continuation.resume(Result.failure(mapped))
                            }
                        } catch (c: CancellationException) {
                            throw c
                        } catch (_: Exception) {
                            if (continuation.isActive) {
                                continuation.resume(Result.failure(AiError.UpstreamError()))
                            }
                        } finally {
                            call.cancel()
                        }
                    }
                }
            })
        }
    }

    private sealed interface AnthropicEvent {
        data class Delta(val text: String) : AnthropicEvent
        data class Usage(val outputTokens: Int?) : AnthropicEvent
        data object Stopped : AnthropicEvent
    }

    private fun parseSseLine(line: String): AnthropicEvent? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith(":") || trimmed.startsWith("event:")) return null
        if (!trimmed.startsWith("data:")) return null
        val payload = trimmed.removePrefix("data:").trim()
        if (payload.isEmpty()) return null

        val root = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
        val type = (root["type"] as? JsonPrimitive)?.contentOrNull ?: return null

        return when (type) {
            "content_block_delta" -> {
                val delta = root["delta"] as? JsonObject ?: return null
                val deltaType = (delta["type"] as? JsonPrimitive)?.contentOrNull
                if (deltaType != "text_delta") return null
                val text = (delta["text"] as? JsonPrimitive)?.contentOrNull
                if (!text.isNullOrEmpty()) AnthropicEvent.Delta(text) else null
            }
            "message_delta" -> {
                val delta = root["delta"] as? JsonObject
                val stopReason = (delta?.get("stop_reason") as? JsonPrimitive)?.contentOrNull
                if (stopReason == "refusal") throw AiError.Refused
                val usage = root["usage"] as? JsonObject
                AnthropicEvent.Usage((usage?.get("output_tokens") as? JsonPrimitive)?.intOrNull)
            }
            "message_stop" -> AnthropicEvent.Stopped
            "error" -> {
                val err = root["error"] as? JsonObject
                val errType = (err?.get("type") as? JsonPrimitive)?.contentOrNull?.lowercase().orEmpty()
                throw when {
                    "rate_limit" in errType || "overloaded" in errType -> AiError.RateLimited
                    "authentication" in errType || "permission" in errType -> AiError.InvalidOrRestrictedKey
                    else -> AiError.UpstreamError()
                }
            }
            else -> null
        }
    }

    private fun captureRateLimits(response: Response) {
        val snapshot = RateLimitHeaderParser.parse(response.headers, AiProviderType.CLAUDE)
        if (snapshot != null) {
            usageRepository.recordRateLimit(AiProviderType.CLAUDE, snapshot)
        }
    }

    private fun recordHttpDiagnostic(code: Int, tracker: PhaseTracker) {
        usageRepository.recordDiagnostic(
            RequestDiagnostic(
                providerName = AiProviderType.CLAUDE.name,
                outcome = DiagnosticOutcome.HTTP_ERROR,
                elapsedMs = tracker.elapsedMs(),
                statusCode = code,
                recordedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    private fun recordIoDiagnostic(provider: AiProviderType, error: AiError, tracker: PhaseTracker) {
        val outcome = if (error is AiError.Timeout) DiagnosticOutcome.TIMEOUT else DiagnosticOutcome.NETWORK_ERROR
        val stage = when (error) {
            is AiError.Timeout -> error.stage
            is AiError.NetworkError -> error.stage
            else -> tracker.phase.label
        }
        usageRepository.recordDiagnostic(
            RequestDiagnostic(
                providerName = provider.name,
                outcome = outcome,
                stage = stage,
                elapsedMs = tracker.elapsedMs(),
                recordedAtEpochMs = System.currentTimeMillis(),
            ),
        )
    }

    private fun mapHttpError(statusCode: Int): AiError = when (statusCode) {
        401, 403 -> AiError.InvalidOrRestrictedKey
        429, 529 -> AiError.RateLimited
        else -> AiError.UpstreamError(statusCode)
    }

    private fun mapIoError(error: IOException, tracker: PhaseTracker, targetClient: OkHttpClient): AiError = when (error) {
        is SocketTimeoutException, is InterruptedIOException -> {
            targetClient.safeEvictIdleConnections()
            if (tracker.phase == RequestPhase.CONNECTING) {
                NetworkReachabilityChecker.extractHost(baseUrl)?.let { host ->
                    dualStackDns?.markFamilyFailed(host, tracker.lastAttemptedFamily)
                }
            }
            tracker.timeoutError(AiProviderType.CLAUDE)
        }
        is UnknownHostException -> tracker.networkError(AiProviderType.CLAUDE, isUnknownHost = true)
        else -> tracker.networkError(AiProviderType.CLAUDE, isUnknownHost = false)
    }

    companion object {
        private const val ANTHROPIC_VERSION = "2023-06-01"
        private const val DEFAULT_MAX_TOKENS = 8_192
        private const val TEST_CONNECT_TIMEOUT_SECONDS = 6L
        private const val TEST_WRITE_TIMEOUT_SECONDS = 15L
        private const val TEST_READ_TIMEOUT_SECONDS = 25L
        private const val TEST_CALL_TIMEOUT_SECONDS = 35L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
