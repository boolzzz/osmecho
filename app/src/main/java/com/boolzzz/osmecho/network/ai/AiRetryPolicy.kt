package com.boolzzz.osmecho.network.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.random.Random

object AiRetryPolicy {
    private val rateBackoff = longArrayOf(6_000L, 15_000L, 30_000L)

    fun retryAfterMs(header: String?): Long? {
        val value = header?.trim() ?: return null
        value.toLongOrNull()?.let { return it.coerceIn(0, Long.MAX_VALUE / 1000) * 1000 }
        return runCatching {
            val time = ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
            (time.toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0)
        }.getOrNull()
    }

    suspend fun <T> run(block: suspend () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: AiError) {
                val limited = e.kind == AiError.Kind.RATE_LIMIT && e.retryAfterMs == null
                val retries = if (limited) rateBackoff.size else 2
                if (e.kind !in setOf(AiError.Kind.NETWORK, AiError.Kind.SERVER, AiError.Kind.RATE_LIMIT)
                    || attempt >= retries || (e.retryAfterMs ?: 0L) > 120_000L) throw e
                val backoff = if (limited) rateBackoff[attempt] else 1000L shl attempt
                delay(maxOf(e.retryAfterMs ?: 0L, backoff + Random.nextLong(500)))
                attempt++
            }
        }
    }
}

internal suspend inline fun <T> resultOf(action: () -> T): Result<T> = try {
    Result.success(action())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
