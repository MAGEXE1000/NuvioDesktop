package com.nuvio.app.features.player.desktop

import java.util.Locale

internal enum class SleepTimerMode {
    OFF,
    DURATION,
    END_OF_CONTENT,
}

internal data class DesktopSleepTimerState(
    val mode: SleepTimerMode = SleepTimerMode.OFF,
    val expiresAtEpochMs: Long = 0L,
    val warned30s: Boolean = false,
) {
    fun remainingMs(nowEpochMs: Long): Long = when (mode) {
        SleepTimerMode.DURATION -> (expiresAtEpochMs - nowEpochMs).coerceAtLeast(0L)
        else -> 0L
    }

    fun isExpired(nowEpochMs: Long): Boolean =
        mode == SleepTimerMode.DURATION && expiresAtEpochMs > 0L && nowEpochMs >= expiresAtEpochMs

    fun formatBadgeText(nowEpochMs: Long): String? = when (mode) {
        SleepTimerMode.OFF -> null
        SleepTimerMode.END_OF_CONTENT -> "Sleep at end"
        SleepTimerMode.DURATION -> "Sleep ${formatCountdown(remainingMs(nowEpochMs))}"
    }

    companion object {
        fun startDuration(nowEpochMs: Long, minutes: Int): DesktopSleepTimerState {
            val safeMinutes = minutes.coerceAtLeast(1)
            return DesktopSleepTimerState(
                mode = SleepTimerMode.DURATION,
                expiresAtEpochMs = nowEpochMs + safeMinutes.toLong() * 60_000L,
                warned30s = false,
            )
        }

        fun extendDuration(current: DesktopSleepTimerState, nowEpochMs: Long, extraMinutes: Int): DesktopSleepTimerState {
            val safeExtra = extraMinutes.coerceAtLeast(1)
            val base = if (current.mode == SleepTimerMode.DURATION && current.expiresAtEpochMs > nowEpochMs) {
                current.expiresAtEpochMs
            } else {
                nowEpochMs
            }
            return DesktopSleepTimerState(
                mode = SleepTimerMode.DURATION,
                expiresAtEpochMs = base + safeExtra.toLong() * 60_000L,
                warned30s = false,
            )
        }

        fun startEndOfContent(): DesktopSleepTimerState = DesktopSleepTimerState(
            mode = SleepTimerMode.END_OF_CONTENT,
            expiresAtEpochMs = 0L,
            warned30s = false,
        )

        fun formatCountdown(ms: Long): String {
            val totalSeconds = (ms.coerceAtLeast(0L) + 999L) / 1000L
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%d:%02d", minutes, seconds)
            }
        }
    }
}
