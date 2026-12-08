package com.nuvio.app.core.format

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.ktor.util.date.GMTDate
import kotlinx.coroutines.delay
import kotlin.math.roundToLong

internal fun computeFinishEpochMs(
    nowEpochMs: Long,
    remainingMs: Long,
    playbackSpeed: Float = 1f,
): Long? {
    if (remainingMs <= 0L) return null
    val safeSpeed = playbackSpeed.takeIf { it.isFinite() && it > 0.05f } ?: 1f
    val effectiveRemainingMs = (remainingMs.toDouble() / safeSpeed.toDouble()).roundToLong()
    return nowEpochMs + effectiveRemainingMs
}

internal fun formatEndsAtLabel(
    nowEpochMs: Long,
    remainingMs: Long,
    playbackSpeed: Float = 1f,
    formatTime: (Long) -> String = ::formatLocalTime,
): String? = computeFinishEpochMs(
    nowEpochMs = nowEpochMs,
    remainingMs = remainingMs,
    playbackSpeed = playbackSpeed,
)?.let { finishEpochMs -> "Ends at ${formatTime(finishEpochMs)}" }

internal fun formatEndsAtFromMinutes(
    nowEpochMs: Long,
    runtimeMinutes: Int?,
    formatTime: (Long) -> String = ::formatLocalTime,
): String? {
    val minutes = runtimeMinutes?.takeIf { it > 0 } ?: return null
    return formatEndsAtLabel(
        nowEpochMs = nowEpochMs,
        remainingMs = minutes.toLong() * 60_000L,
        playbackSpeed = 1f,
        formatTime = formatTime,
    )
}

@Composable
internal fun rememberCurrentEpochMs(refreshIntervalMs: Long = 30_000L): Long {
    var nowEpochMs by remember { mutableLongStateOf(GMTDate().timestamp) }
    LaunchedEffect(refreshIntervalMs) {
        while (true) {
            nowEpochMs = GMTDate().timestamp
            delay(refreshIntervalMs.coerceAtLeast(1_000L))
        }
    }
    return nowEpochMs
}
