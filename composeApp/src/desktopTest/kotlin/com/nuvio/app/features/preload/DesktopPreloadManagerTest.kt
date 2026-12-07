package com.nuvio.app.features.preload

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.p2p.P2pBackgroundPreloadProgress
import com.nuvio.app.features.p2p.P2pStreamRequest
import com.nuvio.app.features.streams.StreamBehaviorHints
import com.nuvio.app.features.streams.StreamItem
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class DesktopPreloadManagerTest {

    @Test
    fun target_byte_calculations_handle_known_small_and_unknown_sizes() {
        val tenGib = 10L * 1024L * 1024L * 1024L
        assertEquals(tenGib / 4L, computePreloadTargetBytes(tenGib, 25))
        assertEquals(tenGib / 2L, computePreloadTargetBytes(tenGib, 50))
        assertEquals((tenGib * 3L) / 4L, computePreloadTargetBytes(tenGib, 75))
        assertEquals(tenGib, computePreloadTargetBytes(tenGib, 100))

        // Clamps above 100% and below 1%
        assertEquals(tenGib, computePreloadTargetBytes(tenGib, 150))
        assertEquals((tenGib.toDouble() * 0.01).toLong(), computePreloadTargetBytes(tenGib, 0))

        // Small file smaller than MinPartialPreloadBytes clamps cleanly to totalBytes
        val smallClip = 2L * 1024L * 1024L
        assertEquals(smallClip, computePreloadTargetBytes(smallClip, 25))

        // Unknown file size uses safe MiB fallback for partial and null (EOF) for 100%
        assertEquals(DefaultFallbackPreloadTargetBytes25, computePreloadTargetBytes(null, 25))
        assertEquals(DefaultFallbackPreloadTargetBytes50, computePreloadTargetBytes(null, 50))
        assertEquals(DefaultFallbackPreloadTargetBytes75, computePreloadTargetBytes(null, 75))
        assertNull(computePreloadTargetBytes(null, 100))

        // Progress fraction calculation
        assertEquals(
            1f,
            computePreloadProgressFraction(
                downloadedBytes = 100L,
                targetBytes = 500L,
                totalBytes = 1000L,
                targetPercent = 50,
                status = PreloadStatus.Ready,
            ),
        )
        assertEquals(
            0.5f,
            computePreloadProgressFraction(
                downloadedBytes = 250L,
                targetBytes = 500L,
                totalBytes = 1000L,
                targetPercent = 50,
                status = PreloadStatus.Preloading,
            ),
        )
    }

    @Test
    fun persistence_round_trip_restores_ready_and_pauses_interrupted_items() {
        val tempRoot = Files.createTempDirectory("preload-persist-test").toFile()
        val preloadsDir = File(tempRoot, "preloads").apply { mkdirs() }
        val storeFile = File(tempRoot, "preloads.properties").toPath()
        try {
            val readyCacheFile = File(preloadsDir, "ready_movie.mkv").apply {
                writeBytes(ByteArray(256 * 1024) { 7 })
            }
            val partialCacheFile = File(preloadsDir, "active_ep.mkv").apply {
                writeBytes(ByteArray(64 * 1024) { 3 })
            }
            val missingCacheFile = File(preloadsDir, "missing_movie.mkv")

            val initialItems = listOf(
                samplePreloadItem(
                    id = "ready_movie",
                    title = "Dune: Part Two",
                    sourceKind = PreloadSourceKind.DIRECT_HTTP,
                    localCachePath = readyCacheFile.absolutePath,
                    targetPercent = 100,
                    totalBytes = 256L * 1024L,
                    targetBytes = 256L * 1024L,
                    downloadedBytes = 256L * 1024L,
                    status = PreloadStatus.Ready,
                    speedBytesPerSec = 9_999_999L,
                ),
                samplePreloadItem(
                    id = "active_ep",
                    title = "Severance",
                    seasonNumber = 1,
                    episodeNumber = 4,
                    episodeTitle = "The You You Are",
                    sourceKind = PreloadSourceKind.DIRECT_HTTP,
                    localCachePath = partialCacheFile.absolutePath,
                    targetPercent = 50,
                    totalBytes = 512L * 1024L,
                    targetBytes = 256L * 1024L,
                    downloadedBytes = 64L * 1024L,
                    status = PreloadStatus.Preloading,
                    speedBytesPerSec = 4_000_000L,
                ),
                samplePreloadItem(
                    id = "missing_movie",
                    title = "Deleted File",
                    sourceKind = PreloadSourceKind.DIRECT_HTTP,
                    localCachePath = missingCacheFile.absolutePath,
                    targetPercent = 100,
                    totalBytes = 1024L * 1024L,
                    targetBytes = 1024L * 1024L,
                    downloadedBytes = 1024L * 1024L,
                    status = PreloadStatus.Ready,
                ),
            )

            val store1 = DesktopPreloadStore(DesktopStorage.Store(storeFile))
            store1.saveItems(initialItems)

            val store2 = DesktopPreloadStore(DesktopStorage.Store(storeFile))
            val reloaded = store2.loadItems(preloadsDir).associateBy { it.id }

            val ready = assertNotNull(reloaded["ready_movie"])
            assertEquals(PreloadStatus.Ready, ready.status)
            assertEquals(256L * 1024L, ready.downloadedBytes)
            assertEquals(0L, ready.speedBytesPerSec)

            val interrupted = assertNotNull(reloaded["active_ep"])
            assertEquals(PreloadStatus.Paused, interrupted.status)
            assertEquals(64L * 1024L, interrupted.downloadedBytes)
            assertEquals(0L, interrupted.speedBytesPerSec)
            assertEquals("The You You Are", interrupted.episodeTitle)

            val missing = assertNotNull(reloaded["missing_movie"])
            assertEquals(PreloadStatus.Paused, missing.status)
            assertEquals(0L, missing.downloadedBytes)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun queue_enforces_single_active_preload_and_promotes_next_on_completion_and_pause() = runBlocking {
        val tempRoot = Files.createTempDirectory("preload-queue-test").toFile()
        val preloadsDir = File(tempRoot, "preloads").apply { mkdirs() }
        val store = DesktopPreloadStore(DesktopStorage.Store(File(tempRoot, "store.properties").toPath()))
        val clockValue = AtomicLong(1_000L)
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
        val activeConcurrency = AtomicInteger(0)
        val maxObservedConcurrency = AtomicInteger(0)

        val fakeDirectDriver = object : DirectHttpPreloadDriver {
            override suspend fun preload(
                item: PreloadItem,
                cacheFile: File,
                tailFile: File,
                onProgress: (DirectHttpPreloadProgress) -> Unit,
            ): DirectHttpPreloadProgress {
                val nowConcurrent = activeConcurrency.incrementAndGet()
                maxObservedConcurrency.accumulateAndGet(nowConcurrent, ::maxOf)
                try {
                    val target = item.effectiveTargetBytes ?: (1024L * 1024L)
                    onProgress(
                        DirectHttpPreloadProgress(
                            downloadedBytes = target / 2L,
                            totalBytes = item.totalBytes ?: target,
                            targetBytes = target,
                            tailCachedBytes = 0L,
                            speedBytesPerSec = 5_000_000L,
                            isComplete = false,
                        ),
                    )
                    gates.getValue(item.parentMetaId).await()
                    cacheFile.parentFile?.mkdirs()
                    cacheFile.writeBytes(ByteArray(1024) { 1 })
                    return DirectHttpPreloadProgress(
                        downloadedBytes = target,
                        totalBytes = item.totalBytes ?: target,
                        targetBytes = target,
                        tailCachedBytes = 0L,
                        speedBytesPerSec = 0L,
                        isComplete = true,
                    ).also(onProgress)
                } finally {
                    activeConcurrency.decrementAndGet()
                }
            }
        }

        val fakeP2p = FakeP2pPreloadDriver()
        val engine = DesktopPreloadEngine(
            store = store,
            preloadsDir = preloadsDir,
            directDriver = fakeDirectDriver,
            p2pDriver = fakeP2p,
            isP2pEnabled = { true },
            clock = { clockValue.addAndGet(100L) },
            dispatcher = Dispatchers.IO,
        )

        try {
            gates["movie-1"] = CompletableDeferred()
            gates["movie-2"] = CompletableDeferred()
            gates["movie-3"] = CompletableDeferred()

            val r1 = engine.enqueuePreload(sampleDirectRequest("movie-1", "Movie One", "https://cdn.test/1.mkv", 25))
            val r2 = engine.enqueuePreload(sampleDirectRequest("movie-2", "Movie Two", "https://cdn.test/2.mkv", 50))
            val r3 = engine.enqueuePreload(sampleDirectRequest("movie-3", "Movie Three", "https://cdn.test/3.mkv", 25))

            assertEquals(PreloadEnqueueResult.Started, r1)
            assertEquals(PreloadEnqueueResult.Queued, r2)
            assertEquals(PreloadEnqueueResult.Queued, r3)

            awaitCondition {
                val items = engine.uiState.value.items.associateBy { it.parentMetaId }
                items["movie-1"]?.status == PreloadStatus.Preloading &&
                    items["movie-2"]?.status == PreloadStatus.Queued &&
                    items["movie-3"]?.status == PreloadStatus.Queued
            }

            // Finish movie-1 -> movie-2 must auto-promote while movie-3 stays queued
            gates.getValue("movie-1").complete(Unit)
            awaitCondition {
                val items = engine.uiState.value.items.associateBy { it.parentMetaId }
                items["movie-1"]?.status == PreloadStatus.Ready &&
                    items["movie-2"]?.status == PreloadStatus.Preloading &&
                    items["movie-3"]?.status == PreloadStatus.Queued
            }

            // Pause movie-2 -> movie-3 must promote immediately
            val movie2Id = engine.uiState.value.items.first { it.parentMetaId == "movie-2" }.id
            engine.pausePreload(movie2Id)
            awaitCondition {
                val items = engine.uiState.value.items.associateBy { it.parentMetaId }
                items["movie-2"]?.status == PreloadStatus.Paused &&
                    items["movie-3"]?.status == PreloadStatus.Preloading
            }

            // Finish movie-3, then resume movie-2
            gates.getValue("movie-3").complete(Unit)
            awaitCondition {
                engine.uiState.value.items.first { it.parentMetaId == "movie-3" }.status == PreloadStatus.Ready
            }

            gates["movie-2"] = CompletableDeferred()
            engine.resumePreload(movie2Id)
            awaitCondition {
                engine.uiState.value.items.first { it.parentMetaId == "movie-2" }.status == PreloadStatus.Preloading
            }
            gates.getValue("movie-2").complete(Unit)
            awaitCondition {
                engine.uiState.value.items.all { it.status == PreloadStatus.Ready }
            }

            assertEquals(1, maxObservedConcurrency.get(), "Never more than 1 preload active concurrently")
        } finally {
            engine.shutdownBlocking()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun upgrade_target_to_full_resumes_from_cached_bytes_to_100_percent() = runBlocking {
        val tempRoot = Files.createTempDirectory("preload-upgrade-test").toFile()
        val preloadsDir = File(tempRoot, "preloads").apply { mkdirs() }
        val store = DesktopPreloadStore(DesktopStorage.Store(File(tempRoot, "store.properties").toPath()))
        val observedTargets = CopyOnWriteArrayList<Int>()

        val fakeDirectDriver = object : DirectHttpPreloadDriver {
            override suspend fun preload(
                item: PreloadItem,
                cacheFile: File,
                tailFile: File,
                onProgress: (DirectHttpPreloadProgress) -> Unit,
            ): DirectHttpPreloadProgress {
                observedTargets += item.targetPercent
                val total = 400L * 1024L * 1024L
                val target = computePreloadTargetBytes(total, item.targetPercent)!!
                cacheFile.parentFile?.mkdirs()
                cacheFile.writeBytes(ByteArray(2048) { 9 })
                return DirectHttpPreloadProgress(
                    downloadedBytes = target,
                    totalBytes = total,
                    targetBytes = target,
                    tailCachedBytes = if (item.targetPercent < 100) 1024L else 0L,
                    speedBytesPerSec = 0L,
                    isComplete = true,
                ).also(onProgress)
            }
        }

        val engine = DesktopPreloadEngine(
            store = store,
            preloadsDir = preloadsDir,
            directDriver = fakeDirectDriver,
            p2pDriver = FakeP2pPreloadDriver(),
            dispatcher = Dispatchers.IO,
        )

        try {
            engine.enqueuePreload(sampleDirectRequest("movie-up", "Upgradable Movie", "https://cdn.test/up.mkv", 25))
            awaitCondition {
                val item = engine.uiState.value.items.firstOrNull()
                item?.status == PreloadStatus.Ready && item.targetPercent == 25
            }

            val itemId = engine.uiState.value.items.first().id
            assertTrue(engine.uiState.value.items.first().canFinishTo100)

            engine.upgradeTargetToFull(itemId)
            awaitCondition {
                val item = engine.uiState.value.items.firstOrNull()
                item?.status == PreloadStatus.Ready && item.targetPercent == 100
            }

            val finalItem = engine.uiState.value.items.first()
            assertTrue(finalItem.isFullyPreloaded)
            assertFalse(finalItem.canFinishTo100)
            assertEquals(listOf(25, 100), observedTargets.toList())
        } finally {
            engine.shutdownBlocking()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun p2p_season_pack_keeps_torrent_protected_until_last_episode_removed() = runBlocking {
        val tempRoot = Files.createTempDirectory("preload-p2p-pack-test").toFile()
        val preloadsDir = File(tempRoot, "preloads").apply { mkdirs() }
        val store = DesktopPreloadStore(DesktopStorage.Store(File(tempRoot, "store.properties").toPath()))
        val fakeP2p = FakeP2pPreloadDriver()
        val packHash = "0123456789abcdef0123456789abcdef01234567"

        val engine = DesktopPreloadEngine(
            store = store,
            preloadsDir = preloadsDir,
            p2pDriver = fakeP2p,
            isP2pEnabled = { true },
            dispatcher = Dispatchers.IO,
        )

        try {
            val ep1 = engine.enqueuePreload(sampleP2pEpisodeRequest("tt1234", 1, 1, packHash, 0, 50))
            val ep2 = engine.enqueuePreload(sampleP2pEpisodeRequest("tt1234", 1, 2, packHash, 1, 50))
            assertEquals(PreloadEnqueueResult.Started, ep1)
            assertEquals(PreloadEnqueueResult.Queued, ep2)

            awaitCondition {
                engine.uiState.value.items.size == 2 &&
                    engine.uiState.value.items.all { it.status == PreloadStatus.Ready }
            }
            assertTrue(packHash in fakeP2p.protectedIds)

            // Removing Episode 1 must NOT remove the shared season-pack torrent from engine
            val ep1Id = engine.uiState.value.items.first { it.episodeNumber == 1 }.id
            engine.removePreload(ep1Id)
            delay(50L)
            assertTrue(packHash in fakeP2p.protectedIds)
            assertTrue(fakeP2p.removedHashes.isEmpty())

            // Removing Episode 2 (last reference) MUST unprotect and remove the torrent
            val ep2Id = engine.uiState.value.items.first { it.episodeNumber == 2 }.id
            engine.removePreload(ep2Id)
            awaitCondition { packHash in fakeP2p.removedHashes }
            assertFalse(packHash in fakeP2p.protectedIds)
        } finally {
            engine.shutdownBlocking()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun external_cancellation_during_live_p2p_playback_pauses_without_failing() = runBlocking {
        val tempRoot = Files.createTempDirectory("preload-preempt-test").toFile()
        val preloadsDir = File(tempRoot, "preloads").apply { mkdirs() }
        val store = DesktopPreloadStore(DesktopStorage.Store(File(tempRoot, "store.properties").toPath()))
        val started = CompletableDeferred<Unit>()
        val fakeP2p = FakeP2pPreloadDriver(
            customRun = { _, _, _ ->
                started.complete(Unit)
                throw CancellationException("Preempted by live P2P playback")
            },
            livePlaybackActive = true,
        )
        val hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"

        val engine = DesktopPreloadEngine(
            store = store,
            preloadsDir = preloadsDir,
            p2pDriver = fakeP2p,
            isP2pEnabled = { true },
            dispatcher = Dispatchers.IO,
        )

        try {
            engine.enqueuePreload(sampleP2pEpisodeRequest("tt9999", 1, 1, hash, 0, 25))
            started.await()
            awaitCondition {
                engine.uiState.value.items.firstOrNull()?.status == PreloadStatus.Paused
            }
            val item = engine.uiState.value.items.first()
            assertEquals(PreloadStatus.Paused, item.status)
            assertNull(item.errorMessage)
        } finally {
            engine.shutdownBlocking()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun cleanup_and_playback_target_selection_for_full_partial_and_p2p_items() = runBlocking {
        val tempRoot = Files.createTempDirectory("preload-cleanup-test").toFile()
        val preloadsDir = File(tempRoot, "preloads").apply { mkdirs() }
        val store = DesktopPreloadStore(DesktopStorage.Store(File(tempRoot, "store.properties").toPath()))

        val fakeDirectDriver = object : DirectHttpPreloadDriver {
            override suspend fun preload(
                item: PreloadItem,
                cacheFile: File,
                tailFile: File,
                onProgress: (DirectHttpPreloadProgress) -> Unit,
            ): DirectHttpPreloadProgress {
                cacheFile.parentFile?.mkdirs()
                cacheFile.writeBytes(ByteArray(4096) { 5 })
                val tailSize = if (item.targetPercent < 100) {
                    tailFile.writeBytes(ByteArray(1024) { 8 })
                    1024L
                } else {
                    0L
                }
                val total = if (item.targetPercent >= 100) 4096L else 16_384L
                return DirectHttpPreloadProgress(
                    downloadedBytes = 4096L,
                    totalBytes = total,
                    targetBytes = 4096L,
                    tailCachedBytes = tailSize,
                    speedBytesPerSec = 0L,
                    isComplete = true,
                ).also(onProgress)
            }
        }

        val engine = DesktopPreloadEngine(
            store = store,
            preloadsDir = preloadsDir,
            directDriver = fakeDirectDriver,
            p2pDriver = FakeP2pPreloadDriver(),
            dispatcher = Dispatchers.IO,
        )

        try {
            engine.enqueuePreload(sampleDirectRequest("full-m", "Full Movie", "https://cdn.test/full.mkv", 100))
            engine.enqueuePreload(sampleDirectRequest("part-m", "Partial Movie", "https://cdn.test/part.mkv", 25))
            awaitCondition {
                engine.uiState.value.items.size == 2 &&
                    engine.uiState.value.items.all { it.status == PreloadStatus.Ready }
            }

            val fullItem = engine.uiState.value.items.first { it.parentMetaId == "full-m" }
            val partItem = engine.uiState.value.items.first { it.parentMetaId == "part-m" }

            // 100% Ready direct item plays straight from local disk (zero Wi-Fi!)
            val fullTarget = assertNotNull(engine.preparePlayback(fullItem.id))
            assertTrue(fullTarget.isOfflineLocalFile)
            assertFalse(fullTarget.isLocalProxy)
            assertTrue(fullTarget.sourceUrl.startsWith("file:"))

            // 25% Partial direct item plays via loopback HTTP Range proxy
            val partTarget = assertNotNull(engine.preparePlayback(partItem.id))
            assertTrue(partTarget.isLocalProxy)
            assertFalse(partTarget.isOfflineLocalFile)
            assertTrue(partTarget.sourceUrl.startsWith("http://127.0.0.1:"))

            // Remove partial item -> deletes both cache file and .tail file immediately
            val partCache = File(partItem.localCachePath!!)
            val partTail = tailCacheFileFor(partCache)
            assertTrue(partCache.exists())
            assertTrue(partTail.exists())

            val freed = engine.removePreload(partItem.id)
            assertEquals(5120L, freed)
            assertFalse(partCache.exists())
            assertFalse(partTail.exists())

            // Clear remaining
            val remainingFreed = engine.clearAllPreloads()
            assertEquals(4096L, remainingFreed)
            assertTrue(engine.uiState.value.items.isEmpty())
            assertEquals(0L, engine.uiState.value.totalCacheBytes)
        } finally {
            engine.shutdownBlocking()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun direct_http_driver_and_local_range_proxy_serve_cached_prefix_tail_and_upstream_bridge() = runBlocking {
        // 16 MiB deterministic payload so 25% target = 4 MiB (>= MinPartialPreloadBytes)
        // and 2 MiB EOF tail sits strictly after the 4 MiB prefix.
        val totalSize = 16 * 1024 * 1024
        val payload = Random(1337).nextBytes(totalSize)
        val upstreamRequests = CopyOnWriteArrayList<String>()

        val upstreamServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        upstreamServer.createContext("/movie.mkv") { exchange ->
            val rangeHeader = exchange.requestHeaders.getFirst("Range").orEmpty()
            upstreamRequests += "${exchange.requestMethod} $rangeHeader"
            val parsed = parseHttpByteRange(rangeHeader.ifBlank { null }, totalSize.toLong())
            if (parsed == null) {
                exchange.responseHeaders.set("Content-Range", "bytes */$totalSize")
                exchange.sendResponseHeaders(416, -1L)
                exchange.close()
                return@createContext
            }
            val status = if (parsed.isPartial) 206 else 200
            if (parsed.isPartial) {
                exchange.responseHeaders.set("Content-Range", "bytes ${parsed.start}-${parsed.end}/$totalSize")
            }
            if (exchange.requestMethod.equals("HEAD", ignoreCase = true)) {
                exchange.responseHeaders.set("Content-Length", parsed.length.toString())
                exchange.sendResponseHeaders(status, -1L)
                exchange.close()
                return@createContext
            }
            exchange.sendResponseHeaders(status, parsed.length)
            exchange.responseBody.use { out ->
                out.write(payload, parsed.start.toInt(), parsed.length.toInt())
            }
        }
        upstreamServer.start()

        val tempRoot = Files.createTempDirectory("preload-http-e2e-test").toFile()
        val cacheFile = File(tempRoot, "movie.mkv")
        val tailFile = tailCacheFileFor(cacheFile)
        val proxy = LocalPreloadHttpProxy()

        try {
            val sourceUrl = "http://127.0.0.1:${upstreamServer.address.port}/movie.mkv"
            val item = samplePreloadItem(
                id = "e2e_1",
                title = "E2E Movie",
                sourceKind = PreloadSourceKind.DIRECT_HTTP,
                sourceUrl = sourceUrl,
                localCachePath = cacheFile.absolutePath,
                targetPercent = 25,
                totalBytes = totalSize.toLong(),
                targetBytes = (totalSize / 4).toLong(),
                status = PreloadStatus.Preloading,
            )

            val driver = DesktopDirectHttpPreloadDriver()
            val progress = driver.preload(
                item = item,
                cacheFile = cacheFile,
                tailFile = tailFile,
                onProgress = {},
            )

            val expectedPrefix = totalSize / 4 // 4 MiB
            assertTrue(progress.isComplete)
            assertEquals(expectedPrefix.toLong(), progress.downloadedBytes)
            assertEquals(PreloadTailWindowBytes, progress.tailCachedBytes)
            assertEquals(expectedPrefix.toLong(), cacheFile.length())
            assertEquals(PreloadTailWindowBytes, tailFile.length())
            assertContentEquals(payload.copyOfRange(0, expectedPrefix), cacheFile.readBytes())
            assertContentEquals(
                payload.copyOfRange(totalSize - PreloadTailWindowBytes.toInt(), totalSize),
                tailFile.readBytes(),
            )

            // Register item in LocalPreloadHttpProxy and reset upstream counter
            upstreamRequests.clear()
            val proxyUrl = proxy.register("e2e_1") {
                LocalPreloadProxySnapshot(
                    cacheFile = cacheFile,
                    tailFile = tailFile,
                    tailStartOffset = totalSize.toLong() - PreloadTailWindowBytes,
                    cachedPrefixBytes = cacheFile.length(),
                    totalBytes = totalSize.toLong(),
                    sourceUrl = sourceUrl,
                    sourceHeaders = emptyMap(),
                    fileName = "movie.mkv",
                )
            }
            val client = HttpClient.newHttpClient()

            // 1. Prefix read inside [0..4MiB) -> 0 upstream requests!
            val prefixResp = client.send(
                HttpRequest.newBuilder(URI(proxyUrl)).header("Range", "bytes=1024-65535").GET().build(),
                HttpResponse.BodyHandlers.ofByteArray(),
            )
            assertEquals(206, prefixResp.statusCode())
            assertContentEquals(payload.copyOfRange(1024, 65536), prefixResp.body())
            assertTrue(upstreamRequests.isEmpty(), "Prefix hit must not contact upstream server")

            // 2. EOF Tail read (MKV Cues / MP4 moov) -> 0 upstream requests!
            val tailProbeStart = totalSize - 4096
            val tailResp = client.send(
                HttpRequest.newBuilder(URI(proxyUrl))
                    .header("Range", "bytes=$tailProbeStart-${totalSize - 1}")
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofByteArray(),
            )
            assertEquals(206, tailResp.statusCode())
            assertContentEquals(payload.copyOfRange(tailProbeStart, totalSize), tailResp.body())
            assertTrue(upstreamRequests.isEmpty(), "Tail hit must not contact upstream server")

            // 3. Spanning read across cached prefix boundary -> stitches local prefix + upstream remainder!
            val bridgeStart = expectedPrefix - 4096
            val bridgeEnd = expectedPrefix + 4095
            val bridgeResp = client.send(
                HttpRequest.newBuilder(URI(proxyUrl))
                    .header("Range", "bytes=$bridgeStart-$bridgeEnd")
                    .GET()
                    .build(),
                HttpResponse.BodyHandlers.ofByteArray(),
            )
            assertEquals(206, bridgeResp.statusCode())
            assertContentEquals(payload.copyOfRange(bridgeStart, bridgeEnd + 1), bridgeResp.body())
            assertEquals(1, upstreamRequests.size)
            assertTrue(
                upstreamRequests.first().contains("bytes=$expectedPrefix-$bridgeEnd"),
                "Upstream should only be asked for uncached suffix, got ${upstreamRequests.first()}",
            )
        } finally {
            proxy.stop()
            upstreamServer.stop(0)
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun removing_active_direct_preload_deletes_locked_file_after_job_closes_handle() = runBlocking {
        val tempRoot = Files.createTempDirectory("preload-win-lock-test").toFile()
        val preloadsDir = File(tempRoot, "preloads").apply { mkdirs() }
        val store = DesktopPreloadStore(DesktopStorage.Store(File(tempRoot, "store.properties").toPath()))
        val fileOpened = CompletableDeferred<File>()

        val lockingDriver = object : DirectHttpPreloadDriver {
            override suspend fun preload(
                item: PreloadItem,
                cacheFile: File,
                tailFile: File,
                onProgress: (DirectHttpPreloadProgress) -> Unit,
            ): DirectHttpPreloadProgress {
                cacheFile.parentFile?.mkdirs()
                FileOutputStream(cacheFile).use { output ->
                    output.write(ByteArray(8192) { 4 })
                    output.flush()
                    onProgress(
                        DirectHttpPreloadProgress(
                            downloadedBytes = 8192L,
                            totalBytes = 100L * 1024L * 1024L,
                            targetBytes = 25L * 1024L * 1024L,
                            tailCachedBytes = 0L,
                            speedBytesPerSec = 1024L,
                            isComplete = false,
                        ),
                    )
                    fileOpened.complete(cacheFile)
                    // Hold stream open until coroutine cancellation (simulates active Windows download)
                    CompletableDeferred<Unit>().await()
                }
                error("Unreachable")
            }
        }

        val engine = DesktopPreloadEngine(
            store = store,
            preloadsDir = preloadsDir,
            directDriver = lockingDriver,
            p2pDriver = FakeP2pPreloadDriver(),
            dispatcher = Dispatchers.IO,
        )

        try {
            engine.enqueuePreload(sampleDirectRequest("locked-1", "Locked Movie", "https://cdn.test/locked.mkv", 25))
            val cacheFile = withTimeout(5_000L) { fileOpened.await() }
            assertTrue(cacheFile.exists())

            val itemId = engine.uiState.value.items.first().id
            val freed = engine.removePreload(itemId)
            assertTrue(freed >= 8192L)

            // Even on Windows where File.delete() failed while FileOutputStream was open,
            // invokeOnCompletion must delete the file once the cancelled job closes its stream.
            awaitCondition(timeoutMs = 5_000L) { !cacheFile.exists() }
            assertFalse(cacheFile.exists())
        } finally {
            engine.shutdownBlocking()
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun cancelling_direct_http_driver_unblocks_stalled_read_immediately() = runBlocking {
        val stallRelease = CompletableDeferred<Unit>()
        val firstChunkWritten = CompletableDeferred<Unit>()
        val upstreamServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        upstreamServer.createContext("/stalled.mkv") { exchange ->
            val totalSize = 64L * 1024L * 1024L
            val targetEnd = 16L * 1024L * 1024L - 1L
            exchange.responseHeaders.set("Content-Range", "bytes 0-$targetEnd/$totalSize")
            exchange.sendResponseHeaders(206, targetEnd + 1L)
            val out = exchange.responseBody
            runCatching {
                out.write(ByteArray(4096) { 2 })
                out.flush()
                firstChunkWritten.complete(Unit)
                // Stall server side until test finishes
                runBlocking { withTimeout(30_000L) { stallRelease.await() } }
            }
            runCatching { exchange.close() }
        }
        upstreamServer.start()

        val tempRoot = Files.createTempDirectory("preload-stall-cancel-test").toFile()
        val cacheFile = File(tempRoot, "stalled.mkv")
        val tailFile = tailCacheFileFor(cacheFile)

        try {
            val driver = DesktopDirectHttpPreloadDriver()
            val item = samplePreloadItem(
                id = "stall_1",
                title = "Stalled Stream",
                sourceKind = PreloadSourceKind.DIRECT_HTTP,
                sourceUrl = "http://127.0.0.1:${upstreamServer.address.port}/stalled.mkv",
                localCachePath = cacheFile.absolutePath,
                targetPercent = 25,
                totalBytes = 64L * 1024L * 1024L,
                targetBytes = 16L * 1024L * 1024L,
                status = PreloadStatus.Preloading,
            )

            val job = launch(Dispatchers.IO) {
                driver.preload(
                    item = item,
                    cacheFile = cacheFile,
                    tailFile = tailFile,
                    onProgress = {},
                )
            }

            withTimeout(5_000L) { firstChunkWritten.await() }
            // Give input.read() a brief moment to block on the stalled socket
            delay(50L)
            val cancelStartMs = System.currentTimeMillis()
            job.cancel()
            withTimeout(3_000L) { job.join() }
            val elapsedMs = System.currentTimeMillis() - cancelStartMs
            assertTrue(job.isCancelled)
            assertTrue(elapsedMs < 3_000L, "Expected immediate unblock on cancel, took ${elapsedMs}ms")
        } finally {
            stallRelease.complete(Unit)
            upstreamServer.stop(0)
            tempRoot.deleteRecursively()
        }
    }

    private suspend fun awaitCondition(
        timeoutMs: Long = 5_000L,
        predicate: () -> Boolean,
    ) {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                delay(15L)
            }
        }
    }

    private fun sampleDirectRequest(
        metaId: String,
        title: String,
        url: String,
        targetPercent: Int,
        videoSize: Long = 100L * 1024L * 1024L,
    ): PreloadRequest = PreloadRequest(
        contentType = "movie",
        videoId = metaId,
        parentMetaId = metaId,
        parentMetaType = "movie",
        title = title,
        stream = StreamItem(
            name = "1080p BluRay",
            description = "1080p x265",
            url = url,
            addonName = "TestAddon",
            addonId = "addon:test",
            behaviorHints = StreamBehaviorHints(
                videoSize = videoSize,
                filename = "$metaId.mkv",
            ),
        ),
        targetPercent = targetPercent,
    )

    private fun sampleP2pEpisodeRequest(
        showId: String,
        season: Int,
        episode: Int,
        infoHash: String,
        fileIdx: Int,
        targetPercent: Int,
    ): PreloadRequest = PreloadRequest(
        contentType = "series",
        videoId = "$showId:$season:$episode",
        parentMetaId = showId,
        parentMetaType = "series",
        title = "Test Show",
        seasonNumber = season,
        episodeNumber = episode,
        episodeTitle = "Episode $episode",
        stream = StreamItem(
            name = "4K HDR",
            description = "Season Pack",
            infoHash = infoHash,
            fileIdx = fileIdx,
            addonName = "Torrentio",
            addonId = "addon:torrentio",
            behaviorHints = StreamBehaviorHints(
                videoSize = 2L * 1024L * 1024L * 1024L,
                filename = "Show.S01E0$episode.mkv",
            ),
        ),
        targetPercent = targetPercent,
    )

    private fun samplePreloadItem(
        id: String,
        title: String,
        sourceKind: PreloadSourceKind,
        sourceUrl: String? = "https://cdn.test/$id.mkv",
        localCachePath: String? = null,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        episodeTitle: String? = null,
        targetPercent: Int = 25,
        totalBytes: Long? = null,
        targetBytes: Long? = null,
        downloadedBytes: Long = 0L,
        status: PreloadStatus = PreloadStatus.Queued,
        speedBytesPerSec: Long = 0L,
    ): PreloadItem = PreloadItem(
        id = id,
        contentType = if (seasonNumber != null) "series" else "movie",
        parentMetaId = id,
        parentMetaType = if (seasonNumber != null) "series" else "movie",
        videoId = id,
        title = title,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        episodeTitle = episodeTitle,
        streamTitle = "1080p",
        qualityBadge = "1080p",
        providerName = "TestAddon",
        sourceKind = sourceKind,
        sourceUrl = sourceUrl,
        localCachePath = localCachePath,
        targetPercent = targetPercent,
        totalBytes = totalBytes,
        targetBytes = targetBytes,
        downloadedBytes = downloadedBytes,
        speedBytesPerSec = speedBytesPerSec,
        status = status,
        createdAtEpochMs = 1_000L,
        updatedAtEpochMs = 1_000L,
    )

    private class FakeP2pPreloadDriver(
        private val customRun: (suspend (P2pStreamRequest, Int, (P2pBackgroundPreloadProgress) -> Unit) -> P2pBackgroundPreloadProgress)? = null,
        private val livePlaybackActive: Boolean = false,
    ) : P2pPreloadDriver {
        @Volatile
        var protectedIds: Set<String> = emptySet()
        val removedHashes = CopyOnWriteArrayList<String>()

        override fun setProtectedTorrentIds(torrentIds: Set<String>) {
            protectedIds = torrentIds
        }

        override suspend fun runPreload(
            request: P2pStreamRequest,
            targetPercent: Int,
            onProgress: (P2pBackgroundPreloadProgress) -> Unit,
        ): P2pBackgroundPreloadProgress {
            customRun?.let { return it(request, targetPercent, onProgress) }
            val fileSize = 200L * 1024L * 1024L
            val target = computePreloadTargetBytes(fileSize, targetPercent) ?: fileSize
            return P2pBackgroundPreloadProgress(
                torrentId = request.infoHash.lowercase(),
                fileIndex = request.fileIdx ?: 0,
                fileSizeBytes = fileSize,
                targetBytes = target,
                downloadedBytes = target,
                downloadSpeedBytesPerSec = 0L,
                peers = 12,
                seeds = 4,
                isComplete = true,
            ).also(onProgress)
        }

        override suspend fun removeTorrent(infoHash: String): Long {
            removedHashes += infoHash.lowercase()
            return 100L * 1024L * 1024L
        }

        override fun isLivePlaybackActive(): Boolean = livePlaybackActive
    }
}
