package com.nuvio.app.features.p2p

import com.nuvio.app.features.settings.DesktopP2pTuningState
import com.nuvio.engine.NuvioEngineConfig
import com.nuvio.engine.NuvioStorageMode
import com.nuvio.engine.NuvioTorrentProfile
import com.nuvio.engine.NuvioUploadMode
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

internal const val DefaultDesktopP2pUploadLimitBytesPerSecond = -1L
internal const val InitialP2pReadaheadStartBytes = 4L * 1024L * 1024L
internal const val InitialP2pReadaheadTargetBytes = 128L * 1024L * 1024L
internal const val InitialP2pReadaheadChunkBytes = 16L * 1024L * 1024L
internal const val InitialP2pReadaheadTriggerContiguousBytes = 2L * 1024L * 1024L

private const val KiB = 1024L
private const val MiB = 1024L * 1024L

internal const val DiskModeP2pMemoryCacheBytes = 48L * MiB
internal const val MemoryModeP2pMemoryCacheBytes = 32L * MiB
internal const val MinAdaptiveReadaheadTriggerBytes = 256L * KiB
internal const val MaxAdaptiveReadaheadTriggerBytes = 1L * MiB
internal const val MinEofTailPrefetchBytes = 256L * KiB
internal const val SmallFileEofTailPrefetchBytes = 512L * KiB
internal const val LargeFileEofTailPrefetchBytes = 1L * MiB
internal const val SmallEpisodeThresholdBytes = 256L * MiB
internal const val MediumEpisodeThresholdBytes = 1536L * MiB
internal const val NoDiskCacheReadaheadCapBytes = 128L * MiB
internal const val MemoryOnlyReadaheadCapBytes = 64L * MiB
internal const val MinDiskReadaheadWindowBytes = 256L * MiB
internal const val ReadaheadResumeMpvBufferMs = 25_000L
internal const val SecondaryReadaheadResumeMpvBufferMs = 30_000L
internal const val ReadaheadPauseMpvBufferMs = 15_000L
internal const val ContinuousReadaheadMaxLeaseBytes = 128L * MiB
internal const val NativeReadaheadNearFullMarginBytes = 32L * MiB

internal data class AdaptiveReadaheadProfile(
    val startOffsetBytes: Long,
    val triggerBytes: Long,
    val initialChunkBytes: Long,
    val steadyChunkBytes: Long,
    val windowBytes: Long,
    val eofTailRange: LongRange?,
)

internal fun buildInitialReadaheadRanges(
    fileSizeBytes: Long,
    startOffsetBytes: Long = InitialP2pReadaheadStartBytes,
    targetEndBytes: Long = InitialP2pReadaheadTargetBytes,
    chunkBytes: Long = InitialP2pReadaheadChunkBytes,
): List<LongRange> {
    if (chunkBytes <= 0L || startOffsetBytes < 0L) return emptyList()
    val effectiveEndExclusive = minOf(fileSizeBytes, targetEndBytes)
    if (effectiveEndExclusive <= startOffsetBytes) return emptyList()
    val ranges = mutableListOf<LongRange>()
    var offset = startOffsetBytes
    while (offset < effectiveEndExclusive) {
        val nextExclusive = minOf(offset + chunkBytes, effectiveEndExclusive)
        ranges += offset until nextExclusive
        offset = nextExclusive
    }
    return ranges
}

/**
 * Computes the EOF tail range needed for MKV Cues / MP4 moov atoms so libmpv's initial container
 * probe does not stall waiting on unprioritized tail pieces (especially in multi-file season packs).
 */
internal fun buildEofTailPrefetchRange(fileSizeBytes: Long): LongRange? {
    if (fileSizeBytes <= 2L * MiB) return null
    val desiredTail = if (fileSizeBytes < SmallEpisodeThresholdBytes) {
        SmallFileEofTailPrefetchBytes
    } else {
        LargeFileEofTailPrefetchBytes
    }
    val boundedTail = minOf(desiredTail, fileSizeBytes / 16L).coerceAtLeast(MinEofTailPrefetchBytes)
    val start = (fileSizeBytes - boundedTail).coerceAtLeast(0L)
    if (start >= fileSizeBytes) return null
    return start until fileSizeBytes
}

/**
 * Computes the minimum contiguous prefix required before starting sequential readahead, scaled down
 * for smaller episodes so readahead engages quickly instead of stalling behind a fixed 2 MiB wall.
 */
internal fun computeReadaheadTriggerBytes(fileSizeBytes: Long): Long {
    if (fileSizeBytes <= 0L) return MinAdaptiveReadaheadTriggerBytes
    return (fileSizeBytes / 16L).coerceIn(MinAdaptiveReadaheadTriggerBytes, MaxAdaptiveReadaheadTriggerBytes)
}

/**
 * Computes how many contiguous bytes from offset 0 should be ready before sequential readahead
 * engages when playback has not started cleanly yet, preventing competition with Piece 0 startup.
 */
internal fun computeStartupReadaheadGateBytes(
    fileSizeBytes: Long,
    triggerBytes: Long,
): Long {
    if (fileSizeBytes <= 0L) return triggerBytes
    val maxGate = if (fileSizeBytes >= MediumEpisodeThresholdBytes) 8L * MiB else 2L * MiB
    return minOf(maxGate, fileSizeBytes / 16L).coerceAtLeast(triggerBytes)
}

/**
 * Returns true when background sequential readahead is running far enough ahead of the playhead
 * that it should yield/abort immediately while libmpv is stalled buffering urgent pieces.
 */
internal fun shouldPreemptReadaheadForBuffering(
    isBuffering: Boolean,
    playheadByte: Long,
    cursorByte: Long,
    minAheadBytes: Long = 4L * MiB,
): Boolean = isBuffering && cursorByte >= 0L && (cursorByte - playheadByte) > minAheadBytes

/**
 * Engages background SSD readahead only once libmpv has built a healthy RAM cushion (default >= 25s)
 * and is actively playing, preventing a secondary HTTP demand from splitting peer bandwidth on startup/seeks.
 */
internal fun shouldEngageBackgroundReadahead(
    isBuffering: Boolean,
    durationMs: Long,
    mpvBufferedAheadMs: Long,
): Boolean = !isBuffering && durationMs > 0L && mpvBufferedAheadMs >= ReadaheadResumeMpvBufferMs

/**
 * Yields/disconnects background SSD readahead proactively before libmpv runs dry if its RAM cushion
 * drops below [ReadaheadPauseMpvBufferMs] (15s) or playback enters buffering.
 */
internal fun shouldYieldBackgroundReadahead(
    isBuffering: Boolean,
    mpvBufferedAheadMs: Long,
): Boolean = isBuffering || mpvBufferedAheadMs < ReadaheadPauseMpvBufferMs

/**
 * Returns true only when a secondary HTTP Range readahead pull is needed beyond nuvio_engine's own
 * native sequential readahead window ([engineReadaheadMaxBytes]).
 *
 * Opening a secondary HTTP demand inside the engine's native window steals `focused_demand_id` and
 * `critical` piece priority away from libmpv because nuvio_engine focuses the highest `demand_id`.
 * We therefore stay completely hands-off while nuvio_engine natively fills up to
 * [engineReadaheadMaxBytes], and only engage secondary HTTP readahead if:
 * 1. [desiredWindowBytes] strictly exceeds [engineReadaheadMaxBytes], AND
 * 2. [contiguousAheadBytes] has already filled near [engineReadaheadMaxBytes] (within
 *    [nearFullMarginBytes]), guaranteeing libmpv already has hundreds of MiB verified on SSD, AND
 * 3. libmpv is healthy (not buffering, duration known, >= [minMpvBufferMs] in RAM).
 */
internal fun shouldEngageSecondaryHttpReadahead(
    isBuffering: Boolean,
    durationMs: Long,
    mpvBufferedAheadMs: Long,
    desiredWindowBytes: Long,
    engineReadaheadMaxBytes: Long,
    contiguousAheadBytes: Long,
    nearFullMarginBytes: Long = NativeReadaheadNearFullMarginBytes,
    minMpvBufferMs: Long = SecondaryReadaheadResumeMpvBufferMs,
): Boolean {
    if (!shouldEngageBackgroundReadahead(isBuffering, durationMs, mpvBufferedAheadMs)) return false
    if (mpvBufferedAheadMs < minMpvBufferMs) return false
    if (engineReadaheadMaxBytes <= 0L) return true
    if (desiredWindowBytes <= engineReadaheadMaxBytes) return false
    val engagementThreshold = (engineReadaheadMaxBytes - nearFullMarginBytes.coerceAtLeast(0L))
        .coerceAtLeast(engineReadaheadMaxBytes / 2L)
    return contiguousAheadBytes >= engagementThreshold
}

/**
 * Computes how far ahead of the playhead sequential P2P readahead should buffer onto SSD (or RAM
 * in memory-only mode), respecting both user preload target and cache budget.
 */
internal fun computeAdaptiveReadaheadWindowBytes(
    fileSizeBytes: Long,
    preloadTargetBytes: Long,
    cacheSize: P2pCacheSize,
    memoryStorageCapacityBytes: Long = MaxDesktopP2pMemoryStorageBytes,
): Long {
    if (fileSizeBytes <= 0L) return 0L
    val requestedTarget = preloadTargetBytes.coerceAtLeast(MinDiskReadaheadWindowBytes)
    val cacheBound = when (cacheSize) {
        P2pCacheSize.MEMORY_ONLY -> minOf(
            MemoryOnlyReadaheadCapBytes,
            (memoryStorageCapacityBytes / 3L).coerceAtLeast(16L * MiB),
        )
        P2pCacheSize.NONE -> NoDiskCacheReadaheadCapBytes
        else -> maxOf(MinDiskReadaheadWindowBytes, (cacheSize.bytes * 3L) / 4L)
    }
    return minOf(fileSizeBytes, requestedTarget, cacheBound).coerceAtLeast(0L)
}

/**
 * Computes adaptive readahead parameters scaled for small TV episodes, medium episodes, 4K movies,
 * and multi-file season packs (`fileIndex > 0`).
 */
internal fun buildAdaptiveReadaheadProfile(
    fileSizeBytes: Long,
    fileIndex: Int,
    preloadTargetBytes: Long,
    cacheSize: P2pCacheSize,
    memoryStorageCapacityBytes: Long = MaxDesktopP2pMemoryStorageBytes,
): AdaptiveReadaheadProfile {
    val isSeasonPackMember = fileIndex > 0
    val startOffset = when {
        fileSizeBytes <= 0L -> 0L
        fileSizeBytes < 64L * MiB -> minOf(1L * MiB, fileSizeBytes / 8L).coerceAtLeast(256L * KiB)
        fileSizeBytes < 512L * MiB -> 2L * MiB
        else -> InitialP2pReadaheadStartBytes
    }
    val steadyChunk = when {
        fileSizeBytes < SmallEpisodeThresholdBytes -> 4L * MiB
        fileSizeBytes < MediumEpisodeThresholdBytes -> 8L * MiB
        else -> 16L * MiB
    }
    val initialChunk = when {
        isSeasonPackMember -> minOf(steadyChunk, 4L * MiB)
        fileSizeBytes < MediumEpisodeThresholdBytes -> minOf(steadyChunk, 4L * MiB)
        else -> minOf(steadyChunk, 8L * MiB)
    }
    val windowBytes = computeAdaptiveReadaheadWindowBytes(
        fileSizeBytes = fileSizeBytes,
        preloadTargetBytes = preloadTargetBytes,
        cacheSize = cacheSize,
        memoryStorageCapacityBytes = memoryStorageCapacityBytes,
    )
    return AdaptiveReadaheadProfile(
        startOffsetBytes = startOffset,
        triggerBytes = computeReadaheadTriggerBytes(fileSizeBytes),
        initialChunkBytes = initialChunk,
        steadyChunkBytes = steadyChunk,
        windowBytes = windowBytes,
        eofTailRange = buildEofTailPrefetchRange(fileSizeBytes),
    )
}

/**
 * Builds sequential HTTP Range chunks ahead of [anchorByteOffset] with gentle ramp-up chunks first
 * (especially important for small episodes and season packs with multi-file piece boundaries).
 */
internal fun buildAdaptiveReadaheadRanges(
    fileSizeBytes: Long,
    anchorByteOffset: Long,
    profile: AdaptiveReadaheadProfile,
): List<LongRange> {
    if (fileSizeBytes <= 0L || profile.windowBytes <= 0L || profile.steadyChunkBytes <= 0L) {
        return emptyList()
    }
    val safeAnchor = anchorByteOffset.coerceIn(0L, fileSizeBytes)
    val start = if (safeAnchor == 0L) {
        profile.startOffsetBytes.coerceAtMost(fileSizeBytes)
    } else {
        safeAnchor
    }
    val targetEndExclusive = minOf(fileSizeBytes, safeAnchor + profile.windowBytes)
    if (targetEndExclusive <= start) return emptyList()

    val ranges = mutableListOf<LongRange>()
    var offset = start
    var chunkIndex = 0
    while (offset < targetEndExclusive) {
        val chunkSize = if (chunkIndex < 2) profile.initialChunkBytes else profile.steadyChunkBytes
        val nextExclusive = minOf(offset + chunkSize.coerceAtLeast(1L * MiB), targetEndExclusive)
        ranges += offset until nextExclusive
        offset = nextExclusive
        chunkIndex += 1
    }
    return ranges
}

internal fun estimatePlayheadByteOffset(
    fileSizeBytes: Long,
    positionMs: Long,
    durationMs: Long,
): Long {
    if (fileSizeBytes <= 0L || durationMs <= 0L || positionMs <= 0L) return 0L
    val fraction = (positionMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.0)
    return (fileSizeBytes.toDouble() * fraction).toLong().coerceIn(0L, fileSizeBytes)
}

/**
 * Validates libmpv's `stream-pos` byte offset, rejecting container EOF probes (MKV Cues / MP4 moov
 * reads at the end of the file while playback is far from EOF) and implausible early probe jumps.
 * Returns `-1L` if [mpvStreamPosBytes] should not be trusted.
 */
internal fun resolveValidMpvStreamPosBytes(
    fileSizeBytes: Long,
    positionMs: Long,
    durationMs: Long,
    mpvStreamPosBytes: Long,
): Long {
    if (fileSizeBytes <= 0L || durationMs <= 0L) return -1L
    if (mpvStreamPosBytes <= 0L || mpvStreamPosBytes >= fileSizeBytes) return -1L
    val safePos = positionMs.coerceAtLeast(0L)
    val tailProbeGuardBytes = minOf(4L * MiB, fileSizeBytes / 16L).coerceAtLeast(256L * KiB)
    if (safePos < durationMs - 30_000L && mpvStreamPosBytes >= fileSizeBytes - tailProbeGuardBytes) {
        return -1L
    }
    val earlyMaxStreamPos = maxOf(192L * MiB, fileSizeBytes / 4L)
    if (safePos < 15_000L && mpvStreamPosBytes > earlyMaxStreamPos) {
        return -1L
    }
    return mpvStreamPosBytes
}

/**
 * Resolves the best estimate of libmpv's actual currently playing byte offset, avoiding linear VBR
 * overestimation on quiet intros/scenes by subtracting libmpv's forward demuxer RAM cache bytes
 * (`demuxer-cache-state/fw-bytes`) from its stream read head (`stream-pos`) whenever valid.
 */
internal fun resolvePlayheadByteOffset(
    fileSizeBytes: Long,
    positionMs: Long,
    durationMs: Long,
    mpvStreamPosBytes: Long = -1L,
    mpvCacheForwardBytes: Long = -1L,
    mpvBufferedAheadMs: Long = 0L,
): Long {
    val linear = estimatePlayheadByteOffset(fileSizeBytes, positionMs, durationMs)
    val validStreamPos = resolveValidMpvStreamPosBytes(fileSizeBytes, positionMs, durationMs, mpvStreamPosBytes)
    if (validStreamPos <= 0L) return linear
    val forwardBytes = when {
        mpvCacheForwardBytes >= 0L -> mpvCacheForwardBytes
        mpvBufferedAheadMs > 0L -> ((fileSizeBytes.toDouble() / durationMs.toDouble()) * mpvBufferedAheadMs.toDouble()).toLong()
        else -> 0L
    }.coerceAtLeast(0L)
    val estimatedFromStream = (validStreamPos - forwardBytes).coerceIn(0L, fileSizeBytes)
    val earlyMaxPlayhead = maxOf(64L * MiB, fileSizeBytes / 4L)
    if (positionMs < 15_000L && estimatedFromStream > earlyMaxPlayhead) {
        return linear
    }
    return estimatedFromStream
}

/**
 * Decides whether continuous P2P readahead should re-anchor its cursor to the current playhead.
 * Normal forward buffering where [cursorByte] grows hundreds of MiB ahead of [playheadByte] MUST
 * NOT reset the cursor; only explicit seeks, playhead outrunning [cursorByte], or a genuine
 * backward jump behind [anchorByte] trigger re-anchoring.
 */
internal fun shouldReanchorReadaheadCursor(
    seekChanged: Boolean,
    cursorByte: Long,
    anchorByte: Long,
    playheadByte: Long,
    backwardToleranceBytes: Long = 2L * MiB,
): Boolean {
    if (seekChanged || cursorByte < 0L) return true
    if (playheadByte > cursorByte) return true
    return anchorByte > 0L && playheadByte + backwardToleranceBytes < anchorByte
}

internal fun computePreloadTargetBytes(
    fileSizeBytes: Long,
    targetPercent: Int,
): Long {
    if (fileSizeBytes <= 0L) return 0L
    val clamped = targetPercent.coerceIn(1, 100)
    if (clamped >= 100) return fileSizeBytes
    return ((fileSizeBytes.toDouble() * clamped.toDouble()) / 100.0)
        .toLong()
        .coerceIn(1L, fileSizeBytes)
}

internal const val DesktopEngineTuningFileName = "nuvio-tuning.conf"

internal data class DesktopP2pTuningConfig(
    val connectionsLimit: Int,
    val connectionSpeed: Int,
    val torrentConnectBoost: Int,
    val maxOutRequestQueue: Int,
    val requestQueueTimeSeconds: Int,
    val requestTimeoutSeconds: Int,
    val peerConnectTimeoutSeconds: Int,
    val handshakeTimeoutSeconds: Int,
    val enableOutgoingUtp: Boolean,
    val enableIncomingUtp: Boolean,
    val maxQueuedDiskBytes: Long,
    val aioThreads: Int,
    val criticalWindowBytes: Long,
    val criticalPieceLimit: Int,
    val playbackWindowBytes: Long,
    val readaheadMaxBytes: Long,
) {
    fun clamped(): DesktopP2pTuningConfig {
        val safeReadahead = readaheadMaxBytes.coerceIn(128L * MiB, 1024L * MiB)
        val safePlayback = playbackWindowBytes.coerceIn(48L * MiB, minOf(160L * MiB, safeReadahead))
        val safeCritical = criticalWindowBytes.coerceIn(12L * MiB, minOf(64L * MiB, safePlayback))
        return copy(
            connectionsLimit = connectionsLimit.coerceIn(80, 600),
            connectionSpeed = connectionSpeed.coerceIn(40, 300),
            torrentConnectBoost = torrentConnectBoost.coerceIn(40, 300),
            maxOutRequestQueue = maxOutRequestQueue.coerceIn(128, 500),
            requestQueueTimeSeconds = requestQueueTimeSeconds.coerceIn(1, 5),
            requestTimeoutSeconds = requestTimeoutSeconds.coerceIn(6, 15),
            peerConnectTimeoutSeconds = peerConnectTimeoutSeconds.coerceIn(3, 10),
            handshakeTimeoutSeconds = handshakeTimeoutSeconds.coerceIn(15, 30),
            maxQueuedDiskBytes = maxQueuedDiskBytes.coerceIn(16L * MiB, 64L * MiB),
            aioThreads = aioThreads.coerceIn(4, 12),
            criticalWindowBytes = safeCritical,
            criticalPieceLimit = criticalPieceLimit.coerceIn(16, 64),
            playbackWindowBytes = safePlayback,
            readaheadMaxBytes = safeReadahead,
        )
    }

    fun toConfString(): String {
        val safe = clamped()
        val outUtp = if (safe.enableOutgoingUtp) 1 else 0
        val inUtp = if (safe.enableIncomingUtp) 1 else 0
        return buildString {
            appendLine("# Auto-generated by Nuvio Desktop P2P tuning")
            appendLine("version=1")
            appendLine("connections_limit=${safe.connectionsLimit}")
            appendLine("connection_speed=${safe.connectionSpeed}")
            appendLine("torrent_connect_boost=${safe.torrentConnectBoost}")
            appendLine("max_out_request_queue=${safe.maxOutRequestQueue}")
            appendLine("request_queue_time_seconds=${safe.requestQueueTimeSeconds}")
            appendLine("request_timeout_seconds=${safe.requestTimeoutSeconds}")
            appendLine("peer_connect_timeout_seconds=${safe.peerConnectTimeoutSeconds}")
            appendLine("handshake_timeout_seconds=${safe.handshakeTimeoutSeconds}")
            appendLine("enable_outgoing_utp=$outUtp")
            appendLine("enable_incoming_utp=$inUtp")
            appendLine("max_queued_disk_bytes=${safe.maxQueuedDiskBytes}")
            appendLine("aio_threads=${safe.aioThreads}")
            appendLine("critical_window_bytes=${safe.criticalWindowBytes}")
            appendLine("critical_piece_limit=${safe.criticalPieceLimit}")
            appendLine("playback_window_bytes=${safe.playbackWindowBytes}")
            appendLine("readahead_max_bytes=${safe.readaheadMaxBytes}")
        }
    }
}

internal fun DesktopP2pTuningState.toEngineTuningConfig(): DesktopP2pTuningConfig {
    val safe = clamped()
    return DesktopP2pTuningConfig(
        connectionsLimit = safe.maxConnections,
        connectionSpeed = safe.connectionSpeed,
        torrentConnectBoost = safe.torrentConnectBoost,
        maxOutRequestQueue = safe.requestQueueMode.maxOutRequestQueue,
        requestQueueTimeSeconds = safe.requestQueueMode.requestQueueTimeSeconds,
        requestTimeoutSeconds = safe.requestTimeoutSeconds,
        peerConnectTimeoutSeconds = safe.peerConnectTimeoutSeconds,
        handshakeTimeoutSeconds = safe.handshakeTimeoutSeconds,
        enableOutgoingUtp = safe.enableUtp,
        enableIncomingUtp = safe.enableUtp,
        maxQueuedDiskBytes = safe.maxQueuedDiskMib.toLong() * MiB,
        aioThreads = safe.aioThreads,
        criticalWindowBytes = safe.criticalWindowMib.toLong() * MiB,
        criticalPieceLimit = safe.criticalPieceLimit,
        playbackWindowBytes = safe.playbackWindowMib.toLong() * MiB,
        readaheadMaxBytes = safe.readaheadMaxMib.toLong() * MiB,
    ).clamped()
}

internal fun writeDesktopEngineTuningFile(
    stateDirectory: File,
    tuning: DesktopP2pTuningConfig,
): File {
    if (!stateDirectory.exists()) {
        stateDirectory.mkdirs()
    }
    val targetFile = File(stateDirectory, DesktopEngineTuningFileName)
    val tempFile = File(stateDirectory, "$DesktopEngineTuningFileName.tmp")
    val content = tuning.toConfString()
    Files.writeString(tempFile.toPath(), content, StandardCharsets.UTF_8)
    try {
        Files.move(
            tempFile.toPath(),
            targetFile.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    } catch (_: Exception) {
        Files.move(
            tempFile.toPath(),
            targetFile.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
        )
    }
    return targetFile
}

internal data class EngineContiguousRangeSample(
    val offset: Long,
    val contiguousEnd: Long,
    val verifiedBytes: Long,
    val pieceLength: Long,
)

private val ContiguousOffsetRegex = Regex("\"offset\"\\s*:\\s*(\\d+)")
private val ContiguousEndRegex = Regex("\"contiguousEnd\"\\s*:\\s*(\\d+)")
private val ContiguousVerifiedRegex = Regex("\"verifiedBytes\"\\s*:\\s*(\\d+)")
private val ContiguousPieceLengthRegex = Regex("\"pieceLength\"\\s*:\\s*(\\d+)")

internal fun parseContiguousEndpointResponse(json: String): EngineContiguousRangeSample? {
    val offset = ContiguousOffsetRegex.find(json)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return null
    val contiguousEnd = ContiguousEndRegex.find(json)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: return null
    val verifiedBytes = ContiguousVerifiedRegex.find(json)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
    val pieceLength = ContiguousPieceLengthRegex.find(json)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
    if (offset < 0L || contiguousEnd < offset) return null
    return EngineContiguousRangeSample(
        offset = offset,
        contiguousEnd = contiguousEnd,
        verifiedBytes = verifiedBytes.coerceAtLeast(0L),
        pieceLength = pieceLength.coerceAtLeast(0L),
    )
}

/**
 * Combines libmpv's demuxer cache position with genuinely contiguous, hash-verified P2P bytes on
 * local SSD ahead of the current playback position so the seekbar accurately reflects playable
 * SSD buffer depth (Stremio-style) without overstating non-contiguous pieces.
 */
internal fun computeEffectiveBufferedPositionMs(
    positionMs: Long,
    durationMs: Long,
    mpvBufferedPositionMs: Long,
    fileSizeBytes: Long,
    contiguousReadyBytes: Long,
    verifiedFileBytes: Long = contiguousReadyBytes,
    readaheadAnchorBytes: Long = -1L,
    readaheadVerifiedEndBytes: Long = -1L,
    seekContiguousAnchorBytes: Long = -1L,
    seekContiguousEndBytes: Long = -1L,
    mpvStreamPosBytes: Long = -1L,
    mpvCacheForwardBytes: Long = -1L,
): Long {
    val safePosition = positionMs.coerceAtLeast(0L)
    val safeMpvBuffered = mpvBufferedPositionMs.coerceAtLeast(safePosition)
    if (durationMs <= 0L) return safeMpvBuffered
    val clampedMpv = safeMpvBuffered.coerceAtMost(durationMs)
    if (fileSizeBytes <= 0L) return clampedMpv

    val safeContiguous = contiguousReadyBytes.coerceIn(0L, fileSizeBytes)
    if (safeContiguous >= fileSizeBytes) {
        return durationMs
    }

    val mpvBufferedAheadMs = (clampedMpv - safePosition).coerceAtLeast(0L)
    val validStreamPos = resolveValidMpvStreamPosBytes(fileSizeBytes, safePosition, durationMs, mpvStreamPosBytes)
    val playheadByte = resolvePlayheadByteOffset(
        fileSizeBytes = fileSizeBytes,
        positionMs = safePosition,
        durationMs = durationMs,
        mpvStreamPosBytes = validStreamPos,
        mpvCacheForwardBytes = mpvCacheForwardBytes,
        mpvBufferedAheadMs = mpvBufferedAheadMs,
    )
    var verifiedContiguousEnd = if (safeContiguous > playheadByte) safeContiguous else 0L

    // Exact post-seek contiguous verified span reported by nuvio_engine's /contiguous endpoint
    // (works even while background readahead is idle or libmpv has paused its HTTP demand).
    if (seekContiguousAnchorBytes >= 0L &&
        seekContiguousEndBytes > playheadByte &&
        seekContiguousAnchorBytes <= playheadByte + (8L * MiB) &&
        verifiedFileBytes >= (seekContiguousEndBytes - seekContiguousAnchorBytes).coerceAtLeast(0L)
    ) {
        verifiedContiguousEnd = maxOf(
            verifiedContiguousEnd,
            seekContiguousEndBytes.coerceAtMost(fileSizeBytes),
        )
    }

    // When playing after a forward seek past contiguousReadyBytes, sequential readahead from the
    // seek anchor still verifies contiguous SSD bytes via loopback HTTP 206 reads.
    if (readaheadAnchorBytes >= 0L &&
        readaheadVerifiedEndBytes > playheadByte &&
        readaheadAnchorBytes <= playheadByte + (8L * MiB) &&
        verifiedFileBytes >= (readaheadVerifiedEndBytes - readaheadAnchorBytes).coerceAtLeast(0L)
    ) {
        verifiedContiguousEnd = maxOf(
            verifiedContiguousEnd,
            readaheadVerifiedEndBytes.coerceAtMost(fileSizeBytes),
        )
    }

    if (verifiedContiguousEnd <= playheadByte) {
        return clampedMpv
    }

    val avgBytesPerMs = fileSizeBytes.toDouble() / durationMs.toDouble()
    if (avgBytesPerMs <= 0.0) return clampedMpv

    // When libmpv reports both its real stream read head (`stream-pos`) and exact RAM cache bytes
    // (`fw-bytes`) plus a measured demuxer cache duration, `[playheadByte .. validStreamPos]` is
    // already measured exactly by `clampedMpv`. Only convert the EXTRA contiguous SSD bytes beyond
    // `validStreamPos` via average bitrate (with 5% VBR margin) so neither quiet VBR intros
    // under-report nor high-bitrate action scenes over-report.
    if (validStreamPos > 0L && mpvCacheForwardBytes >= 0L && clampedMpv > safePosition) {
        val extraSsdBytes = (verifiedContiguousEnd - validStreamPos).coerceAtLeast(0L)
        if (extraSsdBytes <= 0L) return clampedMpv
        val extraAheadMs = ((extraSsdBytes.toDouble() / avgBytesPerMs) * 0.95).toLong().coerceAtLeast(0L)
        return (clampedMpv + extraAheadMs).coerceIn(clampedMpv, durationMs)
    }

    val aheadBytes = (verifiedContiguousEnd - playheadByte).coerceAtLeast(0L)
    // Apply a conservative 5% VBR safety margin on estimated unplayed SSD bytes so the grey bar
    // never over-promises playable range during high-bitrate action scenes.
    val estimatedAheadMs = ((aheadBytes.toDouble() / avgBytesPerMs) * 0.95).toLong().coerceAtLeast(0L)
    val ssdBufferedMs = (safePosition + estimatedAheadMs).coerceIn(safePosition, durationMs)
    val extraFromStreamPosMs = if (validStreamPos > 0L && verifiedContiguousEnd > validStreamPos) {
        val extraBytes = verifiedContiguousEnd - validStreamPos
        val extraMs = ((extraBytes.toDouble() / avgBytesPerMs) * 0.95).toLong().coerceAtLeast(0L)
        (clampedMpv + extraMs).coerceIn(clampedMpv, durationMs)
    } else {
        clampedMpv
    }
    return maxOf(clampedMpv, ssdBufferedMs, extraFromStreamPosMs)
}

internal fun buildNuvioEngineConfig(
    stateDirectory: File,
    cacheDirectory: File,
    uploadEnabled: Boolean,
    torrentProfile: P2pTorrentProfile,
    cacheSize: P2pCacheSize,
    memoryStorageCapacityBytes: Long,
    uploadLimitBytesPerSecond: Long = DefaultDesktopP2pUploadLimitBytesPerSecond,
): NuvioEngineConfig = NuvioEngineConfig(
    dataDirectory = stateDirectory,
    cacheDirectory = cacheDirectory,
    memoryCacheCapacityBytes = if (cacheSize == P2pCacheSize.MEMORY_ONLY) {
        MemoryModeP2pMemoryCacheBytes
    } else {
        DiskModeP2pMemoryCacheBytes
    },
    diskCacheCapacityBytes = cacheSize.bytes,
    storageMode = if (cacheSize == P2pCacheSize.MEMORY_ONLY) {
        NuvioStorageMode.Memory
    } else {
        NuvioStorageMode.Disk
    },
    memoryStorageCapacityBytes = memoryStorageCapacityBytes,
    torrentProfile = when (torrentProfile) {
        P2pTorrentProfile.SOFT -> NuvioTorrentProfile.Soft
        P2pTorrentProfile.BALANCED -> NuvioTorrentProfile.Balanced
        P2pTorrentProfile.FAST -> NuvioTorrentProfile.Fast
    },
    uploadMode = when {
        !uploadEnabled || uploadLimitBytesPerSecond == 0L -> NuvioUploadMode.Disabled
        uploadLimitBytesPerSecond < 0L -> NuvioUploadMode.Unlimited
        else -> NuvioUploadMode.Limited
    },
    uploadLimitBytesPerSecond = when {
        !uploadEnabled || uploadLimitBytesPerSecond <= 0L -> 0L
        else -> uploadLimitBytesPerSecond
    },
    streamInactivityTimeoutMilliseconds = 0,
    warmTorrentTimeoutMilliseconds = 90_000,
)

internal const val MaxDesktopP2pMemoryStorageBytes = 160L * 1024L * 1024L

internal fun desktopP2pMemoryStorageCapacityBytes(totalMemoryBytes: Long): Long =
    (totalMemoryBytes / 32).coerceIn(MinP2pMemoryStorageBytes, MaxDesktopP2pMemoryStorageBytes)

internal fun migrateNestedPayloadDirectory(cacheDirectory: File) {
    val payloadDirectory = File(cacheDirectory, "payload")
    val nestedDirectory = File(payloadDirectory, "payload")
    val entries = nestedDirectory.listFiles() ?: return
    entries.forEach { entry ->
        val target = File(payloadDirectory, entry.name)
        if (target.exists() || !entry.renameTo(target)) {
            entry.deleteRecursively()
        }
    }
    nestedDirectory.deleteRecursively()
}

internal const val DefaultStaleP2pPayloadMaxAgeMs = 24L * 60L * 60L * 1000L

internal data class DesktopCachePruneResult(
    val removedPayloadDirs: Int,
    val removedDemuxerFiles: Int,
    val freedBytes: Long,
)

private interface DesktopKernel32CacheLibrary : Library {
    fun GetCompressedFileSizeW(lpFileName: WString, lpFileSizeHigh: IntByReference): Int
}

private object DesktopSparseFileSizer {
    private val isWindows: Boolean = System.getProperty("os.name")
        .orEmpty()
        .lowercase(Locale.ROOT)
        .contains("win")

    private val kernel32: DesktopKernel32CacheLibrary? by lazy {
        if (!isWindows) {
            null
        } else {
            runCatching {
                Native.load("kernel32", DesktopKernel32CacheLibrary::class.java)
            }.getOrNull()
        }
    }

    fun allocatedBytes(file: File): Long {
        val lib = kernel32
        if (lib != null) {
            val high = IntByReference(0)
            val low = runCatching { lib.GetCompressedFileSizeW(WString(file.absolutePath), high) }
                .getOrElse { -1 }
            if (low != -1 || Native.getLastError() == 0) {
                return ((high.value.toLong() and 0xFFFF_FFFFL) shl 32) or (low.toLong() and 0xFFFF_FFFFL)
            }
        }
        return file.length().coerceAtLeast(0L)
    }
}

private data class PayloadDirectoryUsage(
    val directory: File,
    val allocatedBytes: Long,
    val lastActivityMs: Long,
)

/**
 * Reclaims stale or over-budget P2P payload caches (oldest-first using sparse NTFS allocation size)
 * and cleans orphaned mpv demuxer temporary files when idle.
 */
internal fun pruneDesktopP2pAndDemuxerCaches(
    cacheDirectory: File,
    maxPayloadBytes: Long,
    protectedTorrentId: String? = null,
    stalePayloadMaxAgeMs: Long = DefaultStaleP2pPayloadMaxAgeMs,
    nowMs: Long = System.currentTimeMillis(),
    protectedTorrentIds: Set<String> = emptySet(),
): DesktopCachePruneResult {
    var removedPayloadDirs = 0
    var removedDemuxerFiles = 0
    var freedBytes = 0L

    val allProtectedIds = buildSet {
        protectedTorrentId?.trim()?.takeIf(String::isNotEmpty)?.let { add(it.lowercase(Locale.ROOT)) }
        protectedTorrentIds.forEach { id ->
            id.trim().takeIf(String::isNotEmpty)?.let { add(it.lowercase(Locale.ROOT)) }
        }
    }

    if (protectedTorrentId == null) {
        val demuxerDir = File(cacheDirectory, "mpv-demuxer")
        demuxerDir.listFiles()?.forEach { entry ->
            val size = if (entry.isFile) {
                DesktopSparseFileSizer.allocatedBytes(entry)
            } else {
                entry.walkBottomUp().filter(File::isFile).sumOf(DesktopSparseFileSizer::allocatedBytes)
            }
            if (entry.deleteRecursively()) {
                removedDemuxerFiles += 1
                freedBytes += size
            }
        }
    }

    val payloadRoot = File(cacheDirectory, "nuvio-engine/payload")
    val candidates = payloadRoot.listFiles()
        ?.asSequence()
        ?.filter(File::isDirectory)
        ?.filter { dir ->
            dir.name.lowercase(Locale.ROOT) !in allProtectedIds
        }
        ?.map { dir -> measurePayloadDirectory(dir) }
        ?.sortedBy(PayloadDirectoryUsage::lastActivityMs)
        ?.toMutableList()
        ?: mutableListOf()

    val effectiveMaxBytes = maxPayloadBytes.coerceAtLeast(0L)
    val survivors = mutableListOf<PayloadDirectoryUsage>()
    for (entry in candidates) {
        val ageMs = nowMs - entry.lastActivityMs
        val isStale = ageMs >= stalePayloadMaxAgeMs || effectiveMaxBytes == 0L
        if (isStale && entry.directory.deleteRecursively()) {
            removedPayloadDirs += 1
            freedBytes += entry.allocatedBytes
        } else {
            survivors += entry
        }
    }

    var totalRemainingBytes = survivors.sumOf(PayloadDirectoryUsage::allocatedBytes)
    for (entry in survivors) {
        if (totalRemainingBytes <= effectiveMaxBytes) break
        if (entry.directory.deleteRecursively()) {
            removedPayloadDirs += 1
            freedBytes += entry.allocatedBytes
            totalRemainingBytes = (totalRemainingBytes - entry.allocatedBytes).coerceAtLeast(0L)
        }
    }

    return DesktopCachePruneResult(
        removedPayloadDirs = removedPayloadDirs,
        removedDemuxerFiles = removedDemuxerFiles,
        freedBytes = freedBytes,
    )
}

internal fun desktopAllocatedDirectoryBytes(directory: File): Long {
    if (!directory.exists()) return 0L
    if (directory.isFile) return DesktopSparseFileSizer.allocatedBytes(directory)
    return directory.walkTopDown()
        .filter(File::isFile)
        .sumOf(DesktopSparseFileSizer::allocatedBytes)
}

private fun measurePayloadDirectory(directory: File): PayloadDirectoryUsage {
    var totalBytes = 0L
    var newestModified = directory.lastModified()
    directory.walkTopDown().forEach { node ->
        val modified = node.lastModified()
        if (modified > newestModified) {
            newestModified = modified
        }
        if (node.isFile) {
            totalBytes += DesktopSparseFileSizer.allocatedBytes(node)
        }
    }
    return PayloadDirectoryUsage(
        directory = directory,
        allocatedBytes = totalBytes,
        lastActivityMs = newestModified,
    )
}

internal fun unexpectedStreamStopError(
    requestId: Long,
    eventStreamId: String?,
    currentStreamId: String?,
    message: String?,
    fallbackMessage: String,
): P2pStreamingState.Error? {
    if (requestId != 0L || currentStreamId == null || eventStreamId != currentStreamId) {
        return null
    }
    return P2pStreamingState.Error(message?.trim()?.takeIf(String::isNotEmpty) ?: fallbackMessage)
}

internal fun unexpectedTorrentError(
    requestId: Long,
    eventTorrentId: String?,
    currentTorrentId: String?,
    message: String?,
    fallbackMessage: String,
): P2pStreamingState.Error? {
    if (requestId != 0L ||
        eventTorrentId == null ||
        currentTorrentId == null ||
        eventTorrentId != currentTorrentId
    ) {
        return null
    }
    return P2pStreamingState.Error(message?.trim()?.takeIf(String::isNotEmpty) ?: fallbackMessage)
}
