package com.nuvio.app.features.player

import kotlin.math.abs

internal object PlaybackStallWatchdogConfig {
    const val STARTUP_STALL_TIMEOUT_MS = 18_000L
    const val MID_PLAYBACK_STALL_TIMEOUT_MS = 22_000L
    const val MAX_STALL_FALLBACK_ATTEMPTS = 3
    const val POSITION_ADVANCE_THRESHOLD_MS = 250L
}

internal sealed interface StallWatchdogAction {
    data object None : StallWatchdogAction
    data class FallbackToNextSource(val isMidPlayback: Boolean) : StallWatchdogAction
}

/**
 * Tracks continuous startup and mid-playback stream stalls without false-triggering during
 * paused state, seeks, open source panels, local files, or Watch Party follower sessions.
 */
internal class PlaybackStallWatchdog(
    private val startupTimeoutMs: Long = PlaybackStallWatchdogConfig.STARTUP_STALL_TIMEOUT_MS,
    private val midPlaybackTimeoutMs: Long = PlaybackStallWatchdogConfig.MID_PLAYBACK_STALL_TIMEOUT_MS,
    private val maxAttempts: Int = PlaybackStallWatchdogConfig.MAX_STALL_FALLBACK_ATTEMPTS,
) {
    private var stallStartedAtMs: Long? = null
    private var lastObservedPositionMs: Long = -1L
    private var triggeredForCurrentStall: Boolean = false

    fun reset() {
        stallStartedAtMs = null
        lastObservedPositionMs = -1L
        triggeredForCurrentStall = false
    }

    fun evaluate(
        nowMs: Long,
        isPlayingExpected: Boolean,
        isLoading: Boolean,
        positionMs: Long,
        initialLoadCompleted: Boolean,
        isLocalOrPartyFollower: Boolean,
        attemptsUsed: Int,
    ): StallWatchdogAction {
        if (isLocalOrPartyFollower || attemptsUsed >= maxAttempts || !isPlayingExpected) {
            reset()
            return StallWatchdogAction.None
        }

        if (lastObservedPositionMs >= 0L &&
            abs(positionMs - lastObservedPositionMs) >= PlaybackStallWatchdogConfig.POSITION_ADVANCE_THRESHOLD_MS
        ) {
            lastObservedPositionMs = positionMs
            stallStartedAtMs = null
            triggeredForCurrentStall = false
            return StallWatchdogAction.None
        }

        if (lastObservedPositionMs < 0L) {
            lastObservedPositionMs = positionMs
        }

        val stalling = !initialLoadCompleted || isLoading
        if (!stalling) {
            stallStartedAtMs = null
            triggeredForCurrentStall = false
            return StallWatchdogAction.None
        }

        val started = stallStartedAtMs ?: nowMs.also { stallStartedAtMs = it }
        val threshold = if (initialLoadCompleted) midPlaybackTimeoutMs else startupTimeoutMs
        if (!triggeredForCurrentStall && nowMs - started >= threshold) {
            triggeredForCurrentStall = true
            return StallWatchdogAction.FallbackToNextSource(isMidPlayback = initialLoadCompleted)
        }
        return StallWatchdogAction.None
    }
}
