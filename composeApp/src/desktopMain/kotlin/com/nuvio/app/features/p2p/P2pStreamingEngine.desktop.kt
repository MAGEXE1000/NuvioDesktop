package com.nuvio.app.features.p2p

import co.touchlab.kermit.Logger
import com.nuvio.app.core.i18n.localizedP2pUnknownTorrentError
import com.nuvio.app.core.nativeopt.WindowsRustCore
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.settings.DesktopPerformanceControl
import com.nuvio.engine.NuvioEngine
import com.nuvio.engine.NuvioEngineRuntime
import com.nuvio.engine.NuvioEngineStats
import com.nuvio.engine.NuvioEventType
import com.nuvio.engine.NuvioStream
import com.nuvio.engine.NuvioStreamStats
import com.sun.management.OperatingSystemMXBean
import java.io.File
import java.lang.management.ManagementFactory
import java.net.HttpURLConnection
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val SAMPLE_INTERVAL_MS = 1_000L
private const val STATS_INTERVAL_MS = 250L
private const val CONTIGUOUS_POLL_INTERVAL_MS = 500L
private const val IDLE_ENGINE_SHUTDOWN_DELAY_MS = 300_000L
private const val PRELOAD_PROGRESS_INTERVAL_MS = 500L
private const val REUSABLE_STREAM_BUFFER_BYTES = 256 * 1024

data class P2pBackgroundPreloadProgress(
    val torrentId: String,
    val fileIndex: Int,
    val fileSizeBytes: Long,
    val targetBytes: Long,
    val downloadedBytes: Long,
    val downloadSpeedBytesPerSec: Long,
    val peers: Int,
    val seeds: Int,
    val isComplete: Boolean,
)

internal data class P2pContiguousBufferSnapshot(
    val localUrl: String,
    val fileSizeBytes: Long,
    val contiguousReadyBytes: Long,
    val verifiedFileBytes: Long,
    val deliveredBytes: Long,
    val readaheadAnchorBytes: Long,
    val readaheadVerifiedEndBytes: Long,
    val seekContiguousAnchorBytes: Long = -1L,
    val seekContiguousEndBytes: Long = -1L,
    val mpvStreamPosBytes: Long = -1L,
    val mpvCacheForwardBytes: Long = -1L,
)

actual object P2pStreamingEngine {
    private data class EngineConfigurationKey(
        val uploadEnabled: Boolean,
        val uploadLimitBytesPerSecond: Long,
        val torrentProfile: P2pTorrentProfile,
        val cacheSize: P2pCacheSize,
        val tuning: DesktopP2pTuningConfig,
    )

    private data class DetachedStream(
        val engine: NuvioEngine?,
        val streamId: String?,
    )

    private data class DetachedJobsAndStream(
        val detached: DetachedStream,
        val statsJob: Job?,
        val readaheadJob: Job?,
    )

    private val log = Logger.withTag("P2pStreamingEngine")
    private val diagnostics = Logger.withTag("NuvioP2PDiag")
    private val _state = MutableStateFlow<P2pStreamingState>(P2pStreamingState.Idle)
    actual val state: StateFlow<P2pStreamingState> = _state.asStateFlow()
    private val _cacheState = MutableStateFlow(P2pCacheUiState())
    actual val cacheState: StateFlow<P2pCacheUiState> = _cacheState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleLock = Any()
    private val startMutex = Mutex()
    private val runtime: NuvioEngineRuntime by lazy {
        NuvioEngineRuntime.load(DesktopEngineLibrary.resolve())
    }
    private var statsJob: Job? = null
    private var readaheadJob: Job? = null
    private var cleanupJob: Job? = null
    private var idleShutdownJob: Job? = null
    private var engineEventsJob: Job? = null
    private var streamGeneration = 0L
    @Volatile
    private var currentTorrentId: String? = null
    @Volatile
    private var currentStreamId: String? = null
    @Volatile
    private var engine: NuvioEngine? = null
    private var engineConfigurationKey: EngineConfigurationKey? = null
    private val knownTorrentIds = mutableSetOf<String>()

    // Live playback & SSD buffer tracking for playhead-following readahead + seekbar reporting.
    @Volatile
    private var activeLocalUrl: String? = null
    @Volatile
    private var activeFileSizeBytes: Long = 0L
    @Volatile
    private var activeContiguousReadyBytes: Long = 0L
    @Volatile
    private var activeVerifiedFileBytes: Long = 0L
    @Volatile
    private var activeDeliveredBytes: Long = 0L
    @Volatile
    private var activePlaybackPositionMs: Long = 0L
    @Volatile
    private var activePlaybackDurationMs: Long = 0L
    @Volatile
    private var activePlaybackBuffering: Boolean = false
    @Volatile
    private var activeMpvBufferedAheadMs: Long = 0L
    @Volatile
    private var activeMpvStreamPosBytes: Long = -1L
    @Volatile
    private var activeMpvCacheForwardBytes: Long = -1L
    @Volatile
    private var activeSeekRevision: Long = 0L
    @Volatile
    private var activeReadaheadAnchorBytes: Long = -1L
    @Volatile
    private var activeReadaheadVerifiedEndBytes: Long = -1L
    @Volatile
    private var activeReadaheadCursorBytes: Long = -1L
    @Volatile
    private var activeSeekContiguousAnchorBytes: Long = -1L
    @Volatile
    private var activeSeekContiguousEndBytes: Long = -1L
    @Volatile
    private var contiguousEndpointUnsupported: Boolean = false
    private val activeReadaheadConnection = AtomicReference<HttpURLConnection?>(null)

    // Background preload coordination (@preload-manager).
    @Volatile
    private var protectedPreloadTorrentIds: Set<String> = emptySet()
    @Volatile
    private var activePreloadJob: Job? = null
    @Volatile
    private var activePreloadStreamId: String? = null
    @Volatile
    private var activePreloadEngine: NuvioEngine? = null
    private val activePreloadConnection = AtomicReference<HttpURLConnection?>(null)

    init {
        Runtime.getRuntime().addShutdownHook(
            Thread({ runCatching { engine?.close() } }, "nuvio-engine-shutdown"),
        )
    }

    fun setProtectedPreloadTorrentIds(torrentIds: Set<String>) {
        protectedPreloadTorrentIds = torrentIds
            .asSequence()
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter(String::isNotEmpty)
            .toSet()
    }

    internal fun activeBufferSnapshotFor(localUrl: String?): P2pContiguousBufferSnapshot? {
        val url = localUrl ?: return null
        if (url != activeLocalUrl) return null
        val fileSize = activeFileSizeBytes
        if (fileSize <= 0L) return null
        return P2pContiguousBufferSnapshot(
            localUrl = url,
            fileSizeBytes = fileSize,
            contiguousReadyBytes = activeContiguousReadyBytes,
            verifiedFileBytes = activeVerifiedFileBytes,
            deliveredBytes = activeDeliveredBytes,
            readaheadAnchorBytes = activeReadaheadAnchorBytes,
            readaheadVerifiedEndBytes = activeReadaheadVerifiedEndBytes,
            seekContiguousAnchorBytes = activeSeekContiguousAnchorBytes,
            seekContiguousEndBytes = activeSeekContiguousEndBytes,
            mpvStreamPosBytes = activeMpvStreamPosBytes,
            mpvCacheForwardBytes = activeMpvCacheForwardBytes,
        )
    }

    internal fun reportActivePlaybackState(
        localUrl: String?,
        positionMs: Long,
        durationMs: Long,
        isBuffering: Boolean,
        mpvBufferedAheadMs: Long = 0L,
        mpvStreamPosBytes: Long = -1L,
        mpvCacheForwardBytes: Long = -1L,
    ) {
        if (localUrl == null || localUrl != activeLocalUrl) return
        activePlaybackPositionMs = positionMs.coerceAtLeast(0L)
        if (durationMs > 0L) {
            activePlaybackDurationMs = durationMs
        }
        activePlaybackBuffering = isBuffering
        val safeMpvAheadMs = mpvBufferedAheadMs.coerceAtLeast(0L)
        activeMpvBufferedAheadMs = safeMpvAheadMs
        if (mpvStreamPosBytes >= 0L) {
            activeMpvStreamPosBytes = mpvStreamPosBytes
        }
        if (mpvCacheForwardBytes >= 0L) {
            activeMpvCacheForwardBytes = mpvCacheForwardBytes
        }
        if (shouldYieldBackgroundReadahead(
                isBuffering = isBuffering,
                mpvBufferedAheadMs = safeMpvAheadMs,
            )
        ) {
            activeReadaheadConnection.getAndSet(null)?.let { conn ->
                runCatching { conn.disconnect() }
            }
        }
    }

    internal fun notifyActivePlaybackSeek(
        localUrl: String?,
        targetPositionMs: Long,
        durationMs: Long,
    ) {
        if (localUrl == null || localUrl != activeLocalUrl) return
        val safeTarget = targetPositionMs.coerceAtLeast(0L)
        activePlaybackPositionMs = safeTarget
        activeMpvBufferedAheadMs = 0L
        activeMpvStreamPosBytes = -1L
        activeMpvCacheForwardBytes = -1L
        if (durationMs > 0L) {
            activePlaybackDurationMs = durationMs
        }
        activeSeekRevision += 1L
        activeReadaheadAnchorBytes = -1L
        activeReadaheadVerifiedEndBytes = -1L
        activeReadaheadCursorBytes = -1L
        activeSeekContiguousAnchorBytes = -1L
        activeSeekContiguousEndBytes = -1L
        // Always disconnect any background readahead immediately on seek so 100% of peer bandwidth
        // rushes to libmpv's new seek target.
        activeReadaheadConnection.getAndSet(null)?.let { conn ->
            runCatching { conn.disconnect() }
        }
    }

    suspend fun runBackgroundPreload(
        request: P2pStreamRequest,
        targetPercent: Int,
        onProgress: (P2pBackgroundPreloadProgress) -> Unit,
    ): P2pBackgroundPreloadProgress = withContext(Dispatchers.IO) {
        val clampedPercent = targetPercent.coerceIn(1, 100)
        val myJob = currentCoroutineContext()[Job]
        cancelIdleShutdownTimer()

        var resolvedEngine: NuvioEngine? = null
        var preparedStream: NuvioStream? = null
        try {
            val (activeEngine, stream) = startMutex.withLock {
                if (currentStreamId != null ||
                    _state.value is P2pStreamingState.Connecting ||
                    _state.value is P2pStreamingState.Streaming
                ) {
                    throw CancellationException("Live playback is active")
                }
                synchronized(lifecycleLock) {
                    activePreloadJob = myJob
                }
                val eng = ensureEngine()
                val magnetUri = buildP2pMagnetUri(request.infoHash, (DEFAULT_TRACKERS + request.trackers).distinct())
                val (_, prepared) = prepareTorrentStreamWithRetry(eng, request, magnetUri)
                synchronized(lifecycleLock) {
                    activePreloadEngine = eng
                    activePreloadStreamId = prepared.id
                }
                eng to prepared
            }
            resolvedEngine = activeEngine
            preparedStream = stream

            val fileSize = stream.fileSize.coerceAtLeast(0L)
            val targetBytes = computePreloadTargetBytes(fileSize, clampedPercent)
            val initialRoute = runCatching { activeEngine.currentStreamStats(stream.id) }.getOrNull()
            var cursorBytes = (initialRoute?.contiguousReadyBytes ?: 0L).coerceIn(0L, targetBytes)
            val publishedCursorBytes = AtomicLong(cursorBytes)

            fun buildProgress(downloaded: Long, complete: Boolean): P2pBackgroundPreloadProgress {
                val agg = activeEngine.stats.value
                return P2pBackgroundPreloadProgress(
                    torrentId = stream.torrentId,
                    fileIndex = stream.fileIndex,
                    fileSizeBytes = fileSize,
                    targetBytes = targetBytes,
                    downloadedBytes = downloaded.coerceIn(0L, targetBytes),
                    downloadSpeedBytesPerSec = agg.downloadRateBytesPerSecond,
                    peers = agg.connectedPeers,
                    seeds = agg.connectedSeeds,
                    isComplete = complete,
                )
            }

            onProgress(buildProgress(cursorBytes, targetBytes == 0L || cursorBytes >= targetBytes))

            val buffer = ByteArray(REUSABLE_STREAM_BUFFER_BYTES)
            val lastProgressAtMs = AtomicLong(nowMs())
            var stalledRetries = 0
            // Publish live peers/seeds/speed & contiguous progress even while input.read() blocks
            // waiting on Piece 0 or a piece verification boundary.
            val tickerJob = launch {
                while (isActive) {
                    delay(PRELOAD_PROGRESS_INTERVAL_MS)
                    if (currentStreamId != null || _state.value is P2pStreamingState.Connecting) break
                    val now = nowMs()
                    if (now - lastProgressAtMs.get() >= PRELOAD_PROGRESS_INTERVAL_MS) {
                        val routeNow = runCatching { activeEngine.currentStreamStats(stream.id) }.getOrNull()
                        val contig = (routeNow?.contiguousReadyBytes ?: 0L).coerceIn(0L, targetBytes)
                        val bestBytes = publishedCursorBytes.accumulateAndGet(contig, ::maxOf)
                        lastProgressAtMs.set(now)
                        onProgress(buildProgress(bestBytes, complete = false))
                    }
                }
            }
            try {
            while (cursorBytes < targetBytes) {
                ensureActive()
                if (currentStreamId != null || _state.value is P2pStreamingState.Connecting) {
                    throw CancellationException("Preempted by active playback")
                }
                val liveRoute = runCatching { activeEngine.currentStreamStats(stream.id) }.getOrNull()
                val contiguousNow = (liveRoute?.contiguousReadyBytes ?: 0L).coerceIn(0L, targetBytes)
                if (contiguousNow > cursorBytes) {
                    cursorBytes = contiguousNow
                    publishedCursorBytes.accumulateAndGet(cursorBytes, ::maxOf)
                    if (cursorBytes >= targetBytes) break
                }
                // Stream one continuous Range up to targetBytes instead of chopping into 8 MiB
                // requests so nuvio_engine never resets piece deadlines or tears down DemandGuard mid-run.
                val requestStart = cursorBytes
                var pulled = 0L
                try {
                    pulled = fetchLoopbackRange(
                        streamUrl = stream.url,
                        range = requestStart until targetBytes,
                        buffer = buffer,
                        connectionSlot = activePreloadConnection,
                        readTimeoutMs = 60_000,
                        shouldContinue = {
                            isActive &&
                                currentStreamId == null &&
                                _state.value !is P2pStreamingState.Connecting
                        },
                        onBytesRead = { bytesRead ->
                            val now = nowMs()
                            val updated = (requestStart + bytesRead).coerceAtMost(targetBytes)
                            val bestBytes = publishedCursorBytes.accumulateAndGet(updated, ::maxOf)
                            if (now - lastProgressAtMs.get() >= PRELOAD_PROGRESS_INTERVAL_MS) {
                                lastProgressAtMs.set(now)
                                cursorBytes = maxOf(cursorBytes, bestBytes)
                                onProgress(buildProgress(bestBytes, complete = false))
                            }
                        },
                    )
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    ensureActive()
                    if (currentStreamId != null || _state.value is P2pStreamingState.Connecting) {
                        throw CancellationException("Preempted by active playback")
                    }
                    val postErrorRoute = runCatching { activeEngine.currentStreamStats(stream.id) }.getOrNull()
                    val advanced = maxOf(cursorBytes, (postErrorRoute?.contiguousReadyBytes ?: 0L).coerceIn(0L, targetBytes))
                    if (advanced > cursorBytes) {
                        cursorBytes = advanced
                        publishedCursorBytes.accumulateAndGet(cursorBytes, ::maxOf)
                        stalledRetries = 0
                        lastProgressAtMs.set(nowMs())
                        onProgress(buildProgress(cursorBytes, complete = false))
                        continue
                    }
                    stalledRetries += 1
                    if (stalledRetries > 5) throw error
                    delay(1_000L)
                    continue
                }
                if (pulled > 0L) {
                    cursorBytes = maxOf(cursorBytes, (requestStart + pulled).coerceAtMost(targetBytes))
                    publishedCursorBytes.accumulateAndGet(cursorBytes, ::maxOf)
                    stalledRetries = 0
                    lastProgressAtMs.set(nowMs())
                    onProgress(buildProgress(cursorBytes, complete = false))
                } else {
                    ensureActive()
                    if (currentStreamId != null || _state.value is P2pStreamingState.Connecting) {
                        throw CancellationException("Preempted by active playback")
                    }
                    stalledRetries += 1
                    if (stalledRetries > 3) {
                        throw IllegalStateException("Background preload stream closed before reaching target")
                    }
                    delay(1_000L)
                }
            }
            } finally {
                tickerJob.cancel()
            }

            // For partial preloads (<100%), also fetch the EOF tail (MKV Cues / MP4 moov) so
            // instant playback does not stall probing container seek metadata.
            if (clampedPercent < 100) {
                val tailRange = buildEofTailPrefetchRange(fileSize)
                if (tailRange != null && tailRange.first >= targetBytes) {
                    try {
                        fetchLoopbackRange(
                            streamUrl = stream.url,
                            range = tailRange,
                            buffer = buffer,
                            connectionSlot = activePreloadConnection,
                            readTimeoutMs = 25_000,
                            shouldContinue = {
                                isActive &&
                                    currentStreamId == null &&
                                    _state.value !is P2pStreamingState.Connecting
                            },
                        )
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        log.d(error) { "Background preload EOF tail prefetch skipped" }
                    }
                }
            }

            val finalProgress = buildProgress(targetBytes, complete = true)
            onProgress(finalProgress)
            finalProgress
        } finally {
            withContext(NonCancellable) {
                activePreloadConnection.getAndSet(null)?.let { conn ->
                    runCatching { conn.disconnect() }
                }
                val streamToStop = preparedStream?.id
                if (streamToStop != null) {
                    stopPreparedStream(resolvedEngine, streamToStop)
                }
                synchronized(lifecycleLock) {
                    if (activePreloadJob === myJob) {
                        activePreloadJob = null
                    }
                    if (activePreloadStreamId == streamToStop) {
                        activePreloadStreamId = null
                        activePreloadEngine = null
                    }
                }
                if (currentStreamId == null &&
                    _state.value !is P2pStreamingState.Connecting &&
                    _state.value !is P2pStreamingState.Streaming
                ) {
                    scheduleIdleShutdownTimer()
                }
            }
        }
    }

    suspend fun removePreloadedTorrent(infoHash: String): Long = withContext(Dispatchers.IO) {
        val canonicalHash = runCatching { canonicalP2pInfoHash(infoHash) }
            .getOrElse { infoHash.trim().lowercase(Locale.ROOT) }
        if (canonicalHash.isBlank()) return@withContext 0L

        protectedPreloadTorrentIds = protectedPreloadTorrentIds - canonicalHash
        startMutex.withLock {
            if (currentTorrentId?.equals(canonicalHash, ignoreCase = true) == true) {
                return@withLock 0L
            }
            val activeEngine = engine
            if (activeEngine != null && canonicalHash in knownTorrentIds) {
                runCatching { activeEngine.removeTorrent(canonicalHash) }
                knownTorrentIds.remove(canonicalHash)
            }
            val payloadRoot = File(DesktopStorage.cacheDir.toFile(), "nuvio-engine/payload")
            val targetDir = File(payloadRoot, canonicalHash).takeIf(File::exists)
                ?: payloadRoot.listFiles()?.firstOrNull { dir ->
                    dir.isDirectory && dir.name.equals(canonicalHash, ignoreCase = true)
                }
                ?: return@withLock 0L
            val allocatedBytes = desktopAllocatedDirectoryBytes(targetDir)
            if (targetDir.deleteRecursively()) {
                allocatedBytes
            } else {
                0L
            }
        }
    }

    private suspend fun preemptBackgroundPreload() {
        val preloadJob = synchronized(lifecycleLock) { activePreloadJob }
        activePreloadConnection.getAndSet(null)?.let { conn ->
            runCatching { conn.disconnect() }
        }
        if (preloadJob != null) {
            preloadJob.cancel(CancellationException("Preempted by active playback"))
            withTimeoutOrNull(1_500L) {
                runCatching { preloadJob.join() }
            }
        }
        val leftover = synchronized(lifecycleLock) {
            val sid = activePreloadStreamId
            val eng = activePreloadEngine
            activePreloadStreamId = null
            activePreloadEngine = null
            eng to sid
        }
        leftover.second?.let { sid ->
            withContext(NonCancellable) {
                stopPreparedStream(leftover.first, sid)
            }
        }
    }

    private suspend fun prepareTorrentStreamWithRetry(
        resolvedEngine: NuvioEngine,
        request: P2pStreamRequest,
        magnetUri: String,
    ): Pair<String, NuvioStream> {
        val canonicalHash = canonicalP2pInfoHash(request.infoHash)
        val reusedTorrent = canonicalHash in knownTorrentIds
        val torrentId = if (reusedTorrent) {
            canonicalHash
        } else {
            resolvedEngine.addMagnet(magnetUri).also { knownTorrentIds += it }
        }
        return try {
            val stream = resolvedEngine.prepareStream(
                torrentId = torrentId,
                fileIndex = request.fileIdx,
                filenameHint = request.filename,
            )
            torrentId to stream
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            if (!reusedTorrent) throw error
            // Stale torrent entry in knownTorrentIds (e.g. reclaimed/evicted) — re-add magnet and retry once.
            knownTorrentIds.remove(canonicalHash)
            val freshTorrentId = resolvedEngine.addMagnet(magnetUri).also { knownTorrentIds += it }
            val stream = resolvedEngine.prepareStream(
                torrentId = freshTorrentId,
                fileIndex = request.fileIdx,
                filenameHint = request.filename,
            )
            freshTorrentId to stream
        }
    }

    actual suspend fun startStream(request: P2pStreamRequest): String = withContext(Dispatchers.IO) {
        preemptBackgroundPreload()
        startMutex.withLock { startStreamLocked(request) }
    }

    suspend fun prewarmTorrent(request: P2pStreamRequest): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            startMutex.withLock {
                val canonicalHash = canonicalP2pInfoHash(request.infoHash)
                if (canonicalHash in knownTorrentIds) {
                    // Season-pack next episode shares the same infoHash: torrent metadata & peers
                    // are already warm in the active engine.
                    return@withLock true
                }
                val activeEngine = ensureEngine()
                val magnetUri = buildP2pMagnetUri(request.infoHash, (DEFAULT_TRACKERS + request.trackers).distinct())
                val torrentId = activeEngine.addMagnet(magnetUri)
                knownTorrentIds += torrentId
                log.i { "Pre-warmed next-episode torrent=${diagnosticId(torrentId)}" }
                true
            }
        }.getOrDefault(false)
    }

    fun invalidateEngineIfIdle() {
        scope.launch {
            runCatching {
                startMutex.withLock {
                    val preloadActive = synchronized(lifecycleLock) { activePreloadJob?.isActive == true }
                    if (currentStreamId != null ||
                        preloadActive ||
                        _state.value is P2pStreamingState.Connecting ||
                        _state.value is P2pStreamingState.Streaming
                    ) {
                        return@withLock
                    }
                    val stateDirectory = DesktopStorage.rootDir.resolve("nuvio-engine/state").toFile()
                    val tuning = DesktopPerformanceControl.uiState.value.p2pTuning.toEngineTuningConfig()
                    runCatching { writeDesktopEngineTuningFile(stateDirectory, tuning) }
                    if (engine != null) {
                        closeEngine(engine)
                    }
                }
            }
        }
    }

    fun warmUpEngineAsync() {
        scope.launch {
            runCatching {
                P2pSettingsRepository.ensureLoaded()
                if (!P2pSettingsRepository.uiState.value.p2pEnabled) return@runCatching
                startMutex.withLock {
                    if (engine == null) {
                        ensureEngine()
                    }
                    val preloadActive = synchronized(lifecycleLock) { activePreloadJob?.isActive == true }
                    if (currentStreamId == null &&
                        !preloadActive &&
                        _state.value !is P2pStreamingState.Connecting &&
                        _state.value !is P2pStreamingState.Streaming
                    ) {
                        scheduleIdleShutdownTimer()
                    }
                }
            }
        }
    }

    actual suspend fun clearCache(): P2pCacheClearResult = withContext(Dispatchers.IO) {
        startMutex.withLock {
            val preloadActive = synchronized(lifecycleLock) { activePreloadJob?.isActive == true }
            check(!preloadActive &&
                _state.value !is P2pStreamingState.Streaming &&
                _state.value !is P2pStreamingState.Connecting) {
                "Torrent cache cannot be cleared during active playback or preload"
            }
            _cacheState.value = _cacheState.value.copy(isClearing = true)
            try {
                val activeEngine = ensureEngine()
                val before = activeEngine.stats.value
                activeEngine.reclaimDiskCache(0L)
                delay(SAMPLE_INTERVAL_MS + 100L)
                val after = activeEngine.stats.value
                updateCacheState(after.diskCacheUsedBytes, after.diskCacheProtectedBytes)
                P2pCacheClearResult(
                    reclaimedBytes = (after.diskCacheReclaimedBytes - before.diskCacheReclaimedBytes)
                        .coerceAtLeast(0L),
                    remainingBytes = after.diskCacheUsedBytes,
                    protectedBytes = after.diskCacheProtectedBytes,
                )
            } finally {
                _cacheState.value = _cacheState.value.copy(isClearing = false)
            }
        }
    }

    actual fun stopStream() {
        scheduleStop(shutdownEngine = false)
    }

    actual fun shutdown() {
        // Keep the libtorrent engine & DHT warm for the idle window (60s) when exiting the player
        // so switching episodes or choosing another stream doesn't cold-start DHT/peers or kill
        // active background preloads. Full app exit uses shutdownBlocking().
        scheduleStop(shutdownEngine = false)
    }

    fun shutdownBlocking(timeoutMs: Long = 1_500L) {
        runBlocking {
            withTimeoutOrNull(minOf(timeoutMs, 800L)) {
                runCatching { preemptBackgroundPreload() }
            }
        }
        scheduleStop(shutdownEngine = true)
        val pendingCleanup = cleanupJob ?: return
        runBlocking {
            withTimeoutOrNull(timeoutMs) {
                runCatching { pendingCleanup.join() }
            }
        }
    }

    private suspend fun startStreamLocked(request: P2pStreamRequest): String {
        cancelIdleShutdownTimer()
        val startedAtMs = nowMs()
        val phase = AtomicReference("stop_previous")
        diagnostics.i {
            "start phase=accepted hash=${diagnosticId(request.infoHash)} fileIndex=${request.fileIdx ?: -1} " +
                "filenameHint=${!request.filename.isNullOrBlank()} requestTrackers=${request.trackers.size}"
        }
        stopStreamNow(shutdownEngine = false)
        val generation = beginStreamGeneration()

        var activeEngine: NuvioEngine? = null
        var preparedStream: NuvioStream? = null
        var attached = false
        var startupStatsJob: Job? = null
        return try {
            phase.set("ensure_engine")
            val magnetUri = buildP2pMagnetUri(request.infoHash, (DEFAULT_TRACKERS + request.trackers).distinct())
            val resolvedEngine = ensureEngine()
            activeEngine = resolvedEngine
            val payloadDownloadBaseline = resolvedEngine.stats.value.totalPayloadDownloadBytes
            ensureCurrentGeneration(generation)
            startupStatsJob = startStartupStatsPolling(resolvedEngine, generation, phase)

            phase.set("prepare_stream")
            val canonicalHash = canonicalP2pInfoHash(request.infoHash)
            val reusedTorrent = canonicalHash in knownTorrentIds
            val (torrentId, stream) = prepareTorrentStreamWithRetry(resolvedEngine, request, magnetUri)
            preparedStream = stream
            logPhase(
                startedAtMs,
                phase.get(),
                "torrent=${diagnosticId(torrentId)} cached=$reusedTorrent " +
                    "stream=${diagnosticId(stream.id)} selectedFile=${stream.fileIndex} fileBytes=${stream.fileSize}",
            )
            currentCoroutineContext().ensureActive()

            phase.set("attach_route")
            if (!attachStreamIfCurrent(generation, torrentId, stream)) {
                withContext(NonCancellable) { stopPreparedStream(resolvedEngine, stream.id) }
                preparedStream = null
                throw CancellationException("P2P stream start was cancelled")
            }
            attached = true

            startStatsPolling(resolvedEngine, stream, generation, payloadDownloadBaseline)
            val initialRoute = runCatching { resolvedEngine.currentStreamStats(stream.id) }.getOrNull()
            if (initialRoute != null) {
                activeContiguousReadyBytes = initialRoute.contiguousReadyBytes
                activeVerifiedFileBytes = initialRoute.verifiedFileBytes
                activeDeliveredBytes = initialRoute.deliveredBytes
            }
            val initial = resolvedEngine.stats.value
            val published = publishStreamingIfCurrent(
                generation = generation,
                state = P2pStreamingState.Streaming(
                    localUrl = stream.url,
                    downloadSpeed = initial.downloadRateBytesPerSecond,
                    uploadSpeed = initial.uploadRateBytesPerSecond,
                    peers = initial.connectedPeers,
                    seeds = initial.connectedSeeds,
                    bufferProgress = initialRoute?.bufferProgress ?: 0f,
                    totalProgress = initialRoute?.fileProgress ?: 0f,
                    downloadedBytes = (initial.totalPayloadDownloadBytes - payloadDownloadBaseline)
                        .coerceAtLeast(0L),
                    verifiedBytes = initialRoute?.verifiedFileBytes ?: 0L,
                    deliveredBytes = initialRoute?.deliveredBytes ?: 0L,
                ),
            )
            if (!published) {
                throw CancellationException("P2P stream start was cancelled")
            }
            startContinuousReadahead(resolvedEngine, stream, generation)
            logPhase(startedAtMs, "route_ready", "generation=$generation")
            stream.url
        } catch (cancellation: CancellationException) {
            diagnostics.w { "start phase=${phase.get()} cancelled elapsedMs=${elapsedSince(startedAtMs)}" }
            withContext(NonCancellable) {
                cleanupFailedStart(generation, activeEngine, preparedStream, attached, P2pStreamingState.Idle)
            }
            throw cancellation
        } catch (error: Exception) {
            diagnostics.e(error) {
                "start phase=${phase.get()} failed elapsedMs=${elapsedSince(startedAtMs)} " +
                    "error=${diagnosticMessage(error.message)}"
            }
            val terminalState = P2pStreamingState.Error(error.message ?: localizedP2pUnknownTorrentError())
            withContext(NonCancellable) {
                cleanupFailedStart(generation, activeEngine, preparedStream, attached, terminalState)
            }
            throw error
        } finally {
            startupStatsJob?.cancel()
        }
    }

    private fun scheduleStop(shutdownEngine: Boolean) {
        cancelIdleShutdownTimer()
        val detached = detachActiveStream()
        val previousCleanup = cleanupJob
        cleanupJob = scope.launch {
            previousCleanup?.join()
            cleanupDetachedStream(detached, shutdownEngine)
        }
        if (!shutdownEngine) {
            scheduleIdleShutdownTimer()
        }
    }

    private fun cancelIdleShutdownTimer() {
        val job = synchronized(lifecycleLock) {
            idleShutdownJob.also { idleShutdownJob = null }
        }
        job?.cancel()
    }

    private fun scheduleIdleShutdownTimer() {
        val previous = synchronized(lifecycleLock) {
            idleShutdownJob.also { idleShutdownJob = null }
        }
        previous?.cancel()
        val launched = scope.launch {
            delay(IDLE_ENGINE_SHUTDOWN_DELAY_MS)
            startMutex.withLock {
                val preloadActive = synchronized(lifecycleLock) { activePreloadJob?.isActive == true }
                if (currentStreamId == null &&
                    !preloadActive &&
                    engine != null &&
                    _state.value !is P2pStreamingState.Connecting &&
                    _state.value !is P2pStreamingState.Streaming
                ) {
                    val settings = P2pSettingsRepository.uiState.value
                    val maxAgeMs = DesktopPerformanceControl.uiState.value.cacheMaxAge.ageMs
                    val protectedIds = protectedPreloadTorrentIds
                    if (protectedIds.isEmpty()) {
                        runCatching { engine?.reclaimDiskCache(settings.cacheSize.bytes) }
                    }
                    closeEngine(engine)
                    runCatching {
                        pruneDesktopP2pAndDemuxerCaches(
                            cacheDirectory = DesktopStorage.cacheDir.toFile(),
                            maxPayloadBytes = settings.cacheSize.bytes,
                            protectedTorrentId = null,
                            stalePayloadMaxAgeMs = maxAgeMs,
                            protectedTorrentIds = protectedIds,
                        )
                    }
                    WindowsRustCore.trimWorkingSet()
                }
            }
        }
        synchronized(lifecycleLock) {
            idleShutdownJob = launched
        }
    }

    fun pruneIdleCachesNow() {
        scope.launch {
            startMutex.withLock {
                val preloadActive = synchronized(lifecycleLock) { activePreloadJob?.isActive == true }
                if (currentStreamId != null ||
                    preloadActive ||
                    _state.value is P2pStreamingState.Connecting ||
                    _state.value is P2pStreamingState.Streaming
                ) {
                    return@withLock
                }
                P2pSettingsRepository.ensureLoaded()
                val settings = P2pSettingsRepository.uiState.value
                val maxAgeMs = DesktopPerformanceControl.uiState.value.cacheMaxAge.ageMs
                val result = pruneDesktopP2pAndDemuxerCaches(
                    cacheDirectory = DesktopStorage.cacheDir.toFile(),
                    maxPayloadBytes = settings.cacheSize.bytes,
                    protectedTorrentId = currentTorrentId,
                    stalePayloadMaxAgeMs = maxAgeMs,
                    protectedTorrentIds = protectedPreloadTorrentIds,
                )
                if (result.removedPayloadDirs > 0 || result.removedDemuxerFiles > 0) {
                    log.i {
                        "Pruned desktop P2P cache: payloadDirs=${result.removedPayloadDirs} " +
                            "demuxerFiles=${result.removedDemuxerFiles} freedMb=${result.freedBytes / (1024 * 1024)}"
                    }
                }
            }
        }
    }

    private suspend fun stopStreamNow(shutdownEngine: Boolean) {
        cleanupJob?.join()
        cleanupDetachedStream(detachActiveStream(), shutdownEngine)
    }

    private fun clearActiveBufferTrackingLocked() {
        activeLocalUrl = null
        activeFileSizeBytes = 0L
        activeContiguousReadyBytes = 0L
        activeVerifiedFileBytes = 0L
        activeDeliveredBytes = 0L
        activePlaybackPositionMs = 0L
        activePlaybackDurationMs = 0L
        activePlaybackBuffering = false
        activeReadaheadAnchorBytes = -1L
        activeReadaheadVerifiedEndBytes = -1L
        activeReadaheadCursorBytes = -1L
        activeSeekContiguousAnchorBytes = -1L
        activeSeekContiguousEndBytes = -1L
        activeMpvBufferedAheadMs = 0L
        activeMpvStreamPosBytes = -1L
        activeMpvCacheForwardBytes = -1L
    }

    private fun detachActiveStream(): DetachedStream {
        val state = synchronized(lifecycleLock) {
            streamGeneration += 1
            val value = DetachedStream(engine = engine, streamId = currentStreamId)
            val sJob = statsJob
            val rJob = readaheadJob
            currentTorrentId = null
            currentStreamId = null
            statsJob = null
            readaheadJob = null
            clearActiveBufferTrackingLocked()
            _state.value = P2pStreamingState.Idle
            DetachedJobsAndStream(value, sJob, rJob)
        }
        activeReadaheadConnection.getAndSet(null)?.let { conn ->
            runCatching { conn.disconnect() }
        }
        state.statsJob?.cancel()
        state.readaheadJob?.cancel()
        return state.detached
    }

    private fun detachGenerationIfCurrent(
        generation: Long,
        terminalState: P2pStreamingState,
    ): DetachedStream? {
        val state = synchronized(lifecycleLock) {
            if (streamGeneration != generation) return@synchronized null
            streamGeneration += 1
            val value = DetachedStream(engine = engine, streamId = currentStreamId)
            val sJob = statsJob
            val rJob = readaheadJob
            currentTorrentId = null
            currentStreamId = null
            statsJob = null
            readaheadJob = null
            clearActiveBufferTrackingLocked()
            _state.value = terminalState
            DetachedJobsAndStream(value, sJob, rJob)
        } ?: return null
        activeReadaheadConnection.getAndSet(null)?.let { conn ->
            runCatching { conn.disconnect() }
        }
        state.statsJob?.cancel()
        state.readaheadJob?.cancel()
        return state.detached
    }

    private suspend fun cleanupDetachedStream(detached: DetachedStream, shutdownEngine: Boolean) {
        detached.streamId?.let { streamId -> stopPreparedStream(detached.engine, streamId) }
        if (shutdownEngine) {
            closeEngine(detached.engine)
            P2pSettingsRepository.ensureLoaded()
            val maxAgeMs = DesktopPerformanceControl.uiState.value.cacheMaxAge.ageMs
            runCatching {
                pruneDesktopP2pAndDemuxerCaches(
                    cacheDirectory = DesktopStorage.cacheDir.toFile(),
                    maxPayloadBytes = P2pSettingsRepository.uiState.value.cacheSize.bytes,
                    protectedTorrentId = null,
                    stalePayloadMaxAgeMs = maxAgeMs,
                    protectedTorrentIds = protectedPreloadTorrentIds,
                )
            }
        } else if (detached.streamId != null) {
            // Reclaim cold pages immediately after stopping playback while keeping DHT warm.
            runCatching { WindowsRustCore.trimWorkingSet() }
        }
    }

    private suspend fun cleanupFailedStart(
        generation: Long,
        activeEngine: NuvioEngine?,
        preparedStream: NuvioStream?,
        attached: Boolean,
        terminalState: P2pStreamingState,
    ) {
        if (attached) {
            detachGenerationIfCurrent(generation, terminalState)?.let { detached ->
                cleanupDetachedStream(detached, shutdownEngine = false)
            }
        } else {
            preparedStream?.let { stream -> stopPreparedStream(activeEngine, stream.id) }
            detachGenerationIfCurrent(generation, terminalState)
        }
    }

    private suspend fun stopPreparedStream(activeEngine: NuvioEngine?, streamId: String) {
        try {
            activeEngine?.stopStream(streamId)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            log.w(error) { "Error stopping Nuvio Engine stream route" }
        }
    }

    private suspend fun ensureEngine(): NuvioEngine {
        P2pSettingsRepository.ensureLoaded()
        val settings = P2pSettingsRepository.uiState.value
        val perfState = DesktopPerformanceControl.uiState.value
        val uploadCapBytes = perfState.uploadCap.bytesPerSecond
        val tuningConfig = perfState.p2pTuning.toEngineTuningConfig()
        val effectiveTorrentProfile = perfState.p2pTuning.fallbackTorrentProfile
        val configurationKey = EngineConfigurationKey(
            uploadEnabled = settings.enableUpload,
            uploadLimitBytesPerSecond = uploadCapBytes,
            torrentProfile = effectiveTorrentProfile,
            cacheSize = settings.cacheSize,
            tuning = tuningConfig,
        )
        engine?.takeIf { engineConfigurationKey == configurationKey }?.let { return it }

        closeEngine(engine)
        currentCoroutineContext().ensureActive()
        removeLegacyTorrServerData()
        val stateDirectory = DesktopStorage.rootDir.resolve("nuvio-engine/state").toFile()
        val cacheDirectory = DesktopStorage.cacheDir.resolve("nuvio-engine").toFile()
        check(stateDirectory.mkdirs() || stateDirectory.isDirectory) {
            "Could not create the Nuvio Engine state directory"
        }
        check(cacheDirectory.mkdirs() || cacheDirectory.isDirectory) {
            "Could not create the Nuvio Engine cache directory"
        }
        migrateNestedPayloadDirectory(cacheDirectory)
        writeDesktopEngineTuningFile(stateDirectory, configurationKey.tuning)
        contiguousEndpointUnsupported = false
        val activeRuntime = try {
            runtime
        } catch (error: LinkageError) {
            log.e(error) { "Nuvio Engine native library unavailable" }
            throw P2pStreamingException("The torrent engine library could not be loaded")
        }
        return activeRuntime.create(
            buildNuvioEngineConfig(
                stateDirectory = stateDirectory,
                cacheDirectory = cacheDirectory,
                uploadEnabled = configurationKey.uploadEnabled,
                torrentProfile = configurationKey.torrentProfile,
                cacheSize = configurationKey.cacheSize,
                memoryStorageCapacityBytes = memoryStorageCapacityBytes(),
                uploadLimitBytesPerSecond = configurationKey.uploadLimitBytesPerSecond,
            ),
        ).also { created ->
            engine = created
            engineConfigurationKey = configurationKey
            observeEngineEvents(created)
            log.i {
                "Using Nuvio Engine ${activeRuntime.version} (${activeRuntime.protocolBackendVersion}) " +
                    "profile=${perfState.p2pTuning.speedProfile.name} peers=${tuningConfig.connectionsLimit} " +
                    "reqq=${tuningConfig.maxOutRequestQueue} utp=${tuningConfig.enableOutgoingUtp} " +
                    "readaheadMaxMb=${tuningConfig.readaheadMaxBytes / (1024L * 1024L)}"
            }
        }
    }

    private fun memoryStorageCapacityBytes(): Long {
        val totalMemoryBytes = (ManagementFactory.getOperatingSystemMXBean() as? OperatingSystemMXBean)
            ?.totalMemorySize
            ?: 0L
        return desktopP2pMemoryStorageCapacityBytes(totalMemoryBytes)
    }

    private suspend fun closeEngine(target: NuvioEngine?) {
        if (target == null) return
        if (engine === target) {
            engineEventsJob?.cancel()
            engineEventsJob = null
            engine = null
            engineConfigurationKey = null
            knownTorrentIds.clear()
        }
        withContext(NonCancellable) {
            try {
                target.shutdown()
            } catch (error: Exception) {
                log.w(error) { "Error shutting down Nuvio Engine" }
            }
        }
    }

    private fun removeLegacyTorrServerData() {
        val legacyDirectory = DesktopStorage.rootDir.resolve("torrserver").toFile()
        if (legacyDirectory.exists()) {
            runCatching { legacyDirectory.deleteRecursively() }
        }
    }

    private fun observeEngineEvents(activeEngine: NuvioEngine) {
        engineEventsJob?.cancel()
        engineEventsJob = scope.launch {
            launch {
                activeEngine.stats.collect { stats ->
                    if (engine === activeEngine) {
                        updateCacheState(stats.diskCacheUsedBytes, stats.diskCacheProtectedBytes)
                    }
                }
            }
            activeEngine.events.collect { event ->
                diagnostics.i {
                    "event type=${event.type} requestId=${event.requestId} torrent=${diagnosticId(event.torrentId)} " +
                        "stream=${diagnosticId(event.streamId)} message=${diagnosticMessage(event.message)}"
                }
                if (engine !== activeEngine) return@collect
                when (event.type) {
                    NuvioEventType.TorrentError -> synchronized(lifecycleLock) {
                        if (engine !== activeEngine) return@synchronized
                        val error = unexpectedTorrentError(
                            requestId = event.requestId,
                            eventTorrentId = event.torrentId,
                            currentTorrentId = currentTorrentId,
                            message = event.message,
                            fallbackMessage = localizedP2pUnknownTorrentError(),
                        ) ?: return@synchronized
                        streamGeneration += 1
                        statsJob?.cancel()
                        statsJob = null
                        readaheadJob?.cancel()
                        readaheadJob = null
                        clearActiveBufferTrackingLocked()
                        activeReadaheadConnection.getAndSet(null)?.let { conn ->
                            runCatching { conn.disconnect() }
                        }
                        _state.value = error
                    }
                    NuvioEventType.StreamStopped -> synchronized(lifecycleLock) {
                        if (engine !== activeEngine) return@synchronized
                        val error = unexpectedStreamStopError(
                            requestId = event.requestId,
                            eventStreamId = event.streamId,
                            currentStreamId = currentStreamId,
                            message = event.message,
                            fallbackMessage = localizedP2pUnknownTorrentError(),
                        ) ?: return@synchronized
                        streamGeneration += 1
                        currentTorrentId = null
                        currentStreamId = null
                        statsJob?.cancel()
                        statsJob = null
                        readaheadJob?.cancel()
                        readaheadJob = null
                        clearActiveBufferTrackingLocked()
                        activeReadaheadConnection.getAndSet(null)?.let { conn ->
                            runCatching { conn.disconnect() }
                        }
                        _state.value = error
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun startStatsPolling(
        activeEngine: NuvioEngine,
        stream: NuvioStream,
        generation: Long,
        payloadDownloadBaseline: Long,
    ) {
        statsJob?.cancel()
        statsJob = scope.launch {
            var nextSampleAtMs = 0L
            var nextContiguousPollAtMs = 0L
            while (isActive) {
                if (!isCurrentGeneration(generation)) return@launch
                if (_state.value is P2pStreamingState.Streaming) {
                    val route = try {
                        activeEngine.currentStreamStats(stream.id)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        log.w(error) { "Error sampling Nuvio Engine stream progress" }
                        null
                    }
                    val aggregate = activeEngine.stats.value
                    val now = nowMs()
                    if (now >= nextSampleAtMs) {
                        nextSampleAtMs = now + SAMPLE_INTERVAL_MS
                        diagnostics.i {
                            "sample stream=${diagnosticId(stream.id)} ${aggregate.diagnosticSummary()} " +
                                route.diagnosticSummary()
                        }
                    }
                    if (route != null && isCurrentGeneration(generation)) {
                        activeContiguousReadyBytes = route.contiguousReadyBytes
                        activeVerifiedFileBytes = route.verifiedFileBytes
                        activeDeliveredBytes = route.deliveredBytes
                    }
                    if (!contiguousEndpointUnsupported &&
                        now >= nextContiguousPollAtMs &&
                        isCurrentGeneration(generation)
                    ) {
                        val fileSize = activeFileSizeBytes
                        val durMs = activePlaybackDurationMs
                        val posMs = activePlaybackPositionMs
                        val playheadByte = resolvePlayheadByteOffset(
                            fileSizeBytes = fileSize,
                            positionMs = posMs,
                            durationMs = durMs,
                            mpvStreamPosBytes = activeMpvStreamPosBytes,
                            mpvCacheForwardBytes = activeMpvCacheForwardBytes,
                            mpvBufferedAheadMs = activeMpvBufferedAheadMs,
                        )
                        if (fileSize > 0L && durMs > 0L && playheadByte > activeContiguousReadyBytes) {
                            nextContiguousPollAtMs = now + CONTIGUOUS_POLL_INTERVAL_MS
                            val seekRevisionBefore = activeSeekRevision
                            val sample = queryContiguousRangeAtOffset(stream.url, playheadByte)
                            if (sample != null &&
                                isCurrentGeneration(generation) &&
                                activeSeekRevision == seekRevisionBefore
                            ) {
                                activeSeekContiguousAnchorBytes = sample.offset
                                activeSeekContiguousEndBytes = sample.contiguousEnd.coerceAtMost(fileSize)
                                if (sample.verifiedBytes > activeVerifiedFileBytes) {
                                    activeVerifiedFileBytes = sample.verifiedBytes
                                }
                            }
                        } else if (playheadByte <= activeContiguousReadyBytes) {
                            activeSeekContiguousAnchorBytes = -1L
                            activeSeekContiguousEndBytes = -1L
                        }
                    }
                    updateStreamingIfCurrent(generation) { latest ->
                        latest.copy(
                            downloadSpeed = aggregate.downloadRateBytesPerSecond,
                            uploadSpeed = aggregate.uploadRateBytesPerSecond,
                            peers = aggregate.connectedPeers,
                            seeds = aggregate.connectedSeeds,
                            bufferProgress = route?.bufferProgress ?: latest.bufferProgress,
                            totalProgress = route?.fileProgress ?: latest.totalProgress,
                            downloadedBytes = (aggregate.totalPayloadDownloadBytes - payloadDownloadBaseline)
                                .coerceAtLeast(0L),
                            verifiedBytes = route?.verifiedFileBytes ?: latest.verifiedBytes,
                            deliveredBytes = route?.deliveredBytes ?: latest.deliveredBytes,
                        )
                    }
                }
                delay(STATS_INTERVAL_MS)
            }
        }
    }

    private fun startContinuousReadahead(
        activeEngine: NuvioEngine,
        stream: NuvioStream,
        generation: Long,
    ) {
        val previous = synchronized(lifecycleLock) {
            readaheadJob.also { readaheadJob = null }
        }
        activeReadaheadConnection.getAndSet(null)?.let { conn ->
            runCatching { conn.disconnect() }
        }
        activeReadaheadCursorBytes = -1L
        previous?.cancel()

        val fileSize = stream.fileSize
        if (fileSize <= 0L) return

        val memStorageCap = memoryStorageCapacityBytes()

        val launched = scope.launch {
            // nuvio_engine natively pulls strictly sequentially up to `readahead_max_bytes`
            // (256-1024 MiB) ahead of libmpv's primary HTTP demand. Never open a competing
            // secondary HTTP Range request inside that native window because nuvio_engine focuses
            // the highest `demand_id` (`demands.back()`) — a secondary HTTP request would steal
            // critical priority from libmpv. Only engage secondary HTTP readahead when the user's
            // preloadBufferTarget exceeds `readahead_max_bytes`, nuvio_engine has already filled
            // near its native sequential window, and libmpv holds >= 30s in RAM.
            val buffer = ByteArray(REUSABLE_STREAM_BUFFER_BYTES)
            var cursorByte = -1L
            var lastSeekRevision = activeSeekRevision
            while (isActive && isCurrentGeneration(generation)) {
                ensureActive()
                val perfSnapshot = DesktopPerformanceControl.uiState.value
                val liveTargetBytes = perfSnapshot.preloadBufferTarget.mib.toLong() * 1024L * 1024L
                val liveCacheSize = P2pSettingsRepository.uiState.value.cacheSize
                val engineReadaheadMaxBytes = perfSnapshot.p2pTuning.toEngineTuningConfig().readaheadMaxBytes
                val profile = buildAdaptiveReadaheadProfile(
                    fileSizeBytes = fileSize,
                    fileIndex = stream.fileIndex,
                    preloadTargetBytes = liveTargetBytes,
                    cacheSize = liveCacheSize,
                    memoryStorageCapacityBytes = memStorageCap,
                )
                if (profile.windowBytes <= 0L) {
                    delay(1_000L)
                    continue
                }

                val seekRev = activeSeekRevision
                val playheadByte = resolvePlayheadByteOffset(
                    fileSizeBytes = fileSize,
                    positionMs = activePlaybackPositionMs,
                    durationMs = activePlaybackDurationMs,
                    mpvStreamPosBytes = activeMpvStreamPosBytes,
                    mpvCacheForwardBytes = activeMpvCacheForwardBytes,
                    mpvBufferedAheadMs = activeMpvBufferedAheadMs,
                )
                val seekAnchorNow = activeSeekContiguousAnchorBytes
                val seekEndNow = activeSeekContiguousEndBytes
                val raAnchorNow = activeReadaheadAnchorBytes
                val raEndNow = activeReadaheadVerifiedEndBytes
                var bestContiguousEnd = activeContiguousReadyBytes
                if (seekAnchorNow >= 0L && seekAnchorNow <= playheadByte + (8L * 1024L * 1024L)) {
                    bestContiguousEnd = maxOf(bestContiguousEnd, seekEndNow)
                }
                if (raAnchorNow >= 0L && raAnchorNow <= playheadByte + (8L * 1024L * 1024L)) {
                    bestContiguousEnd = maxOf(bestContiguousEnd, raEndNow)
                }
                val contiguousAheadBytes = (bestContiguousEnd - playheadByte).coerceAtLeast(0L)

                if (!shouldEngageSecondaryHttpReadahead(
                        isBuffering = activePlaybackBuffering,
                        durationMs = activePlaybackDurationMs,
                        mpvBufferedAheadMs = activeMpvBufferedAheadMs,
                        desiredWindowBytes = profile.windowBytes,
                        engineReadaheadMaxBytes = engineReadaheadMaxBytes,
                        contiguousAheadBytes = contiguousAheadBytes,
                    )
                ) {
                    delay(750L)
                    continue
                }

                val route = runCatching { activeEngine.currentStreamStats(stream.id) }.getOrNull()
                val contiguousNow = route?.contiguousReadyBytes ?: activeContiguousReadyBytes
                if (route != null) {
                    activeContiguousReadyBytes = route.contiguousReadyBytes
                    activeVerifiedFileBytes = route.verifiedFileBytes
                    activeDeliveredBytes = route.deliveredBytes
                }

                val seekChanged = seekRev != lastSeekRevision
                if (shouldReanchorReadaheadCursor(
                        seekChanged = seekChanged,
                        cursorByte = cursorByte,
                        anchorByte = activeReadaheadAnchorBytes,
                        playheadByte = playheadByte,
                    )
                ) {
                    lastSeekRevision = seekRev
                    if (playheadByte <= profile.startOffsetBytes) {
                        cursorByte = maxOf(contiguousNow, playheadByte).coerceAtMost(fileSize)
                        activeReadaheadAnchorBytes = 0L
                        activeReadaheadVerifiedEndBytes = maxOf(contiguousNow, 0L)
                    } else {
                        cursorByte = playheadByte
                        activeReadaheadAnchorBytes = playheadByte
                        activeReadaheadVerifiedEndBytes = playheadByte
                    }
                    activeReadaheadCursorBytes = cursorByte
                }

                // Skip bytes already contiguous from start on SSD (e.g. preloaded or cached).
                if (cursorByte < contiguousNow) {
                    cursorByte = contiguousNow.coerceAtMost(fileSize)
                    activeReadaheadCursorBytes = cursorByte
                    if (activeReadaheadAnchorBytes < 0L || activeReadaheadAnchorBytes <= contiguousNow) {
                        activeReadaheadAnchorBytes = 0L
                        activeReadaheadVerifiedEndBytes = maxOf(activeReadaheadVerifiedEndBytes, cursorByte)
                    }
                }

                // Skip bytes already verified contiguously ahead of the post-seek anchor by nuvio_engine.
                val seekAnchor = activeSeekContiguousAnchorBytes
                val seekEnd = activeSeekContiguousEndBytes
                if (seekAnchor >= 0L &&
                    seekAnchor <= cursorByte &&
                    seekEnd > cursorByte
                ) {
                    cursorByte = seekEnd.coerceAtMost(fileSize)
                    activeReadaheadCursorBytes = cursorByte
                    if (activeReadaheadAnchorBytes < 0L || seekAnchor < activeReadaheadAnchorBytes) {
                        activeReadaheadAnchorBytes = seekAnchor
                    }
                    activeReadaheadVerifiedEndBytes = maxOf(activeReadaheadVerifiedEndBytes, cursorByte)
                }

                val targetEndExclusive = minOf(fileSize, playheadByte + profile.windowBytes)
                if (cursorByte >= targetEndExclusive || cursorByte >= fileSize) {
                    delay(650L)
                    continue
                }

                val leaseEndExclusive = minOf(cursorByte + ContinuousReadaheadMaxLeaseBytes, targetEndExclusive)
                val leaseStart = cursorByte
                activeReadaheadCursorBytes = leaseStart
                var lastStatUpdateMs = nowMs()
                try {
                    val pulled = fetchLoopbackRange(
                        streamUrl = stream.url,
                        range = leaseStart until leaseEndExclusive,
                        buffer = buffer,
                        connectionSlot = activeReadaheadConnection,
                        readTimeoutMs = 30_000,
                        shouldContinue = {
                            isActive &&
                                isCurrentGeneration(generation) &&
                                activeSeekRevision == seekRev &&
                                !shouldYieldBackgroundReadahead(
                                    isBuffering = activePlaybackBuffering,
                                    mpvBufferedAheadMs = activeMpvBufferedAheadMs,
                                )
                        },
                        onBytesRead = { bytesInLease ->
                            val now = nowMs()
                            if (now - lastStatUpdateMs >= STATS_INTERVAL_MS) {
                                lastStatUpdateMs = now
                                val endSoFar = (leaseStart + bytesInLease).coerceAtMost(fileSize)
                                activeReadaheadCursorBytes = endSoFar
                                if (activeReadaheadAnchorBytes < 0L) {
                                    activeReadaheadAnchorBytes = leaseStart
                                }
                                if (endSoFar > activeReadaheadVerifiedEndBytes) {
                                    activeReadaheadVerifiedEndBytes = endSoFar
                                }
                            }
                        },
                    )
                    if (pulled > 0L) {
                        cursorByte = (leaseStart + pulled).coerceAtMost(fileSize)
                        activeReadaheadCursorBytes = cursorByte
                        if (activeReadaheadAnchorBytes < 0L) {
                            activeReadaheadAnchorBytes = leaseStart
                        }
                        if (cursorByte > activeReadaheadVerifiedEndBytes) {
                            activeReadaheadVerifiedEndBytes = cursorByte
                        }
                    } else if (activeSeekRevision == seekRev) {
                        delay(500L)
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    if (activeSeekRevision != seekRev) {
                        continue
                    }
                    if (shouldYieldBackgroundReadahead(activePlaybackBuffering, activeMpvBufferedAheadMs)) {
                        delay(500L)
                        continue
                    }
                    log.d(error) { "Continuous P2P readahead lease interrupted; retrying" }
                    delay(1_000L)
                }
            }
        }
        val accepted = synchronized(lifecycleLock) {
            if (streamGeneration == generation) {
                readaheadJob = launched
                true
            } else {
                false
            }
        }
        if (!accepted) {
            launched.cancel()
        }
    }

    private fun queryContiguousRangeAtOffset(
        streamUrl: String,
        offsetBytes: Long,
    ): EngineContiguousRangeSample? {
        if (contiguousEndpointUnsupported || offsetBytes < 0L) return null
        val endpoint = "${streamUrl.trimEnd('/')}/contiguous?offset=$offsetBytes"
        var connection: HttpURLConnection? = null
        return try {
            connection = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 1_000
                readTimeout = 1_500
            }
            when (connection.responseCode) {
                HttpURLConnection.HTTP_OK -> {
                    val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    parseContiguousEndpointResponse(body)
                }
                HttpURLConnection.HTTP_NOT_FOUND,
                HttpURLConnection.HTTP_BAD_METHOD -> {
                    contiguousEndpointUnsupported = true
                    null
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { connection?.disconnect() }
        }
    }

    private suspend fun fetchLoopbackRange(
        streamUrl: String,
        range: LongRange,
        buffer: ByteArray,
        connectionSlot: AtomicReference<HttpURLConnection?>?,
        readTimeoutMs: Int,
        shouldContinue: () -> Boolean,
        onBytesRead: ((Long) -> Unit)? = null,
    ): Long {
        if (range.isEmpty() || !shouldContinue()) return 0L
        val connection = (URI(streamUrl).toURL().openConnection() as HttpURLConnection)
        val job = currentCoroutineContext()[Job]
        val cancelHandle = job?.invokeOnCompletion {
            runCatching { connection.disconnect() }
        }
        connectionSlot?.set(connection)
        return try {
            connection.connectTimeout = 10_000
            connection.readTimeout = readTimeoutMs
            connection.setRequestProperty("Range", "bytes=${range.first}-${range.last}")
            val status = connection.responseCode
            if (status != HttpURLConnection.HTTP_OK && status != HttpURLConnection.HTTP_PARTIAL) {
                log.w { "Loopback range HTTP $status for ${range.first}-${range.last}" }
                return 0L
            }
            var totalRead = 0L
            connection.inputStream.use { input ->
                while (shouldContinue()) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    totalRead += read.toLong()
                    onBytesRead?.invoke(totalRead)
                }
            }
            totalRead
        } finally {
            cancelHandle?.dispose()
            connectionSlot?.compareAndSet(connection, null)
            runCatching { connection.disconnect() }
        }
    }

    private fun startStartupStatsPolling(
        activeEngine: NuvioEngine,
        generation: Long,
        phase: AtomicReference<String>,
    ): Job = scope.launch {
        while (isActive) {
            val aggregate = activeEngine.stats.value
            updateConnectingIfCurrent(
                generation = generation,
                state = P2pStreamingState.Connecting(
                    phase = phase.get(),
                    downloadSpeed = aggregate.downloadRateBytesPerSecond,
                    uploadSpeed = aggregate.uploadRateBytesPerSecond,
                    peers = aggregate.connectedPeers,
                    seeds = aggregate.connectedSeeds,
                ),
            )
            diagnostics.i { "startupSample phase=${phase.get()} ${aggregate.diagnosticSummary()}" }
            delay(SAMPLE_INTERVAL_MS)
        }
    }

    private fun updateCacheState(usedBytes: Long, protectedBytes: Long) {
        _cacheState.value = _cacheState.value.copy(
            usedBytes = usedBytes,
            protectedBytes = protectedBytes,
            hasMeasurement = true,
        )
    }

    private fun beginStreamGeneration(): Long = synchronized(lifecycleLock) {
        streamGeneration += 1
        _state.value = P2pStreamingState.Connecting()
        streamGeneration
    }

    private fun updateConnectingIfCurrent(generation: Long, state: P2pStreamingState.Connecting) =
        synchronized(lifecycleLock) {
            if (streamGeneration == generation && _state.value is P2pStreamingState.Connecting) {
                _state.value = state
            }
        }

    private fun attachStreamIfCurrent(
        generation: Long,
        torrentId: String,
        stream: NuvioStream,
    ): Boolean = synchronized(lifecycleLock) {
        if (streamGeneration != generation) return@synchronized false
        currentTorrentId = torrentId
        currentStreamId = stream.id
        activeLocalUrl = stream.url
        activeFileSizeBytes = stream.fileSize.coerceAtLeast(0L)
        activeContiguousReadyBytes = 0L
        activeVerifiedFileBytes = 0L
        activeDeliveredBytes = 0L
        activePlaybackPositionMs = 0L
        activePlaybackDurationMs = 0L
        activePlaybackBuffering = false
        activeReadaheadAnchorBytes = -1L
        activeReadaheadVerifiedEndBytes = -1L
        activeReadaheadCursorBytes = -1L
        activeSeekContiguousAnchorBytes = -1L
        activeSeekContiguousEndBytes = -1L
        activeMpvBufferedAheadMs = 0L
        activeMpvStreamPosBytes = -1L
        activeMpvCacheForwardBytes = -1L
        true
    }

    private fun publishStreamingIfCurrent(
        generation: Long,
        state: P2pStreamingState.Streaming,
    ): Boolean = synchronized(lifecycleLock) {
        if (streamGeneration != generation || currentStreamId == null) return@synchronized false
        _state.value = state
        true
    }

    private fun updateStreamingIfCurrent(
        generation: Long,
        update: (P2pStreamingState.Streaming) -> P2pStreamingState.Streaming,
    ) = synchronized(lifecycleLock) {
        if (streamGeneration != generation) return@synchronized
        val current = _state.value as? P2pStreamingState.Streaming ?: return@synchronized
        _state.value = update(current)
    }

    private fun isCurrentGeneration(generation: Long): Boolean =
        synchronized(lifecycleLock) { streamGeneration == generation }

    private fun ensureCurrentGeneration(generation: Long) {
        if (!isCurrentGeneration(generation)) {
            throw CancellationException("P2P stream start was cancelled")
        }
    }

    private fun logPhase(startedAtMs: Long, phase: String, detail: String) {
        diagnostics.i { "start phase=$phase complete elapsedMs=${elapsedSince(startedAtMs)} $detail" }
    }

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L

    private fun elapsedSince(startedAtMs: Long): Long = (nowMs() - startedAtMs).coerceAtLeast(0L)

    private fun diagnosticId(value: String?): String =
        value?.trim()?.take(12)?.ifBlank { "none" } ?: "none"

    private fun diagnosticMessage(value: String?): String =
        value?.replace('\n', ' ')?.replace('\r', ' ')?.take(160) ?: "none"

    private fun NuvioEngineStats.diagnosticSummary(): String =
        "http=$activeHttpRequests pendingReads=$pendingPieceReads " +
            "peers=$connectedPeers seeds=$connectedSeeds known=$knownPeers " +
            "downloading=$downloadingPeers downBps=$downloadRateBytesPerSecond " +
            "upBps=$uploadRateBytesPerSecond payloadDown=$totalPayloadDownloadBytes " +
            "activeTorrents=$activeTorrents activeStreams=$activeStreams " +
            "diskUsed=$diskCacheUsedBytes diskProtected=$diskCacheProtectedBytes"

    private fun NuvioStreamStats?.diagnosticSummary(): String =
        if (this == null) {
            "route=none"
        } else {
            "contiguous=$contiguousReadyBytes verified=$verifiedFileBytes delivered=$deliveredBytes " +
                "demands=$activeDemands scheduledPieces=$scheduledPieces blockingPieces=$blockingPieces"
        }

    private val DEFAULT_TRACKERS = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.demonii.com:1337/announce",
        "udp://open.stealth.si:80/announce",
        "udp://exodus.desync.com:6969/announce",
        "udp://tracker.torrent.eu.org:451/announce",
        "udp://explodie.org:6969/announce",
        "udp://tracker.dler.org:6969/announce",
        "udp://p4p.arenabg.com:1337/announce",
        "udp://tracker.cyberia.is:6969/announce",
        "udp://tracker1.bt.moack.co.kr:80/announce",
        "udp://tracker.qu.ax:6969/announce",
        "udp://tracker.fnix.net:6969/announce",
        "udp://tracker.theoks.net:6969/announce",
        "udp://tracker.tryhackx.org:6969/announce",
        "udp://tracker.startwork.cv:1337/announce",
        "udp://tracker.plx.im:6969/announce",
        "udp://tracker.nyaa.vc:6969/announce",
        "udp://tracker.gmi.gd:6969/announce",
        "udp://tracker.flatuslifir.is:6969/announce",
        "udp://tracker.ducks.party:1984/announce",
        "http://tracker.renfei.net:8080/announce",
    )
}
