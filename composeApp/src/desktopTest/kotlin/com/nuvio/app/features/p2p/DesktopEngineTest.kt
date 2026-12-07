package com.nuvio.app.features.p2p

import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.nuvio.engine.NuvioEngineRuntime
import com.nuvio.app.features.settings.DesktopP2pRequestQueueMode
import com.nuvio.app.features.settings.DesktopP2pSpeedProfile
import com.nuvio.app.features.settings.DesktopP2pTuningState
import com.nuvio.app.features.settings.desktopP2pTuningForPreset
import com.nuvio.engine.NuvioStorageMode
import com.nuvio.engine.NuvioTorrentProfile
import com.nuvio.engine.NuvioUploadMode
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopEngineTest {
    @Test
    fun appOwnedRoutesDisableAutomaticInactivityExpiry() {
        val uploading = buildNuvioEngineConfig(
            stateDirectory = File("state"),
            cacheDirectory = File("cache"),
            uploadEnabled = true,
            torrentProfile = P2pTorrentProfile.FAST,
            cacheSize = P2pCacheSize.GB_5,
            memoryStorageCapacityBytes = MinP2pMemoryStorageBytes,
        )
        val downloadOnly = buildNuvioEngineConfig(
            stateDirectory = File("state"),
            cacheDirectory = File("cache"),
            uploadEnabled = false,
            torrentProfile = P2pTorrentProfile.SOFT,
            cacheSize = P2pCacheSize.NONE,
            memoryStorageCapacityBytes = MinP2pMemoryStorageBytes,
        )

        assertEquals(-1L, DefaultDesktopP2pUploadLimitBytesPerSecond)
        assertEquals(0, uploading.streamInactivityTimeoutMilliseconds)
        assertEquals(NuvioUploadMode.Unlimited, uploading.uploadMode)
        assertEquals(0L, uploading.uploadLimitBytesPerSecond)
        assertEquals(NuvioTorrentProfile.Fast, uploading.torrentProfile)
        assertEquals(P2pCacheSize.GB_5.bytes, uploading.diskCacheCapacityBytes)
        assertEquals(NuvioUploadMode.Disabled, downloadOnly.uploadMode)
        assertEquals(0L, downloadOnly.uploadLimitBytesPerSecond)
        assertEquals(NuvioTorrentProfile.Soft, downloadOnly.torrentProfile)
        assertEquals(0L, downloadOnly.diskCacheCapacityBytes)
        assertEquals(NuvioStorageMode.Disk, uploading.storageMode)
        assertEquals(NuvioStorageMode.Disk, downloadOnly.storageMode)

        val cappedUpload = buildNuvioEngineConfig(
            stateDirectory = File("state"),
            cacheDirectory = File("cache"),
            uploadEnabled = true,
            torrentProfile = P2pTorrentProfile.BALANCED,
            cacheSize = P2pCacheSize.GB_2,
            memoryStorageCapacityBytes = MinP2pMemoryStorageBytes,
            uploadLimitBytesPerSecond = 512L * 1024L,
        )
        assertEquals(NuvioUploadMode.Limited, cappedUpload.uploadMode)
        assertEquals(512L * 1024L, cappedUpload.uploadLimitBytesPerSecond)

        val customCap = buildNuvioEngineConfig(
            stateDirectory = File("state"),
            cacheDirectory = File("cache"),
            uploadEnabled = true,
            torrentProfile = P2pTorrentProfile.BALANCED,
            cacheSize = P2pCacheSize.GB_2,
            memoryStorageCapacityBytes = MinP2pMemoryStorageBytes,
            uploadLimitBytesPerSecond = 512L * 1024L,
        )
        assertEquals(NuvioUploadMode.Limited, customCap.uploadMode)
        assertEquals(512L * 1024L, customCap.uploadLimitBytesPerSecond)
    }

    @Test
    fun memoryOnlyCacheSelectsEngineMemoryStorage() {
        val config = buildNuvioEngineConfig(
            stateDirectory = File("state"),
            cacheDirectory = File("cache"),
            uploadEnabled = true,
            torrentProfile = P2pTorrentProfile.BALANCED,
            cacheSize = P2pCacheSize.MEMORY_ONLY,
            memoryStorageCapacityBytes = 256L * 1024L * 1024L,
        )

        assertEquals(NuvioStorageMode.Memory, config.storageMode)
        assertEquals(256L * 1024L * 1024L, config.memoryStorageCapacityBytes)
        assertEquals(0L, config.diskCacheCapacityBytes)
    }

    @Test
    fun memoryStorageCapacityFollowsSystemMemoryWithinDesktopBounds() {
        val mib = 1024L * 1024L
        val gib = 1024L * mib
        assertEquals(MinP2pMemoryStorageBytes, desktopP2pMemoryStorageCapacityBytes(0L))
        assertEquals(MinP2pMemoryStorageBytes, desktopP2pMemoryStorageCapacityBytes(512L * mib))
        assertEquals(MaxDesktopP2pMemoryStorageBytes, desktopP2pMemoryStorageCapacityBytes(8L * gib))
        assertEquals(MaxDesktopP2pMemoryStorageBytes, desktopP2pMemoryStorageCapacityBytes(16L * gib))
        assertEquals(MaxDesktopP2pMemoryStorageBytes, desktopP2pMemoryStorageCapacityBytes(64L * gib))
    }

    @Test
    fun matchingUnsolicitedStopBecomesTerminalError() {
        assertEquals(
            P2pStreamingState.Error("stream expired after inactivity"),
            unexpectedStreamStopError(0L, "stream", "stream", "stream expired after inactivity", "unknown"),
        )
        assertEquals(
            P2pStreamingState.Error("unknown"),
            unexpectedStreamStopError(0L, "stream", "stream", "  ", "unknown"),
        )
    }

    @Test
    fun explicitAndStaleEventsAreIgnored() {
        assertNull(unexpectedStreamStopError(7L, "stream", "stream", "stopped", "unknown"))
        assertNull(unexpectedStreamStopError(0L, "old-stream", "stream", "stopped", "unknown"))
        assertNull(unexpectedTorrentError(9L, "torrent", "torrent", "failed", "unknown"))
        assertNull(unexpectedTorrentError(0L, "old-torrent", "torrent", "failed", "unknown"))
        assertNull(unexpectedTorrentError(0L, null, "torrent", "disk cache budget exceeded", "unknown"))
        assertEquals(
            P2pStreamingState.Error("file write failed"),
            unexpectedTorrentError(0L, "torrent", "torrent", "file write failed", "unknown"),
        )
    }

    @Test
    fun libraryNamesMatchPackagedFiles() {
        assertEquals("libnuvio_engine.dylib", DesktopEngineLibrary.libraryName(DesktopHostOs.MACOS))
        assertEquals("nuvio_engine.dll", DesktopEngineLibrary.libraryName(DesktopHostOs.WINDOWS))
        assertEquals("libnuvio_engine.so", DesktopEngineLibrary.libraryName(DesktopHostOs.LINUX))
    }

    @Test
    fun bundledLibraryLoadsAndCreatesEngine() {
        val runtime = NuvioEngineRuntime.load(DesktopEngineLibrary.resolve())
        assertEquals("0.1.7", runtime.version)

        val root = Files.createTempDirectory("nuvio-engine-desktop-").toFile()
        try {
            val engine = runtime.create(
                buildNuvioEngineConfig(
                    stateDirectory = File(root, "state").apply { mkdirs() },
                    cacheDirectory = File(root, "cache").apply { mkdirs() },
                    uploadEnabled = false,
                    torrentProfile = P2pTorrentProfile.BALANCED,
                    cacheSize = P2pCacheSize.NONE,
                    memoryStorageCapacityBytes = MinP2pMemoryStorageBytes,
                ),
            )
            engine.close()

            val limitedEngine = runtime.create(
                buildNuvioEngineConfig(
                    stateDirectory = File(root, "state-limited").apply { mkdirs() },
                    cacheDirectory = File(root, "cache-limited").apply { mkdirs() },
                    uploadEnabled = true,
                    torrentProfile = P2pTorrentProfile.FAST,
                    cacheSize = P2pCacheSize.NONE,
                    memoryStorageCapacityBytes = MinP2pMemoryStorageBytes,
                ),
            )
            limitedEngine.close()
            assertTrue(root.isDirectory)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun nestedPayloadMovesToTheEnginePayloadDirectory() {
        val cacheDirectory = Files.createTempDirectory("nuvio-engine-cache-").toFile()
        try {
            val legacy = File(cacheDirectory, "payload/payload/$TORRENT_ID").apply { mkdirs() }
            File(legacy, "video.mkv").writeText("cached")

            migrateNestedPayloadDirectory(cacheDirectory)

            assertEquals("cached", File(cacheDirectory, "payload/$TORRENT_ID/video.mkv").readText())
            assertFalse(File(cacheDirectory, "payload/payload").exists())
        } finally {
            cacheDirectory.deleteRecursively()
        }
    }

    @Test
    fun nestedPayloadNeverReplacesCurrentPayload() {
        val cacheDirectory = Files.createTempDirectory("nuvio-engine-cache-").toFile()
        try {
            val current = File(cacheDirectory, "payload/$TORRENT_ID").apply { mkdirs() }
            File(current, "video.mkv").writeText("current")
            val legacy = File(cacheDirectory, "payload/payload/$TORRENT_ID").apply { mkdirs() }
            File(legacy, "video.mkv").writeText("stale")

            migrateNestedPayloadDirectory(cacheDirectory)

            assertEquals("current", File(current, "video.mkv").readText())
            assertFalse(File(cacheDirectory, "payload/payload").exists())
        } finally {
            cacheDirectory.deleteRecursively()
        }
    }

    @Test
    fun missingNestedPayloadLeavesCacheUntouched() {
        val cacheDirectory = Files.createTempDirectory("nuvio-engine-cache-").toFile()
        try {
            migrateNestedPayloadDirectory(cacheDirectory)

            assertTrue(cacheDirectory.listFiles().isNullOrEmpty())
        } finally {
            cacheDirectory.deleteRecursively()
        }
    }

    @Test
    fun prunesStaleAndOverBudgetPayloadsAndOrphanedDemuxerFiles() {
        val cacheDirectory = Files.createTempDirectory("nuvio-prune-cache-").toFile()
        try {
            val nowMs = 10_000_000_000L
            val staleDir = File(cacheDirectory, "nuvio-engine/payload/1111111111111111111111111111111111111111").apply { mkdirs() }
            val olderDir = File(cacheDirectory, "nuvio-engine/payload/2222222222222222222222222222222222222222").apply { mkdirs() }
            val newerDir = File(cacheDirectory, "nuvio-engine/payload/3333333333333333333333333333333333333333").apply { mkdirs() }
            val activeDir = File(cacheDirectory, "nuvio-engine/payload/$TORRENT_ID").apply { mkdirs() }

            val staleFile = File(staleDir, "stale.mkv").apply { writeBytes(ByteArray(40)) }
            val olderFile = File(olderDir, "older.mkv").apply { writeBytes(ByteArray(60)) }
            val newerFile = File(newerDir, "newer.mkv").apply { writeBytes(ByteArray(60)) }
            val activeFile = File(activeDir, "active.mkv").apply { writeBytes(ByteArray(100)) }

            staleFile.setLastModified(nowMs - DefaultStaleP2pPayloadMaxAgeMs - 1_000L)
            staleDir.setLastModified(nowMs - DefaultStaleP2pPayloadMaxAgeMs - 1_000L)
            olderFile.setLastModified(nowMs - 120_000L)
            olderDir.setLastModified(nowMs - 120_000L)
            newerFile.setLastModified(nowMs - 10_000L)
            newerDir.setLastModified(nowMs - 10_000L)
            activeFile.setLastModified(nowMs - DefaultStaleP2pPayloadMaxAgeMs - 5_000L)
            activeDir.setLastModified(nowMs - DefaultStaleP2pPayloadMaxAgeMs - 5_000L)

            val demuxerDir = File(cacheDirectory, "mpv-demuxer").apply { mkdirs() }
            val demuxerTemp = File(demuxerDir, "mpv-cache-abc.dat").apply { writeBytes(ByteArray(32)) }

            // While an active torrent is protected, demuxer files remain and only inactive stale/over-budget dirs are pruned.
            val activePass = pruneDesktopP2pAndDemuxerCaches(
                cacheDirectory = cacheDirectory,
                maxPayloadBytes = 80L,
                protectedTorrentId = TORRENT_ID,
                nowMs = nowMs,
            )
            assertEquals(2, activePass.removedPayloadDirs)
            assertEquals(0, activePass.removedDemuxerFiles)
            assertFalse(staleDir.exists())
            assertFalse(olderDir.exists())
            assertTrue(newerDir.exists())
            assertTrue(activeDir.exists())
            assertTrue(demuxerTemp.exists())

            // When idle (protectedTorrentId == null), orphaned demuxer files are cleaned up too.
            val idlePass = pruneDesktopP2pAndDemuxerCaches(
                cacheDirectory = cacheDirectory,
                maxPayloadBytes = 500L,
                protectedTorrentId = null,
                nowMs = nowMs,
            )
            assertEquals(1, idlePass.removedDemuxerFiles)
            assertFalse(demuxerTemp.exists())
            assertTrue(demuxerDir.isDirectory)
        } finally {
            cacheDirectory.deleteRecursively()
        }
    }

    @Test
    fun buildsInitialReadaheadRangesForSequentialPrebuffering() {
        val mib = 1024L * 1024L
        assertTrue(buildInitialReadaheadRanges(0L).isEmpty())
        assertTrue(buildInitialReadaheadRanges(4L * mib).isEmpty())

        val thirtyMbRanges = buildInitialReadaheadRanges(30L * mib)
        assertEquals(
            listOf(
                (4L * mib) until (20L * mib),
                (20L * mib) until (30L * mib),
            ),
            thirtyMbRanges,
        )

        val movieBytes = (3.5 * 1024.0 * mib).toLong()
        val movieRanges = buildInitialReadaheadRanges(movieBytes)
        assertEquals(8, movieRanges.size)
        assertEquals(InitialP2pReadaheadStartBytes, movieRanges.first().first)
        assertEquals(InitialP2pReadaheadTargetBytes - 1L, movieRanges.last().last)
        for (i in 1 until movieRanges.size) {
            assertEquals(movieRanges[i - 1].last + 1L, movieRanges[i].first)
        }
    }

    @Test
    fun scalesAdaptiveReadaheadForSmallEpisodesMediumEpisodesMoviesAndSeasonPacks() {
        val mib = 1024L * 1024L
        val gib = 1024L * mib

        // Small anime / sitcom episode (~180 MiB) in a season pack (fileIndex = 5):
        val smallEpBytes = 180L * mib
        val smallProfile = buildAdaptiveReadaheadProfile(
            fileSizeBytes = smallEpBytes,
            fileIndex = 5,
            preloadTargetBytes = 1536L * mib,
            cacheSize = P2pCacheSize.GB_2,
        )
        assertEquals(2L * mib, smallProfile.startOffsetBytes)
        assertEquals(1L * mib, smallProfile.triggerBytes)
        assertEquals(4L * mib, smallProfile.initialChunkBytes)
        assertEquals(4L * mib, smallProfile.steadyChunkBytes)
        // Entire small episode fits inside the SSD readahead window.
        assertEquals(smallEpBytes, smallProfile.windowBytes)
        assertEquals((smallEpBytes - 512L * 1024L) until smallEpBytes, smallProfile.eofTailRange)

        // Tiny episode / clip (~10 MiB): trigger & EOF tail scale smoothly below 1 MiB.
        val tinyEpBytes = 10L * mib
        val tinyProfile = buildAdaptiveReadaheadProfile(
            fileSizeBytes = tinyEpBytes,
            fileIndex = 2,
            preloadTargetBytes = 512L * mib,
            cacheSize = P2pCacheSize.GB_2,
        )
        assertEquals(1L * mib, tinyProfile.startOffsetBytes)
        assertEquals(640L * 1024L, tinyProfile.triggerBytes)
        assertEquals((tinyEpBytes - 512L * 1024L) until tinyEpBytes, tinyProfile.eofTailRange)

        // Medium 1080p TV episode (~900 MiB) in a multi-file season pack (fileIndex = 3):
        val medEpBytes = 900L * mib
        val medProfile = buildAdaptiveReadaheadProfile(
            fileSizeBytes = medEpBytes,
            fileIndex = 3,
            preloadTargetBytes = 1536L * mib,
            cacheSize = P2pCacheSize.GB_2,
        )
        assertEquals(4L * mib, medProfile.initialChunkBytes)
        assertEquals(8L * mib, medProfile.steadyChunkBytes)
        assertEquals(medEpBytes, medProfile.windowBytes)
        assertEquals((medEpBytes - 1L * mib) until medEpBytes, medProfile.eofTailRange)

        val medRanges = buildAdaptiveReadaheadRanges(medEpBytes, anchorByteOffset = 0L, profile = medProfile)
        assertTrue(medRanges.isNotEmpty())
        assertEquals(4L * mib, medRanges[0].last - medRanges[0].first + 1L)
        assertEquals(4L * mib, medRanges[1].last - medRanges[1].first + 1L)
        assertEquals(8L * mib, medRanges[2].last - medRanges[2].first + 1L)
        assertEquals(medEpBytes - 1L, medRanges.last().last)

        // 4K movie (~12 GiB) resuming mid-movie at 3 GiB: readahead starts at 3 GiB, NOT byte 4 MiB!
        val movieBytes = 12L * gib
        val movieProfile = buildAdaptiveReadaheadProfile(
            fileSizeBytes = movieBytes,
            fileIndex = 0,
            preloadTargetBytes = 1536L * mib,
            cacheSize = P2pCacheSize.GB_5,
        )
        assertEquals(8L * mib, movieProfile.initialChunkBytes)
        assertEquals(16L * mib, movieProfile.steadyChunkBytes)
        assertEquals(1536L * mib, movieProfile.windowBytes)
        val resumeAnchor = 3L * gib
        val resumeRanges = buildAdaptiveReadaheadRanges(movieBytes, anchorByteOffset = resumeAnchor, profile = movieProfile)
        assertEquals(resumeAnchor, resumeRanges.first().first)
        assertEquals(resumeAnchor + 1536L * mib - 1L, resumeRanges.last().last)
        for (i in 1 until resumeRanges.size) {
            assertEquals(resumeRanges[i - 1].last + 1L, resumeRanges[i].first)
        }
    }

    @Test
    fun enforcesDesktopRamBudgetBoundsInEngineConfigAndReadaheadWindow() {
        val mib = 1024L * 1024L
        val diskConfig = buildNuvioEngineConfig(
            stateDirectory = File("state"),
            cacheDirectory = File("cache"),
            uploadEnabled = true,
            torrentProfile = P2pTorrentProfile.BALANCED,
            cacheSize = P2pCacheSize.GB_2,
            memoryStorageCapacityBytes = desktopP2pMemoryStorageCapacityBytes(32L * 1024L * mib),
        )
        assertEquals(DiskModeP2pMemoryCacheBytes, diskConfig.memoryCacheCapacityBytes)
        assertEquals(48L * mib, diskConfig.memoryCacheCapacityBytes)
        assertTrue(diskConfig.memoryCacheCapacityBytes <= 48L * mib)
        assertEquals(MaxDesktopP2pMemoryStorageBytes, diskConfig.memoryStorageCapacityBytes)
        assertTrue(MaxDesktopP2pMemoryStorageBytes <= 160L * mib)

        val memOnlyConfig = buildNuvioEngineConfig(
            stateDirectory = File("state"),
            cacheDirectory = File("cache"),
            uploadEnabled = false,
            torrentProfile = P2pTorrentProfile.BALANCED,
            cacheSize = P2pCacheSize.MEMORY_ONLY,
            memoryStorageCapacityBytes = MaxDesktopP2pMemoryStorageBytes,
        )
        assertEquals(MemoryModeP2pMemoryCacheBytes, memOnlyConfig.memoryCacheCapacityBytes)

        // Memory-only readahead window is strictly capped so RAM never spikes.
        val memOnlyWindow = computeAdaptiveReadaheadWindowBytes(
            fileSizeBytes = 10L * 1024L * mib,
            preloadTargetBytes = 3072L * mib,
            cacheSize = P2pCacheSize.MEMORY_ONLY,
            memoryStorageCapacityBytes = MaxDesktopP2pMemoryStorageBytes,
        )
        assertTrue(memOnlyWindow <= MemoryOnlyReadaheadCapBytes)

        val noDiskWindow = computeAdaptiveReadaheadWindowBytes(
            fileSizeBytes = 10L * 1024L * mib,
            preloadTargetBytes = 3072L * mib,
            cacheSize = P2pCacheSize.NONE,
        )
        assertEquals(NoDiskCacheReadaheadCapBytes, noDiskWindow)

        // Disk mode window respects 75% of cache size (e.g. GB_2 -> 1.5 GiB max even on 3 GiB target).
        val gb2Window = computeAdaptiveReadaheadWindowBytes(
            fileSizeBytes = 10L * 1024L * mib,
            preloadTargetBytes = 3072L * mib,
            cacheSize = P2pCacheSize.GB_2,
        )
        assertEquals(1536L * mib, gb2Window)
    }

    @Test
    fun computesEffectiveBufferedPositionFromMpvAndContiguousSsdProgress() {
        val mib = 1024L * 1024L
        val durationMs = 3_600_000L // 60 min
        val fileSize = 1_000L * mib

        // 1) Contiguous 30% on SSD ahead of 5% playhead extends grey bar smoothly with 5% VBR margin.
        val at3MinPos = 180_000L // 5%
        val mpvBuf = 200_000L
        val buffered30Pct = computeEffectiveBufferedPositionMs(
            positionMs = at3MinPos,
            durationMs = durationMs,
            mpvBufferedPositionMs = mpvBuf,
            fileSizeBytes = fileSize,
            contiguousReadyBytes = 300L * mib,
        )
        // 25% ahead = 900_000ms * 0.95 = 855_000ms -> 1_035_000ms total.
        assertEquals(1_035_000L, buffered30Pct)

        // 2) Fully cached (100% contiguous) reports full duration immediately.
        assertEquals(
            durationMs,
            computeEffectiveBufferedPositionMs(
                positionMs = at3MinPos,
                durationMs = durationMs,
                mpvBufferedPositionMs = mpvBuf,
                fileSizeBytes = fileSize,
                contiguousReadyBytes = fileSize,
            ),
        )

        // 3) Non-contiguous verified bytes alone (after seeking past contiguous prefix without
        //    verified contiguous readahead) MUST NOT inflate the grey bar beyond libmpv's cache.
        val seekPosMs = 1_800_000L // 50%
        assertEquals(
            1_820_000L,
            computeEffectiveBufferedPositionMs(
                positionMs = seekPosMs,
                durationMs = durationMs,
                mpvBufferedPositionMs = 1_820_000L,
                fileSizeBytes = fileSize,
                contiguousReadyBytes = 100L * mib, // only 10% from start
                verifiedFileBytes = 700L * mib, // scattered non-contiguous pieces!
            ),
        )

        // 4) After a forward seek, verified contiguous sequential readahead starting from the seek
        //    anchor accurately extends the grey bar ahead of the playhead.
        val postSeekBuffered = computeEffectiveBufferedPositionMs(
            positionMs = seekPosMs,
            durationMs = durationMs,
            mpvBufferedPositionMs = 1_820_000L,
            fileSizeBytes = fileSize,
            contiguousReadyBytes = 100L * mib,
            verifiedFileBytes = 300L * mib,
            readaheadAnchorBytes = 500L * mib,
            readaheadVerifiedEndBytes = 700L * mib, // 200 MiB contiguous ahead of 50% playhead!
        )
        // 20% ahead = 720_000ms * 0.95 = 684_000ms -> 2_484_000ms.
        assertEquals(2_484_000L, postSeekBuffered)
    }

    @Test
    fun readaheadCursorDoesNotResetDuringDeepPostSeekBufferingButReanchorsOnBackwardJump() {
        val mib = 1024L * 1024L

        // Initial uninitialized cursor must anchor.
        assertTrue(
            shouldReanchorReadaheadCursor(
                seekChanged = false,
                cursorByte = -1L,
                anchorByte = -1L,
                playheadByte = 0L,
            ),
        )

        // Normal start from byte 0 with 400 MiB buffered ahead must NOT reset.
        assertFalse(
            shouldReanchorReadaheadCursor(
                seekChanged = false,
                cursorByte = 400L * mib,
                anchorByte = 0L,
                playheadByte = 12L * mib,
            ),
        )

        // Post-seek forward playback with 200 MiB (>32 MiB!) buffered ahead must NOT reset!
        assertFalse(
            shouldReanchorReadaheadCursor(
                seekChanged = false,
                cursorByte = 700L * mib,
                anchorByte = 500L * mib,
                playheadByte = 505L * mib,
            ),
        )

        // Small backward keyframe jitter within 2 MiB of anchor must NOT reset.
        assertFalse(
            shouldReanchorReadaheadCursor(
                seekChanged = false,
                cursorByte = 620L * mib,
                anchorByte = 500L * mib,
                playheadByte = 499L * mib,
            ),
        )

        // Genuine backward jump behind anchor (>2 MiB) MUST re-anchor.
        assertTrue(
            shouldReanchorReadaheadCursor(
                seekChanged = false,
                cursorByte = 700L * mib,
                anchorByte = 500L * mib,
                playheadByte = 300L * mib,
            ),
        )

        // Playhead outrunning cursor MUST re-anchor.
        assertTrue(
            shouldReanchorReadaheadCursor(
                seekChanged = false,
                cursorByte = 520L * mib,
                anchorByte = 500L * mib,
                playheadByte = 600L * mib,
            ),
        )

        // Explicit seek signal always re-anchors.
        assertTrue(
            shouldReanchorReadaheadCursor(
                seekChanged = true,
                cursorByte = 700L * mib,
                anchorByte = 500L * mib,
                playheadByte = 510L * mib,
            ),
        )
    }

    @Test
    fun startupGateAndBufferingPreemptionProtectUrgentPiecePlayback() {
        val mib = 1024L * 1024L
        val gib = 1024L * mib

        // 4K movie (~10.5 GiB): waits up to 8 MiB before sequential readahead engages.
        assertEquals(
            8L * mib,
            computeStartupReadaheadGateBytes(fileSizeBytes = 10L * gib, triggerBytes = 1L * mib),
        )
        // Small episode (~200 MiB): waits 2 MiB so Piece 0 engages quickly.
        assertEquals(
            2L * mib,
            computeStartupReadaheadGateBytes(fileSizeBytes = 200L * mib, triggerBytes = 1L * mib),
        )

        // Buffering preemption yields immediately when readahead is > 4 MiB ahead of playhead.
        assertTrue(
            shouldPreemptReadaheadForBuffering(
                isBuffering = true,
                playheadByte = 20L * mib,
                cursorByte = 32L * mib,
            ),
        )
        // Does not preempt when readahead is right at the playhead or playback is healthy.
        assertFalse(
            shouldPreemptReadaheadForBuffering(
                isBuffering = true,
                playheadByte = 20L * mib,
                cursorByte = 22L * mib,
            ),
        )
        assertFalse(
            shouldPreemptReadaheadForBuffering(
                isBuffering = false,
                playheadByte = 20L * mib,
                cursorByte = 100L * mib,
            ),
        )
    }

    @Test
    fun gatesLiveReadaheadOnMpvBufferHealthWithHysteresis() {
        // Do not engage background readahead while probing, buffering, or below 25s RAM cushion.
        assertFalse(shouldEngageBackgroundReadahead(isBuffering = false, durationMs = 0L, mpvBufferedAheadMs = 30_000L))
        assertFalse(shouldEngageBackgroundReadahead(isBuffering = true, durationMs = 3_600_000L, mpvBufferedAheadMs = 30_000L))
        assertFalse(shouldEngageBackgroundReadahead(isBuffering = false, durationMs = 3_600_000L, mpvBufferedAheadMs = 24_999L))
        assertTrue(shouldEngageBackgroundReadahead(isBuffering = false, durationMs = 3_600_000L, mpvBufferedAheadMs = ReadaheadResumeMpvBufferMs))

        // Yield proactively if buffering or RAM cushion drops below 15s; stay engaged at >= 15s when healthy.
        assertTrue(shouldYieldBackgroundReadahead(isBuffering = true, mpvBufferedAheadMs = 40_000L))
        assertTrue(shouldYieldBackgroundReadahead(isBuffering = false, mpvBufferedAheadMs = 14_999L))
        assertFalse(shouldYieldBackgroundReadahead(isBuffering = false, mpvBufferedAheadMs = ReadaheadPauseMpvBufferMs))
        assertFalse(shouldYieldBackgroundReadahead(isBuffering = false, mpvBufferedAheadMs = 22_000L))
    }

    @Test
    fun protectsMultiplePreloadedTorrentsFromCachePruningAndComputesPreloadTargets() {
        val mib = 1024L * 1024L
        assertEquals(250L * mib, computePreloadTargetBytes(1000L * mib, 25))
        assertEquals(500L * mib, computePreloadTargetBytes(1000L * mib, 50))
        assertEquals(1000L * mib, computePreloadTargetBytes(1000L * mib, 100))
        assertEquals(1000L * mib, computePreloadTargetBytes(1000L * mib, 150))
        assertEquals(10L * mib, computePreloadTargetBytes(1000L * mib, 0)) // clamped to 1%

        val cacheDirectory = Files.createTempDirectory("nuvio-preload-protect-").toFile()
        try {
            val nowMs = 20_000_000_000L
            val preloadedA = File(cacheDirectory, "nuvio-engine/payload/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa").apply { mkdirs() }
            val preloadedB = File(cacheDirectory, "nuvio-engine/payload/bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb").apply { mkdirs() }
            val staleOther = File(cacheDirectory, "nuvio-engine/payload/cccccccccccccccccccccccccccccccccccccccc").apply { mkdirs() }

            listOf(preloadedA, preloadedB, staleOther).forEach { dir ->
                val f = File(dir, "ep.mkv").apply { writeBytes(ByteArray(128)) }
                f.setLastModified(nowMs - DefaultStaleP2pPayloadMaxAgeMs - 5_000L)
                dir.setLastModified(nowMs - DefaultStaleP2pPayloadMaxAgeMs - 5_000L)
            }

            val result = pruneDesktopP2pAndDemuxerCaches(
                cacheDirectory = cacheDirectory,
                maxPayloadBytes = 0L,
                protectedTorrentId = null,
                nowMs = nowMs,
                protectedTorrentIds = setOf(
                    "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                    "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                ),
            )
            assertEquals(1, result.removedPayloadDirs)
            assertTrue(preloadedA.exists())
            assertTrue(preloadedB.exists())
            assertFalse(staleOther.exists())
        } finally {
            cacheDirectory.deleteRecursively()
        }
    }

    @Test
    fun serializesAndClampsDesktopEngineTuningConfAtomically() {
        val mib = 1024L * 1024L

        val safe = desktopP2pTuningForPreset(DesktopP2pSpeedProfile.Safe).toEngineTuningConfig()
        assertEquals(80, safe.connectionsLimit)
        assertEquals(50, safe.connectionSpeed)
        assertEquals(50, safe.torrentConnectBoost)
        assertEquals(192, safe.maxOutRequestQueue)
        assertEquals(1, safe.requestQueueTimeSeconds)
        assertEquals(6, safe.requestTimeoutSeconds)
        assertEquals(5, safe.peerConnectTimeoutSeconds)
        assertEquals(20, safe.handshakeTimeoutSeconds)
        assertTrue(safe.enableOutgoingUtp && safe.enableIncomingUtp)
        assertEquals(16L * mib, safe.maxQueuedDiskBytes)
        assertEquals(4, safe.aioThreads)
        assertEquals(12L * mib, safe.criticalWindowBytes)
        assertEquals(24, safe.criticalPieceLimit)
        assertEquals(48L * mib, safe.playbackWindowBytes)
        assertEquals(256L * mib, safe.readaheadMaxBytes)

        val balanced = desktopP2pTuningForPreset(DesktopP2pSpeedProfile.Balanced).toEngineTuningConfig()
        assertEquals(250, balanced.connectionsLimit)
        assertEquals(192, balanced.maxOutRequestQueue)
        assertEquals(1, balanced.requestQueueTimeSeconds)
        assertEquals(32L * mib, balanced.maxQueuedDiskBytes)
        assertEquals(8, balanced.aioThreads)
        assertEquals(512L * mib, balanced.readaheadMaxBytes)

        val fast = desktopP2pTuningForPreset(DesktopP2pSpeedProfile.Fast).toEngineTuningConfig()
        assertEquals(450, fast.connectionsLimit)
        assertEquals(250, fast.connectionSpeed)
        assertEquals(256, fast.maxOutRequestQueue)
        assertEquals(1, fast.requestQueueTimeSeconds)
        assertEquals(32L * mib, fast.maxQueuedDiskBytes)
        assertEquals(48L * mib, fast.criticalWindowBytes)
        assertEquals(48, fast.criticalPieceLimit)
        assertEquals(128L * mib, fast.playbackWindowBytes)
        assertEquals(768L * mib, fast.readaheadMaxBytes)

        val turbo = desktopP2pTuningForPreset(DesktopP2pSpeedProfile.Turbo).toEngineTuningConfig()
        assertEquals(550, turbo.connectionsLimit)
        assertEquals(300, turbo.connectionSpeed)
        assertEquals(384, turbo.maxOutRequestQueue)
        assertEquals(2, turbo.requestQueueTimeSeconds)
        assertEquals(8, turbo.requestTimeoutSeconds)
        assertEquals(48L * mib, turbo.maxQueuedDiskBytes)
        assertEquals(48L * mib, turbo.criticalWindowBytes)
        assertEquals(64, turbo.criticalPieceLimit)
        assertEquals(128L * mib, turbo.playbackWindowBytes)
        assertEquals(1024L * mib, turbo.readaheadMaxBytes)

        // Extreme out-of-range values clamp strictly to safe floors/ceilings so playback is never crippled.
        val clampedLow = DesktopP2pTuningState(
            speedProfile = DesktopP2pSpeedProfile.Custom,
            maxConnections = 5,
            connectionSpeed = 1,
            torrentConnectBoost = 1,
            requestQueueMode = DesktopP2pRequestQueueMode.Standard,
            requestTimeoutSeconds = 1,
            peerConnectTimeoutSeconds = 0,
            handshakeTimeoutSeconds = 2,
            enableUtp = false,
            maxQueuedDiskMib = 1,
            aioThreads = 1,
            criticalWindowMib = 1,
            criticalPieceLimit = 2,
            playbackWindowMib = 4,
            readaheadMaxMib = 16,
        ).toEngineTuningConfig()
        assertEquals(80, clampedLow.connectionsLimit)
        assertEquals(40, clampedLow.connectionSpeed)
        assertEquals(192, clampedLow.maxOutRequestQueue)
        assertEquals(1, clampedLow.requestQueueTimeSeconds)
        assertEquals(6, clampedLow.requestTimeoutSeconds)

        // Direct config clamping enforces seek-friendly 128..500 queue depth and 1..5s queue time floors.
        val rawFloorClamped = clampedLow.copy(maxOutRequestQueue = 32, requestQueueTimeSeconds = 0).clamped()
        assertEquals(128, rawFloorClamped.maxOutRequestQueue)
        assertEquals(1, rawFloorClamped.requestQueueTimeSeconds)
        assertEquals(3, clampedLow.peerConnectTimeoutSeconds)
        assertEquals(15, clampedLow.handshakeTimeoutSeconds)
        assertFalse(clampedLow.enableOutgoingUtp)
        assertEquals(16L * mib, clampedLow.maxQueuedDiskBytes)
        assertEquals(4, clampedLow.aioThreads)
        assertEquals(12L * mib, clampedLow.criticalWindowBytes)
        assertEquals(16, clampedLow.criticalPieceLimit)
        assertEquals(48L * mib, clampedLow.playbackWindowBytes)
        assertEquals(128L * mib, clampedLow.readaheadMaxBytes)

        val stateDir = Files.createTempDirectory("nuvio-tuning-conf-").toFile()
        try {
            val written = writeDesktopEngineTuningFile(stateDir, clampedLow)
            assertTrue(written.isFile)
            assertEquals(DesktopEngineTuningFileName, written.name)
            assertFalse(File(stateDir, "$DesktopEngineTuningFileName.tmp").exists())
            val lines = written.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.associate { line ->
                val idx = line.indexOf('=')
                line.substring(0, idx) to line.substring(idx + 1)
            }
            assertEquals("1", lines["version"])
            assertEquals("80", lines["connections_limit"])
            assertEquals("192", lines["max_out_request_queue"])
            assertEquals("0", lines["enable_outgoing_utp"])
            assertEquals("0", lines["enable_incoming_utp"])
            assertEquals((128L * mib).toString(), lines["readahead_max_bytes"])
        } finally {
            stateDir.deleteRecursively()
        }
    }

    @Test
    fun parsesContiguousEndpointAndReflectsPostSeekSsdBufferWhenReadaheadIsIdle() {
        val mib = 1024L * 1024L
        val sample = parseContiguousEndpointResponse(
            """{"offset":209715200,"contiguousEnd":301989888,"verifiedBytes":104857600,"pieceLength":4194304}""",
        )
        assertEquals(200L * mib, sample?.offset)
        assertEquals(288L * mib, sample?.contiguousEnd)
        assertEquals(100L * mib, sample?.verifiedBytes)
        assertEquals(4L * mib, sample?.pieceLength)

        // Malformed or inverted payloads are safely ignored.
        assertEquals(null, parseContiguousEndpointResponse("""{"offset":500,"contiguousEnd":100}"""))
        assertEquals(null, parseContiguousEndpointResponse("not json"))

        // Post-seek at 20% of a 1000 MiB / 60-min video with startContinuousReadahead completely idle
        // (-1 / -1): nuvio_engine's own 88 MiB contiguous SSD buffer ahead of 200 MiB still extends
        // the grey seekbar accurately with the 5% VBR safety margin!
        val durationMs = 3_600_000L
        val fileSize = 1_000L * mib
        val posMs = 720_000L // 20% -> playheadByte = 200 MiB
        val mpvBufMs = 735_000L // only 15s in mpv RAM
        val effectiveMs = computeEffectiveBufferedPositionMs(
            positionMs = posMs,
            durationMs = durationMs,
            mpvBufferedPositionMs = mpvBufMs,
            fileSizeBytes = fileSize,
            contiguousReadyBytes = 12L * mib, // byte-0 prefix frozen below playhead!
            verifiedFileBytes = 100L * mib,
            readaheadAnchorBytes = -1L,
            readaheadVerifiedEndBytes = -1L,
            seekContiguousAnchorBytes = sample!!.offset,
            seekContiguousEndBytes = sample.contiguousEnd,
        )
        // 88 MiB / 1000 MiB = 8.8% of 3_600_000ms = 316_800ms; * 0.95 = 300_960ms -> 1_020_960ms.
        assertEquals(1_020_960L, effectiveMs)
    }

    @Test
    fun gatesSecondaryHttpReadaheadUntilNativeEngineSequentialWindowIsNearlyFull() {
        val mib = 1024L * 1024L
        val engineWindow = 768L * mib
        val desiredWindow = 1536L * mib

        // Never steal focus while nuvio_engine is still filling its native 768 MiB sequential window.
        assertFalse(
            shouldEngageSecondaryHttpReadahead(
                isBuffering = false,
                durationMs = 3_600_000L,
                mpvBufferedAheadMs = 60_000L,
                desiredWindowBytes = desiredWindow,
                engineReadaheadMaxBytes = engineWindow,
                contiguousAheadBytes = 200L * mib,
            ),
        )
        assertFalse(
            shouldEngageSecondaryHttpReadahead(
                isBuffering = false,
                durationMs = 3_600_000L,
                mpvBufferedAheadMs = 60_000L,
                desiredWindowBytes = desiredWindow,
                engineReadaheadMaxBytes = engineWindow,
                contiguousAheadBytes = engineWindow - NativeReadaheadNearFullMarginBytes - 1L,
            ),
        )

        // Never engage if user preload target fits within nuvio_engine's own native window.
        assertFalse(
            shouldEngageSecondaryHttpReadahead(
                isBuffering = false,
                durationMs = 3_600_000L,
                mpvBufferedAheadMs = 60_000L,
                desiredWindowBytes = 512L * mib,
                engineReadaheadMaxBytes = engineWindow,
                contiguousAheadBytes = engineWindow,
            ),
        )

        // Never engage below 30s RAM cushion or while buffering.
        assertFalse(
            shouldEngageSecondaryHttpReadahead(
                isBuffering = false,
                durationMs = 3_600_000L,
                mpvBufferedAheadMs = 29_999L,
                desiredWindowBytes = desiredWindow,
                engineReadaheadMaxBytes = engineWindow,
                contiguousAheadBytes = engineWindow,
            ),
        )
        assertFalse(
            shouldEngageSecondaryHttpReadahead(
                isBuffering = true,
                durationMs = 3_600_000L,
                mpvBufferedAheadMs = 60_000L,
                desiredWindowBytes = desiredWindow,
                engineReadaheadMaxBytes = engineWindow,
                contiguousAheadBytes = engineWindow,
            ),
        )

        // Engages ONLY once native window is nearly saturated (>= 736 MiB of 768 MiB),
        // desired target exceeds engine window, and libmpv holds >= 30s RAM cushion.
        assertTrue(
            shouldEngageSecondaryHttpReadahead(
                isBuffering = false,
                durationMs = 3_600_000L,
                mpvBufferedAheadMs = SecondaryReadaheadResumeMpvBufferMs,
                desiredWindowBytes = desiredWindow,
                engineReadaheadMaxBytes = engineWindow,
                contiguousAheadBytes = engineWindow - NativeReadaheadNearFullMarginBytes,
            ),
        )
    }

    @Test
    fun resolvesVbrPlayheadByteFromMpvStreamPosWithoutHidingSsdGreyBarOrTrustingEofProbes() {
        val mib = 1024L * 1024L
        val fileSize = 10_000L * mib // 10 GiB
        val durationMs = 7_200_000L // 120 min (avg ~1.389 MiB/s)

        // 1) Quiet VBR intro at t=5 min: linear estimate = 416.6 MiB, actual playhead = 180 MiB.
        //    mpv holds 140 MiB in RAM (stream-pos = 320 MiB, fw-bytes = 140 MiB, 200s buffered).
        //    nuvio_engine has 350 MiB contiguous on SSD (BELOW linear 416 MiB, but 30 MiB BEYOND mpv!).
        val posMs = 300_000L
        val resolvedQuiet = resolvePlayheadByteOffset(
            fileSizeBytes = fileSize,
            positionMs = posMs,
            durationMs = durationMs,
            mpvStreamPosBytes = 320L * mib,
            mpvCacheForwardBytes = 140L * mib,
            mpvBufferedAheadMs = 200_000L,
        )
        assertEquals(180L * mib, resolvedQuiet)

        val mpvBufMs = posMs + 200_000L
        val effectiveQuiet = computeEffectiveBufferedPositionMs(
            positionMs = posMs,
            durationMs = durationMs,
            mpvBufferedPositionMs = mpvBufMs,
            fileSizeBytes = fileSize,
            contiguousReadyBytes = 350L * mib,
            mpvStreamPosBytes = 320L * mib,
            mpvCacheForwardBytes = 140L * mib,
        )
        // Extra 30 MiB beyond stream-pos (320 MiB -> 350 MiB) at avg bitrate (10_000 MiB / 7_200_000ms)
        // * 0.95 = 20_520ms added on top of mpv's exact 200_000ms RAM cache.
        assertEquals(mpvBufMs + 20_520L, effectiveQuiet)

        // 2) High-bitrate VBR action scene: mpv holds 140 MiB in RAM (only 35s), stream-pos = 640 MiB,
        //    SSD has 700 MiB contiguous (60 MiB beyond stream-pos). Must NOT over-report the 140 MiB RAM!
        val mpvActionBufMs = posMs + 35_000L
        val effectiveAction = computeEffectiveBufferedPositionMs(
            positionMs = posMs,
            durationMs = durationMs,
            mpvBufferedPositionMs = mpvActionBufMs,
            fileSizeBytes = fileSize,
            contiguousReadyBytes = 700L * mib,
            mpvStreamPosBytes = 640L * mib,
            mpvCacheForwardBytes = 140L * mib,
        )
        // Extra 60 MiB beyond stream-pos * 0.95 = 41_040ms added on top of mpv's exact 35_000ms.
        assertEquals(mpvActionBufMs + 41_040L, effectiveAction)

        // 3) MKV Cues EOF tail probe during startup (stream-pos near fileSize while posMs = 2s)
        //    MUST be rejected and fall back to linear estimate!
        assertEquals(
            -1L,
            resolveValidMpvStreamPosBytes(
                fileSizeBytes = fileSize,
                positionMs = 2_000L,
                durationMs = durationMs,
                mpvStreamPosBytes = fileSize - 512L * 1024L,
            ),
        )
        assertEquals(
            estimatePlayheadByteOffset(fileSize, 2_000L, durationMs),
            resolvePlayheadByteOffset(
                fileSizeBytes = fileSize,
                positionMs = 2_000L,
                durationMs = durationMs,
                mpvStreamPosBytes = fileSize - 512L * 1024L,
                mpvCacheForwardBytes = 0L,
            ),
        )
    }

    private companion object {
        const val TORRENT_ID = "0123456789abcdef0123456789abcdef01234567"
    }
}
