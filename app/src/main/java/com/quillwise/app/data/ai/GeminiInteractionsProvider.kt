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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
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
 * Direct client for the Gemini Interactions API (`POST /v1/interactions`).
 * Always sets `store: false` and never logs API keys or user text.
 */
class GeminiInteractionsProvider(
    private val client: OkHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val sseParser: SseParser = SseParser(json),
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
                close(AiError.MissingApiKey)
                return@callbackFlow
            }

            val payload = PromptEngine.build(request)
            val bodyJson = buildJsonObject {
                put("model", request.effectiveModelId)
                put("system_instruction", payload.systemInstruction)
                put("input", payload.userInput)
                put("stream", true)
                put("store", false)
            }

            val httpRequest = try {
                Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/v1/interactions")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Accept", "text/event-stream")
                    .addHeader("x-goog-api-key", trimmedKey)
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
                        recordIoDiagnostic(AiProviderType.GEMINI, mapped, tracker)
                        close(mapped)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        captureRateLimits(AiProviderType.GEMINI, res)
                        if (!res.isSuccessful) {
                            recordHttpDiagnostic(AiProviderType.GEMINI, res.code, tracker)
                            close(mapHttpError(res.code))
                            return
                        }
                        val source = res.body?.source()
                        if (source == null) {
                            recordHttpDiagnostic(AiProviderType.GEMINI, res.code, tracker)
                            close(AiError.UpstreamError(res.code))
                            return
                        }
                        try {
                            var emittedCompleted = false
                            var reportedTokens: Int? = null
                            while (!call.isCanceled()) {
                                val line = source.readUtf8Line() ?: break
                                val event = sseParser.parseLine(line) ?: continue
                                if (event is TransformEvent.Delta) {
                                    tracker.phase = RequestPhase.STREAMING
                                }
                                if (event is TransformEvent.Completed) {
                                    emittedCompleted = true
                                    reportedTokens = event.totalTokens
                                }
                                trySend(event)
                            }
                            if (!call.isCanceled()) {
                                val elapsed = tracker.elapsedMs()
                                if (!emittedCompleted) {
                                    trySend(TransformEvent.Completed(totalTokens = null))
                                }
                                usageRepository.recordRequestCompleted(
                                    provider = AiProviderType.GEMINI,
                                    tokens = reportedTokens,
                                    latencyMs = elapsed,
                                )
                                usageRepository.recordDiagnostic(
                                    RequestDiagnostic(
                                        providerName = AiProviderType.GEMINI.name,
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
                                recordIoDiagnostic(AiProviderType.GEMINI, mapped, tracker)
                                close(mapped)
                            }
                        }
                    }
                }
            })

            awaitClose { call.cancel() }
        }.flowOn(Dispatchers.IO)

    override suspend fun testConnection(apiKey: String, model: GeminiModel): Result<Unit> =
        withContext(Dispatchers.IO) {
            val trimmedKey = apiKey.trim()
            if (trimmedKey.isEmpty()) {
                return@withContext Result.failure(AiError.MissingApiKey)
            }

            val bodyJson = buildJsonObject {
                put("model", model.id)
                put("input", "Reply OK")
                put("stream", true)
                put("store", false)
            }

            val httpRequest = try {
                Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/v1/interactions")
                    .addHeader("Content-Type", "application/json")
                    .addHeader("Accept", "text/event-stream")
                    .addHeader("x-goog-api-key", trimmedKey)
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
                            recordIoDiagnostic(AiProviderType.GEMINI, mapped, tracker)
                            continuation.resume(Result.failure(mapped))
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        response.use { res ->
                            captureRateLimits(AiProviderType.GEMINI, res)
                            if (!res.isSuccessful) {
                                recordHttpDiagnostic(AiProviderType.GEMINI, res.code, tracker)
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
                                        // Parse to catch immediate SSE error/failure events.
                                        sseParser.parseLine(trimmed)
                                        // First non-comment data event confirms auth, model, and stream health.
                                        break
                                    }
                                }
                                val elapsed = tracker.elapsedMs()
                                usageRepository.recordDiagnostic(
                                    RequestDiagnostic(
                                        providerName = AiProviderType.GEMINI.name,
                                        outcome = DiagnosticOutcome.SUCCESS,
                                        elapsedMs = elapsed,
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
                                    recordIoDiagnostic(AiProviderType.GEMINI, mapped, tracker)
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

    private fun mapIoError(error: IOException, tracker: PhaseTracker, targetClient: OkHttpClient): AiError = when (error) {
        is SocketTimeoutException, is InterruptedIOException -> {
            targetClient.safeEvictIdleConnections()
            if (tracker.phase == RequestPhase.CONNECTING) {
                NetworkReachabilityChecker.extractHost(baseUrl)?.let { host ->
                    dualStackDns?.markFamilyFailed(host, tracker.lastAttemptedFamily)
                }
            }
            tracker.timeoutError(AiProviderType.GEMINI)
        }
        is UnknownHostException -> tracker.networkError(AiProviderType.GEMINI, isUnknownHost = true)
        else -> tracker.networkError(AiProviderType.GEMINI, isUnknownHost = false)
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"
        private const val TEST_CONNECT_TIMEOUT_SECONDS = 6L
        private const val TEST_WRITE_TIMEOUT_SECONDS = 15L
        private const val TEST_READ_TIMEOUT_SECONDS = 25L
        private const val TEST_CALL_TIMEOUT_SECONDS = 35L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
