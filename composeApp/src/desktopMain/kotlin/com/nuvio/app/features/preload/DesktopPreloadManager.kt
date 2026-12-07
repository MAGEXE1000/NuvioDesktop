package com.nuvio.app.features.preload

import co.touchlab.kermit.Logger
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.p2p.P2pSettingsRepository
import com.nuvio.app.features.p2p.P2pStreamRequest
import com.nuvio.app.features.p2p.canonicalP2pInfoHash
import com.nuvio.app.features.streams.StreamItem
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

private const val ProgressPersistThresholdBytes = 8L * 1024L * 1024L

internal class DesktopPreloadEngine(
    private val store: DesktopPreloadStore,
    private val preloadsDir: File,
    private val directDriver: DirectHttpPreloadDriver = DesktopDirectHttpPreloadDriver(),
    private val p2pDriver: P2pPreloadDriver = DesktopP2pPreloadDriver,
    private val localProxy: LocalPreloadHttpProxy = LocalPreloadHttpProxy(),
    private val isP2pEnabled: () -> Boolean = {
        P2pSettingsRepository.ensureLoaded()
        P2pSettingsRepository.uiState.value.p2pEnabled
    },
    private val clock: () -> Long = System::currentTimeMillis,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : DesktopPreloadController {

    private enum class CancelReason {
        USER_PAUSE,
        USER_REMOVE,
        TARGET_UPGRADE,
        PLAYBACK_HANDOFF,
        SHUTDOWN,
    }

    private val log = Logger.withTag("DesktopPreloadManager")
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val stateLock = Any()
    private val driverMutex = Mutex()
    private val idCounter = AtomicLong(0L)

    private val _uiState = MutableStateFlow(PreloadUiState())
    override val uiState: StateFlow<PreloadUiState> = _uiState.asStateFlow()

    private val items = mutableListOf<PreloadItem>()
    private var loaded = false
    private var activeItemId: String? = null
    private var activeJob: Job? = null
    private var activeExecutionToken: Long = 0L
    private var nextExecutionToken: Long = 0L
    private val cancelReasons = mutableMapOf<Long, CancelReason>()

    override fun ensureLoaded() {
        synchronized(stateLock) {
            if (loaded) return
            loaded = true
            preloadsDir.mkdirs()
            items.clear()
            items.addAll(store.loadItems(preloadsDir))
            syncProtectedP2pHashesLocked()
            publishLocked()
        }
    }

    override fun enqueuePreload(request: PreloadRequest): PreloadEnqueueResult {
        ensureLoaded()
        val clampedPercent = request.targetPercent.coerceIn(1, 100)
        val directUrl = request.stream.playableDirectUrl?.takeIf(::isSupportedDirectPreloadUrl)
        val rawInfoHash = if (directUrl == null) request.stream.p2pInfoHash else null

        val sourceKind: PreloadSourceKind
        val canonicalHash: String?
        if (directUrl != null) {
            sourceKind = PreloadSourceKind.DIRECT_HTTP
            canonicalHash = null
        } else if (!rawInfoHash.isNullOrBlank()) {
            if (!isP2pEnabled()) {
                return PreloadEnqueueResult.P2pDisabled
            }
            canonicalHash = runCatching { canonicalP2pInfoHash(rawInfoHash) }.getOrNull()
                ?: return PreloadEnqueueResult.UnsupportedStream
            sourceKind = PreloadSourceKind.P2P_TORRENT
        } else {
            return PreloadEnqueueResult.UnsupportedStream
        }

        if (request.stream.behaviorHints.clearKeys != null) {
            return PreloadEnqueueResult.UnsupportedStream
        }

        val streamKey = buildPreloadStreamIdentityKey(
            sourceUrl = directUrl,
            torrentInfoHash = canonicalHash,
            torrentFileIdx = request.stream.p2pFileIdx,
        )
        val logicalKey = buildPreloadLogicalContentKey(
            parentMetaId = request.parentMetaId,
            seasonNumber = request.seasonNumber,
            episodeNumber = request.episodeNumber,
        )
        val now = clock()
        var removedTorrentToClean: String? = null
        var deferredFileCleanup: Pair<PreloadItem, Job>? = null
        var result: PreloadEnqueueResult

        synchronized(stateLock) {
            val sameStream = items.firstOrNull { it.streamIdentityKey == streamKey }
            if (sameStream != null) {
                if (sameStream.status == PreloadStatus.Ready && sameStream.targetPercent >= clampedPercent) {
                    return PreloadEnqueueResult.AlreadyReady
                }
                val upgradedTarget = maxOf(sameStream.targetPercent, clampedPercent)
                val targetChanged = upgradedTarget > sameStream.targetPercent
                val newTargetBytes = computePreloadTargetBytes(sameStream.totalBytes, upgradedTarget)
                val updated = sameStream.copy(
                    targetPercent = upgradedTarget,
                    targetBytes = newTargetBytes,
                    status = if (sameStream.status == PreloadStatus.Preloading && !targetChanged) {
                        PreloadStatus.Preloading
                    } else {
                        PreloadStatus.Queued
                    },
                    errorMessage = null,
                    updatedAtEpochMs = now,
                )
                replaceItemLocked(updated)
                if (activeItemId == sameStream.id && targetChanged) {
                    cancelActiveJobLocked(CancelReason.TARGET_UPGRADE)
                }
                syncProtectedP2pHashesLocked()
                persistLocked()
                pumpQueueLocked()
                publishLocked()
                result = when {
                    targetChanged -> PreloadEnqueueResult.UpdatedTarget
                    activeItemId == sameStream.id -> PreloadEnqueueResult.Started
                    else -> PreloadEnqueueResult.Queued
                }
                return result
            }

            // Replace any previous preload for the same movie/episode (different stream) to prevent disk bloat.
            val previousSameContent = items.firstOrNull { it.logicalContentKey == logicalKey }
            if (previousSameContent != null) {
                val cancelledJob = if (activeItemId == previousSameContent.id) {
                    cancelActiveJobLocked(CancelReason.USER_REMOVE)
                } else {
                    null
                }
                items.removeAll { it.id == previousSameContent.id }
                localProxy.unregister(previousSameContent.id)
                deleteDirectCacheFiles(previousSameContent)
                if (cancelledJob != null && previousSameContent.sourceKind == PreloadSourceKind.DIRECT_HTTP) {
                    deferredFileCleanup = previousSameContent to cancelledJob
                }
                val prevHash = previousSameContent.torrentInfoHash?.trim()?.lowercase()
                if (!prevHash.isNullOrBlank() &&
                    prevHash != canonicalHash &&
                    items.none { it.torrentInfoHash.equals(prevHash, ignoreCase = true) }
                ) {
                    removedTorrentToClean = prevHash
                }
            }

            val id = "pl_${now}_${idCounter.incrementAndGet()}"
            val estimatedSize = estimateStreamSizeBytes(request.stream)
            val targetBytes = computePreloadTargetBytes(estimatedSize, clampedPercent)
            val sanitizedRequestHeaders = request.stream.behaviorHints.proxyHeaders?.request
                ?.filterKeys(::isAllowedJavaHttpClientHeader)
                .orEmpty()
            val sanitizedResponseHeaders = request.stream.behaviorHints.proxyHeaders?.response.orEmpty()
            val fileNameHint = request.stream.behaviorHints.filename
                ?: request.stream.clientResolve?.filename
                ?: request.stream.clientResolve?.stream?.raw?.filename

            val newItemBase = PreloadItem(
                id = id,
                contentType = request.contentType,
                parentMetaId = request.parentMetaId,
                parentMetaType = request.parentMetaType,
                videoId = request.videoId,
                title = request.title,
                logo = request.logo,
                poster = request.poster,
                background = request.background,
                seasonNumber = request.seasonNumber,
                episodeNumber = request.episodeNumber,
                episodeTitle = request.episodeTitle,
                episodeThumbnail = request.episodeThumbnail,
                streamTitle = request.stream.streamLabel,
                streamSubtitle = request.stream.streamSubtitle,
                qualityBadge = extractPreloadQualityBadge(request.stream),
                providerName = request.stream.addonName,
                providerAddonId = request.stream.addonId,
                sourceKind = sourceKind,
                sourceUrl = directUrl,
                sourceHeaders = sanitizedRequestHeaders,
                sourceResponseHeaders = sanitizedResponseHeaders,
                sourceSubtitles = request.stream.externalSubtitles,
                torrentInfoHash = canonicalHash,
                torrentFileIdx = request.stream.p2pFileIdx,
                torrentFilename = fileNameHint,
                torrentTrackers = request.stream.p2pTrackers,
                localCachePath = null,
                targetPercent = clampedPercent,
                totalBytes = estimatedSize,
                targetBytes = targetBytes,
                downloadedBytes = 0L,
                tailCachedBytes = 0L,
                status = PreloadStatus.Queued,
                errorMessage = null,
                createdAtEpochMs = now,
                updatedAtEpochMs = now,
            )
            val newItem = if (sourceKind == PreloadSourceKind.DIRECT_HTTP) {
                val cacheFile = File(preloadsDir, defaultPreloadCacheFileName(newItemBase))
                newItemBase.copy(localCachePath = cacheFile.absolutePath)
            } else {
                newItemBase
            }

            items.add(0, newItem)
            syncProtectedP2pHashesLocked()
            persistLocked()
            pumpQueueLocked()
            publishLocked()
            result = if (activeItemId == newItem.id) {
                PreloadEnqueueResult.Started
            } else {
                PreloadEnqueueResult.Queued
            }
        }

        deferredFileCleanup?.let { (oldItem, job) ->
            job.invokeOnCompletion { deleteDirectCacheFiles(oldItem) }
        }
        removedTorrentToClean?.let { hash ->
            scope.launch { runCatching { p2pDriver.removeTorrent(hash) } }
        }
        return result
    }

    override fun pausePreload(itemId: String) {
        ensureLoaded()
        synchronized(stateLock) {
            val existing = items.firstOrNull { it.id == itemId } ?: return
            if (existing.status != PreloadStatus.Preloading && existing.status != PreloadStatus.Queued) return
            if (activeItemId == itemId) {
                cancelActiveJobLocked(CancelReason.USER_PAUSE)
            }
            replaceItemLocked(
                existing.copy(
                    status = PreloadStatus.Paused,
                    speedBytesPerSec = 0L,
                    peers = 0,
                    seeds = 0,
                    errorMessage = null,
                    updatedAtEpochMs = clock(),
                ),
            )
            persistLocked()
            pumpQueueLocked()
            publishLocked()
        }
    }

    override fun resumePreload(itemId: String) {
        ensureLoaded()
        synchronized(stateLock) {
            val existing = items.firstOrNull { it.id == itemId } ?: return
            if (existing.status != PreloadStatus.Paused && existing.status != PreloadStatus.Failed) return
            replaceItemLocked(
                existing.copy(
                    status = PreloadStatus.Queued,
                    errorMessage = null,
                    updatedAtEpochMs = clock(),
                ),
            )
            persistLocked()
            pumpQueueLocked()
            publishLocked()
        }
    }

    override fun upgradeTargetToFull(itemId: String) {
        ensureLoaded()
        synchronized(stateLock) {
            val existing = items.firstOrNull { it.id == itemId } ?: return
            if (existing.targetPercent >= 100 && existing.status == PreloadStatus.Ready) return
            val wasActive = activeItemId == itemId
            if (wasActive) {
                cancelActiveJobLocked(CancelReason.TARGET_UPGRADE)
            }
            val updated = existing.copy(
                targetPercent = 100,
                targetBytes = computePreloadTargetBytes(existing.totalBytes, 100),
                status = PreloadStatus.Queued,
                speedBytesPerSec = 0L,
                errorMessage = null,
                updatedAtEpochMs = clock(),
            )
            replaceItemLocked(updated)
            persistLocked()
            pumpQueueLocked()
            publishLocked()
        }
    }

    override fun removePreload(itemId: String): Long {
        ensureLoaded()
        var freedBytes = 0L
        var torrentHashToRemove: String? = null
        var deferredFileCleanup: Pair<PreloadItem, Job>? = null

        synchronized(stateLock) {
            val existing = items.firstOrNull { it.id == itemId } ?: return 0L
            val cancelledJob = if (activeItemId == itemId) {
                cancelActiveJobLocked(CancelReason.USER_REMOVE)
            } else {
                null
            }
            items.removeAll { it.id == itemId }
            localProxy.unregister(itemId)

            if (existing.sourceKind == PreloadSourceKind.DIRECT_HTTP) {
                val deletedImmediately = deleteDirectCacheFiles(existing)
                if (cancelledJob != null) {
                    deferredFileCleanup = existing to cancelledJob
                    freedBytes = maxOf(deletedImmediately, existing.cacheBytesOnDisk)
                } else {
                    freedBytes = deletedImmediately
                }
            } else {
                val hash = existing.torrentInfoHash?.trim()?.lowercase()
                if (!hash.isNullOrBlank()) {
                    val stillReferenced = items.any { it.torrentInfoHash.equals(hash, ignoreCase = true) }
                    if (!stillReferenced) {
                        torrentHashToRemove = hash
                        freedBytes = existing.cacheBytesOnDisk
                    }
                }
            }

            syncProtectedP2pHashesLocked()
            persistLocked()
            pumpQueueLocked()
            publishLocked()
        }

        deferredFileCleanup?.let { (removedItem, job) ->
            job.invokeOnCompletion { deleteDirectCacheFiles(removedItem) }
        }
        torrentHashToRemove?.let { hash ->
            scope.launch {
                runCatching { p2pDriver.removeTorrent(hash) }
            }
        }
        return freedBytes
    }

    override fun clearAllPreloads(): Long {
        ensureLoaded()
        var freedBytes = 0L
        val torrentHashesToRemove: Set<String>
        var cancelledJob: Job? = null
        val directItemsToCleanup: List<PreloadItem>

        synchronized(stateLock) {
            if (activeItemId != null) {
                cancelledJob = cancelActiveJobLocked(CancelReason.USER_REMOVE)
            }
            val snapshot = items.toList()
            directItemsToCleanup = snapshot.filter { it.sourceKind == PreloadSourceKind.DIRECT_HTTP }
            torrentHashesToRemove = snapshot
                .mapNotNull { it.torrentInfoHash?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }
                .toSet()

            snapshot.forEach { item ->
                localProxy.unregister(item.id)
                if (item.sourceKind == PreloadSourceKind.DIRECT_HTTP) {
                    val deletedImmediately = deleteDirectCacheFiles(item)
                    freedBytes += if (cancelledJob != null) {
                        maxOf(deletedImmediately, item.cacheBytesOnDisk)
                    } else {
                        deletedImmediately
                    }
                } else {
                    freedBytes += item.cacheBytesOnDisk
                }
            }
            // Also sweep any orphaned files left in preloadsDir.
            preloadsDir.listFiles()?.forEach { file ->
                if (file.isFile) {
                    val size = file.length().coerceAtLeast(0L)
                    if (runCatching { file.delete() }.getOrDefault(false)) {
                        freedBytes += size
                    }
                }
            }

            items.clear()
            syncProtectedP2pHashesLocked()
            persistLocked()
            publishLocked()
        }

        cancelledJob?.invokeOnCompletion {
            directItemsToCleanup.forEach(::deleteDirectCacheFiles)
        }
        torrentHashesToRemove.forEach { hash ->
            scope.launch {
                runCatching { p2pDriver.removeTorrent(hash) }
            }
        }
        return freedBytes
    }

    override fun findMatchingPreload(stream: StreamItem): PreloadItem? {
        ensureLoaded()
        val key = stream.preloadIdentityKey()
        if (key.isEmpty()) return null
        return synchronized(stateLock) {
            items.firstOrNull { it.streamIdentityKey == key }
        }
    }

    override fun findReadyLocalFileUriForStream(stream: StreamItem): String? {
        val matching = findMatchingPreload(stream) ?: return null
        if (matching.sourceKind != PreloadSourceKind.DIRECT_HTTP || !matching.isFullyPreloaded) {
            return null
        }
        val file = matching.localCachePath?.let(::File) ?: return null
        if (!file.exists() || file.length() <= 0L) return null
        return file.toURI().toString()
    }

    override fun preparePlayback(itemId: String): PreloadPlaybackTarget? {
        ensureLoaded()
        val item = synchronized(stateLock) {
            val found = items.firstOrNull { it.id == itemId } ?: return null
            // If a P2P background preload is currently running, pause it cleanly before launching
            // playback so the player gets full P2P engine / Wi-Fi bandwidth without contention.
            val activeId = activeItemId
            if (activeId != null) {
                val activeItem = items.firstOrNull { it.id == activeId }
                if (activeItem != null &&
                    (activeItem.sourceKind == PreloadSourceKind.P2P_TORRENT || activeItem.id == itemId)
                ) {
                    cancelActiveJobLocked(CancelReason.PLAYBACK_HANDOFF)
                    replaceItemLocked(
                        activeItem.copy(
                            status = PreloadStatus.Paused,
                            speedBytesPerSec = 0L,
                            peers = 0,
                            seeds = 0,
                            updatedAtEpochMs = clock(),
                        ),
                    )
                    persistLocked()
                    publishLocked()
                }
            }
            items.firstOrNull { it.id == itemId } ?: found
        }

        return when (item.sourceKind) {
            PreloadSourceKind.P2P_TORRENT -> {
                val hash = item.torrentInfoHash?.trim()?.takeIf { it.isNotEmpty() } ?: return null
                PreloadPlaybackTarget(
                    sourceUrl = "",
                    torrentInfoHash = hash,
                    torrentFileIdx = item.torrentFileIdx,
                    torrentFilename = item.torrentFilename,
                    torrentTrackers = item.torrentTrackers,
                )
            }

            PreloadSourceKind.DIRECT_HTTP -> {
                val cacheFile = item.localCachePath?.let(::File)
                val cacheExists = cacheFile != null && cacheFile.exists() && cacheFile.length() > 0L
                if (item.isFullyPreloaded && cacheExists) {
                    return PreloadPlaybackTarget(
                        sourceUrl = cacheFile!!.toURI().toString(),
                        sourceResponseHeaders = item.sourceResponseHeaders,
                        isOfflineLocalFile = true,
                    )
                }
                val remoteUrl = item.sourceUrl?.takeIf { it.isNotBlank() }
                if (cacheExists && remoteUrl != null) {
                    val proxyUrl = localProxy.register(item.id) { buildProxySnapshot(item.id) }
                    return PreloadPlaybackTarget(
                        sourceUrl = proxyUrl,
                        sourceResponseHeaders = item.sourceResponseHeaders,
                        isLocalProxy = true,
                    )
                }
                if (cacheExists) {
                    return PreloadPlaybackTarget(
                        sourceUrl = cacheFile!!.toURI().toString(),
                        sourceResponseHeaders = item.sourceResponseHeaders,
                        isOfflineLocalFile = true,
                    )
                }
                if (remoteUrl != null) {
                    return PreloadPlaybackTarget(
                        sourceUrl = remoteUrl,
                        sourceHeaders = item.sourceHeaders,
                        sourceResponseHeaders = item.sourceResponseHeaders,
                    )
                }
                null
            }
        }
    }

    fun shutdownBlocking(timeoutMs: Long = 1_500L) {
        val jobToAwait: Job? = synchronized(stateLock) {
            val activeId = activeItemId
            val job = activeJob
            if (activeId != null) {
                cancelActiveJobLocked(CancelReason.SHUTDOWN)
                items.firstOrNull { it.id == activeId }?.let { active ->
                    if (active.status == PreloadStatus.Preloading) {
                        replaceItemLocked(
                            active.copy(
                                status = PreloadStatus.Paused,
                                speedBytesPerSec = 0L,
                                peers = 0,
                                seeds = 0,
                                updatedAtEpochMs = clock(),
                            ),
                        )
                    }
                }
                persistLocked()
                publishLocked()
            }
            job
        }
        if (jobToAwait != null) {
            runBlocking {
                withTimeoutOrNull(timeoutMs) {
                    runCatching { jobToAwait.join() }
                }
            }
        }
        localProxy.stop()
    }

    private fun buildProxySnapshot(itemId: String): LocalPreloadProxySnapshot? = synchronized(stateLock) {
        val item = items.firstOrNull { it.id == itemId } ?: return@synchronized null
        val sourceUrl = item.sourceUrl?.takeIf { it.isNotBlank() } ?: return@synchronized null
        val cacheFile = item.localCachePath?.let(::File) ?: return@synchronized null
        val tailFile = tailCacheFileFor(cacheFile).takeIf { it.exists() && it.length() > 0L }
        val totalBytes = item.totalBytes?.takeIf { it > 0L }
        val tailStartOffset = if (tailFile != null && totalBytes != null && totalBytes > tailFile.length()) {
            totalBytes - tailFile.length()
        } else {
            null
        }
        val livePrefix = minOf(
            item.downloadedBytes.coerceAtLeast(cacheFile.takeIf { it.exists() }?.length() ?: 0L),
            cacheFile.takeIf { it.exists() }?.length() ?: 0L,
        )
        LocalPreloadProxySnapshot(
            cacheFile = cacheFile,
            tailFile = tailFile,
            tailStartOffset = tailStartOffset,
            cachedPrefixBytes = livePrefix,
            totalBytes = totalBytes,
            sourceUrl = sourceUrl,
            sourceHeaders = item.sourceHeaders,
            fileName = item.torrentFilename ?: cacheFile.name,
        )
    }

    private fun pumpQueueLocked() {
        if (activeJob?.isActive == true) return
        val next = items
            .filter { it.status == PreloadStatus.Queued }
            .minByOrNull { it.createdAtEpochMs }
            ?: return

        val started = next.copy(
            status = PreloadStatus.Preloading,
            speedBytesPerSec = 0L,
            errorMessage = null,
            updatedAtEpochMs = clock(),
        )
        replaceItemLocked(started)
        val token = ++nextExecutionToken
        activeItemId = started.id
        activeExecutionToken = token
        persistLocked()
        publishLocked()

        val launched = scope.launch {
            executePreload(executionToken = token, initialItem = started)
        }
        activeJob = launched
    }

    private suspend fun executePreload(
        executionToken: Long,
        initialItem: PreloadItem,
    ) {
        var lastPersistedBytes = initialItem.downloadedBytes
        try {
            driverMutex.withLock {
                currentCoroutineContext().ensureActive()
                when (initialItem.sourceKind) {
                    PreloadSourceKind.DIRECT_HTTP -> {
                        val cacheFile = initialItem.localCachePath?.let(::File)
                            ?: File(preloadsDir, defaultPreloadCacheFileName(initialItem))
                        val tailFile = tailCacheFileFor(cacheFile)
                        val finalProgress = directDriver.preload(
                            item = initialItem,
                            cacheFile = cacheFile,
                            tailFile = tailFile,
                        ) { progress ->
                            val shouldPersist = progress.isComplete ||
                                (progress.downloadedBytes - lastPersistedBytes) >= ProgressPersistThresholdBytes
                            if (shouldPersist) {
                                lastPersistedBytes = progress.downloadedBytes
                            }
                            updateActiveProgress(
                                executionToken = executionToken,
                                itemId = initialItem.id,
                                downloadedBytes = progress.downloadedBytes,
                                totalBytes = progress.totalBytes,
                                targetBytes = progress.targetBytes,
                                tailCachedBytes = progress.tailCachedBytes,
                                speedBytesPerSec = progress.speedBytesPerSec,
                                peers = 0,
                                seeds = 0,
                                persistNow = shouldPersist,
                            )
                        }
                        markItemReady(
                            executionToken = executionToken,
                            itemId = initialItem.id,
                            downloadedBytes = finalProgress.downloadedBytes,
                            totalBytes = finalProgress.totalBytes,
                            targetBytes = finalProgress.targetBytes,
                            tailCachedBytes = finalProgress.tailCachedBytes,
                        )
                    }

                    PreloadSourceKind.P2P_TORRENT -> {
                        val hash = initialItem.torrentInfoHash?.takeIf { it.isNotBlank() }
                            ?: error("Missing torrent infoHash for P2P preload")
                        val finalProgress = p2pDriver.runPreload(
                            request = P2pStreamRequest(
                                infoHash = hash,
                                fileIdx = initialItem.torrentFileIdx,
                                filename = initialItem.torrentFilename,
                                trackers = initialItem.torrentTrackers,
                            ),
                            targetPercent = initialItem.targetPercent,
                        ) { progress ->
                            val shouldPersist = progress.isComplete ||
                                (progress.downloadedBytes - lastPersistedBytes) >= ProgressPersistThresholdBytes
                            if (shouldPersist) {
                                lastPersistedBytes = progress.downloadedBytes
                            }
                            updateActiveProgress(
                                executionToken = executionToken,
                                itemId = initialItem.id,
                                downloadedBytes = progress.downloadedBytes,
                                totalBytes = progress.fileSizeBytes.takeIf { it > 0L },
                                targetBytes = progress.targetBytes.takeIf { it > 0L },
                                tailCachedBytes = 0L,
                                speedBytesPerSec = progress.downloadSpeedBytesPerSec,
                                peers = progress.peers,
                                seeds = progress.seeds,
                                persistNow = shouldPersist,
                            )
                        }
                        markItemReady(
                            executionToken = executionToken,
                            itemId = initialItem.id,
                            downloadedBytes = finalProgress.downloadedBytes,
                            totalBytes = finalProgress.fileSizeBytes.takeIf { it > 0L },
                            targetBytes = finalProgress.targetBytes.takeIf { it > 0L },
                            tailCachedBytes = 0L,
                        )
                    }
                }
            }
        } catch (_: CancellationException) {
            handleCancelledActiveItem(executionToken = executionToken, itemId = initialItem.id)
        } catch (error: Throwable) {
            log.w(error) { "Preload failed for item=${initialItem.id}" }
            markItemFailed(
                executionToken = executionToken,
                itemId = initialItem.id,
                message = error.message?.trim()?.takeIf(String::isNotEmpty) ?: "Preload failed",
            )
        }
    }

    private fun updateActiveProgress(
        executionToken: Long,
        itemId: String,
        downloadedBytes: Long,
        totalBytes: Long?,
        targetBytes: Long?,
        tailCachedBytes: Long,
        speedBytesPerSec: Long,
        peers: Int,
        seeds: Int,
        persistNow: Boolean,
    ) {
        synchronized(stateLock) {
            if (activeExecutionToken != executionToken || activeItemId != itemId) return
            val existing = items.firstOrNull { it.id == itemId } ?: return
            if (existing.status != PreloadStatus.Preloading) return
            val resolvedTotal = totalBytes?.takeIf { it > 0L } ?: existing.totalBytes
            val resolvedTarget = targetBytes?.takeIf { it > 0L }
                ?: computePreloadTargetBytes(resolvedTotal, existing.targetPercent)
                ?: existing.targetBytes
            val updated = existing.copy(
                downloadedBytes = maxOf(existing.downloadedBytes, downloadedBytes.coerceAtLeast(0L)),
                totalBytes = resolvedTotal,
                targetBytes = resolvedTarget,
                tailCachedBytes = tailCachedBytes.coerceAtLeast(0L),
                speedBytesPerSec = speedBytesPerSec.coerceAtLeast(0L),
                peers = peers.coerceAtLeast(0),
                seeds = seeds.coerceAtLeast(0),
                updatedAtEpochMs = clock(),
            )
            replaceItemLocked(updated)
            if (persistNow) {
                persistLocked()
            }
            publishLocked()
        }
    }

    private fun markItemReady(
        executionToken: Long,
        itemId: String,
        downloadedBytes: Long,
        totalBytes: Long?,
        targetBytes: Long?,
        tailCachedBytes: Long,
    ) {
        synchronized(stateLock) {
            if (activeExecutionToken != executionToken) return
            activeItemId = null
            activeJob = null
            activeExecutionToken = 0L
            val existing = items.firstOrNull { it.id == itemId }
            if (existing != null) {
                val resolvedTotal = totalBytes?.takeIf { it > 0L } ?: existing.totalBytes
                val resolvedTarget = targetBytes?.takeIf { it > 0L }
                    ?: computePreloadTargetBytes(resolvedTotal, existing.targetPercent)
                    ?: existing.targetBytes
                val updated = existing.copy(
                    downloadedBytes = maxOf(existing.downloadedBytes, downloadedBytes.coerceAtLeast(0L)),
                    totalBytes = resolvedTotal,
                    targetBytes = resolvedTarget,
                    tailCachedBytes = tailCachedBytes.coerceAtLeast(0L),
                    speedBytesPerSec = 0L,
                    peers = 0,
                    seeds = 0,
                    status = PreloadStatus.Ready,
                    errorMessage = null,
                    updatedAtEpochMs = clock(),
                )
                replaceItemLocked(updated)
            }
            persistLocked()
            pumpQueueLocked()
            publishLocked()
        }
    }

    private fun markItemFailed(
        executionToken: Long,
        itemId: String,
        message: String,
    ) {
        synchronized(stateLock) {
            if (activeExecutionToken != executionToken) return
            activeItemId = null
            activeJob = null
            activeExecutionToken = 0L
            val existing = items.firstOrNull { it.id == itemId }
            if (existing != null && existing.status == PreloadStatus.Preloading) {
                replaceItemLocked(
                    existing.copy(
                        status = PreloadStatus.Failed,
                        speedBytesPerSec = 0L,
                        peers = 0,
                        seeds = 0,
                        errorMessage = message,
                        updatedAtEpochMs = clock(),
                    ),
                )
            }
            persistLocked()
            pumpQueueLocked()
            publishLocked()
        }
    }

    private fun handleCancelledActiveItem(
        executionToken: Long,
        itemId: String,
    ) {
        synchronized(stateLock) {
            val reason = cancelReasons.remove(executionToken)
            if (reason != null || activeExecutionToken != executionToken) {
                return
            }
            activeItemId = null
            activeJob = null
            activeExecutionToken = 0L
            // Cancelled externally (e.g. live P2P playback preempted the background preload).
            val existing = items.firstOrNull { it.id == itemId }
            if (existing != null && existing.status == PreloadStatus.Preloading) {
                replaceItemLocked(
                    existing.copy(
                        status = PreloadStatus.Paused,
                        speedBytesPerSec = 0L,
                        peers = 0,
                        seeds = 0,
                        errorMessage = null,
                        updatedAtEpochMs = clock(),
                    ),
                )
                persistLocked()
                if (!p2pDriver.isLivePlaybackActive()) {
                    pumpQueueLocked()
                }
                publishLocked()
            }
        }
    }

    private fun cancelActiveJobLocked(reason: CancelReason): Job? {
        val token = activeExecutionToken
        if (token == 0L) return null
        val job = activeJob
        cancelReasons[token] = reason
        activeItemId = null
        activeJob = null
        activeExecutionToken = 0L
        job?.cancel()
        return job
    }

    private fun replaceItemLocked(updated: PreloadItem) {
        val index = items.indexOfFirst { it.id == updated.id }
        if (index >= 0) {
            items[index] = updated
        } else {
            items.add(0, updated)
        }
    }

    private fun syncProtectedP2pHashesLocked() {
        val protectedHashes = items
            .asSequence()
            .filter { it.sourceKind == PreloadSourceKind.P2P_TORRENT }
            .mapNotNull { it.torrentInfoHash?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }
            .toSet()
        runCatching { p2pDriver.setProtectedTorrentIds(protectedHashes) }
    }

    private fun deleteDirectCacheFiles(item: PreloadItem): Long {
        if (item.sourceKind != PreloadSourceKind.DIRECT_HTTP) return 0L
        var freed = 0L
        val cacheFile = item.localCachePath?.let(::File)
        if (cacheFile != null) {
            if (cacheFile.exists()) {
                val len = cacheFile.length().coerceAtLeast(0L)
                if (runCatching { cacheFile.delete() }.getOrDefault(false)) {
                    freed += len
                }
            }
            val tailFile = tailCacheFileFor(cacheFile)
            if (tailFile.exists()) {
                val len = tailFile.length().coerceAtLeast(0L)
                if (runCatching { tailFile.delete() }.getOrDefault(false)) {
                    freed += len
                }
            }
            val tempTail = File(tailFile.parentFile, "${tailFile.name}.tmp")
            if (tempTail.exists()) {
                runCatching { tempTail.delete() }
            }
        }
        return freed
    }

    private fun persistLocked() {
        runCatching { store.saveItems(items.toList()) }
    }

    private fun publishLocked() {
        val ordered = items.sortedWith(
            compareBy<PreloadItem> { itemSortPriority(it.status) }
                .thenByDescending { it.updatedAtEpochMs },
        )
        val totalCacheBytes = ordered.sumOf { it.cacheBytesOnDisk }
        _uiState.value = PreloadUiState(
            items = ordered,
            totalCacheBytes = totalCacheBytes,
        )
    }

    private fun itemSortPriority(status: PreloadStatus): Int = when (status) {
        PreloadStatus.Preloading -> 0
        PreloadStatus.Queued -> 1
        PreloadStatus.Ready -> 2
        PreloadStatus.Paused -> 3
        PreloadStatus.Failed -> 4
    }
}

internal object DesktopPreloadManager : DesktopPreloadController {
    private val engine: DesktopPreloadEngine by lazy {
        DesktopPreloadEngine(
            store = DesktopPreloadStore(),
            preloadsDir = DesktopStorage.cacheDir.resolve("preloads").toFile().also { it.mkdirs() },
        )
    }

    override val uiState: StateFlow<PreloadUiState>
        get() = engine.uiState

    override fun ensureLoaded() = engine.ensureLoaded()
    override fun enqueuePreload(request: PreloadRequest): PreloadEnqueueResult = engine.enqueuePreload(request)
    override fun pausePreload(itemId: String) = engine.pausePreload(itemId)
    override fun resumePreload(itemId: String) = engine.resumePreload(itemId)
    override fun upgradeTargetToFull(itemId: String) = engine.upgradeTargetToFull(itemId)
    override fun removePreload(itemId: String): Long = engine.removePreload(itemId)
    override fun clearAllPreloads(): Long = engine.clearAllPreloads()
    override fun findMatchingPreload(stream: StreamItem): PreloadItem? = engine.findMatchingPreload(stream)
    override fun preparePlayback(itemId: String): PreloadPlaybackTarget? = engine.preparePlayback(itemId)
    override fun findReadyLocalFileUriForStream(stream: StreamItem): String? = engine.findReadyLocalFileUriForStream(stream)

    fun shutdownBlocking(timeoutMs: Long = 1_500L) {
        engine.shutdownBlocking(timeoutMs)
    }
}
