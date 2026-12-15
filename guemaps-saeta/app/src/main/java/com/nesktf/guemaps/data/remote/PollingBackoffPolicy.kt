package com.nesktf.guemaps.data.remote

/**
 * Controls polling cadence with exponential backoff on consecutive failures
 * and rate-limiting guards against duplicate or rapid manual refreshes.
 */
class PollingBackoffPolicy(
    val baseIntervalMs: Long = DEFAULT_POLLING_INTERVAL_MS,
    val maxIntervalMs: Long = MAX_BACKOFF_INTERVAL_MS,
    val minManualRefreshIntervalMs: Long = MIN_MANUAL_REFRESH_INTERVAL_MS,
    val minResumeFetchIntervalMs: Long = MIN_RESUME_FETCH_INTERVAL_MS
) {
    companion object {
        const val DEFAULT_POLLING_INTERVAL_MS = 10_000L
        const val MAX_BACKOFF_INTERVAL_MS = 60_000L
        const val MIN_MANUAL_REFRESH_INTERVAL_MS = 2_000L
        const val MIN_RESUME_FETCH_INTERVAL_MS = 4_000L
    }

    private var failureCount: Int = 0
    private var lastSuccessTimeMs: Long = 0L
    private var lastManualRefreshMs: Long = 0L

    @get:Synchronized
    val consecutiveFailures: Int
        get() = failureCount

    @Synchronized
    fun recordSuccess(nowMs: Long = System.currentTimeMillis()) {
        failureCount = 0
        lastSuccessTimeMs = nowMs
    }

    @Synchronized
    fun recordFailure(): Long {
        failureCount++
        return nextDelayMs()
    }

    @Synchronized
    fun nextDelayMs(): Long {
        if (failureCount <= 0) return baseIntervalMs
        val shift = minOf(failureCount, 4)
        val multiplier = 1L shl shift
        return (baseIntervalMs * multiplier).coerceAtMost(maxIntervalMs)
    }

    @Synchronized
    fun reset() {
        failureCount = 0
    }

    @Synchronized
    fun canRunManualRefresh(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (lastManualRefreshMs != 0L && (nowMs - lastManualRefreshMs) < minManualRefreshIntervalMs) {
            return false
        }
        lastManualRefreshMs = nowMs
        return true
    }

    @Synchronized
    fun shouldFetchOnResume(nowMs: Long = System.currentTimeMillis()): Boolean {
        if (failureCount > 0 || lastSuccessTimeMs == 0L) return true
        return (nowMs - lastSuccessTimeMs) >= minResumeFetchIntervalMs
    }
}
