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
import kotlinx.serialization.json.JsonArray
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
 * Streaming SSE client for OpenAI-compatible `/chat/completions` endpoints
 * (Groq, OpenAI, and custom HTTPS providers such as OpenRouter or Together).
 * Never logs API keys or user text.
 */
class OpenAiCompatibleProvider(
    private val client: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val baseUrlOverride: String? = null,
    private val allowLoopbackForTests: Boolean = false,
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
                close(
                    if (request.provider == AiProviderType.GEMINI) {
                        AiError.MissingApiKey
                    } else {
                        AiError.MissingProviderKey(request.provider.label)
                    },
                )
                return@callbackFlow
            }

            val endpoint = resolveEndpoint(request.provider, request.customBaseUrl)
            if (endpoint == null) {
                close(AiError.InvalidBaseUrl)
                return@callbackFlow
            }

            val modelId = request.effectiveModelId.trim()
            if (modelId.isEmpty()) {
                close(AiError.MissingModelId)
                return@callbackFlow
            }

            val payload = PromptEngine.build(request)
            val bodyJson = buildJsonObject {
                put("model", modelId)
                put("stream", true)
                putJsonArray("messages") {
                    addJsonObject {
                        put("role", "system")
                        put("content", payload.systemInstruction)
                    }
                    addJsonObject {
                        put("role", "user")
                        put("content", payload.userInput)
                    }
                }
            }

            val httpRequest = try {
                Request.Builder()
                    .url(endpoint)
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Accept", "text/event-stream")
                    .addHeader("Authorization", "Bearer $trimmedKey")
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
                        val mapped = mapIoError(e, request.provider, endpoint, tracker, client)
                        recordIoDiagnostic(request.provider, mapped, tracker)
                        close(mapped)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        captureRateLimits(request.provider, res)
                        if (!res.isSuccessful) {
                            recordHttpDiagnostic(request.provider, res.code, tracker)
                            close(mapHttpError(res.code))
                            return
                        }
                        val source = res.body?.source()
                        if (source == null) {
                            recordHttpDiagnostic(request.provider, res.code, tracker)
                            close(AiError.UpstreamError(res.code))
                            return
                        }
                        try {
                            var emittedCompleted = false
                            var totalTokens: Int? = null
                            while (!call.isCanceled()) {
                                val line = source.readUtf8Line() ?: break
                                when (val event = parseSseLine(line)) {
                                    is TransformEvent.Delta -> {
                                        tracker.phase = RequestPhase.STREAMING
                                        trySend(event)
                                    }
                                    is TransformEvent.Completed -> {
                                        totalTokens = event.totalTokens ?: totalTokens
                                        if (event.totalTokens == null && !emittedCompleted) {
                                            emittedCompleted = true
                                            trySend(TransformEvent.Completed(totalTokens))
                                        }
                                    }
                                    null -> Unit
                                }
                            }
                            if (!call.isCanceled()) {
                                val elapsed = tracker.elapsedMs()
                                if (!emittedCompleted) {
                                    trySend(TransformEvent.Completed(totalTokens))
                                }
                                usageRepository.recordRequestCompleted(
                                    provider = request.provider,
                                    tokens = totalTokens,
                                    latencyMs = elapsed,
                                )
                                usageRepository.recordDiagnostic(
                                    RequestDiagnostic(
                                        providerName = request.provider.name,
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
                                val mapped = mapIoError(e, request.provider, endpoint, tracker, client)
                                recordIoDiagnostic(request.provider, mapped, tracker)
                                close(mapped)
                            }
                        }
                    }
                }
            })

            awaitClose { call.cancel() }
        }.flowOn(Dispatchers.IO)

    override suspend fun testConnection(apiKey: String, model: GeminiModel): Result<Unit> =
        testConnection(apiKey, AiProviderType.OPENAI, AiProviderType.OPENAI.defaultModelId(), null)

    override suspend fun testConnection(
        apiKey: String,
        provider: AiProviderType,
        modelId: String,
        customBaseUrl: String?,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty()) {
            return@withContext Result.failure(AiError.MissingProviderKey(provider.label))
        }

        val endpoint = resolveEndpoint(provider, customBaseUrl)
            ?: return@withContext Result.failure(AiError.InvalidBaseUrl)

        val resolvedModel = modelId.trim().ifBlank { provider.defaultModelId() }
        if (resolvedModel.isEmpty()) {
            return@withContext Result.failure(AiError.MissingModelId)
        }

        val bodyJson = buildJsonObject {
            put("model", resolvedModel)
            put("stream", true)
            put("max_tokens", 8)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    put("content", "Reply OK")
                }
            }
        }

        val httpRequest = try {
            Request.Builder()
                .url(endpoint)
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "text/event-stream")
                .addHeader("Authorization", "Bearer $trimmedKey")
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
                        val mapped = mapIoError(e, provider, endpoint, tracker, testClient)
                        recordIoDiagnostic(provider, mapped, tracker)
                        continuation.resume(Result.failure(mapped))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        captureRateLimits(provider, res)
                        if (!res.isSuccessful) {
                            recordHttpDiagnostic(provider, res.code, tracker)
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
                                    providerName = provider.name,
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
                                val mapped = mapIoError(e, provider, endpoint, tracker, testClient)
                                recordIoDiagnostic(provider, mapped, tracker)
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

    internal fun parseSseLine(line: String): TransformEvent? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith(":") || trimmed.startsWith("event:")) return null
        if (!trimmed.startsWith("data:")) return null
        val payload = trimmed.removePrefix("data:").trim()
        if (payload.isEmpty()) return null
        if (payload == "[DONE]") return TransformEvent.Completed(totalTokens = null)

        val root = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return null
        (root["error"] as? JsonObject)?.let { errorObj ->
            val type = (errorObj["type"] as? JsonPrimitive)?.contentOrNull?.lowercase().orEmpty()
            val code = (errorObj["code"] as? JsonPrimitive)?.contentOrNull?.lowercase().orEmpty()
            val combined = "$type $code"
            throw when {
                "rate" in combined || "quota" in combined -> AiError.RateLimited
                "auth" in combined || "invalid_api_key" in combined || "permission" in combined -> AiError.InvalidOrRestrictedKey
                "content_filter" in combined || "refusal" in combined -> AiError.Refused
                else -> AiError.UpstreamError()
            }
        }

        val choices = root["choices"] as? JsonArray
        val firstChoice = choices?.firstOrNull() as? JsonObject
        val delta = firstChoice?.get("delta") as? JsonObject
        val content = (delta?.get("content") as? JsonPrimitive)?.contentOrNull
        if (!content.isNullOrEmpty()) {
            return TransformEvent.Delta(content)
        }

        val usage = root["usage"] as? JsonObject
        val totalTokens = (usage?.get("total_tokens") as? JsonPrimitive)?.intOrNull
        if (totalTokens != null) {
            return TransformEvent.Completed(totalTokens = totalTokens)
        }

        val finishReason = (firstChoice?.get("finish_reason") as? JsonPrimitive)?.contentOrNull
        if (finishReason == "content_filter") {
            throw AiError.Refused
        }
        return null
    }

    private fun resolveEndpoint(provider: AiProviderType, customBaseUrl: String?): String? {
        val rawBase = (baseUrlOverride ?: if (provider.supportsCustomBaseUrl) customBaseUrl else provider.defaultBaseUrl)
            ?.trim()
            .orEmpty()
        if (rawBase.isEmpty()) return null
        if (!allowLoopbackForTests && !AiProviderType.isValidHttpsBaseUrl(rawBase)) {
            return null
        }
        val normalized = rawBase.trimEnd('/')
        return if (normalized.endsWith("/chat/completions")) {
            normalized
        } else {
            "$normalized/chat/completions"
        }
    }

    private fun captureRateLimits(provider: AiProviderType, response: Response) {
        val snapshot = RateLimitHeaderParser.parse(response.headers, provider)
        if (snapshot != null) {
            usageRepository.recordRateLimit(provider, snapshot)
        }
    }

    private fun recordHttpDiagnostic(provider: AiProviderType, code: Int, tracker: PhaseTracker) {
        usageRepository.recordDiagnostic(
            RequestDiagnostic(
                providerName = provider.name,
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
        429 -> AiError.RateLimited
        else -> AiError.UpstreamError(statusCode)
    }

    private fun mapIoError(
        error: IOException,
        provider: AiProviderType,
        endpoint: String,
        tracker: PhaseTracker,
        targetClient: OkHttpClient,
    ): AiError = when (error) {
        is SocketTimeoutException, is InterruptedIOException -> {
            targetClient.safeEvictIdleConnections()
            if (tracker.phase == RequestPhase.CONNECTING) {
                NetworkReachabilityChecker.extractHost(endpoint)?.let { host ->
                    dualStackDns?.markFamilyFailed(host, tracker.lastAttemptedFamily)
                }
            }
            tracker.timeoutError(provider)
        }
        is UnknownHostException -> tracker.networkError(provider, isUnknownHost = true)
        else -> tracker.networkError(provider, isUnknownHost = false)
    }

    companion object {
        private const val TEST_CONNECT_TIMEOUT_SECONDS = 6L
        private const val TEST_WRITE_TIMEOUT_SECONDS = 15L
        private const val TEST_READ_TIMEOUT_SECONDS = 25L
        private const val TEST_CALL_TIMEOUT_SECONDS = 35L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
