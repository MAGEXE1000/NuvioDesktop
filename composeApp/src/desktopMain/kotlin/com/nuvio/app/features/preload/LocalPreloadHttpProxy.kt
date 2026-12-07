package com.nuvio.app.features.preload

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

internal const val PreloadBufferSizeBytes = 256 * 1024

internal data class LocalPreloadProxySnapshot(
    val cacheFile: File,
    val tailFile: File?,
    val tailStartOffset: Long?,
    val cachedPrefixBytes: Long,
    val totalBytes: Long?,
    val sourceUrl: String,
    val sourceHeaders: Map<String, String>,
    val fileName: String,
)

internal data class ParsedByteRange(
    val start: Long,
    val end: Long,
    val isPartial: Boolean,
) {
    val length: Long
        get() = (end - start + 1L).coerceAtLeast(0L)
}

internal fun parseHttpByteRange(
    rangeHeader: String?,
    totalBytes: Long,
): ParsedByteRange? {
    if (totalBytes <= 0L) return null
    val raw = rangeHeader?.trim().orEmpty()
    if (raw.isBlank()) {
        return ParsedByteRange(start = 0L, end = totalBytes - 1L, isPartial = false)
    }
    if (!raw.startsWith("bytes=", ignoreCase = true)) return null
    val spec = raw.substring("bytes=".length).substringBefore(',').trim()
    val dashIndex = spec.indexOf('-')
    if (dashIndex < 0) return null
    val startPart = spec.substring(0, dashIndex).trim()
    val endPart = spec.substring(dashIndex + 1).trim()

    if (startPart.isEmpty()) {
        val suffix = endPart.toLongOrNull() ?: return null
        if (suffix <= 0L) return null
        val start = (totalBytes - suffix).coerceAtLeast(0L)
        return ParsedByteRange(start = start, end = totalBytes - 1L, isPartial = true)
    }

    val start = startPart.toLongOrNull() ?: return null
    if (start < 0L || start >= totalBytes) return null
    val end = if (endPart.isEmpty()) {
        totalBytes - 1L
    } else {
        val parsedEnd = endPart.toLongOrNull() ?: return null
        if (parsedEnd < start) return null
        minOf(parsedEnd, totalBytes - 1L)
    }
    return ParsedByteRange(start = start, end = end, isPartial = true)
}

internal fun isAllowedJavaHttpClientHeader(name: String): Boolean {
    val lower = name.trim().lowercase(Locale.ROOT)
    if (lower.isEmpty()) return false
    return lower !in RestrictedJavaHttpClientHeaders
}

private val RestrictedJavaHttpClientHeaders = setOf(
    "connection",
    "content-length",
    "expect",
    "host",
    "upgrade",
    "range",
)

internal class LocalPreloadHttpProxy(
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(30))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build(),
) {
    private val lock = Any()
    private var server: HttpServer? = null
    private var executor: ExecutorService? = null
    private val threadCounter = AtomicInteger(1)
    private val providers = ConcurrentHashMap<String, () -> LocalPreloadProxySnapshot?>()
    private val probedTotalBytes = ConcurrentHashMap<String, Long>()

    val port: Int
        get() = synchronized(lock) { server?.address?.port ?: 0 }

    fun register(
        itemId: String,
        provider: () -> LocalPreloadProxySnapshot?,
    ): String {
        val activePort = ensureStarted()
        providers[itemId] = provider
        val snapshot = provider()
        val safeFileName = sanitizeProxyFileName(snapshot?.fileName ?: "stream.mkv")
        val encodedId = URLEncoder.encode(itemId, StandardCharsets.UTF_8.name())
        val encodedName = URLEncoder.encode(safeFileName, StandardCharsets.UTF_8.name())
        return "http://127.0.0.1:$activePort/preload/$encodedId/$encodedName"
    }

    fun unregister(itemId: String) {
        providers.remove(itemId)
        probedTotalBytes.remove(itemId)
    }

    fun stop() {
        val activeServer: HttpServer?
        val activeExecutor: ExecutorService?
        synchronized(lock) {
            activeServer = server
            activeExecutor = executor
            server = null
            executor = null
        }
        providers.clear()
        probedTotalBytes.clear()
        runCatching { activeServer?.stop(0) }
        runCatching { activeExecutor?.shutdownNow() }
    }

    private fun ensureStarted(): Int = synchronized(lock) {
        server?.let { return@synchronized it.address.port }
        val pool = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "nuvio-preload-proxy-${threadCounter.getAndIncrement()}").apply {
                isDaemon = true
            }
        }
        val created = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 32)
        created.executor = pool
        created.createContext("/preload/") { exchange ->
            handleExchange(exchange)
        }
        created.start()
        server = created
        executor = pool
        created.address.port
    }

    private fun handleExchange(exchange: HttpExchange) {
        try {
            val method = exchange.requestMethod.uppercase(Locale.ROOT)
            if (method != "GET" && method != "HEAD") {
                exchange.sendResponseHeaders(405, -1L)
                return
            }

            val path = exchange.requestURI.rawPath.orEmpty().removePrefix("/preload/")
            val itemId = java.net.URLDecoder.decode(
                path.substringBefore('/'),
                StandardCharsets.UTF_8.name(),
            )
            val snapshot = providers[itemId]?.invoke()
            if (snapshot == null) {
                exchange.sendResponseHeaders(404, -1L)
                return
            }

            val totalBytes = snapshot.totalBytes?.takeIf { it > 0L }
                ?: probedTotalBytes[itemId]?.takeIf { it > 0L }
                ?: probeUpstreamTotalBytes(snapshot)?.also { probedTotalBytes[itemId] = it }

            val rangeHeader = exchange.requestHeaders.getFirst("Range")
            if (totalBytes == null || totalBytes <= 0L) {
                streamUnknownTotalFallback(exchange, snapshot, rangeHeader, isHead = method == "HEAD")
                return
            }

            val parsedRange = parseHttpByteRange(rangeHeader, totalBytes)
            if (parsedRange == null) {
                exchange.responseHeaders.set("Content-Range", "bytes */$totalBytes")
                exchange.sendResponseHeaders(416, -1L)
                return
            }

            val statusCode = if (parsedRange.isPartial) 206 else 200
            exchange.responseHeaders.set("Accept-Ranges", "bytes")
            exchange.responseHeaders.set("Content-Type", inferMimeType(snapshot.fileName))
            if (parsedRange.isPartial) {
                exchange.responseHeaders.set(
                    "Content-Range",
                    "bytes ${parsedRange.start}-${parsedRange.end}/$totalBytes",
                )
            }

            if (method == "HEAD") {
                exchange.responseHeaders.set("Content-Length", parsedRange.length.toString())
                exchange.sendResponseHeaders(statusCode, -1L)
                return
            }

            exchange.sendResponseHeaders(statusCode, parsedRange.length)
            exchange.responseBody.use { output ->
                serveByteRange(
                    snapshot = snapshot,
                    rangeStart = parsedRange.start,
                    rangeEnd = parsedRange.end,
                    output = output,
                )
            }
        } catch (_: IOException) {
            // Client disconnected (common during libmpv seeking/probing).
        } catch (_: Throwable) {
            runCatching { exchange.sendResponseHeaders(500, -1L) }
        } finally {
            runCatching { exchange.close() }
        }
    }

    private fun serveByteRange(
        snapshot: LocalPreloadProxySnapshot,
        rangeStart: Long,
        rangeEnd: Long,
        output: OutputStream,
    ) {
        val buffer = ByteArray(PreloadBufferSizeBytes)
        var cursor = rangeStart

        val tailFile = snapshot.tailFile?.takeIf { it.exists() && it.length() > 0L }
        val tailStart = snapshot.tailStartOffset
        if (tailFile != null && tailStart != null) {
            val tailEnd = tailStart + tailFile.length() - 1L
            if (cursor >= tailStart && rangeEnd <= tailEnd) {
                copyFromFile(
                    file = tailFile,
                    fileOffset = cursor - tailStart,
                    bytesToCopy = rangeEnd - cursor + 1L,
                    output = output,
                    buffer = buffer,
                )
                return
            }
        }

        val cacheFile = snapshot.cacheFile
        val livePrefixBytes = if (cacheFile.exists()) {
            minOf(snapshot.cachedPrefixBytes.coerceAtLeast(0L), cacheFile.length().coerceAtLeast(0L))
        } else {
            0L
        }

        if (cursor < livePrefixBytes) {
            val localEnd = minOf(rangeEnd, livePrefixBytes - 1L)
            copyFromFile(
                file = cacheFile,
                fileOffset = cursor,
                bytesToCopy = localEnd - cursor + 1L,
                output = output,
                buffer = buffer,
            )
            cursor = localEnd + 1L
        }

        if (cursor > rangeEnd) return

        // Re-check if the remaining slice falls inside the local tail file.
        if (tailFile != null && tailStart != null) {
            val tailEnd = tailStart + tailFile.length() - 1L
            if (cursor >= tailStart && rangeEnd <= tailEnd) {
                copyFromFile(
                    file = tailFile,
                    fileOffset = cursor - tailStart,
                    bytesToCopy = rangeEnd - cursor + 1L,
                    output = output,
                    buffer = buffer,
                )
                return
            }
        }

        proxyUpstreamRange(
            sourceUrl = snapshot.sourceUrl,
            sourceHeaders = snapshot.sourceHeaders,
            rangeStart = cursor,
            rangeEnd = rangeEnd,
            output = output,
            buffer = buffer,
        )
    }

    private fun copyFromFile(
        file: File,
        fileOffset: Long,
        bytesToCopy: Long,
        output: OutputStream,
        buffer: ByteArray,
    ) {
        if (bytesToCopy <= 0L) return
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(fileOffset)
            var remaining = bytesToCopy
            while (remaining > 0L) {
                val maxRead = minOf(remaining, buffer.size.toLong()).toInt()
                val read = raf.read(buffer, 0, maxRead)
                if (read <= 0) break
                output.write(buffer, 0, read)
                remaining -= read.toLong()
            }
            output.flush()
        }
    }

    private fun proxyUpstreamRange(
        sourceUrl: String,
        sourceHeaders: Map<String, String>,
        rangeStart: Long,
        rangeEnd: Long,
        output: OutputStream,
        buffer: ByteArray,
    ) {
        val builder = HttpRequest.newBuilder()
            .uri(URI(sourceUrl))
            .timeout(Duration.ofSeconds(45))
            .GET()
        sourceHeaders.forEach { (key, value) ->
            if (isAllowedJavaHttpClientHeader(key) && value.isNotBlank()) {
                builder.header(key, value)
            }
        }
        builder.header("Range", "bytes=$rangeStart-$rangeEnd")
        val response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
        response.body().use { input ->
            val status = response.statusCode()
            if (status !in 200..299) {
                throw IOException("Upstream HTTP $status")
            }
            var toSkip = if (status == 200 && rangeStart > 0L) rangeStart else 0L
            while (toSkip > 0L) {
                val skipped = input.skip(toSkip)
                if (skipped > 0L) {
                    toSkip -= skipped
                } else {
                    val read = input.read(buffer, 0, minOf(toSkip, buffer.size.toLong()).toInt())
                    if (read <= 0) return
                    toSkip -= read.toLong()
                }
            }
            var remaining = rangeEnd - rangeStart + 1L
            while (remaining > 0L) {
                val maxRead = minOf(remaining, buffer.size.toLong()).toInt()
                val read = input.read(buffer, 0, maxRead)
                if (read <= 0) break
                output.write(buffer, 0, read)
                remaining -= read.toLong()
            }
            output.flush()
        }
    }

    private fun streamUnknownTotalFallback(
        exchange: HttpExchange,
        snapshot: LocalPreloadProxySnapshot,
        rangeHeader: String?,
        isHead: Boolean,
    ) {
        val builder = HttpRequest.newBuilder()
            .uri(URI(snapshot.sourceUrl))
            .timeout(Duration.ofSeconds(45))
        if (isHead) {
            builder.method("HEAD", HttpRequest.BodyPublishers.noBody())
        } else {
            builder.GET()
        }
        snapshot.sourceHeaders.forEach { (key, value) ->
            if (isAllowedJavaHttpClientHeader(key) && value.isNotBlank()) {
                builder.header(key, value)
            }
        }
        if (!rangeHeader.isNullOrBlank()) {
            builder.header("Range", rangeHeader)
        }
        val response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
        response.body().use { input ->
            val status = response.statusCode()
            exchange.responseHeaders.set("Accept-Ranges", "bytes")
            exchange.responseHeaders.set("Content-Type", inferMimeType(snapshot.fileName))
            response.headers().firstValue("Content-Range").ifPresent {
                exchange.responseHeaders.set("Content-Range", it)
            }
            val contentLength = response.headers().firstValue("Content-Length").orElse(null)?.toLongOrNull()
            if (isHead) {
                if (contentLength != null && contentLength >= 0L) {
                    exchange.responseHeaders.set("Content-Length", contentLength.toString())
                }
                exchange.sendResponseHeaders(status, -1L)
                return
            }
            exchange.sendResponseHeaders(status, contentLength ?: 0L)
            exchange.responseBody.use { output ->
                val buffer = ByteArray(PreloadBufferSizeBytes)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        }
    }

    private fun probeUpstreamTotalBytes(snapshot: LocalPreloadProxySnapshot): Long? {
        runCatching {
            val headBuilder = HttpRequest.newBuilder()
                .uri(URI(snapshot.sourceUrl))
                .timeout(Duration.ofSeconds(20))
                .method("HEAD", HttpRequest.BodyPublishers.noBody())
            snapshot.sourceHeaders.forEach { (key, value) ->
                if (isAllowedJavaHttpClientHeader(key) && value.isNotBlank()) {
                    headBuilder.header(key, value)
                }
            }
            val headResponse = httpClient.send(headBuilder.build(), HttpResponse.BodyHandlers.discarding())
            if (headResponse.statusCode() in 200..299) {
                headResponse.headers().firstValue("Content-Length").orElse(null)?.toLongOrNull()
                    ?.takeIf { it > 0L }
                    ?.let { return it }
            }
        }
        return runCatching {
            val probeBuilder = HttpRequest.newBuilder()
                .uri(URI(snapshot.sourceUrl))
                .timeout(Duration.ofSeconds(20))
                .GET()
                .header("Range", "bytes=0-0")
            snapshot.sourceHeaders.forEach { (key, value) ->
                if (isAllowedJavaHttpClientHeader(key) && value.isNotBlank()) {
                    probeBuilder.header(key, value)
                }
            }
            val probeResponse = httpClient.send(probeBuilder.build(), HttpResponse.BodyHandlers.ofInputStream())
            probeResponse.body().use {
                parseContentRangeTotalBytes(
                    probeResponse.headers().firstValue("Content-Range").orElse(null),
                ) ?: probeResponse.headers().firstValue("Content-Length").orElse(null)?.toLongOrNull()
                    ?.takeIf { it > 1L }
            }
        }.getOrNull()
    }
}

internal fun parseContentRangeTotalBytes(headerValue: String?): Long? {
    val value = headerValue?.trim().orEmpty()
    if (value.isBlank()) return null
    val slashIndex = value.lastIndexOf('/')
    if (slashIndex < 0 || slashIndex == value.lastIndex) return null
    val totalPart = value.substring(slashIndex + 1).trim()
    if (totalPart == "*") return null
    return totalPart.toLongOrNull()?.takeIf { it > 0L }
}

private fun sanitizeProxyFileName(raw: String): String {
    val cleaned = raw.trim().replace(Regex("[^A-Za-z0-9._-]"), "_")
    return cleaned.takeIf { it.isNotBlank() }?.take(96) ?: "stream.mkv"
}

private fun inferMimeType(fileName: String): String {
    val lower = fileName.lowercase(Locale.ROOT)
    return when {
        lower.endsWith(".mkv") -> "video/x-matroska"
        lower.endsWith(".mp4") || lower.endsWith(".m4v") -> "video/mp4"
        lower.endsWith(".webm") -> "video/webm"
        lower.endsWith(".avi") -> "video/x-msvideo"
        lower.endsWith(".mov") -> "video/quicktime"
        lower.endsWith(".ts") -> "video/mp2t"
        else -> "application/octet-stream"
    }
}
