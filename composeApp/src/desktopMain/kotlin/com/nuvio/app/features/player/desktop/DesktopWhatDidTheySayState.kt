package com.nuvio.app.features.player.desktop

import com.nuvio.app.features.player.PlayerControlSubtitleOptionItem

internal data class WhatDidTheySaySession(
    val active: Boolean = false,
    val restoreHideAtMs: Long = -1L,
    val hadSubtitlesVisibleBefore: Boolean = true,
    val temporaryTrackApplied: Boolean = false,
)

internal fun computeRewindTargetMs(
    positionMs: Long,
    rewindMs: Long = 8_000L,
): Long = (positionMs - rewindMs.coerceAtLeast(0L)).coerceAtLeast(0L)

internal fun shouldRestoreSubtitlesOff(
    session: WhatDidTheySaySession,
    currentPositionMs: Long,
): Boolean = session.active &&
    !session.hadSubtitlesVisibleBefore &&
    session.restoreHideAtMs >= 0L &&
    currentPositionMs >= session.restoreHideAtMs

internal fun pickBestTemporarySubtitleOption(
    options: List<PlayerControlSubtitleOptionItem>,
    preferredLanguage: String?,
): PlayerControlSubtitleOptionItem? {
    val valid = options.filter { it.id.isNotBlank() && it.languageKey != "__off__" && it.id != "__off__" }
    if (valid.isEmpty()) return null

    fun normalizeLang(raw: String?): String =
        raw.orEmpty().trim().lowercase().substringBefore('-').substringBefore('_')

    val pref = normalizeLang(preferredLanguage)
    val sorted = valid.sortedWith(
        compareBy<PlayerControlSubtitleOptionItem>(
            { opt ->
                val lang = normalizeLang(opt.languageKey)
                when {
                    pref.isNotBlank() && (lang == pref || (pref == "en" && lang == "eng")) -> 0
                    lang == "en" || lang == "eng" -> 1
                    else -> 2
                }
            },
            { opt -> if (opt.kind == "builtIn") 0 else 1 },
            { opt -> opt.index },
        ),
    )
    return sorted.firstOrNull()
}
