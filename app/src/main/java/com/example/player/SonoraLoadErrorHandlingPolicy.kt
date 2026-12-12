package com.example.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.io.FileNotFoundException

/**
 * Fast-fail ExoPlayer error policy for YouTube/CDN streams:
 * - Immediately stops retrying HTTP 403/404/410/416 and malformed container errors so
 *   SonoraPlaybackEngine recovers to a fresh resilient client in <300ms instead of
 *   spinning in a 15-second dead buffer loop.
 * - Keeps fast short-backoff retries (max 2 attempts) for transient socket drops.
 */
@OptIn(UnstableApi::class)
class SonoraLoadErrorHandlingPolicy(
    private val maxRetries: Int = 2
) : DefaultLoadErrorHandlingPolicy(maxRetries) {

    override fun getMinimumLoadableRetryCount(dataType: Int): Int = maxRetries

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val err = loadErrorInfo.exception
        if (err is HttpDataSource.InvalidResponseCodeException) {
            if (err.responseCode in NON_RETRYABLE_HTTP_CODES) {
                return C.TIME_UNSET
            }
        }
        if (err is ParserException ||
            err is FileNotFoundException ||
            err is HttpDataSource.CleartextNotPermittedException
        ) {
            return C.TIME_UNSET
        }
        if (err.cause is HttpDataSource.InvalidResponseCodeException) {
            val code = (err.cause as HttpDataSource.InvalidResponseCodeException).responseCode
            if (code in NON_RETRYABLE_HTTP_CODES) {
                return C.TIME_UNSET
            }
        }
        return ((loadErrorInfo.errorCount - 1).coerceAtLeast(0) * 450L + 250L).coerceAtMost(1_500L)
    }

    companion object {
        private val NON_RETRYABLE_HTTP_CODES = setOf(400, 403, 404, 410, 416)
    }
}
