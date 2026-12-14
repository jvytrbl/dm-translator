package io.github.jvytrbl.dmtranslator.core.translate

import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

object HttpClientFactory {
    /** No logging interceptor, no cache: nothing about requests is written anywhere. */
    fun create(config: RequestConfig): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(config.connectTimeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(config.readTimeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(config.callTimeoutMs, TimeUnit.MILLISECONDS)
        .retryOnConnectionFailure(false)
        .build()
}

internal val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

internal sealed interface HttpOutcome {
    class Response(val code: Int, val body: String, val retryAfterMs: Long?, val rate: RateHeaders? = null) : HttpOutcome {
        override fun toString(): String = "Response(code=$code)"
    }

    data class Failed(val error: ProviderError) : HttpOutcome
}

private const val MAX_BODY_BYTES = 2L * 1024 * 1024
private const val MAX_RETRY_AFTER_MS = 60L * 60 * 1000
private val RETRY_DELAY = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+(?:\\.\\d+)?)s\"")

internal suspend fun OkHttpClient.send(request: Request): HttpOutcome = withContext(Dispatchers.IO) {
    try {
        runInterruptible {
            newCall(request).execute().use { resp ->
                val body = resp.peekBody(MAX_BODY_BYTES).string()
                val retryAfter = if (resp.code == 429) {
                    val header = resp.header("Retry-After")?.trim()
                    (header?.toLongOrNull()?.times(1000))
                        ?: resp.headers.getDate("Retry-After")?.let { (it.time - System.currentTimeMillis()).coerceAtLeast(0) }
                        ?: RETRY_DELAY.find(body)?.groupValues?.get(1)?.toDoubleOrNull()?.let { (it * 1000).toLong() }
                } else {
                    null
                }
                HttpOutcome.Response(resp.code, body, retryAfter?.coerceIn(0, MAX_RETRY_AFTER_MS), RateHeaders.parse { resp.header(it) })
            }
        }
    } catch (_: InterruptedIOException) {
        HttpOutcome.Failed(ProviderError.TIMEOUT)
    } catch (_: IOException) {
        HttpOutcome.Failed(ProviderError.NETWORK)
    }
}

internal fun errorForStatus(code: Int): ProviderError = when {
    code == 429 -> ProviderError.RATE_LIMITED
    code == 401 || code == 403 -> ProviderError.AUTH
    code == 402 -> ProviderError.NO_CREDIT
    code == 404 -> ProviderError.NOT_FOUND
    code in 500..599 -> ProviderError.SERVER
    else -> ProviderError.BAD_REQUEST
}
