package com.nuvio.app.features.usenet

import co.touchlab.kermit.Logger
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.StreamSubtitle
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * Runs the desktop Usenet engine as a child process via [UsenetEngineHost]. All media remains in
 * the child. Provider secrets only cross an authenticated loopback control request.
 */
internal class UsenetSidecar(
    private val host: UsenetEngineHost,
    private val settings: () -> UsenetConfiguration,
    private val unplayable: UnplayableReleases,
    /** Counts NZB downloads, outcomes and what each provider did; null in unit tests that do not look. */
    private val stats: UsenetSourceStats? = null,
) {
    private val prepareLog = Logger.withTag("UsenetPrepare")
    private val startupLog = Logger.withTag("UsenetStartup")
    private val mutex = Mutex()
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS).callTimeout(150, TimeUnit.SECONDS).build()
    private var processProfile: String? = null
    private var endpoint: String? = null
    private var token: String? = null
    private var sessionId: String? = null
    @Volatile private var playbackUrl: String? = null
    private var idleStop: Job? = null
    private val retiredSessions = mutableSetOf<String>() // guarded by mutex

    private class SessionStats(val servers: List<String>, val kind: ContentKind)

    private val sessionStats = mutableMapOf<String, SessionStats>()
    private var retirementJob: Job? = null
    private val preparationGuard = Any()
    private var preparationJob: Job? = null
    private var preparationOwner: Any? = null
    private var preparationKey: PreparationKey? = null
    private var preparationGeneration: Any? = null
    private var preparedStream: StreamItem? = null
    private var preparedKey: PreparationKey? = null
    private var preparedGeneration: Any? = null
    private var preparedExpiry: Job? = null

    private data class PreparationKey(
        val nzb: String?, val servers: List<String>, val headers: Map<String, String>,
        val fileIdx: Int?, val selector: String?, val season: Int?, val episode: Int?,
        val configuration: UsenetConfiguration, val profileId: Int?,
    )

    private fun preparationKey(stream: StreamItem, season: Int?, episode: Int?, profileId: Int?): PreparationKey {
        val configuration = settings()
        val (engineSeason, engineEpisode) = engineEpisode(stream, season, episode)
        return PreparationKey(
            stream.nzbUrl, stream.nzbServers, nzbHeaders(stream, configuration), stream.fileIdx,
            stream.fileMustInclude, engineSeason, engineEpisode, configuration, profileId,
        )
    }

    private val playing = object : LinkedHashMap<String, StreamItem>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StreamItem>) = size > 8
    }

    private val traces = object : LinkedHashMap<String, Trace>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Trace>) = size > 4
    }

    private class Trace(val fast: Boolean, val fastNzb: Boolean) {
        val startNanos = System.nanoTime()
        val recordedAt = System.currentTimeMillis()
        val marks = LinkedHashMap<String, Long>()
        var engine: JsonObject = JsonObject(emptyMap())

        @Synchronized
        fun mark(name: String) {
            marks.putIfAbsent(name, (System.nanoTime() - startNanos) / 1_000_000L)
        }

        @Synchronized
        fun value(name: String, value: Long) {
            marks.putIfAbsent(name, value)
        }

        @Synchronized
        fun marksJson(): JsonObject = buildJsonObject {
            marks.forEach { (key, ms) -> put(key, ms) }
        }
    }

    fun markStartup(url: String, name: String) {
        synchronized(traces) { traces[url] }?.mark(name)
    }

    fun markStartupValue(url: String, name: String, value: Long) {
        synchronized(traces) { traces[url] }?.value(name, value)
    }

    fun prewarm(): Job = cleanup.launch {
        mutex.withLock {
            if (sessionId != null) return@withLock
            if (!appForeground || !settings().prewarmOnLaunch) {
                stopLocked()
                return@withLock
            }
            try {
                start()
                if (!appForeground) stopLocked()
            } catch (_: Exception) {
                stopLocked()
            }
        }
    }

    fun prewarmForSources(): Job = cleanup.launch {
        mutex.withLock {
            if (!appForeground || sessionId != null) return@withLock
            try {
                start()
                if (!appForeground) { stopLocked(); return@withLock }
                if (!settings().prewarmOnLaunch) {
                    idleStop = cleanup.launch {
                        delay(120_000)
                        mutex.withLock { if (sessionId == null) stopLocked() }
                    }
                }
            } catch (_: Exception) { stopLocked() }
        }
    }

    fun prefetch(owner: Any, stream: StreamItem, season: Int?, episode: Int?, profileId: Int?): Job {
        val key = preparationKey(stream, season, episode, profileId)
        if (!key.configuration.prefetchResults) return Job().apply { complete() }
        return synchronized(preparationGuard) {
            if (preparationOwner === owner && preparationKey == key) return@synchronized preparationJob!!
            preparationJob?.cancel()
            preparationOwner = owner
            preparationKey = key
            val generation = Any()
            preparationGeneration = generation
            cleanup.launch {
                mutex.withLock {
                    if (!appForeground || !settings().prefetchResults || (sessionId != null && preparedStream == null)) {
                        return@withLock
                    }
                    if (preparedStream != null) releaseSessionLocked()
                    try {
                        val resolved = openLocked(stream, season, episode, profileId)
                        preparedStream = resolved
                        preparedKey = key
                        preparedGeneration = generation
                        preparedExpiry = cleanup.launch {
                            delay(PREPARED_LIFETIME_MS)
                            mutex.withLock {
                                if (preparedGeneration === generation) {
                                    preparedExpiry = null
                                    releaseSessionLocked()
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Optional preparation is silent; Play retries it and reports the error.
                    }
                }
            }.also { preparationJob = it }
        }
    }

    fun cancelPrefetch(owner: Any? = null): Job {
        val generation = synchronized(preparationGuard) {
            if (owner != null && preparationOwner !== owner) return Job().apply { complete() }
            preparationJob?.cancel()
            preparationJob = null; preparationOwner = null; preparationKey = null
            preparationGeneration.also { preparationGeneration = null }
        }
        return cleanup.launch {
            mutex.withLock { if (generation != null && preparedGeneration === generation) releaseSessionLocked() }
        }
    }

    suspend fun resolve(stream: StreamItem, season: Int?, episode: Int?, profileId: Int?): StreamItem {
        var resolved: StreamItem? = null
        try {
            return withContext(Dispatchers.IO) {
                resolveLocked(stream, season, episode, profileId).also { resolved = it }
            }
        } catch (cancelled: CancellationException) {
            release(resolved?.url)
            throw cancelled
        }
    }

    private suspend fun resolveLocked(stream: StreamItem, season: Int?, episode: Int?, profileId: Int?): StreamItem {
        val key = preparationKey(stream, season, episode, profileId)
        val pending = synchronized(preparationGuard) {
            if (preparationKey != key) preparationJob?.cancel()
            preparationJob
        }
        pending?.join()
        return mutex.withLock {
            synchronized(preparationGuard) {
                if (preparationJob === pending) {
                    preparationJob = null; preparationOwner = null; preparationKey = null; preparationGeneration = null
                }
            }
            val cached = preparedStream
            if (cached != null && preparedKey == key && host.isRunning()) {
                clearPreparedLocked()
                cached.url?.let { url -> synchronized(traces) { traces[url] }?.mark("prepared_session_reused") }
                return@withLock cached
            }
            if (preparedStream != null) releaseSessionLocked()
            openLocked(stream, season, episode, profileId)
        }
    }

    private fun nzbHeaders(stream: StreamItem, configuration: UsenetConfiguration): Map<String, String> {
        val headers = stream.behaviorHints.proxyHeaders?.request.orEmpty()
        return if (headers.keys.any { it.equals(USER_AGENT, ignoreCase = true) }) headers
        else headers + (USER_AGENT to configuration.downloadAgent)
    }

    private suspend fun openLocked(stream: StreamItem, season: Int?, episode: Int?, profileId: Int?): StreamItem {
        val configuration = settings()
        val trace = Trace(configuration.fastMkvStartup, configuration.fastNzbFetch)
        var previousId = sessionId
        var openedId: String? = null
        return try {
            trace.mark("resolve_lock_acquired")
            start(trace)
            previousId = sessionId
            trace.mark("engine_ready")
            val request = buildJsonObject {
                put("keepSessionId", previousId ?: "")
                put("cacheScope", "unscoped")
                put("legacyCacheScope", profileId?.toString() ?: "unscoped")
                put("nzbUrl", stream.nzbUrl.orEmpty())
                putJsonArray("servers") { stream.nzbServers.forEach { add(JsonPrimitive(it)) } }
                stream.fileIdx?.let { put("fileIdx", it) }
                stream.fileMustInclude?.let { put("fileMustInclude", it) }
                val (engineSeason, engineEpisode) = engineEpisode(stream, season, episode)
                engineSeason?.let { put("season", it) }
                engineEpisode?.let { put("episode", it) }
                putJsonObject("headers") {
                    nzbHeaders(stream, configuration).forEach { (key, value) -> put(key, value) }
                }
                putJsonObject("config") {
                    put("profile", configuration.profile)
                    put("readAhead", configuration.readAhead)
                    put("maxConnections", configuration.maxConnections)
                    put("fastMkvStartup", configuration.fastMkvStartup)
                    put("fastNzbFetch", configuration.fastNzbFetch)
                    put("cacheNzb", configuration.cacheNzb)
                    put("allowPrivateNetwork", configuration.allowPrivateNetwork)
                    put("holeFilling", configuration.holeFilling)
                    put("maxMissingArticles", configuration.maxMissingArticles)
                    put("maxConsecutiveMissing", configuration.maxConsecutiveMissing)
                }
            }
            trace.mark("session_request")
            val result = Json.parseToJsonElement(control("/sessions", request)).jsonObject
            trace.mark("session_response")
            val newId = result.getValue("id").jsonPrimitive.content
            val newPath = result.getValue("path").jsonPrimitive.content
            require(newId.matches(Regex("[0-9a-f]{48}")) && newPath.startsWith("/stream/$newId/"))
            openedId = newId
            retiredSessions.clear()
            val engineUrl = requireNotNull(endpoint)
            val url = UsenetEngineUrls.stream(engineUrl, newId, newPath)
            val nativeSubtitles = (result["subtitles"] as? JsonArray)?.map { element ->
                val item = element.jsonObject
                val subtitleId = item.getValue("id").jsonPrimitive.content
                require(subtitleId.toIntOrNull() != null)
                val filename = item["filename"]?.jsonPrimitive?.contentOrNull.orEmpty()
                StreamSubtitle(
                    url = "$engineUrl/subtitle/$newId/$subtitleId/${encodePathSegment(filename)}",
                    language = item["lang"]?.jsonPrimitive?.contentOrNull ?: "und",
                    name = filename.takeIf { it.isNotBlank() },
                )
            }.orEmpty()
            trace.mark("resolved")
            val resolved = stream.copy(
                url = url,
                nzbServers = emptyList(),
                externalUrl = null,
                infoHash = null,
                externalSubtitles = stream.externalSubtitles + nativeSubtitles,
                behaviorHints = stream.behaviorHints.copy(
                    proxyHeaders = null,
                    filename = result.getValue("filename").jsonPrimitive.content,
                    videoSize = result.getValue("size").jsonPrimitive.long,
                ),
            )
            coroutineContext.ensureActive()
            sessionId = newId
            playbackUrl = url
            sessionStats[newId] = SessionStats(stream.nzbServers, if (episode != null) ContentKind.SHOW else ContentKind.MOVIE)
            synchronized(playing) { playing[url] = stream }
            trace.engine = (result["startup"] as? JsonObject) ?: JsonObject(emptyMap())
            val nzbLookup = (trace.engine["nzbCache"] as? JsonObject)?.get("lookup")?.jsonPrimitive?.contentOrNull
            if (nzbLookup == "miss" || nzbLookup == "disabled") stats?.grabbed(stream.nzbUrl)
            synchronized(traces) { traces[url] = trace }
            previousId?.let(::retireSessionLocked)
            resolved
        } catch (e: Exception) {
            (e as? UsenetPreparationException)?.failure?.let {
                unplayable.record(stream, it)
                if (it in UnplayableReleases.KINDS) stats?.unavailable(stream.nzbUrl)
            }
            (e as? UsenetPreparationException)?.providers?.let { report ->
                runCatching {
                    stats?.providerSession(
                        stream.nzbServers,
                        if (episode != null) ContentKind.SHOW else ContentKind.MOVIE,
                        report,
                        refused = true,
                        failure = e.failure,
                    )
                }
            }
            if (e !is CancellationException) runCatching {
                prepareLog.i {
                    "open failed source=\"${stream.name}\" release=\"${stream.title?.lineSequence()?.firstOrNull()}\" " +
                        "kind=${(e as? UsenetPreparationException)?.failure ?: "-"} error=${e.javaClass.simpleName}: " +
                        redacted(e.message.orEmpty())
                }
            }
            if (previousId != null && sessionId == previousId && host.isRunning()) {
                openedId?.let(::retireSessionLocked)
            } else {
                stopLocked()
            }
            throw e
        }
    }

    private fun retireSessionLocked(id: String) {
        retiredSessions += id
        if (retirementJob?.isActive == true) return
        retirementJob = cleanup.launch {
            repeat(3) { attempt ->
                if (attempt > 0) delay(1_000L * attempt)
                mutex.withLock {
                    for (retired in retiredSessions.toList()) {
                        val answer = runCatching {
                            withTimeoutOrNull(2_000L) { control("/sessions/$retired", null, delete = true) }
                        }.getOrNull()
                        if (answer != null) {
                            retiredSessions.remove(retired)
                            reportSessionLocked(retired, answer)
                        }
                    }
                }
            }
        }
    }

    fun firstFrame(url: String) {
        synchronized(playing) { playing[url] }?.let {
            unplayable.recordPlayed(it)
            stats?.played(it.nzbUrl)
        }
        val trace = synchronized(traces) { traces.remove(url) } ?: return
        trace.mark("first_frame")
        cleanup.launch {
            val engine = mutex.withLock {
                val id = sessionId?.takeIf { url == playbackUrl } ?: return@withLock null
                runCatching {
                    val request = Request.Builder().url("$endpoint/sessions/$id/diagnostics")
                        .header("Authorization", "Bearer $token").get().build()
                    http.newBuilder().callTimeout(5, TimeUnit.SECONDS).build().newCall(request).execute().use { response ->
                        if (response.isSuccessful) {
                            response.body?.string()?.let { Json.parseToJsonElement(it) as? JsonObject }
                        } else {
                            null
                        }
                    }
                }.getOrNull()
            } ?: trace.engine
            runCatching {
                val summary = buildJsonObject {
                    put("marksMs", trace.marksJson())
                    engine["marksMs"]?.let { put("engineMarksMs", it) }
                }
                startupLog.i { summary.toString() }
            }
            runCatching {
                val report = buildJsonObject {
                    put("fastMkvStartup", trace.fast)
                    put("fastNzbFetch", trace.fastNzb)
                    put("recordedAtMs", trace.recordedAt)
                    put("marksMs", trace.marksJson())
                    put("engine", engine)
                }
                UsenetStartupReports.save(report.toString())
            }
        }
    }

    fun playbackFailed(url: String, failure: String?) {
        synchronized(playing) { playing[url] }?.let {
            unplayable.record(it, failure)
            if (failure in UnplayableReleases.KINDS) stats?.unavailable(it.nzbUrl)
        }
    }

    fun release(url: String?) {
        cleanup.launch { mutex.withLock { if (url != null && url == playbackUrl) releaseSessionLocked() } }
    }

    private suspend fun releaseSessionLocked() {
        clearPreparedLocked()
        val id = sessionId
        sessionId = null; playbackUrl = null
        try {
            if (id != null) {
                val answer = withTimeoutOrNull(2_000L) { control("/sessions/$id", null, delete = true) }
                if (answer == null) { stopLocked(); return }
                reportSessionLocked(id, answer)
            }
        } catch (_: Exception) { stopLocked(); return }
        if (!appForeground) { stopLocked(); return }
        idleStop?.cancel()
        if (settings().prewarmOnLaunch) { idleStop = null; return }
        idleStop = cleanup.launch { delay(30_000); mutex.withLock { if (sessionId == null) stopLocked() } }
    }

    private fun reportSessionLocked(id: String, answer: String) {
        val session = sessionStats.remove(id) ?: return
        runCatching { stats?.providerSession(session.servers, session.kind, answer) }
    }

    fun onAppBackgrounded() {
        cancelPrefetch()
        cleanup.launch { mutex.withLock { if (sessionId == null) stopLocked() } }
    }

    private fun clearPreparedLocked() {
        preparedExpiry?.cancel(); preparedExpiry = null
        preparedStream = null; preparedKey = null
        preparedGeneration = null
    }

    fun settingsChanged(): Job {
        val invalidation = cancelPrefetch()
        return cleanup.launch {
            invalidation.join()
            mutex.withLock {
                if (!settings().cacheNzb) host.clearNzbCache()
            }
            prewarm().join()
        }
    }

    private fun start(trace: Trace? = null) {
        idleStop?.cancel(); idleStop = null
        val cfg = settings()
        if (host.isRunning() && endpoint != null && (processProfile == cfg.profile || sessionId != null)) {
            trace?.mark("sidecar_reused")
            return
        }
        trace?.mark("sidecar_starting")
        stopLocked()
        val secret = ByteArray(32).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        val bootstrap = buildJsonObject {
            put("token", secret)
            put("nzbCacheDir", host.nzbCacheDir)
            put("memoryMiB", when (cfg.profile) {
                UsenetConfiguration.PROFILE_LOW_MEMORY -> 96
                UsenetConfiguration.PROFILE_THROUGHPUT -> 224
                else -> 144
            })
            putJsonArray("certificates") {
                host.certificates().forEach { add(JsonPrimitive(it)) }
            }
        }
        try {
            val line = host.start(bootstrap.toString()) { mark -> trace?.mark(mark) }
            processProfile = cfg.profile
            val record = Json.parseToJsonElement(line).jsonObject
            require(record.getValue("protocol").jsonPrimitive.int == 1)
            val port = record.getValue("port").jsonPrimitive.int
            require(port in 1..65535)
            endpoint = "http://127.0.0.1:$port"; token = secret
            UsenetEngineUrls.remember(port)
            trace?.mark("sidecar_ready")
        } catch (error: UsenetPreparationException) {
            stopLocked()
            throw error
        } catch (_: Exception) {
            stopLocked()
            throw UsenetPreparationException("The Usenet engine could not start.", UsenetPreparationException.Scope.ENGINE)
        }
    }

    private suspend fun control(path: String, payload: JsonObject?, delete: Boolean = false): String {
        val request = Request.Builder().url("$endpoint$path").header("Authorization", "Bearer $token")
        if (delete) request.delete() else request.post(payload.toString().toRequestBody("application/json".toMediaType()))
        val call = http.newCall(request.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(
                        UsenetPreparationException("Could not reach the Usenet engine.", UsenetPreparationException.Scope.ENGINE),
                    )
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            val text = it.body?.string().orEmpty()
                            if (!continuation.isActive) return
                            if (it.isSuccessful) {
                                continuation.resume(text)
                            } else {
                                val failure = it.header("X-Usenet-Failure")
                                val scope = when (failure) {
                                    "configuration" -> UsenetPreparationException.Scope.ENGINE
                                    "provider" -> UsenetPreparationException.Scope.PROVIDER
                                    else -> UsenetPreparationException.Scope.SOURCE
                                }
                                continuation.resumeWithException(
                                    UsenetPreparationException(
                                        text.take(240).ifBlank { "The Usenet engine answered HTTP ${it.code}." },
                                        scope,
                                        failure,
                                        providers = it.header("X-Usenet-Providers"),
                                    ),
                                )
                            }
                        }
                    } catch (_: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(IOException("The Usenet engine stopped answering."))
                    }
                }
            })
        }
    }

    private fun stopLocked() {
        clearPreparedLocked()
        retirementJob?.cancel(); retirementJob = null
        retiredSessions.clear()
        sessionStats.clear()
        idleStop?.cancel(); idleStop = null
        processProfile = null; endpoint = null; token = null; sessionId = null; playbackUrl = null
        host.stop()
    }

    companion object {
        const val NZB_CACHE_DIR = "usenet-nzb"
        private const val PREPARED_LIFETIME_MS = 120_000L

        internal fun redacted(message: String): String = redactUrls(message)

        @Volatile var appForeground = true

        private fun encodePathSegment(value: String): String =
            URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20")
    }
}
