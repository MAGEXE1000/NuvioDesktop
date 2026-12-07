package com.nuvio.app.features.streams

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvioDesktopDragScroll

enum class StreamQualityFilter(val label: String) {
    All("All"),
    Uhd4k("4K"),
    FullHd1080p("1080p"),
    HdrDv("HDR / DV"),
    Cached("Cached"),
    MultiAudio("Multi-Audio"),
}

enum class StreamSortMode(val label: String) {
    Default("Default"),
    Seeds("Most Seeds"),
    Quality("Best Quality"),
    Smallest("Smallest"),
}

data class StreamFilterSpec(
    val quality: StreamQualityFilter = StreamQualityFilter.All,
    val sort: StreamSortMode = StreamSortMode.Default,
    val deduplicate: Boolean = true,
)

internal data class ParsedStreamMetrics(
    val resolutionRank: Int,
    val isHdrOrDv: Boolean,
    val isCached: Boolean,
    val isMultiAudio: Boolean,
    val seeds: Int,
    val sizeBytes: Long,
)

internal data class FilteredStreamsResult(
    val groups: List<AddonStreamGroup>,
    val duplicatesRemoved: Int,
)

private val seedsIconRegex = Regex("""👤\s*(\d+)""")
private val seedsWordRegex = Regex("""\b(\d+)\s*seeds?\b""", RegexOption.IGNORE_CASE)
private val sizeRegex = Regex("""(\d+(?:\.\d+)?)\s*(TB|TiB|GB|GiB|MB|MiB)""", RegexOption.IGNORE_CASE)
private val dvWordRegex = Regex("""\bdv\b""")
private val multiWordRegex = Regex("""\bmulti\b""")
private val surroundChannelsRegex = Regex("""(?:^|[^0-9])(5\.1|7\.1)(?:$|[^0-9])""")

internal fun extractStreamMetrics(stream: StreamItem): ParsedStreamMetrics {
    val parsed = stream.clientResolve?.stream?.raw?.parsed
    val searchable = buildString {
        append(stream.name.orEmpty()).append(' ')
        append(stream.title.orEmpty()).append(' ')
        append(stream.description.orEmpty()).append(' ')
        append(stream.behaviorHints.filename.orEmpty()).append(' ')
        append(parsed?.resolution.orEmpty()).append(' ')
        append(parsed?.quality.orEmpty()).append(' ')
        parsed?.hdr?.forEach { append(it).append(' ') }
        parsed?.audio?.forEach { append(it).append(' ') }
        stream.badges.forEach { append(it.name).append(' ') }
    }
    val lower = searchable.lowercase()

    val resFromParsed = parsed?.resolution?.lowercase().orEmpty()
    val resolutionRank = when {
        "2160p" in lower || "4k" in lower || "uhd" in lower || "2160" in resFromParsed || "4k" in resFromParsed -> 2160
        "1440p" in lower || "1440" in resFromParsed -> 1440
        "1080p" in lower || "fhd" in lower || "1080" in resFromParsed -> 1080
        "720p" in lower || "720" in resFromParsed -> 720
        "480p" in lower || "480" in resFromParsed -> 480
        else -> 0
    }

    val isHdrOrDv = (parsed?.hdr?.isNotEmpty() == true) ||
        "hdr" in lower ||
        "dolby vision" in lower ||
        "dovi" in lower ||
        "hlg" in lower ||
        dvWordRegex.containsMatchIn(lower)

    val isCached = stream.isCachedDebridTorrentStream ||
        stream.debridCacheStatus?.state == StreamDebridCacheState.CACHED ||
        stream.clientResolve?.isCached == true ||
        "⚡" in searchable ||
        "[+]" in searchable ||
        "[rd+]" in lower ||
        "[ad+]" in lower ||
        "[tb+]" in lower ||
        "[pm+]" in lower ||
        "cached" in lower

    val isMultiAudio = (parsed?.languages?.size ?: 0) > 1 ||
        multiWordRegex.containsMatchIn(lower) ||
        "dual audio" in lower ||
        "dual-audio" in lower ||
        "atmos" in lower ||
        "truehd" in lower ||
        surroundChannelsRegex.containsMatchIn(lower)

    val seeds = seedsIconRegex.find(searchable)?.groupValues?.get(1)?.toIntOrNull()
        ?: seedsWordRegex.find(searchable)?.groupValues?.get(1)?.toIntOrNull()
        ?: 0

    val rawBytes = stream.behaviorHints.videoSize
        ?: stream.clientResolve?.stream?.raw?.size
        ?: parseByteSizeFromText(searchable)
        ?: 0L

    return ParsedStreamMetrics(
        resolutionRank = resolutionRank,
        isHdrOrDv = isHdrOrDv,
        isCached = isCached,
        isMultiAudio = isMultiAudio,
        seeds = seeds,
        sizeBytes = rawBytes.coerceAtLeast(0L),
    )
}

private fun parseByteSizeFromText(text: String): Long? {
    val match = sizeRegex.find(text) ?: return null
    val amount = match.groupValues[1].toDoubleOrNull() ?: return null
    val unit = match.groupValues[2].lowercase()
    val multiplier = when (unit) {
        "tb", "tib" -> 1024.0 * 1024.0 * 1024.0 * 1024.0
        "gb", "gib" -> 1024.0 * 1024.0 * 1024.0
        "mb", "mib" -> 1024.0 * 1024.0
        else -> return null
    }
    return (amount * multiplier).toLong().takeIf { it > 0L }
}

private fun dedupKeyForStream(stream: StreamItem): String? {
    val hash = stream.p2pInfoHash?.trim()?.lowercase()
    if (!hash.isNullOrBlank()) {
        return "torrent:$hash:${stream.p2pFileIdx ?: -1}"
    }
    val direct = stream.playableDirectUrl?.trim()
    if (!direct.isNullOrBlank()) {
        return "url:$direct"
    }
    return null
}

private fun dedupScore(metrics: ParsedStreamMetrics): Int =
    (if (metrics.isCached) 10_000 else 0) + metrics.seeds.coerceAtMost(9_999)

internal fun applyStreamSmartFilter(
    groups: List<AddonStreamGroup>,
    spec: StreamFilterSpec,
): FilteredStreamsResult {
    var duplicatesRemoved = 0
    val processedGroups = if (!spec.deduplicate) {
        groups
    } else {
        val bestByKey = LinkedHashMap<String, Pair<Int, Int>>()
        val bestScoreByKey = HashMap<String, Int>()

        groups.forEachIndexed { gIdx, group ->
            group.streams.forEachIndexed { sIdx, stream ->
                val key = dedupKeyForStream(stream) ?: return@forEachIndexed
                val score = dedupScore(extractStreamMetrics(stream))
                val prevScore = bestScoreByKey[key]
                if (prevScore == null || score > prevScore) {
                    bestByKey[key] = gIdx to sIdx
                    bestScoreByKey[key] = score
                }
            }
        }

        groups.mapIndexed { gIdx, group ->
            val kept = group.streams.filterIndexed { sIdx, stream ->
                val key = dedupKeyForStream(stream)
                if (key == null) {
                    true
                } else {
                    val winner = bestByKey[key]
                    val keep = winner == (gIdx to sIdx)
                    if (!keep) duplicatesRemoved += 1
                    keep
                }
            }
            group.copy(streams = kept)
        }
    }

    val filteredAndSorted = processedGroups.map { group ->
        val withMetrics = group.streams.map { it to extractStreamMetrics(it) }
        val filtered = withMetrics.filter { (_, m) ->
            when (spec.quality) {
                StreamQualityFilter.All -> true
                StreamQualityFilter.Uhd4k -> m.resolutionRank >= 2160
                StreamQualityFilter.FullHd1080p -> m.resolutionRank == 1080
                StreamQualityFilter.HdrDv -> m.isHdrOrDv
                StreamQualityFilter.Cached -> m.isCached
                StreamQualityFilter.MultiAudio -> m.isMultiAudio
            }
        }
        val sorted = when (spec.sort) {
            StreamSortMode.Default -> filtered
            StreamSortMode.Seeds -> filtered.sortedByDescending { it.second.seeds }
            StreamSortMode.Quality -> filtered.sortedWith(
                compareByDescending<Pair<StreamItem, ParsedStreamMetrics>> { it.second.resolutionRank }
                    .thenByDescending { it.second.isHdrOrDv }
                    .thenByDescending { it.second.seeds },
            )
            StreamSortMode.Smallest -> filtered.sortedWith(
                compareBy<Pair<StreamItem, ParsedStreamMetrics>> {
                    if (it.second.sizeBytes > 0L) it.second.sizeBytes else Long.MAX_VALUE
                }.thenByDescending { it.second.seeds },
            )
        }
        group.copy(streams = sorted.map { it.first })
    }

    return FilteredStreamsResult(
        groups = filteredAndSorted,
        duplicatesRemoved = duplicatesRemoved,
    )
}

@Composable
internal fun StreamSmartFilterBar(
    spec: StreamFilterSpec,
    duplicatesRemoved: Int,
    onSpecChange: (StreamFilterSpec) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
) {
    val scrollState = rememberScrollState()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .nuvioDesktopDragScroll(scrollState)
            .horizontalScroll(scrollState)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StreamQualityFilter.entries.forEach { q ->
            StreamFilterChip(
                label = q.label,
                isSelected = spec.quality == q,
                onClick = { onSpecChange(spec.copy(quality = q)) },
            )
        }
        val nextSort = StreamSortMode.entries[(spec.sort.ordinal + 1) % StreamSortMode.entries.size]
        StreamFilterChip(
            label = "Sort: ${spec.sort.label}",
            isSelected = spec.sort != StreamSortMode.Default,
            onClick = { onSpecChange(spec.copy(sort = nextSort)) },
        )
        val dedupLabel = if (spec.deduplicate && duplicatesRemoved > 0) {
            "Dedup (-$duplicatesRemoved)"
        } else {
            "Dedup"
        }
        StreamFilterChip(
            label = dedupLabel,
            isSelected = spec.deduplicate,
            onClick = { onSpecChange(spec.copy(deduplicate = !spec.deduplicate)) },
        )
    }
}
