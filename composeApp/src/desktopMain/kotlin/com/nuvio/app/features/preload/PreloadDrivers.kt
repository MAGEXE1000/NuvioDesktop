package com.nuvio.app.features.preload

import com.nuvio.app.features.p2p.P2pBackgroundPreloadProgress
import com.nuvio.app.features.p2p.P2pStreamRequest
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.p2p.P2pStreamingState
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.CompletionException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine

internal const val PreloadTailWindowBytes = 2L * 1024L * 1024L
private const val DirectPreloadProgressIntervalNanos = 500_000_000L
private const val DirectPreloadMaxTransientRetries = 6

internal data class DirectHttpPreloadProgress(
    val downloadedBytes: Long,
    val totalBytes: Long?,
    val targetBytes: Long?,
    val tailCachedBytes: Long,
    val speedBytesPerSec: Long,
    val isComplete: Boolean,
)

internal interface DirectHttpPreloadDriver {
    suspend fun preload(
        item: PreloadItem,
        cacheFile: File,
        tailFile: File,
        onProgress: (DirectHttpPreloadProgress) -> Unit,
    ): DirectHttpPreloadProgress
}

internal interface P2pPreloadDriver {
    fun setProtectedTorrentIds(torrentIds: Set<String>)
    suspend fun runPreload(
        request: P2pStreamRequest,
        targetPercent: Int,
        onProgress: (P2pBackgroundPreloadProgress) -> Unit,
    ): P2pBackgroundPreloadProgress
    suspend fun removeTorrent(infoHash: String): Long
    fun isLivePlaybackActive(): Boolean
}

internal object DesktopP2pPreloadDriver : P2pPreloadDriver {
    override fun setProtectedTorrentIds(torrentIds: Set<String>) {
        P2pStreamingEngine.setProtectedPreloadTorrentIds(torrentIds)
    }

    override suspend fun runPreload(
        request: P2pStreamRequest,
        targetPercent: Int,
        onProgress: (P2pBackgroundPreloadProgress) -> Unit,
    ): P2pBackgroundPreloadProgress = P2pStreamingEngine.runBackgroundPreload(
        request = request,
        targetPercent = targetPercent,
        onProgress = onProgress,
    )

    override suspend fun removeTorrent(infoHash: String): Long =
        P2pStreamingEngine.removePreloadedTorrent(infoHash)

    override fun isLivePlaybackActive(): Boolean {
        val state = P2pStreamingEngine.state.value
        return state is P2pStreamingState.Connecting || state is P2pStreamingState.Streaming
    }
}

internal class DesktopDirectHttpPreloadDriver(
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(30))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build(),
) : DirectHttpPreloadDriver {

    override suspend fun preload(
        item: PreloadItem,
        cacheFile: File,
        tailFile: File,
        onProgress: (DirectHttpPreloadProgress) -> Unit,
    ): DirectHttpPreloadProgress {
        val sourceUrl = item.sourceUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: error("Missing stream URL for direct preload")
        cacheFile.parentFile?.mkdirs()

        // Single reusable 256 KiB buffer to keep RAM usage strictly bounded.
        val buffer = ByteArray(PreloadBufferSizeBytes)
        var knownTotalBytes = item.totalBytes?.takeIf { it > 0L }
        var failedWithoutProgress = 0

        while (true) {
            currentCoroutineContext().ensureActive()
            val existingBeforeAttempt = cacheFile.takeIf { it.exists() }?.length()?.coerceAtLeast(0L) ?: 0L
            val initialTarget = computePreloadTargetBytes(knownTotalBytes, item.targetPercent)
            if (initialTarget != null && existingBeforeAttempt >= initialTarget) {
                val tailBytes = maybeFetchPartialTail(
                    sourceUrl = sourceUrl,
                    headers = item.sourceHeaders,
                    targetPercent = item.targetPercent,
                    totalBytes = knownTotalBytes,
                    targetBytes = initialTarget,
                    tailFile = tailFile,
                    buffer = buffer,
                )
                return DirectHttpPreloadProgress(
                    downloadedBytes = existingBeforeAttempt,
                    totalBytes = knownTotalBytes,
                    targetBytes = initialTarget,
                    tailCachedBytes = tailBytes,
                    speedBytesPerSec = 0L,
                    isComplete = true,
                ).also(onProgress)
            }

            try {
                val attemptResult = performRangeTransfer(
                    sourceUrl = sourceUrl,
                    headers = item.sourceHeaders,
                    targetPercent = item.targetPercent,
                    initialTotalBytes = knownTotalBytes,
                    cacheFile = cacheFile,
                    tailFile = tailFile,
                    buffer = buffer,
                    onProgress = onProgress,
                )
                if (attemptResult.totalBytes != null && attemptResult.totalBytes > 0L) {
                    knownTotalBytes = attemptResult.totalBytes
                }
                if (attemptResult.isComplete) {
                    return attemptResult
                }
                // File size was discovered mid-transfer and target grew beyond initial chunk;
                // continue cleanly without counting this as a failure.
                failedWithoutProgress = 0
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (io: IOException) {
                // Closing the HTTP InputStream on coroutine cancellation often surfaces as IOException.
                currentCoroutineContext().ensureActive()
                val nowBytes = cacheFile.takeIf { it.exists() }?.length()?.coerceAtLeast(0L) ?: 0L
                if (nowBytes > existingBeforeAttempt) {
                    failedWithoutProgress = 0
                }
                failedWithoutProgress += 1
                if (failedWithoutProgress > DirectPreloadMaxTransientRetries) {
                    throw io
                }
                delay((1_000L shl failedWithoutProgress.coerceIn(1, 4)).coerceAtMost(20_000L))
            }
        }
    }

    private suspend fun performRangeTransfer(
        sourceUrl: String,
        headers: Map<String, String>,
        targetPercent: Int,
        initialTotalBytes: Long?,
        cacheFile: File,
        tailFile: File,
        buffer: ByteArray,
        onProgress: (DirectHttpPreloadProgress) -> Unit,
    ): DirectHttpPreloadProgress {
        var resumeFrom = cacheFile.takeIf { it.exists() }?.length()?.coerceAtLeast(0L) ?: 0L
        var targetBytes = computePreloadTargetBytes(initialTotalBytes, targetPercent)
        var requestedRangeEndInclusive = targetBytes?.let { (it - 1L).coerceAtLeast(resumeFrom) }

        var response = sendRangeRequest(
            sourceUrl = sourceUrl,
            headers = headers,
            rangeStart = resumeFrom,
            rangeEndInclusive = requestedRangeEndInclusive,
        )

        var status = response.statusCode()
        if (resumeFrom > 0L && status == 416) {
            val serverTotal = parseContentRangeTotalBytes(
                response.headers().firstValue("Content-Range").orElse(null),
            )
            response.body().close()
            if (serverTotal != null && resumeFrom >= serverTotal) {
                if (targetPercent >= 100 && tailFile.exists()) {
                    runCatching { tailFile.delete() }
                }
                return DirectHttpPreloadProgress(
                    downloadedBytes = resumeFrom,
                    totalBytes = serverTotal,
                    targetBytes = computePreloadTargetBytes(serverTotal, targetPercent) ?: serverTotal,
                    tailCachedBytes = tailFile.takeIf { it.exists() }?.length() ?: 0L,
                    speedBytesPerSec = 0L,
                    isComplete = true,
                ).also(onProgress)
            }
            resumeFrom = 0L
            requestedRangeEndInclusive = targetBytes?.let { (it - 1L).coerceAtLeast(0L) }
            response = sendRangeRequest(
                sourceUrl = sourceUrl,
                headers = headers,
                rangeStart = 0L,
                rangeEndInclusive = requestedRangeEndInclusive,
            )
            status = response.statusCode()
        }

        if (status !in 200..299) {
            response.body().close()
            if (status == 408 || status == 429 || status in 500..599) {
                throw IOException("Server returned HTTP $status")
            }
            error("Preload failed with HTTP $status")
        }

        val contentRangeHeader = response.headers().firstValue("Content-Range").orElse(null)
        val contentLength = response.headers().firstValue("Content-Length").orElse(null)?.toLongOrNull()
        val rangeInfo = parseResponseContentRange(contentRangeHeader)

        val isResumingInPlace = status == 206 && resumeFrom > 0L && (rangeInfo == null || rangeInfo.start == resumeFrom)
        val startingBytes = if (isResumingInPlace) resumeFrom else 0L
        if (!isResumingInPlace && cacheFile.exists()) {
            cacheFile.delete()
        }

        val resolvedTotalBytes = rangeInfo?.total
            ?: parseContentRangeTotalBytes(contentRangeHeader)
            ?: if (status == 200) contentLength?.takeIf { it > 0L } else null
            ?: initialTotalBytes

        targetBytes = computePreloadTargetBytes(resolvedTotalBytes, targetPercent)
        var downloadedBytes = startingBytes
        val initialTailBytes = tailFile.takeIf { it.exists() }?.length()?.coerceAtLeast(0L) ?: 0L

        onProgress(
            DirectHttpPreloadProgress(
                downloadedBytes = downloadedBytes,
                totalBytes = resolvedTotalBytes,
                targetBytes = targetBytes,
                tailCachedBytes = initialTailBytes,
                speedBytesPerSec = 0L,
                isComplete = false,
            ),
        )

        var windowStartNanos = System.nanoTime()
        var windowBytes = 0L

        response.body().use { input ->
            coroutineScope {
                val cancelWatcher = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        runCatching { input.close() }
                    }
                }
                try {
                    FileOutputStream(cacheFile, isResumingInPlace).use { output ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val remainingToTarget = targetBytes?.let { it - downloadedBytes }
                            if (remainingToTarget != null && remainingToTarget <= 0L) {
                                break
                            }
                            val maxRead = if (remainingToTarget != null) {
                                minOf(remainingToTarget, buffer.size.toLong()).toInt()
                            } else {
                                buffer.size
                            }
                            val read = input.read(buffer, 0, maxRead)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read.toLong()
                            windowBytes += read.toLong()

                            val nowNanos = System.nanoTime()
                            val elapsedNanos = nowNanos - windowStartNanos
                            if (elapsedNanos >= DirectPreloadProgressIntervalNanos) {
                                val speed = if (elapsedNanos > 0L) {
                                    (windowBytes * 1_000_000_000L) / elapsedNanos
                                } else {
                                    0L
                                }
                                windowStartNanos = nowNanos
                                windowBytes = 0L
                                onProgress(
                                    DirectHttpPreloadProgress(
                                        downloadedBytes = downloadedBytes,
                                        totalBytes = resolvedTotalBytes,
                                        targetBytes = targetBytes,
                                        tailCachedBytes = initialTailBytes,
                                        speedBytesPerSec = speed,
                                        isComplete = false,
                                    ),
                                )
                            }
                        }
                        output.flush()
                    }
                } finally {
                    cancelWatcher.cancel()
                }
            }
        }
        currentCoroutineContext().ensureActive()

        val expectedTarget = targetBytes ?: resolvedTotalBytes
        if (expectedTarget != null && downloadedBytes < expectedTarget) {
            if (requestedRangeEndInclusive != null && downloadedBytes >= requestedRangeEndInclusive + 1L) {
                // We finished the initially requested byte window, and discovered a larger total size.
                return DirectHttpPreloadProgress(
                    downloadedBytes = downloadedBytes,
                    totalBytes = resolvedTotalBytes,
                    targetBytes = expectedTarget,
                    tailCachedBytes = initialTailBytes,
                    speedBytesPerSec = 0L,
                    isComplete = false,
                ).also(onProgress)
            }
            throw IOException("Connection closed at $downloadedBytes of $expectedTarget bytes")
        }

        val finalTotalBytes = resolvedTotalBytes ?: if (targetPercent >= 100) downloadedBytes else null
        val finalTargetBytes = targetBytes ?: downloadedBytes
        val finalTailBytes = maybeFetchPartialTail(
            sourceUrl = sourceUrl,
            headers = headers,
            targetPercent = targetPercent,
            totalBytes = finalTotalBytes,
            targetBytes = finalTargetBytes,
            tailFile = tailFile,
            buffer = buffer,
        )

        return DirectHttpPreloadProgress(
            downloadedBytes = downloadedBytes,
            totalBytes = finalTotalBytes,
            targetBytes = finalTargetBytes,
            tailCachedBytes = finalTailBytes,
            speedBytesPerSec = 0L,
            isComplete = true,
        ).also(onProgress)
    }

    private suspend fun maybeFetchPartialTail(
        sourceUrl: String,
        headers: Map<String, String>,
        targetPercent: Int,
        totalBytes: Long?,
        targetBytes: Long?,
        tailFile: File,
        buffer: ByteArray,
    ): Long {
        if (targetPercent >= 100) {
            if (tailFile.exists()) {
                runCatching { tailFile.delete() }
            }
            return 0L
        }
        if (totalBytes == null || targetBytes == null || totalBytes <= targetBytes) {
            return tailFile.takeIf { it.exists() }?.length()?.coerceAtLeast(0L) ?: 0L
        }
        val desiredTailSize = minOf(PreloadTailWindowBytes, totalBytes - targetBytes)
        if (desiredTailSize <= 0L) return 0L
        if (tailFile.exists() && tailFile.length() == desiredTailSize) {
            return desiredTailSize
        }
        val tailStart = totalBytes - desiredTailSize
        val tailEnd = totalBytes - 1L
        return try {
            currentCoroutineContext().ensureActive()
            val response = sendRangeRequest(
                sourceUrl = sourceUrl,
                headers = headers,
                rangeStart = tailStart,
                rangeEndInclusive = tailEnd,
            )
            response.body().use { input ->
                coroutineScope {
                    val cancelWatcher = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                        try {
                            awaitCancellation()
                        } finally {
                            runCatching { input.close() }
                        }
                    }
                    try {
                        if (response.statusCode() != 206) return@coroutineScope 0L
                        val tempTail = File(tailFile.parentFile, "${tailFile.name}.tmp")
                        var written = 0L
                        FileOutputStream(tempTail, false).use { output ->
                            while (written < desiredTailSize) {
                                currentCoroutineContext().ensureActive()
                                val maxRead = minOf(desiredTailSize - written, buffer.size.toLong()).toInt()
                                val read = input.read(buffer, 0, maxRead)
                                if (read <= 0) break
                                output.write(buffer, 0, read)
                                written += read.toLong()
                            }
                            output.flush()
                        }
                        if (written == desiredTailSize) {
                            if (tailFile.exists()) tailFile.delete()
                            if (!tempTail.renameTo(tailFile)) {
                                tempTail.copyTo(tailFile, overwrite = true)
                                tempTail.delete()
                            }
                            desiredTailSize
                        } else {
                            tempTail.delete()
                            0L
                        }
                    } finally {
                        cancelWatcher.cancel()
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            currentCoroutineContext().ensureActive()
            0L
        }
    }

    private suspend fun sendRangeRequest(
        sourceUrl: String,
        headers: Map<String, String>,
        rangeStart: Long,
        rangeEndInclusive: Long?,
    ): HttpResponse<java.io.InputStream> {
        val builder = HttpRequest.newBuilder()
            .uri(URI(sourceUrl))
            .timeout(Duration.ofSeconds(45))
            .GET()
        headers.forEach { (key, value) ->
            if (isAllowedJavaHttpClientHeader(key) && value.isNotBlank()) {
                builder.header(key, value)
            }
        }
        if (rangeEndInclusive != null && rangeEndInclusive >= rangeStart) {
            builder.header("Range", "bytes=$rangeStart-$rangeEndInclusive")
        } else if (rangeStart > 0L) {
            builder.header("Range", "bytes=$rangeStart-")
        }
        val future = httpClient.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                future.cancel(true)
            }
            future.whenComplete { response, error ->
                if (error != null) {
                    val cause = (error as? CompletionException)?.cause ?: error
                    if (cont.isActive) {
                        cont.resumeWithException(cause)
                    }
                } else if (cont.isActive) {
                    cont.resume(response)
                } else {
                    runCatching { response.body().close() }
                }
            }
        }
    }
}

private data class ResponseContentRange(
    val start: Long,
    val end: Long,
    val total: Long?,
)

private val ResponseContentRangeRegex = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

private fun parseResponseContentRange(header: String?): ResponseContentRange? {
    val raw = header?.trim().orEmpty()
    if (raw.isBlank()) return null
    val match = ResponseContentRangeRegex.matchEntire(raw) ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    val totalPart = match.groupValues[3]
    val total = if (totalPart == "*") null else totalPart.toLongOrNull()
    if (end < start) return null
    return ResponseContentRange(start = start, end = end, total = total)
}
