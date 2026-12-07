package com.nuvio.app.features.streams

/**
 * Vector flag identifiers rendered via Compose [androidx.compose.foundation.Canvas].
 * Using custom vector flags guarantees razor-sharp, full-color flags across Windows
 * (where Segoe UI Emoji renders regional-indicator country flags as monochrome letters),
 * macOS, Linux, Android, and iOS.
 */
enum class MediaFlagType {
    US,
    GB,
    MX,
    ES,
    FR,
    DE,
    IT,
    BR,
    PT,
    JP,
    KR,
    CN,
    TW,
    RU,
    IN,
    PL,
    TR,
    SA,
    NL,
    SE,
    NO,
    DK,
    FI,
    CZ,
    HU,
    RO,
    GR,
    UA,
    IL,
    TH,
    VN,
    ID,
    MULTI,
}

data class MediaLanguageBadge(
    val code: String,
    val displayName: String,
    val flagType: MediaFlagType,
    val isOriginal: Boolean = false,
    val isDualOrMulti: Boolean = false,
)

data class StreamLanguageInfo(
    val audioLanguages: List<MediaLanguageBadge> = emptyList(),
    val subtitleLanguages: List<MediaLanguageBadge> = emptyList(),
    val isMultiAudio: Boolean = false,
    val isDualAudio: Boolean = false,
    val hasEmbeddedSubtitles: Boolean = false,
    val isMultiSubtitles: Boolean = false,
) {
    val hasAnyInfo: Boolean
        get() = audioLanguages.isNotEmpty() ||
            subtitleLanguages.isNotEmpty() ||
            isMultiAudio ||
            isDualAudio ||
            hasEmbeddedSubtitles ||
            isMultiSubtitles
}

/**
 * Parses a [StreamItem]'s metadata (`name`, `title`, `description`, `behaviorHints.filename`,
 * `clientResolve`, and `externalSubtitles`) into structured, deduplicated audio vs. subtitle
 * language badges so users can distinguish audio tracks from subtitles at a glance.
 *
 * When [originalLanguage] is provided (e.g. from movie/show metadata like `"en"`, `"ja"`, `"es"`),
 * and the stream itself specifies no audio tracks or multi/dual tags, it is surfaced as an
 * `isOriginal = true` fallback audio badge.
 */
fun parseStreamLanguages(
    stream: StreamItem,
    originalLanguage: String? = null,
): StreamLanguageInfo {
    val audioByKey = LinkedHashMap<String, MediaLanguageBadge>()
    val subtitleByKey = LinkedHashMap<String, MediaLanguageBadge>()
    var isMultiAudio = false
    var isDualAudio = false
    var hasEmbeddedSubtitles = false
    var isMultiSubtitles = false

    fun addAudio(badge: MediaLanguageBadge) {
        val key = canonicalDedupeKey(badge)
        if (key !in audioByKey) {
            audioByKey[key] = badge
        }
    }

    fun addSubtitle(badge: MediaLanguageBadge) {
        val key = canonicalDedupeKey(badge)
        if (key !in subtitleByKey) {
            subtitleByKey[key] = badge
        }
        hasEmbeddedSubtitles = true
    }

    // 1. Structured external / bundled subtitles attached directly to the stream.
    stream.externalSubtitles.forEach { subtitle ->
        hasEmbeddedSubtitles = true
        val resolved = resolveMediaLanguageBadge(subtitle.language)
            ?: resolveMediaLanguageBadge(subtitle.name)
        if (resolved != null) {
            addSubtitle(resolved)
        } else if (subtitle.language.contains("multi", ignoreCase = true)) {
            isMultiSubtitles = true
        }
    }

    // 2. Pre-parsed structured languages from resolvers (AIOStreams, Comet, etc.).
    stream.clientResolve?.stream?.raw?.parsed?.languages?.forEach { rawLang ->
        val trimmed = rawLang.trim()
        if (trimmed.isEmpty()) return@forEach
        val lower = trimmed.lowercase()
        when {
            lower == "multi" || lower == "multi audio" || lower == "multiaudio" -> {
                isMultiAudio = true
            }
            lower == "dual" || lower == "dual audio" || lower == "dualaudio" -> {
                isDualAudio = true
            }
            else -> {
                resolveMediaLanguageBadge(trimmed)?.let(::addAudio)
            }
        }
    }

    // 3. Collect distinct text sources in priority order.
    val rawSources = listOfNotNull(
        stream.name,
        stream.title,
        stream.description,
        stream.behaviorHints.filename,
        stream.debridCacheStatus?.cachedName,
        stream.clientResolve?.filename,
        stream.clientResolve?.torrentName,
        stream.clientResolve?.stream?.raw?.filename,
        stream.clientResolve?.stream?.raw?.torrentName,
        stream.clientResolve?.stream?.raw?.parsed?.rawTitle,
    ).map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    for (source in rawSources) {
        val lines = source.split('\n', '\r')
        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            val segments = splitLabeledSegments(line)
            for (segment in segments) {
                when (segment.kind) {
                    SegmentKind.SUBTITLE -> {
                        hasEmbeddedSubtitles = true
                        val body = segment.text
                        extractEmojiFlags(body).forEach(::addSubtitle)
                        if (MULTI_WORD_REGEX.containsMatchIn(body) || MULTISUB_TOKEN_REGEX.containsMatchIn(body)) {
                            isMultiSubtitles = true
                        }
                        extractStructuredLanguages(body).forEach(::addSubtitle)
                    }

                    SegmentKind.AUDIO -> {
                        val body = segment.text
                        extractEmojiFlags(body).forEach(::addAudio)
                        if (MULTI_WORD_REGEX.containsMatchIn(body)) {
                            isMultiAudio = true
                        }
                        if (DUAL_WORD_REGEX.containsMatchIn(body)) {
                            isDualAudio = true
                        }
                        extractStructuredLanguages(body).forEach(::addAudio)
                    }

                    SegmentKind.GENERAL -> {
                        // Phase A: Consume subtitle-only markers FIRST so they NEVER pollute audio.
                        var remaining = segment.text
                        for (rule in SUBTITLE_MARKER_RULES) {
                            if (rule.regex.containsMatchIn(remaining)) {
                                hasEmbeddedSubtitles = true
                                if (rule.isMultiSub) {
                                    isMultiSubtitles = true
                                }
                                rule.badge?.let(::addSubtitle)
                                remaining = rule.regex.replace(remaining, " ")
                            }
                        }

                        // Phase B: Extract emoji flags from the remaining audio/general text.
                        extractEmojiFlags(remaining).forEach(::addAudio)

                        // Globe emoji paired with Multi wording indicates multi-audio.
                        if (containsGlobeEmoji(remaining) && MULTI_WORD_REGEX.containsMatchIn(remaining)) {
                            isMultiAudio = true
                        }

                        // Phase C: Multi / Dual audio markers (MULTISUB was already stripped above).
                        if (MULTI_AUDIO_REGEX.containsMatchIn(remaining)) {
                            isMultiAudio = true
                        }
                        if (DUAL_AUDIO_REGEX.containsMatchIn(remaining)) {
                            isDualAudio = true
                        }
                        if (GERMAN_DL_REGEX.containsMatchIn(remaining)) {
                            addAudio(BADGE_DE)
                            isDualAudio = true
                            remaining = GERMAN_DL_REGEX.replace(remaining, " ")
                        }

                        // Phase D: Compound & regional audio tags (strip matched spans to avoid duplicates like SPANISH.LATINO -> ES + LAT).
                        for (rule in COMPOUND_AUDIO_RULES) {
                            if (rule.regex.containsMatchIn(remaining)) {
                                addAudio(rule.badge)
                                remaining = rule.regex.replace(remaining, " ")
                            }
                        }

                        // Phase E: Single unambiguous release audio tokens.
                        for (rule in SINGLE_AUDIO_RULES) {
                            if (rule.regex.containsMatchIn(remaining)) {
                                addAudio(rule.badge)
                                remaining = rule.regex.replace(remaining, " ")
                            }
                        }

                        // Phase F: Structured bracketed `[EN]` / `(ES)` or slash-chained `EN/ES/FR` short codes.
                        extractBracketedAndSlashShortCodes(remaining).forEach(::addAudio)
                    }
                }
            }
        }
    }

    // Derive multi/dual flags from resolved audio track count.
    if (audioByKey.size >= 3) {
        isMultiAudio = true
    } else if (audioByKey.size == 2) {
        isDualAudio = true
    }

    // Fallback to media's original language when no explicit audio language or multi/dual tag was found.
    if (audioByKey.isEmpty() && !isMultiAudio && !isDualAudio && !originalLanguage.isNullOrBlank()) {
        resolveMediaLanguageBadges(originalLanguage).firstOrNull()?.let { fallback ->
            addAudio(fallback.copy(isOriginal = true))
        }
    }

    return StreamLanguageInfo(
        audioLanguages = audioByKey.values.toList(),
        subtitleLanguages = subtitleByKey.values.toList(),
        isMultiAudio = isMultiAudio,
        isDualAudio = isDualAudio,
        hasEmbeddedSubtitles = hasEmbeddedSubtitles,
        isMultiSubtitles = isMultiSubtitles,
    )
}

/**
 * Resolves a single metadata language code or label (ISO 639-1, ISO 639-2/B/T, BCP-47 region tag,
 * or full English/native language name) to a [MediaLanguageBadge] with a custom vector flag.
 */
fun resolveMediaLanguageBadge(rawLanguage: String?): MediaLanguageBadge? {
    val cleaned = rawLanguage?.trim()?.takeIf { it.isNotEmpty() } ?: return null

    // Check emoji flags first if passed directly.
    extractEmojiFlags(cleaned).firstOrNull()?.let { return it }

    val normalized = cleaned
        .lowercase()
        .replace('_', '-')
        .replace(Regex("\\s+"), " ")
        .trim()

    // Exact map lookup (codes, region tags, and common names).
    EXACT_LANGUAGE_MAP[normalized]?.let { return it }

    // Handle parenthesized variants like "Spanish (Latin America)" or "Portuguese (Brazil)".
    if ("latin" in normalized || "latam" in normalized || "mexic" in normalized) {
        if ("span" in normalized || "esp" in normalized || "es-" in normalized || normalized.startsWith("es ")) {
            return BADGE_LAT
        }
    }
    if ("brazil" in normalized || "brasil" in normalized || "pt-br" in normalized || "ptbr" in normalized) {
        return BADGE_PT_BR
    }
    if ("castil" in normalized || "castellano" in normalized || "spain" in normalized || "es-es" in normalized) {
        return BADGE_ES
    }
    if ("taiwan" in normalized || "traditional" in normalized || "zh-tw" in normalized || "zh-hant" in normalized) {
        return BADGE_ZH_TW
    }
    if ("british" in normalized || "en-gb" in normalized || "en-uk" in normalized) {
        return BADGE_EN_GB
    }

    // Fallback to primary BCP-47 subtag (e.g. "fr-CA" -> "fr", "en-AU" -> "en").
    val primaryTag = normalized.substringBefore('-').substringBefore(' ').trim()
    if (primaryTag.isNotEmpty() && primaryTag != normalized) {
        EXACT_LANGUAGE_MAP[primaryTag]?.let { return it }
    }

    return null
}

/**
 * Resolves a metadata language string that may contain one or more comma/slash-separated
 * languages (e.g. `"en"`, `"ja"`, or Cinemeta's `"English, Spanish"`) into deduplicated badges.
 */
fun resolveMediaLanguageBadges(rawLanguages: String?): List<MediaLanguageBadge> {
    val cleaned = rawLanguages?.trim()?.takeIf { it.isNotEmpty() } ?: return emptyList()
    val parts = cleaned.split(',', '/', '|', ';')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    val seen = LinkedHashMap<String, MediaLanguageBadge>()
    for (part in parts) {
        val badge = resolveMediaLanguageBadge(part) ?: continue
        val key = canonicalDedupeKey(badge)
        if (key !in seen) {
            seen[key] = badge
        }
    }
    return seen.values.toList()
}

// ---------------------------------------------------------------------------
// Segment Splitting & Structured Extraction
// ---------------------------------------------------------------------------

private enum class SegmentKind {
    AUDIO,
    SUBTITLE,
    GENERAL,
}

private data class TextSegment(
    val kind: SegmentKind,
    val text: String,
)

private val EXPLICIT_SEGMENT_BOUNDARY_REGEX = Regex(
    """(?=\b(?:subtitles?|subs?|subtitulado|cc)\s*[:=]|💬|📝|\b(?:audio|languages?|lang|dub|dubbed|voice)\s*[:=]|🔊|🗣️|🎙️|🎧)""",
    RegexOption.IGNORE_CASE,
)

private val SUBTITLE_PREFIX_REGEX = Regex(
    """^\s*(?:(?:subtitles?|subs?|subtitulado|cc)\s*[:=]\s*|(?:💬|📝)\s*(?:(?:subtitles?|subs?|cc)\s*[:=]?\s*)?)""",
    RegexOption.IGNORE_CASE,
)

private val AUDIO_PREFIX_REGEX = Regex(
    """^\s*(?:(?:audio|languages?|lang|dub|dubbed|voice)\s*[:=]\s*|(?:🔊|🗣️|🎙️|🎧)\s*(?:(?:audio|languages?|lang)\s*[:=]?\s*)?)""",
    RegexOption.IGNORE_CASE,
)

private fun splitLabeledSegments(line: String): List<TextSegment> {
    val chunks = line
        .split('|', '•', '·')
        .flatMap { part ->
            EXPLICIT_SEGMENT_BOUNDARY_REGEX.split(part)
        }
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    return chunks.map { chunk ->
        val subMatch = SUBTITLE_PREFIX_REGEX.find(chunk)
        if (subMatch != null && subMatch.value.isNotBlank()) {
            TextSegment(SegmentKind.SUBTITLE, chunk.removeRange(subMatch.range).trim())
        } else {
            val audioMatch = AUDIO_PREFIX_REGEX.find(chunk)
            if (audioMatch != null && audioMatch.value.isNotBlank()) {
                TextSegment(SegmentKind.AUDIO, chunk.removeRange(audioMatch.range).trim())
            } else {
                TextSegment(SegmentKind.GENERAL, chunk)
            }
        }
    }
}

private fun extractStructuredLanguages(text: String): List<MediaLanguageBadge> {
    val positioned = mutableListOf<Pair<Int, MediaLanguageBadge>>()
    val working = StringBuilder(text)

    // First capture multi-word / region-specific tags like "Spanish (LATAM)", "PT-BR", "ES-MX",
    // recording their exact string positions and blanking with equal-length spaces so left-to-right order is preserved.
    for (rule in COMPOUND_AUDIO_RULES) {
        val matches = rule.regex.findAll(working).toList()
        for (match in matches) {
            positioned += match.range.first to rule.badge
            for (i in match.range) {
                working[i] = ' '
            }
        }
    }

    // Scan tokens left-to-right by standard list separators while preserving character offsets.
    val tokenRegex = Regex("""[^,/;+&\s()\[\]]+""")
    for (match in tokenRegex.findAll(working)) {
        val cleaned = match.value.trim('.', '-', ':').lowercase()
        if (cleaned.isEmpty() || cleaned in STRUCTURED_SKIP_WORDS) continue
        EXACT_LANGUAGE_MAP[cleaned]?.let { badge ->
            positioned += match.range.first to badge
        }
    }

    return positioned.sortedBy { it.first }.map { it.second }
}

private val BRACKETED_LANG_REGEX = Regex(
    """[\[(]\s*([A-Za-z]{2,5}(?:[-_][A-Za-z0-9]{2,4})?)\s*[\])]""",
)

private val SLASH_CHAIN_REGEX = Regex(
    """(?<![A-Za-z0-9])([A-Za-z]{2,4}(?:\s*/\s*[A-Za-z]{2,4})+)(?![A-Za-z0-9])""",
)

private fun extractBracketedAndSlashShortCodes(text: String): List<MediaLanguageBadge> {
    val results = mutableListOf<MediaLanguageBadge>()

    BRACKETED_LANG_REGEX.findAll(text).forEach { match ->
        val token = match.groupValues[1].lowercase().replace('_', '-')
        if (token !in AMBIGUOUS_BRACKET_TOKENS) {
            EXACT_LANGUAGE_MAP[token]?.let { results += it }
        }
    }

    SLASH_CHAIN_REGEX.findAll(text).forEach { match ->
        val parts = match.groupValues[1]
            .split('/')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        if (parts.size >= 2) {
            val resolved = parts.mapNotNull { part ->
                if (part in AMBIGUOUS_BRACKET_TOKENS) null else EXACT_LANGUAGE_MAP[part]
            }
            // Only accept a slash chain if EVERY part is a valid language code (avoids "H/264", "DD/AC3", "24/7").
            if (resolved.size == parts.size) {
                results += resolved
            }
        }
    }

    return results
}

// ---------------------------------------------------------------------------
// Regional Indicator Emoji Flag Scanner (UTF-16 multiplatform safe)
// ---------------------------------------------------------------------------

private const val REGIONAL_HIGH_SURROGATE = '\uD83C'
private const val REGIONAL_LOW_START = '\uDDE6' // Regional Indicator 'A'
private const val REGIONAL_LOW_END = '\uDDFF'   // Regional Indicator 'Z'

private fun extractEmojiFlags(text: String): List<MediaLanguageBadge> {
    val badges = mutableListOf<MediaLanguageBadge>()
    var i = 0
    val len = text.length
    while (i + 3 < len) {
        if (
            text[i] == REGIONAL_HIGH_SURROGATE &&
            text[i + 1] in REGIONAL_LOW_START..REGIONAL_LOW_END &&
            text[i + 2] == REGIONAL_HIGH_SURROGATE &&
            text[i + 3] in REGIONAL_LOW_START..REGIONAL_LOW_END
        ) {
            val firstLetter = ('A'.code + (text[i + 1].code - REGIONAL_LOW_START.code)).toChar()
            val secondLetter = ('A'.code + (text[i + 3].code - REGIONAL_LOW_START.code)).toChar()
            val isoCountry = "$firstLetter$secondLetter"
            EMOJI_COUNTRY_TO_BADGE[isoCountry]?.let { badges += it }
            i += 4
        } else {
            i += 1
        }
    }
    return badges
}

private fun containsGlobeEmoji(text: String): Boolean =
    "\uD83C\uDF10" in text || // 🌐
        "\uD83C\uDF0D" in text || // 🌍
        "\uD83C\uDF0E" in text || // 🌎
        "\uD83C\uDF0F" in text    // 🌏

private fun canonicalDedupeKey(badge: MediaLanguageBadge): String = when (badge.code) {
    "EN-GB", "EN-US", "EN" -> "EN"
    else -> badge.code
}

// ---------------------------------------------------------------------------
// Canonical Language Badge Definitions
// ---------------------------------------------------------------------------

private val BADGE_EN_US = MediaLanguageBadge("EN", "English", MediaFlagType.US)
private val BADGE_EN_GB = MediaLanguageBadge("EN", "English", MediaFlagType.GB)
private val BADGE_LAT = MediaLanguageBadge("LAT", "Spanish (LATAM)", MediaFlagType.MX)
private val BADGE_ES = MediaLanguageBadge("ES", "Spanish", MediaFlagType.ES)
private val BADGE_FR = MediaLanguageBadge("FR", "French", MediaFlagType.FR)
private val BADGE_DE = MediaLanguageBadge("DE", "German", MediaFlagType.DE)
private val BADGE_IT = MediaLanguageBadge("IT", "Italian", MediaFlagType.IT)
private val BADGE_PT_BR = MediaLanguageBadge("PT-BR", "Portuguese (BR)", MediaFlagType.BR)
private val BADGE_PT = MediaLanguageBadge("PT", "Portuguese", MediaFlagType.PT)
private val BADGE_JP = MediaLanguageBadge("JP", "Japanese", MediaFlagType.JP)
private val BADGE_KR = MediaLanguageBadge("KR", "Korean", MediaFlagType.KR)
private val BADGE_ZH = MediaLanguageBadge("ZH", "Chinese", MediaFlagType.CN)
private val BADGE_ZH_TW = MediaLanguageBadge("ZH-TW", "Chinese (TW)", MediaFlagType.TW)
private val BADGE_RU = MediaLanguageBadge("RU", "Russian", MediaFlagType.RU)
private val BADGE_HI = MediaLanguageBadge("HI", "Hindi", MediaFlagType.IN)
private val BADGE_TA = MediaLanguageBadge("TA", "Tamil", MediaFlagType.IN)
private val BADGE_TE = MediaLanguageBadge("TE", "Telugu", MediaFlagType.IN)
private val BADGE_ML = MediaLanguageBadge("ML", "Malayalam", MediaFlagType.IN)
private val BADGE_KN = MediaLanguageBadge("KN", "Kannada", MediaFlagType.IN)
private val BADGE_PA = MediaLanguageBadge("PA", "Punjabi", MediaFlagType.IN)
private val BADGE_BN = MediaLanguageBadge("BN", "Bengali", MediaFlagType.IN)
private val BADGE_PL = MediaLanguageBadge("PL", "Polish", MediaFlagType.PL)
private val BADGE_TR = MediaLanguageBadge("TR", "Turkish", MediaFlagType.TR)
private val BADGE_AR = MediaLanguageBadge("AR", "Arabic", MediaFlagType.SA)
private val BADGE_NL = MediaLanguageBadge("NL", "Dutch", MediaFlagType.NL)
private val BADGE_SV = MediaLanguageBadge("SV", "Swedish", MediaFlagType.SE)
private val BADGE_NO = MediaLanguageBadge("NO", "Norwegian", MediaFlagType.NO)
private val BADGE_DA = MediaLanguageBadge("DA", "Danish", MediaFlagType.DK)
private val BADGE_FI = MediaLanguageBadge("FI", "Finnish", MediaFlagType.FI)
private val BADGE_CS = MediaLanguageBadge("CS", "Czech", MediaFlagType.CZ)
private val BADGE_HU = MediaLanguageBadge("HU", "Hungarian", MediaFlagType.HU)
private val BADGE_RO = MediaLanguageBadge("RO", "Romanian", MediaFlagType.RO)
private val BADGE_EL = MediaLanguageBadge("EL", "Greek", MediaFlagType.GR)
private val BADGE_UK = MediaLanguageBadge("UK", "Ukrainian", MediaFlagType.UA)
private val BADGE_HE = MediaLanguageBadge("HE", "Hebrew", MediaFlagType.IL)
private val BADGE_TH = MediaLanguageBadge("TH", "Thai", MediaFlagType.TH)
private val BADGE_VI = MediaLanguageBadge("VI", "Vietnamese", MediaFlagType.VN)
private val BADGE_ID = MediaLanguageBadge("ID", "Indonesian", MediaFlagType.ID)

private val EMOJI_COUNTRY_TO_BADGE: Map<String, MediaLanguageBadge> = mapOf(
    "US" to BADGE_EN_US,
    "GB" to BADGE_EN_GB,
    "AU" to BADGE_EN_US,
    "CA" to BADGE_EN_US,
    "NZ" to BADGE_EN_GB,
    "IE" to BADGE_EN_GB,
    "MX" to BADGE_LAT,
    "AR" to BADGE_LAT,
    "CO" to BADGE_LAT,
    "CL" to BADGE_LAT,
    "PE" to BADGE_LAT,
    "VE" to BADGE_LAT,
    "EC" to BADGE_LAT,
    "UY" to BADGE_LAT,
    "ES" to BADGE_ES,
    "FR" to BADGE_FR,
    "DE" to BADGE_DE,
    "AT" to BADGE_DE,
    "CH" to BADGE_DE,
    "IT" to BADGE_IT,
    "BR" to BADGE_PT_BR,
    "PT" to BADGE_PT,
    "JP" to BADGE_JP,
    "KR" to BADGE_KR,
    "CN" to BADGE_ZH,
    "HK" to BADGE_ZH,
    "TW" to BADGE_ZH_TW,
    "RU" to BADGE_RU,
    "IN" to BADGE_HI,
    "PL" to BADGE_PL,
    "TR" to BADGE_TR,
    "SA" to BADGE_AR,
    "EG" to BADGE_AR,
    "AE" to BADGE_AR,
    "NL" to BADGE_NL,
    "BE" to BADGE_NL,
    "SE" to BADGE_SV,
    "NO" to BADGE_NO,
    "DK" to BADGE_DA,
    "FI" to BADGE_FI,
    "CZ" to BADGE_CS,
    "HU" to BADGE_HU,
    "RO" to BADGE_RO,
    "GR" to BADGE_EL,
    "UA" to BADGE_UK,
    "IL" to BADGE_HE,
    "TH" to BADGE_TH,
    "VN" to BADGE_VI,
    "ID" to BADGE_ID,
)

private val EXACT_LANGUAGE_MAP: Map<String, MediaLanguageBadge> = mapOf(
    // English
    "en" to BADGE_EN_US,
    "eng" to BADGE_EN_US,
    "english" to BADGE_EN_US,
    "en-us" to BADGE_EN_US,
    "us" to BADGE_EN_US,
    "en-gb" to BADGE_EN_GB,
    "en-uk" to BADGE_EN_GB,
    "gb" to BADGE_EN_GB,
    "british" to BADGE_EN_GB,
    // Spanish (LATAM)
    "lat" to BADGE_LAT,
    "latino" to BADGE_LAT,
    "latam" to BADGE_LAT,
    "es-mx" to BADGE_LAT,
    "es-419" to BADGE_LAT,
    "es-la" to BADGE_LAT,
    "mx" to BADGE_LAT,
    "spanish (latam)" to BADGE_LAT,
    "spanish (latin america)" to BADGE_LAT,
    "latinoamerica" to BADGE_LAT,
    // Spanish (Spain / Generic)
    "es" to BADGE_ES,
    "esp" to BADGE_ES,
    "spa" to BADGE_ES,
    "es-es" to BADGE_ES,
    "spanish" to BADGE_ES,
    "espanol" to BADGE_ES,
    "español" to BADGE_ES,
    "castellano" to BADGE_ES,
    "castilian" to BADGE_ES,
    // French
    "fr" to BADGE_FR,
    "fre" to BADGE_FR,
    "fra" to BADGE_FR,
    "french" to BADGE_FR,
    "francais" to BADGE_FR,
    "français" to BADGE_FR,
    "truefrench" to BADGE_FR,
    "vff" to BADGE_FR,
    "vfq" to BADGE_FR,
    "vfi" to BADGE_FR,
    "vf2" to BADGE_FR,
    "vf" to BADGE_FR,
    // German
    "de" to BADGE_DE,
    "deu" to BADGE_DE,
    "ger" to BADGE_DE,
    "german" to BADGE_DE,
    "deutsch" to BADGE_DE,
    // Italian
    "it" to BADGE_IT,
    "ita" to BADGE_IT,
    "italian" to BADGE_IT,
    "italiano" to BADGE_IT,
    // Portuguese (BR)
    "pt-br" to BADGE_PT_BR,
    "ptbr" to BADGE_PT_BR,
    "br" to BADGE_PT_BR,
    "pob" to BADGE_PT_BR,
    "pb" to BADGE_PT_BR,
    "dublado" to BADGE_PT_BR,
    "brazilian" to BADGE_PT_BR,
    "portuguese (br)" to BADGE_PT_BR,
    "portuguese (brazil)" to BADGE_PT_BR,
    // Portuguese (EU / Generic)
    "pt" to BADGE_PT,
    "pt-pt" to BADGE_PT,
    "por" to BADGE_PT,
    "portuguese" to BADGE_PT,
    "portugues" to BADGE_PT,
    "português" to BADGE_PT,
    // Japanese
    "ja" to BADGE_JP,
    "jp" to BADGE_JP,
    "jpn" to BADGE_JP,
    "jap" to BADGE_JP,
    "japanese" to BADGE_JP,
    // Korean
    "ko" to BADGE_KR,
    "kr" to BADGE_KR,
    "kor" to BADGE_KR,
    "korean" to BADGE_KR,
    // Chinese
    "zh" to BADGE_ZH,
    "cn" to BADGE_ZH,
    "chi" to BADGE_ZH,
    "zho" to BADGE_ZH,
    "cmn" to BADGE_ZH,
    "zh-cn" to BADGE_ZH,
    "zh-hans" to BADGE_ZH,
    "chinese" to BADGE_ZH,
    "mandarin" to BADGE_ZH,
    "cantonese" to BADGE_ZH,
    "yue" to BADGE_ZH,
    "zh-tw" to BADGE_ZH_TW,
    "zh-hant" to BADGE_ZH_TW,
    "tw" to BADGE_ZH_TW,
    "taiwanese" to BADGE_ZH_TW,
    // Russian
    "ru" to BADGE_RU,
    "rus" to BADGE_RU,
    "russian" to BADGE_RU,
    // Indian languages
    "hi" to BADGE_HI,
    "hin" to BADGE_HI,
    "hindi" to BADGE_HI,
    "ta" to BADGE_TA,
    "tam" to BADGE_TA,
    "tamil" to BADGE_TA,
    "te" to BADGE_TE,
    "tel" to BADGE_TE,
    "telugu" to BADGE_TE,
    "ml" to BADGE_ML,
    "mal" to BADGE_ML,
    "malayalam" to BADGE_ML,
    "kn" to BADGE_KN,
    "kan" to BADGE_KN,
    "kannada" to BADGE_KN,
    "pa" to BADGE_PA,
    "pan" to BADGE_PA,
    "punjabi" to BADGE_PA,
    "bn" to BADGE_BN,
    "ben" to BADGE_BN,
    "bengali" to BADGE_BN,
    // Polish
    "pl" to BADGE_PL,
    "pol" to BADGE_PL,
    "polish" to BADGE_PL,
    "polski" to BADGE_PL,
    // Turkish
    "tr" to BADGE_TR,
    "tur" to BADGE_TR,
    "turkish" to BADGE_TR,
    "turkce" to BADGE_TR,
    "türkçe" to BADGE_TR,
    // Arabic
    "ar" to BADGE_AR,
    "ara" to BADGE_AR,
    "arabic" to BADGE_AR,
    // Dutch
    "nl" to BADGE_NL,
    "nld" to BADGE_NL,
    "dut" to BADGE_NL,
    "dutch" to BADGE_NL,
    "flemish" to BADGE_NL,
    // Nordic
    "sv" to BADGE_SV,
    "swe" to BADGE_SV,
    "se" to BADGE_SV,
    "swedish" to BADGE_SV,
    "no" to BADGE_NO,
    "nob" to BADGE_NO,
    "nno" to BADGE_NO,
    "nor" to BADGE_NO,
    "norwegian" to BADGE_NO,
    "da" to BADGE_DA,
    "dan" to BADGE_DA,
    "dk" to BADGE_DA,
    "danish" to BADGE_DA,
    "fi" to BADGE_FI,
    "fin" to BADGE_FI,
    "finnish" to BADGE_FI,
    // Central / Eastern / Southern Europe & Asia
    "cs" to BADGE_CS,
    "cze" to BADGE_CS,
    "ces" to BADGE_CS,
    "cz" to BADGE_CS,
    "czech" to BADGE_CS,
    "hu" to BADGE_HU,
    "hun" to BADGE_HU,
    "hungarian" to BADGE_HU,
    "ro" to BADGE_RO,
    "rum" to BADGE_RO,
    "ron" to BADGE_RO,
    "romanian" to BADGE_RO,
    "el" to BADGE_EL,
    "gre" to BADGE_EL,
    "ell" to BADGE_EL,
    "gr" to BADGE_EL,
    "greek" to BADGE_EL,
    "uk" to BADGE_UK,
    "ukr" to BADGE_UK,
    "ua" to BADGE_UK,
    "ukrainian" to BADGE_UK,
    "he" to BADGE_HE,
    "heb" to BADGE_HE,
    "iw" to BADGE_HE,
    "hebrew" to BADGE_HE,
    "th" to BADGE_TH,
    "tha" to BADGE_TH,
    "thai" to BADGE_TH,
    "vi" to BADGE_VI,
    "vie" to BADGE_VI,
    "vn" to BADGE_VI,
    "vietnamese" to BADGE_VI,
    "id" to BADGE_ID,
    "ind" to BADGE_ID,
    "indonesian" to BADGE_ID,
)

private val STRUCTURED_SKIP_WORDS = setOf(
    "multi", "dual", "audio", "sub", "subs", "subtitle", "subtitles", "cc", "forced", "sdh", "full",
)

// Codes that commonly appear in brackets for non-language metadata (e.g. [UK], [US], [RD], [AD], [PM], [TB], [DL]).
private val AMBIGUOUS_BRACKET_TOKENS = setOf(
    "rd", "ad", "pm", "tb", "dl", "hd", "sd", "ts", "cam", "hi", "id", "no", "in", "it",
)

// ---------------------------------------------------------------------------
// Regex Rule Tables
// ---------------------------------------------------------------------------

private fun tokenRegex(pattern: String): Regex =
    Regex("""(?<![A-Za-z0-9])(?:$pattern)(?![A-Za-z0-9])""", RegexOption.IGNORE_CASE)

private data class SubtitleMarkerRule(
    val regex: Regex,
    val badge: MediaLanguageBadge? = null,
    val isMultiSub: Boolean = false,
)

private data class AudioMarkerRule(
    val regex: Regex,
    val badge: MediaLanguageBadge,
)

private val MULTI_WORD_REGEX = tokenRegex("multi|multilingual|multilang")
private val MULTISUB_TOKEN_REGEX = tokenRegex("multisubs?|multi[._\\s-]subs?|m[._-]?subs?")
private val DUAL_WORD_REGEX = tokenRegex("dual|dual[._\\s-]audio|dualaudio|dual[._\\s-]lang")

private val MULTI_AUDIO_REGEX = tokenRegex("multi|multiaudio|multi[._\\s-]audio|multi[._\\s-]lang|multilang")
private val DUAL_AUDIO_REGEX = tokenRegex("dual|dualaudio|dual[._\\s-]audio|dual[._\\s-]lang")
private val GERMAN_DL_REGEX = tokenRegex("(?:german|ger|deutsch)[._\\s-]dl")

/**
 * Subtitle-only markers evaluated and stripped BEFORE audio detection so they
 * never pollute `audioLanguages` or `isMultiAudio`.
 */
private val SUBTITLE_MARKER_RULES: List<SubtitleMarkerRule> = listOf(
    // Multi-subtitles
    SubtitleMarkerRule(tokenRegex("multisubs?|multi[._\\s-]subs?|m[._-]?subs?"), badge = null, isMultiSub = true),
    // French subtitles (VOSTFR = Version Originale Sous-Titrée Français!)
    SubtitleMarkerRule(tokenRegex("vostfr|vostf|subfr|frsubs?|fr[._-]subs?|sub[._-]fr|french[._-]subs?"), badge = BADGE_FR),
    // LATAM Spanish subtitles (evaluated before generic Spanish subs)
    SubtitleMarkerRule(
        tokenRegex("latsubs?|sublat|sub[._-]lat|lat[._-]subs?|latino[._-]subs?|sub[._-]latino|subs[._-]lat|subtitulad[oa]s?[._\\s-]lat(?:ino)?"),
        badge = BADGE_LAT,
    ),
    // Spain / generic Spanish subtitles
    SubtitleMarkerRule(
        tokenRegex("espsubs?|spasubs?|subesp|sub[._-]esp|esp[._-]subs?|es[._-]subs?|sub[._-]es|spanish[._-]subs?|castellano[._-]subs?|subtitulad[oa]s?"),
        badge = BADGE_ES,
    ),
    // English subtitles (includes ESub/ESubs common in Bollywood/Asian releases)
    SubtitleMarkerRule(
        tokenRegex("engsubs?|ensubs?|subeng|sub[._-]eng|sub[._-]en|eng[._-]subs?|en[._-]subs?|english[._-]subs?|esubs?"),
        badge = BADGE_EN_US,
    ),
    // Brazilian Portuguese subtitles
    SubtitleMarkerRule(
        tokenRegex("ptbr[._-]?subs?|sub[._-]?ptbr|pt[._-]br[._-]subs?|legendad[oa]s?"),
        badge = BADGE_PT_BR,
    ),
    // European Portuguese subtitles
    SubtitleMarkerRule(tokenRegex("ptsubs?|sub[._-]pt|pt[._-]subs?"), badge = BADGE_PT),
    // German subtitles
    SubtitleMarkerRule(tokenRegex("gersubs?|desubs?|sub[._-]?ger|sub[._-]?de|ger[._-]subs?|de[._-]subs?|german[._-]subs?"), badge = BADGE_DE),
    // Italian subtitles
    SubtitleMarkerRule(tokenRegex("itasubs?|sub[._-]?ita|sub[._-]?it|ita[._-]subs?|it[._-]subs?|italian[._-]subs?"), badge = BADGE_IT),
    // Japanese subtitles
    SubtitleMarkerRule(tokenRegex("jpsubs?|japsubs?|sub[._-]?jp|sub[._-]?jap|jp[._-]subs?"), badge = BADGE_JP),
    // Korean subtitles
    SubtitleMarkerRule(tokenRegex("korsubs?|krsubs?|sub[._-]?kor|sub[._-]?kr|kr[._-]subs?"), badge = BADGE_KR),
    // Chinese subtitles
    SubtitleMarkerRule(tokenRegex("cht[._-]?subs?|cht"), badge = BADGE_ZH_TW),
    SubtitleMarkerRule(tokenRegex("chsubs?|chisubs?|zhsubs?|cn[._-]subs?|sub[._-]?cn|chs"), badge = BADGE_ZH),
    // Russian subtitles
    SubtitleMarkerRule(tokenRegex("rusubs?|sub[._-]?ru|ru[._-]subs?"), badge = BADGE_RU),
    // Polish subtitles
    SubtitleMarkerRule(tokenRegex("plsubs?|sub[._-]?pl|napisy(?:[._-]pl)?"), badge = BADGE_PL),
    // Turkish subtitles
    SubtitleMarkerRule(tokenRegex("trsubs?|sub[._-]?tr|altyaz[iı]l[iı]?"), badge = BADGE_TR),
    // Arabic subtitles
    SubtitleMarkerRule(tokenRegex("arsubs?|sub[._-]?ar|ar[._-]subs?"), badge = BADGE_AR),
    // Dutch subtitles
    SubtitleMarkerRule(tokenRegex("nlsubs?|sub[._-]?nl|nl[._-]subs?"), badge = BADGE_NL),
    // Generic subtitle indicators (no specific language)
    SubtitleMarkerRule(
        tokenRegex("hardsubs?|hardcoded[._\\s-]?subs?|softsubs?|subbed|hc|subs?|cc"),
        badge = null,
    ),
)

/**
 * Multi-token or region-qualified audio rules evaluated & stripped BEFORE single-token rules.
 */
private val COMPOUND_AUDIO_RULES: List<AudioMarkerRule> = listOf(
    AudioMarkerRule(tokenRegex("spanish[._\\s-]latino|esp[._\\s-]lat(?:ino)?|es[._-]mx|es[._-]419|es[._-]la|audio[._\\s-]latino"), BADGE_LAT),
    AudioMarkerRule(tokenRegex("es[._-]es|spanish[._\\s-]spain"), BADGE_ES),
    AudioMarkerRule(tokenRegex("pt[._-]br|ptbr|portuguese[._\\s-]br|brazilian[._\\s-]portuguese|dub[._\\s-]pt[._-]?br"), BADGE_PT_BR),
    AudioMarkerRule(tokenRegex("pt[._-]pt|ptpt"), BADGE_PT),
    AudioMarkerRule(tokenRegex("en[._-]gb|en[._-]uk|uk[._-]eng"), BADGE_EN_GB),
    AudioMarkerRule(tokenRegex("en[._-]us|us[._-]eng"), BADGE_EN_US),
    AudioMarkerRule(tokenRegex("zh[._-]tw|zh[._-]hant"), BADGE_ZH_TW),
    AudioMarkerRule(tokenRegex("zh[._-]cn|zh[._-]hans"), BADGE_ZH),
    AudioMarkerRule(tokenRegex("lektor[._\\s-]pl|dubbing[._\\s-]pl"), BADGE_PL),
)

/**
 * Single unambiguous audio language tags found in torrent/Usenet/stream titles & filenames.
 * Intentionally avoids ambiguous 2-letter English/stop words (like `IN`, `IT`, `NO`, `DE`, `ES`, `FR`)
 * which are instead parsed in structured contexts (`Audio:`, `[EN]`, `EN/ES`).
 */
private val SINGLE_AUDIO_RULES: List<AudioMarkerRule> = listOf(
    AudioMarkerRule(tokenRegex("latino|latam|lat"), BADGE_LAT),
    AudioMarkerRule(tokenRegex("castellano|español|espanol|spanish|esp|spa"), BADGE_ES),
    AudioMarkerRule(tokenRegex("truefrench|french|français|francais|vff|vfq|vfi|vf2|vf|fre|fra"), BADGE_FR),
    AudioMarkerRule(tokenRegex("english|eng"), BADGE_EN_US),
    AudioMarkerRule(tokenRegex("german|deutsch|ger|deu"), BADGE_DE),
    AudioMarkerRule(tokenRegex("italian|italiano|ita"), BADGE_IT),
    AudioMarkerRule(tokenRegex("dublado|brazilian"), BADGE_PT_BR),
    AudioMarkerRule(tokenRegex("portuguese|português|portugues|por"), BADGE_PT),
    AudioMarkerRule(tokenRegex("japanese|jpn|jap"), BADGE_JP),
    AudioMarkerRule(tokenRegex("korean|kor"), BADGE_KR),
    AudioMarkerRule(tokenRegex("taiwanese"), BADGE_ZH_TW),
    AudioMarkerRule(tokenRegex("chinese|mandarin|cantonese|chi|zho"), BADGE_ZH),
    AudioMarkerRule(tokenRegex("russian|rus"), BADGE_RU),
    AudioMarkerRule(tokenRegex("hindi|hin"), BADGE_HI),
    AudioMarkerRule(tokenRegex("tamil"), BADGE_TA),
    AudioMarkerRule(tokenRegex("telugu"), BADGE_TE),
    AudioMarkerRule(tokenRegex("malayalam"), BADGE_ML),
    AudioMarkerRule(tokenRegex("kannada"), BADGE_KN),
    AudioMarkerRule(tokenRegex("punjabi"), BADGE_PA),
    AudioMarkerRule(tokenRegex("bengali"), BADGE_BN),
    AudioMarkerRule(tokenRegex("polish|polski|lektor|pol"), BADGE_PL),
    AudioMarkerRule(tokenRegex("turkish|türkçe|turkce|dublaj|tur"), BADGE_TR),
    AudioMarkerRule(tokenRegex("arabic|ara"), BADGE_AR),
    AudioMarkerRule(tokenRegex("dutch|flemish|vlaams|nld|dut"), BADGE_NL),
    AudioMarkerRule(tokenRegex("swedish|swe"), BADGE_SV),
    AudioMarkerRule(tokenRegex("norwegian|nor"), BADGE_NO),
    AudioMarkerRule(tokenRegex("danish|dan"), BADGE_DA),
    AudioMarkerRule(tokenRegex("finnish"), BADGE_FI),
    AudioMarkerRule(tokenRegex("czech|cze"), BADGE_CS),
    AudioMarkerRule(tokenRegex("hungarian|hun"), BADGE_HU),
    AudioMarkerRule(tokenRegex("romanian|rum|ron"), BADGE_RO),
    AudioMarkerRule(tokenRegex("greek|gre"), BADGE_EL),
    AudioMarkerRule(tokenRegex("ukrainian|ukr"), BADGE_UK),
    AudioMarkerRule(tokenRegex("hebrew|heb"), BADGE_HE),
    AudioMarkerRule(tokenRegex("thai|tha"), BADGE_TH),
    AudioMarkerRule(tokenRegex("vietnamese|vie"), BADGE_VI),
    AudioMarkerRule(tokenRegex("indonesian"), BADGE_ID),
)
