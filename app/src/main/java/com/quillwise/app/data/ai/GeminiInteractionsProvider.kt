package com.quillwise.app.data.ai

import com.quillwise.app.data.prompt.PromptEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Direct client for the Gemini Interactions API (`POST /v1/interactions`).
 * Always sets `store: false` and never logs API keys or user text.
 */
class GeminiInteractionsProvider(
    private val client: OkHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val sseParser: SseParser = SseParser(json),
) : AiProvider {

    override fun transform(request: TransformRequest, apiKey: String): Flow<TransformEvent> =
        callbackFlow {
            val trimmedKey = apiKey.trim()
            if (trimmedKey.isEmpty()) {
                close(AiError.MissingApiKey)
                return@callbackFlow
            }

            val payload = PromptEngine.build(request)
            val bodyJson = buildJsonObject {
                put("model", request.model.id)
                put("system_instruction", payload.systemInstruction)
                put("input", payload.userInput)
                put("stream", true)
                put("store", false)
            }

            val httpRequest = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/interactions")
                .addHeader("Content-Type", "application/json")
                .addHeader("Accept", "text/event-stream")
                .addHeader("x-goog-api-key", trimmedKey)
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val call = client.newCall(httpRequest)
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (call.isCanceled()) {
                        close()
                    } else {
                        close(mapIoError(e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { res ->
                        if (!res.isSuccessful) {
                            close(mapHttpError(res.code))
                            return
                        }
                        val source = res.body?.source()
                        if (source == null) {
                            close(AiError.UpstreamError(res.code))
                            return
                        }
                        try {
                            var emittedCompleted = false
                            while (!call.isCanceled() && !source.exhausted()) {
                                val line = source.readUtf8Line() ?: break
                                val event = sseParser.parseLine(line) ?: continue
                                if (event is TransformEvent.Completed) {
                                    emittedCompleted = true
                                }
                                trySend(event)
                            }
                            if (!emittedCompleted && !call.isCanceled()) {
                                trySend(TransformEvent.Completed(totalTokens = null))
                            }
                            close()
                        } catch (aiError: AiError) {
                            close(aiError)
                        } catch (e: IOException) {
                            if (call.isCanceled()) close() else close(mapIoError(e))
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
                put("stream", false)
                put("store", false)
            }

            val httpRequest = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/interactions")
                .addHeader("Content-Type", "application/json")
                .addHeader("x-goog-api-key", trimmedKey)
                .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()

            try {
                client.newCall(httpRequest).execute().use { response ->
                    if (response.isSuccessful) {
                        Result.success(Unit)
                    } else {
                        Result.failure(mapHttpError(response.code))
                    }
                }
            } catch (e: IOException) {
                Result.failure(mapIoError(e))
            }
        }

    private fun mapHttpError(statusCode: Int): AiError = when (statusCode) {
        401, 403 -> AiError.InvalidOrRestrictedKey
        429 -> AiError.RateLimited
        else -> AiError.UpstreamError(statusCode)
    }

    private fun mapIoError(error: IOException): AiError = when (error) {
        is SocketTimeoutException, is InterruptedIOException -> AiError.Timeout
        is UnknownHostException -> AiError.NetworkError
        else -> AiError.NetworkError
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
