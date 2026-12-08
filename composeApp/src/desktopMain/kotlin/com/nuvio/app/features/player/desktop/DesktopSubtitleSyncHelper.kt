package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.SUBTITLE_DELAY_MAX_MS
import com.nuvio.app.features.player.SUBTITLE_DELAY_MIN_MS
import java.util.Locale
import kotlin.math.abs

internal data class SubtitleTwoTapSyncState(
    val heardAtMs: Long? = null,
    val seenAtMs: Long? = null,
    val lastAppliedDeltaMs: Int? = null,
)

/**
 * Computes the incremental libmpv `sub-delay` delta needed when the user marks when they heard
 * speech vs when they saw the matching subtitle line appear.
 *
 * In libmpv, positive `sub-delay` delays subtitles (later) and negative advances them (earlier).
 * If dialogue was heard at 10.0s (`heardAtMs`) and the subtitle appeared late at 12.5s (`seenAtMs`),
 * delta is -2500ms so subtitles move 2.5s earlier to align with speech.
 */
internal fun computeTwoTapSubtitleDeltaMs(
    heardAtMs: Long,
    seenAtMs: Long,
): Int = (heardAtMs - seenAtMs).coerceIn(
    SUBTITLE_DELAY_MIN_MS.toLong(),
    SUBTITLE_DELAY_MAX_MS.toLong(),
).toInt()

internal fun formatSubtitleDelayLabel(delayMs: Int): String {
    if (delayMs == 0) return "0.00s"
    val sign = if (delayMs > 0) "+" else "-"
    return String.format(Locale.US, "%s%.2fs", sign, abs(delayMs) / 1000.0)
}

internal fun formatSubtitleDelayToast(delayMs: Int): String {
    if (delayMs == 0) return "Subtitles: Synced (0.00s)"
    val direction = if (delayMs > 0) "later" else "earlier"
    return "Subtitles: ${formatSubtitleDelayLabel(delayMs)} ($direction)"
}

internal fun formatShortSyncTimestamp(positionMs: Long): String {
    val safeMs = positionMs.coerceAtLeast(0L)
    val totalTenths = safeMs / 100L
    val tenths = totalTenths % 10L
    val totalSeconds = totalTenths / 10L
    val seconds = totalSeconds % 60L
    val minutes = totalSeconds / 60L
    return String.format(Locale.US, "%d:%02d.%d", minutes, seconds, tenths)
}
