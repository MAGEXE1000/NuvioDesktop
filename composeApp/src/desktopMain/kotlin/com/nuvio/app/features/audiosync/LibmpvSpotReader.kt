package com.nuvio.app.features.audiosync

import co.touchlab.kermit.Logger
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

@Suppress("FunctionName")
private interface LibMpv : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(ctx: Pointer): Int
    fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_free(data: Pointer)
    fun mpv_terminate_destroy(ctx: Pointer)
}

internal class DecodedSpot(
    val startMs: Long,
    val samples: FloatArray,
)

internal object LibmpvSpotReader : AudioSyncSpotReader {
    private const val SAMPLE_RATE = 16_000
    private const val BYTES_PER_SAMPLE = 4
    private const val CHUNK_SAMPLES = SAMPLE_RATE
    private const val READAHEAD_MS = 2_000L
    private const val MAX_SEEK_MISS_MS = 30_000L
    private const val MIN_SPEED_RATIO = 3.0
    private const val WAIT_SECONDS = 0.02
    private const val DEFAULT_MAX_WALL_MS = 8_000L

    private const val EVENT_SHUTDOWN = 1
    private const val EVENT_END_FILE = 7
    private const val EVENT_FILE_LOADED = 8
    private const val EVENT_PLAYBACK_RESTART = 21

    private val log = Logger.withTag("NuvioAudioSync")

    private val mpv: LibMpv? by lazy {
        runCatching { candidates() }.getOrDefault(emptyList()).firstNotNullOfOrNull { path ->
            runCatching {
                Native.load(path, LibMpv::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"))
            }.getOrNull()
        }.also { if (it == null) log.w { "libmpv is not available for audio sampling" } }
    }

    private fun candidates(): List<String> {
        NativePlayerBridge.ensureLoaded()
        val directory = NativePlayerBridge.nativeLibraryDirectory
        return when (DesktopHostOs.current) {
            DesktopHostOs.WINDOWS -> listOfNotNull(directory?.resolve("libmpv-2.dll")?.absolutePath, "libmpv-2.dll")
            DesktopHostOs.MACOS -> listOfNotNull(directory?.resolve("libmpv.2.dylib")?.absolutePath, "libmpv.2.dylib")
            DesktopHostOs.LINUX -> listOf("libmpv.so.2", "libmpv.so")
            DesktopHostOs.UNKNOWN -> emptyList()
        }
    }

    override fun isUnmetered(): Boolean = true

    override fun read(request: AudioSyncSpotRequest, sink: AudioSyncSpotSink): AudioSyncSpotResult {
        val library = mpv ?: return AudioSyncSpotResult(0, 0, "audio decoder unavailable")
        val directory = DesktopStorage.cacheDir.resolve("audiosync").toFile().also { it.mkdirs() }
        val startedAt = System.nanoTime()
        var bytes = 0L
        var sampled = 0
        var failure: String? = null
        var bytesPerMs = 0.0
        for ((index, spotStartMs) in request.spotsMs.withIndex()) {
            if (sink.isCancelled() || bytes >= request.maxBytes) break
            val share = max(0L, request.targetBytes - bytes) / (request.spotsMs.size - index)
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000.0
            val fast = bytesPerMs <= 0.0 || elapsedMs <= 0.0 ||
                bytes / elapsedMs >= MIN_SPEED_RATIO * bytesPerMs
            val pcm = File.createTempFile("spot", ".pcm", directory)
            try {
                val spot = readSpot(
                    library = library,
                    url = request.url,
                    headers = request.headers,
                    spotStartMs = spotStartMs,
                    spotMs = request.spotMs,
                    audioLanguage = request.audioLanguage,
                    pcm = pcm,
                    isCancelled = sink::isCancelled,
                    maxWallMs = DEFAULT_MAX_WALL_MS,
                ) { rate ->
                    bytesPerMs = rate
                    if (rate <= 0.0) return@readSpot request.spotMs
                    val budgetMs = ((min(share, request.maxBytes - bytes) / rate).toLong() - READAHEAD_MS)
                    when {
                        budgetMs >= request.spotMs -> request.spotMs
                        budgetMs >= request.minSpotMs -> budgetMs
                        fast -> request.minSpotMs
                        else -> 0L
                    }
                }
                if (spot.failure != null) {
                    failure = spot.failure
                    break
                }
                if (spot.decodedMs <= 0L) continue
                bytes += if (bytesPerMs > 0.0) ((spot.decodedMs + READAHEAD_MS) * bytesPerMs).toLong() else 0L
                if (emit(pcm, spot.actualStartMs, sink)) {
                    sampled++
                    sink.onSpotEnd()
                }
            } finally {
                pcm.delete()
            }
        }
        return AudioSyncSpotResult(sampled, bytes, failure)
    }

    fun readSingleSpot(
        url: String,
        headers: Map<String, String>,
        spotStartMs: Long,
        spotMs: Long,
        audioLanguage: String?,
        maxWallMs: Long = 7_500L,
        isCancelled: () -> Boolean,
    ): DecodedSpot? {
        val library = mpv ?: return null
        val directory = DesktopStorage.cacheDir.resolve("audiosync").toFile().also { it.mkdirs() }
        val pcm = File.createTempFile("burst_spot_", ".pcm", directory)
        return try {
            val spot = readSpot(
                library = library,
                url = url,
                headers = headers,
                spotStartMs = spotStartMs,
                spotMs = spotMs,
                audioLanguage = audioLanguage,
                pcm = pcm,
                isCancelled = isCancelled,
                maxWallMs = maxWallMs,
                lengthFor = { spotMs },
            )
            if (spot.failure != null || spot.decodedMs <= 0L || isCancelled()) {
                return null
            }
            val total = (pcm.length() / BYTES_PER_SAMPLE).toInt()
            if (total <= 0) return null
            val bytes = pcm.readBytes()
            val usable = min(total, bytes.size / BYTES_PER_SAMPLE)
            if (usable <= 0) return null
            val samples = FloatArray(usable)
            ByteBuffer.wrap(bytes, 0, usable * BYTES_PER_SAMPLE)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asFloatBuffer()
                .get(samples, 0, usable)
            DecodedSpot(startMs = spot.actualStartMs, samples = samples)
        } catch (_: Throwable) {
            null
        } finally {
            pcm.delete()
        }
    }

    private class Spot(val decodedMs: Long, val actualStartMs: Long, val failure: String?)

    private fun readSpot(
        library: LibMpv,
        url: String,
        headers: Map<String, String>,
        spotStartMs: Long,
        spotMs: Long,
        audioLanguage: String?,
        pcm: File,
        isCancelled: () -> Boolean,
        maxWallMs: Long,
        lengthFor: (bytesPerMs: Double) -> Long,
    ): Spot {
        val handle = library.mpv_create() ?: return Spot(0, spotStartMs, "audio decoder unavailable")
        try {
            val deadlineNs = System.nanoTime() + maxWallMs * 1_000_000L
            val options = buildList {
                add("config" to "no")
                add("terminal" to "no")
                add("idle" to "no")
                add("vid" to "no")
                add("vo" to "null")
                add("sid" to "no")
                add("ytdl" to "no")
                add("load-scripts" to "no")
                add("audio-display" to "no")
                add("input-default-bindings" to "no")
                add("untimed" to "yes")
                add("cache" to "no")
                add("demuxer-readahead-secs" to (READAHEAD_MS / 1_000).toString())
                add("network-timeout" to "15")
                add("hr-seek" to "no")
                add("ao" to "pcm")
                add("ao-pcm-file" to pcm.absolutePath)
                add("ao-pcm-waveheader" to "no")
                add("ao-pcm-append" to "no")
                add("audio-format" to "float")
                add("audio-samplerate" to SAMPLE_RATE.toString())
                add("audio-channels" to "mono")
                add("start" to seconds(spotStartMs))
                add("end" to seconds(spotStartMs + spotMs))
                audioLanguage?.takeIf { it.isNotBlank() }?.let { add("alang" to it) }
                headers.forEach { (name, value) ->
                    when {
                        name.equals("User-Agent", ignoreCase = true) -> add("user-agent" to value)
                        name.equals("Referer", ignoreCase = true) -> add("referrer" to value)
                        else -> add("http-header-fields-append" to "$name: $value")
                    }
                }
            }
            options.forEach { (name, value) -> library.mpv_set_option_string(handle, name, value) }
            if (library.mpv_initialize(handle) < 0) return Spot(0, spotStartMs, "audio decoder unavailable")
            library.mpv_command(handle, arrayOf("loadfile", url, null))
            var lengthMs = spotMs
            var actualStartMs = spotStartMs
            var started = false
            while (true) {
                if (isCancelled()) return Spot(0, actualStartMs, null)
                if (System.nanoTime() >= deadlineNs) break
                val event = library.mpv_wait_event(handle, WAIT_SECONDS).getInt(0)
                when (event) {
                    EVENT_FILE_LOADED -> {
                        if (property(library, handle, "seekable") == "no") return Spot(0, actualStartMs, "stream cannot seek")
                        val size = property(library, handle, "file-size")?.toLongOrNull() ?: 0L
                        val durationMs = property(library, handle, "duration")?.toDoubleOrNull()?.times(1_000.0) ?: 0.0
                        lengthMs = lengthFor(if (size > 0 && durationMs > 0.0) size / durationMs else 0.0)
                        if (lengthMs <= 0L) return Spot(0, actualStartMs, null)
                    }
                    EVENT_PLAYBACK_RESTART -> if (!started) {
                        started = true
                        val positionMs = property(library, handle, "time-pos")?.toDoubleOrNull()?.times(1_000.0)
                        if (positionMs != null) {
                            if (abs(positionMs - spotStartMs) > MAX_SEEK_MISS_MS) {
                                return Spot(0, actualStartMs, "stream cannot seek")
                            }
                            actualStartMs = positionMs.roundToLong().coerceAtLeast(0L)
                        }
                    }
                    EVENT_END_FILE, EVENT_SHUTDOWN -> break
                }
                if (started && pcm.length() / BYTES_PER_SAMPLE >= lengthMs * SAMPLE_RATE / 1_000) break
            }
            val decodedMs = pcm.length() / BYTES_PER_SAMPLE * 1_000 / SAMPLE_RATE
            return Spot(min(decodedMs, lengthMs), actualStartMs, null)
        } finally {
            library.mpv_terminate_destroy(handle)
        }
    }

    private fun emit(pcm: File, spotStartMs: Long, sink: AudioSyncSpotSink): Boolean {
        val total = (pcm.length() / BYTES_PER_SAMPLE).toInt()
        if (total <= 0) return false
        RandomAccessFile(pcm, "r").use { file ->
            val bytes = ByteArray(CHUNK_SAMPLES * BYTES_PER_SAMPLE)
            var offset = 0
            while (offset < total) {
                if (sink.isCancelled()) return false
                val count = min(CHUNK_SAMPLES, total - offset)
                file.readFully(bytes, 0, count * BYTES_PER_SAMPLE)
                val samples = FloatArray(count)
                ByteBuffer.wrap(bytes, 0, count * BYTES_PER_SAMPLE).order(ByteOrder.LITTLE_ENDIAN)
                    .asFloatBuffer().get(samples, 0, count)
                val timeUs = spotStartMs * 1_000L + offset * 1_000_000L / SAMPLE_RATE
                sink.onPcm(samples, count, SAMPLE_RATE, timeUs)
                offset += count
            }
        }
        return true
    }

    private fun property(library: LibMpv, handle: Pointer, name: String): String? {
        val value = library.mpv_get_property_string(handle, name) ?: return null
        return try {
            value.getString(0, "UTF-8")
        } finally {
            library.mpv_free(value)
        }
    }

    private fun seconds(ms: Long): String = String.format(Locale.ROOT, "%.3f", ms / 1_000.0)
}
