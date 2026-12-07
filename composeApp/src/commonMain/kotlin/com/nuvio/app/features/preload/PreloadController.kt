package com.nuvio.app.features.preload

import com.nuvio.app.features.player.PlayerLaunch
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.StateFlow

internal interface DesktopPreloadController {
    val uiState: StateFlow<PreloadUiState>

    fun ensureLoaded()
    fun enqueuePreload(request: PreloadRequest): PreloadEnqueueResult
    fun pausePreload(itemId: String)
    fun resumePreload(itemId: String)
    fun upgradeTargetToFull(itemId: String)
    fun removePreload(itemId: String): Long
    fun clearAllPreloads(): Long
    fun findMatchingPreload(stream: StreamItem): PreloadItem?
    fun preparePlayback(itemId: String): PreloadPlaybackTarget?
    fun findReadyLocalFileUriForStream(stream: StreamItem): String?
}

internal object DesktopPreloadManagerRegistry {
    @Volatile
    var current: DesktopPreloadController? = null
}

internal fun buildPreloadPlayerLaunch(
    item: PreloadItem,
    target: PreloadPlaybackTarget,
    profileId: Int = ProfileRepository.activeProfileId,
): PlayerLaunch {
    val resumeEntry = item.videoId
        .takeIf { it.isNotBlank() }
        ?.let { id ->
            WatchProgressRepository.progressForVideo(
                videoId = id,
                parentMetaId = item.parentMetaId,
                seasonNumber = item.seasonNumber,
                episodeNumber = item.episodeNumber,
            )
        }
        ?.takeIf { it.isResumable }

    return PlayerLaunch(
        profileId = profileId,
        title = item.title,
        sourceUrl = target.sourceUrl,
        sourceHeaders = target.sourceHeaders,
        sourceResponseHeaders = target.sourceResponseHeaders,
        externalSubtitles = item.sourceSubtitles,
        logo = item.logo,
        poster = item.poster,
        background = item.background,
        seasonNumber = item.seasonNumber,
        episodeNumber = item.episodeNumber,
        episodeTitle = item.episodeTitle,
        episodeThumbnail = item.episodeThumbnail,
        streamTitle = item.streamTitle.ifBlank { item.title },
        streamSubtitle = item.streamSubtitle,
        providerName = item.providerName,
        providerAddonId = item.providerAddonId,
        contentType = item.contentType,
        videoId = item.videoId,
        parentMetaId = item.parentMetaId,
        parentMetaType = item.parentMetaType,
        torrentInfoHash = target.torrentInfoHash,
        torrentFileIdx = target.torrentFileIdx,
        torrentFilename = target.torrentFilename,
        torrentTrackers = target.torrentTrackers,
        initialPositionMs = resumeEntry?.lastPositionMs?.takeIf { it > 0L } ?: 0L,
        initialProgressFraction = resumeEntry?.progressFraction?.takeIf { it > 0f },
        sourceFilename = item.torrentFilename,
    )
}

internal fun createPreloadPlayerLaunch(item: PreloadItem): PlayerLaunch? {
    val controller = DesktopPreloadManagerRegistry.current ?: return null
    val target = controller.preparePlayback(item.id) ?: return null
    return buildPreloadPlayerLaunch(item = item, target = target)
}
