package com.nuvio.app.features.preload

import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.i18n.localizedSeasonEpisodeCode
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamSubtitle
import com.nuvio.app.features.streams.extractStreamMetrics
import kotlin.math.round
import kotlinx.serialization.Serializable

internal const val DefaultFallbackPreloadTargetBytes25 = 256L * 1024L * 1024L
internal const val DefaultFallbackPreloadTargetBytes50 = 512L * 1024L * 1024L
internal const val DefaultFallbackPreloadTargetBytes75 = 768L * 1024L * 1024L
internal const val MinPartialPreloadBytes = 4L * 1024L * 1024L

internal enum class PreloadTargetPreset(
    val targetPercent: Int,
    val title: String,
    val shortLabel: String,
    val description: String,
) {
    Quick25(
        targetPercent = 25,
        title = "25% (Quick Buffer)",
        shortLabel = "25%",
        description = "Fast start on slow or spotty Wi-Fi",
    ),
    Half50(
        targetPercent = 50,
        title = "50% (Half)",
        shortLabel = "50%",
        description = "Deep safety cushion without downloading everything",
    ),
    Full100(
        targetPercent = 100,
        title = "100% (Full Preload)",
        shortLabel = "100%",
        description = "Watch completely offline with zero Wi-Fi",
    ),
}

@Serializable
enum class PreloadSourceKind {
    DIRECT_HTTP,
    P2P_TORRENT,
}

@Serializable
enum class PreloadStatus {
    Queued,
    Preloading,
    Paused,
    Ready,
    Failed,
}

@Serializable
data class PreloadItem(
    val id: String,
    val contentType: String,
    val parentMetaId: String,
    val parentMetaType: String,
    val videoId: String,
    val title: String,
    val logo: String? = null,
    val poster: String? = null,
    val background: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val episodeTitle: String? = null,
    val episodeThumbnail: String? = null,
    val streamTitle: String,
    val streamSubtitle: String? = null,
    val qualityBadge: String? = null,
    val providerName: String,
    val providerAddonId: String? = null,
    val sourceKind: PreloadSourceKind,
    val sourceUrl: String? = null,
    val sourceHeaders: Map<String, String> = emptyMap(),
    val sourceResponseHeaders: Map<String, String> = emptyMap(),
    val sourceSubtitles: List<StreamSubtitle> = emptyList(),
    val torrentInfoHash: String? = null,
    val torrentFileIdx: Int? = null,
    val torrentFilename: String? = null,
    val torrentTrackers: List<String> = emptyList(),
    val localCachePath: String? = null,
    val targetPercent: Int = 25,
    val totalBytes: Long? = null,
    val targetBytes: Long? = null,
    val downloadedBytes: Long = 0L,
    val tailCachedBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val peers: Int = 0,
    val seeds: Int = 0,
    val status: PreloadStatus = PreloadStatus.Queued,
    val errorMessage: String? = null,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long,
) {
    val isEpisode: Boolean
        get() = seasonNumber != null && episodeNumber != null

    val isFullyPreloaded: Boolean
        get() = targetPercent >= 100 && status == PreloadStatus.Ready

    val canFinishTo100: Boolean
        get() = targetPercent < 100

    val canPlayNow: Boolean
        get() = when (sourceKind) {
            PreloadSourceKind.P2P_TORRENT -> !torrentInfoHash.isNullOrBlank()
            PreloadSourceKind.DIRECT_HTTP -> !localCachePath.isNullOrBlank() || !sourceUrl.isNullOrBlank()
        }

    val effectiveTargetBytes: Long?
        get() = targetBytes?.takeIf { it > 0L } ?: computePreloadTargetBytes(totalBytes, targetPercent)

    val progressTowardTargetFraction: Float
        get() = computePreloadProgressFraction(
            downloadedBytes = downloadedBytes,
            targetBytes = effectiveTargetBytes,
            totalBytes = totalBytes,
            targetPercent = targetPercent,
            status = status,
        )

    val overallFileFraction: Float
        get() {
            val total = totalBytes?.takeIf { it > 0L } ?: return if (isFullyPreloaded) 1f else 0f
            return (downloadedBytes.toDouble() / total.toDouble()).toFloat().coerceIn(0f, 1f)
        }

    val logicalContentKey: String
        get() = buildPreloadLogicalContentKey(
            parentMetaId = parentMetaId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
        )

    val streamIdentityKey: String
        get() = buildPreloadStreamIdentityKey(
            sourceUrl = sourceUrl,
            torrentInfoHash = torrentInfoHash,
            torrentFileIdx = torrentFileIdx,
        )

    val cacheBytesOnDisk: Long
        get() = (downloadedBytes + tailCachedBytes).coerceAtLeast(0L)

    fun episodeCode(): String? =
        if (isEpisode) localizedSeasonEpisodeCode(seasonNumber, episodeNumber) else null

    fun episodeLabel(): String? {
        val code = episodeCode() ?: return null
        return listOfNotNull(code, episodeTitle?.trim()?.takeIf { it.isNotBlank() })
            .joinToString(" • ")
    }

    fun artworkUrl(): String? = if (isEpisode) {
        listOf(episodeThumbnail, background, poster).firstOrNull { !it.isNullOrBlank() }
    } else {
        listOf(poster, background, episodeThumbnail).firstOrNull { !it.isNullOrBlank() }
    }
}

internal data class PreloadRequest(
    val contentType: String,
    val videoId: String,
    val parentMetaId: String,
    val parentMetaType: String,
    val title: String,
    val logo: String? = null,
    val poster: String? = null,
    val background: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val episodeTitle: String? = null,
    val episodeThumbnail: String? = null,
    val stream: StreamItem,
    val targetPercent: Int,
)

internal enum class PreloadEnqueueResult {
    Started,
    Queued,
    UpdatedTarget,
    AlreadyReady,
    UnsupportedStream,
    P2pDisabled;

    fun toastMessage(targetPercent: Int): String = when (this) {
        Started -> "Preloading $targetPercent% in background — check Library → Downloads"
        Queued -> "Added to preload queue ($targetPercent%)"
        UpdatedTarget -> "Updated preload target to $targetPercent%"
        AlreadyReady -> "Already preloaded to $targetPercent% or higher"
        UnsupportedStream -> "This stream format cannot be preloaded"
        P2pDisabled -> "Enable P2P Streaming in Settings → Playback to preload torrents"
    }
}

internal data class PreloadPlaybackTarget(
    val sourceUrl: String,
    val sourceHeaders: Map<String, String> = emptyMap(),
    val sourceResponseHeaders: Map<String, String> = emptyMap(),
    val torrentInfoHash: String? = null,
    val torrentFileIdx: Int? = null,
    val torrentFilename: String? = null,
    val torrentTrackers: List<String> = emptyList(),
    val isOfflineLocalFile: Boolean = false,
    val isLocalProxy: Boolean = false,
)

internal data class PreloadUiState(
    val items: List<PreloadItem> = emptyList(),
    val totalCacheBytes: Long = 0L,
) {
    val activeItem: PreloadItem?
        get() = items.firstOrNull { it.status == PreloadStatus.Preloading }

    val queuedCount: Int
        get() = items.count { it.status == PreloadStatus.Queued }

    val readyCount: Int
        get() = items.count { it.status == PreloadStatus.Ready }

    val hasActiveOrQueued: Boolean
        get() = items.any { it.status == PreloadStatus.Preloading || it.status == PreloadStatus.Queued }

    val hasAnyItems: Boolean
        get() = items.isNotEmpty()
}

internal fun computePreloadTargetBytes(
    totalBytes: Long?,
    targetPercent: Int,
): Long? {
    val clampedPercent = targetPercent.coerceIn(1, 100)
    if (totalBytes != null && totalBytes > 0L) {
        if (clampedPercent >= 100) return totalBytes
        val raw = ((totalBytes.toDouble() * clampedPercent) / 100.0).toLong()
        val floorBytes = minOf(totalBytes, MinPartialPreloadBytes)
        return raw.coerceIn(floorBytes.coerceAtLeast(1L), totalBytes)
    }
    return when {
        clampedPercent >= 100 -> null
        clampedPercent <= 25 -> DefaultFallbackPreloadTargetBytes25
        clampedPercent <= 50 -> DefaultFallbackPreloadTargetBytes50
        else -> DefaultFallbackPreloadTargetBytes75
    }
}

internal fun computePreloadProgressFraction(
    downloadedBytes: Long,
    targetBytes: Long?,
    totalBytes: Long?,
    targetPercent: Int,
    status: PreloadStatus,
): Float {
    if (status == PreloadStatus.Ready) return 1f
    val safeDownloaded = downloadedBytes.coerceAtLeast(0L)
    val effectiveTarget = targetBytes?.takeIf { it > 0L }
        ?: computePreloadTargetBytes(totalBytes, targetPercent)?.takeIf { it > 0L }
        ?: return 0f
    return (safeDownloaded.toDouble() / effectiveTarget.toDouble())
        .toFloat()
        .coerceIn(0f, 1f)
}

internal fun buildPreloadLogicalContentKey(
    parentMetaId: String,
    seasonNumber: Int?,
    episodeNumber: Int?,
): String = if (seasonNumber != null && episodeNumber != null) {
    "${parentMetaId.trim()}|$seasonNumber|$episodeNumber"
} else {
    "${parentMetaId.trim()}|movie"
}

internal fun buildPreloadStreamIdentityKey(
    sourceUrl: String?,
    torrentInfoHash: String?,
    torrentFileIdx: Int?,
): String {
    val normalizedHash = torrentInfoHash?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    if (normalizedHash != null) {
        return "p2p:$normalizedHash:${torrentFileIdx ?: -1}"
    }
    val normalizedUrl = sourceUrl?.trim()?.takeIf { it.isNotEmpty() }
    if (normalizedUrl != null) {
        return "http:$normalizedUrl"
    }
    return ""
}

internal fun StreamItem.preloadIdentityKey(): String = buildPreloadStreamIdentityKey(
    sourceUrl = playableDirectUrl,
    torrentInfoHash = if (playableDirectUrl == null) p2pInfoHash else null,
    torrentFileIdx = if (playableDirectUrl == null) p2pFileIdx else null,
)

internal fun isSupportedDirectPreloadUrl(url: String?): Boolean {
    val normalized = url?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
    if (!normalized.startsWith("http://") && !normalized.startsWith("https://")) return false
    val pathOnly = normalized.substringBefore('?').substringBefore('#')
    if (pathOnly.endsWith(".m3u8") || pathOnly.endsWith(".mpd")) return false
    return true
}

internal fun canStreamBePreloaded(
    stream: StreamItem,
    debridEnabled: Boolean,
): Boolean {
    if (stream.behaviorHints.clearKeys != null) return false
    if (stream.isUsenet || stream.needsServerPreparation || stream.shouldOpenExternally) return false
    if (isSupportedDirectPreloadUrl(stream.playableDirectUrl)) return true
    if (debridEnabled && stream.isAddonDebridCandidate) return true
    if (AppFeaturePolicy.p2pEnabled && stream.needsLocalDebridResolve && !stream.p2pInfoHash.isNullOrBlank()) {
        return true
    }
    return false
}

internal fun estimateStreamSizeBytes(stream: StreamItem): Long? {
    stream.behaviorHints.videoSize?.takeIf { it > 0L }?.let { return it }
    stream.debridCacheStatus?.cachedSize?.takeIf { it > 0L }?.let { return it }
    stream.clientResolve?.stream?.raw?.size?.takeIf { it > 0L }?.let { return it }
    val parsedSize = extractStreamMetrics(stream).sizeBytes
    return parsedSize.takeIf { it > 0L }
}

internal fun extractPreloadQualityBadge(stream: StreamItem): String? {
    val metrics = extractStreamMetrics(stream)
    val resolution = when (metrics.resolutionRank) {
        2160 -> "4K"
        1440 -> "1440p"
        1080 -> "1080p"
        720 -> "720p"
        480 -> "480p"
        else -> null
    }
    return when {
        resolution != null && metrics.isHdrOrDv -> "$resolution HDR"
        resolution != null -> resolution
        metrics.isHdrOrDv -> "HDR"
        else -> null
    }
}

internal fun formatPreloadBytes(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    val kib = 1024.0
    val mib = kib * 1024.0
    val gib = mib * 1024.0
    val value = safe.toDouble()
    return when {
        value >= gib -> "${formatPreloadDecimal(value / gib, decimals = 2)} GB"
        value >= mib -> "${formatPreloadDecimal(value / mib, decimals = 1)} MB"
        value >= kib -> "${formatPreloadDecimal(value / kib, decimals = 0)} KB"
        else -> "$safe B"
    }
}

internal fun formatPreloadSpeed(bytesPerSec: Long): String {
    val safe = bytesPerSec.coerceAtLeast(0L)
    val kib = 1024.0
    val mib = kib * 1024.0
    val value = safe.toDouble()
    return when {
        value >= mib -> "${formatPreloadDecimal(value / mib, decimals = 1)} MB/s"
        value >= kib -> "${formatPreloadDecimal(value / kib, decimals = 0)} KB/s"
        else -> "$safe B/s"
    }
}

private fun formatPreloadDecimal(value: Double, decimals: Int): String {
    if (decimals <= 0) return round(value).toLong().toString()
    var factor = 1.0
    repeat(decimals) { factor *= 10.0 }
    val scaled = round(value * factor).toLong()
    val intFactor = factor.toLong()
    val whole = scaled / intFactor
    val frac = (scaled % intFactor).toString().padStart(decimals, '0').trimEnd('0')
    return if (frac.isEmpty()) "$whole" else "$whole.$frac"
}
