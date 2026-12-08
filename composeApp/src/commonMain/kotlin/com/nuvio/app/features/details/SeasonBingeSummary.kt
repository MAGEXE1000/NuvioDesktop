package com.nuvio.app.features.details

import com.nuvio.app.core.format.formatEndsAtFromMinutes
import com.nuvio.app.core.format.formatLocalTime
import kotlin.math.roundToInt

internal data class SeasonBingeSummary(
    val totalEpisodes: Int,
    val unwatchedEpisodes: Int,
    val remainingMinutes: Int,
    val isSeasonComplete: Boolean,
)

internal fun computeSeasonBingeSummary(
    episodes: List<MetaVideo>,
    fallbackRuntimeMinutes: Int?,
    isWatched: (MetaVideo) -> Boolean,
): SeasonBingeSummary {
    if (episodes.isEmpty()) {
        return SeasonBingeSummary(
            totalEpisodes = 0,
            unwatchedEpisodes = 0,
            remainingMinutes = 0,
            isSeasonComplete = false,
        )
    }
    val positiveEpisodeRuntimes = episodes.mapNotNull { it.runtime?.takeIf { mins -> mins > 0 } }
    val averagedRuntime = positiveEpisodeRuntimes
        .takeIf { it.isNotEmpty() }
        ?.let { list -> list.average().roundToInt() }
    val perEpisodeFallback = averagedRuntime ?: fallbackRuntimeMinutes?.takeIf { it > 0 } ?: 0

    val unwatched = episodes.filterNot(isWatched)
    val remainingMinutes = unwatched.sumOf { ep ->
        ep.runtime?.takeIf { it > 0 } ?: perEpisodeFallback
    }
    return SeasonBingeSummary(
        totalEpisodes = episodes.size,
        unwatchedEpisodes = unwatched.size,
        remainingMinutes = remainingMinutes.coerceAtLeast(0),
        isSeasonComplete = unwatched.isEmpty(),
    )
}

internal fun formatSeasonBingeText(
    summary: SeasonBingeSummary,
    nowEpochMs: Long,
    formatTime: (Long) -> String = ::formatLocalTime,
): String? {
    if (summary.totalEpisodes <= 0) return null
    if (summary.isSeasonComplete) {
        val unit = if (summary.totalEpisodes == 1) "ep" else "eps"
        return "Season completed · ${summary.totalEpisodes} $unit"
    }
    val unit = if (summary.unwatchedEpisodes == 1) "ep" else "eps"
    val parts = buildList {
        add("${summary.unwatchedEpisodes} $unit left")
        if (summary.remainingMinutes > 0) {
            val runtimeText = formatRuntimeFromMinutes(summary.remainingMinutes)
            if (runtimeText.isNotBlank()) {
                add(runtimeText)
            }
            if (summary.remainingMinutes <= 12 * 60) {
                formatEndsAtFromMinutes(
                    nowEpochMs = nowEpochMs,
                    runtimeMinutes = summary.remainingMinutes,
                    formatTime = formatTime,
                )?.let(::add)
            }
        }
    }
    return parts.joinToString(" · ")
}
