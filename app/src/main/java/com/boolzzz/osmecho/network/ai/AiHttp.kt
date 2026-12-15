package com.boolzzz.osmecho.network.ai

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal fun JsonObject.body() = toString().toRequestBody("application/json; charset=utf-8".toMediaType())
internal fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
internal fun JsonObject.array(key: String) = get(key) as? JsonArray ?: throw AiError(AiError.Kind.PARSE)
internal fun parseObject(raw: String): JsonObject = try {
    Json.parseToJsonElement(raw.trim().removePrefix("```json")
        .removePrefix("```").removeSuffix("```").trim()).jsonObject
} catch (_: IllegalArgumentException) {
    throw AiError(AiError.Kind.PARSE)
}

internal data class Reply(val headers: Headers, val text: String) {
    fun json() = parseObject(text)
}

internal class AiHttp {
    private val client = OkHttpClient.Builder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS).callTimeout(240, TimeUnit.SECONDS).build()

    suspend fun send(request: Request, retry: Boolean = true): Reply {
        require(request.url.isHttps && request.url.username.isEmpty() && request.url.password.isEmpty()) {
            "AI 接口仅支持 HTTPS，地址中不能带凭据"
        }
        return if (retry) AiRetryPolicy.run { execute(request) } else execute(request)
    }

    private suspend fun execute(request: Request): Reply = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(AiError(AiError.Kind.NETWORK, e.javaClass.simpleName))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = try {
                    response.use {
                        if (!it.isSuccessful) {
                            val body = it.peekBody(16384).string()
                            throw AiError.http(it.code, body, AiRetryPolicy.retryAfterMs(it.header("Retry-After")),
                                redact(body, request))
                        }
                        Reply(it.headers, it.body?.string().orEmpty())
                    }
                } catch (e: Exception) {
                    continuation.resumeWithException(e as? AiError ?: AiError(AiError.Kind.NETWORK))
                    return
                }
                continuation.resume(result)
            }
        })
    }

    private fun redact(raw: String, request: Request): String {
        var text = raw
        for (key in listOf(request.header("x-goog-api-key"), request.header("Authorization")?.removePrefix("Bearer "))) {
            if (!key.isNullOrBlank()) text = text.replace(key, "***")
        }
        return text.replace(Regex("""(?i)(?:bearer\s+|(?:api[_-]?key|key|token|upload_id)["'\s:=]+)[^\s"&,}]+"""), "***")
            .replace(Regex("""(?:sk-|AIza|xai-)[\w-]{6,}"""), "***").take(1500)
    }
}
