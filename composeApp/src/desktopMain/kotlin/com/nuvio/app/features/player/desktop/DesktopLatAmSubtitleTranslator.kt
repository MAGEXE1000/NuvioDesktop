package com.nuvio.app.features.player.desktop

import co.touchlab.kermit.Logger
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.autosync.AutoSyncSubtitleCueParser
import com.nuvio.app.features.autosync.AutoSyncSubtitleHttp
import com.nuvio.app.features.player.AddonSubtitle
import com.nuvio.app.features.player.SubtitleLanguageMatching
import com.nuvio.app.features.player.SubtitleRepository
import com.nuvio.app.features.player.SubtitleSyncCue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities
import kotlin.math.abs

internal enum class SubtitleAiProvider(val displayName: String, val cacheTag: String) {
    FREE_NATURAL("Natural MX", "free-mx"),
    GEMINI("Gemini AI", "gemini-mx"),
    GROQ("Groq AI", "groq-mx"),
    OPENROUTER("OpenRouter AI", "openrouter-mx"),
    OPENAI("OpenAI", "openai-mx"),
}

internal enum class DesktopSubtitleTranslationPhase {
    IDLE,
    TRANSLATING,
    PRIORITY_READY,
    COMPLETED,
    FAILED,
}

internal data class DesktopSubtitleTranslationState(
    val phase: DesktopSubtitleTranslationPhase = DesktopSubtitleTranslationPhase.IDLE,
    val progressPercent: Int = 0,
    val providerLabel: String = "",
    val message: String = "",
    val sourceKey: String = "",
)

internal fun detectSubtitleAiProvider(apiKey: String?): SubtitleAiProvider {
    val trimmed = apiKey.orEmpty().trim()
    return when {
        trimmed.isEmpty() -> SubtitleAiProvider.FREE_NATURAL
        trimmed.startsWith("AIza") -> SubtitleAiProvider.GEMINI
        trimmed.startsWith("gsk_") -> SubtitleAiProvider.GROQ
        trimmed.startsWith("sk-or-") -> SubtitleAiProvider.OPENROUTER
        trimmed.startsWith("sk-") -> SubtitleAiProvider.OPENAI
        else -> SubtitleAiProvider.FREE_NATURAL
    }
}

internal object DesktopSubtitleAiKeyStore {
    private const val STORE_NAME = "nuvio_subtitle_translator"
    private const val KEY_AI_API_KEY = "ai_api_key"
    private const val KEY_AUTO_TRANSLATE_NO_SPANISH = "auto_translate_no_spanish"
    private val store by lazy { DesktopStorage.store(STORE_NAME) }

    private val _apiKey = MutableStateFlow(loadStoredKey())
    val apiKey: StateFlow<String> = _apiKey.asStateFlow()

    private val _autoTranslateWhenNoSpanish = MutableStateFlow(loadStoredAutoTranslate())
    val autoTranslateWhenNoSpanish: StateFlow<Boolean> = _autoTranslateWhenNoSpanish.asStateFlow()

    private fun loadStoredKey(): String =
        runCatching { store.getString(KEY_AI_API_KEY).orEmpty().trim() }.getOrDefault("")

    private fun loadStoredAutoTranslate(): Boolean =
        runCatching { store.getBoolean(KEY_AUTO_TRANSLATE_NO_SPANISH) ?: false }.getOrDefault(false)

    fun setApiKey(rawKey: String) {
        val cleaned = rawKey.trim()
        runCatching {
            if (cleaned.isEmpty()) store.remove(KEY_AI_API_KEY)
            else store.putString(KEY_AI_API_KEY, cleaned)
        }
        _apiKey.value = cleaned
    }

    fun setAutoTranslateWhenNoSpanish(enabled: Boolean) {
        runCatching { store.putBoolean(KEY_AUTO_TRANSLATE_NO_SPANISH, enabled) }
        _autoTranslateWhenNoSpanish.value = enabled
    }
}

internal fun shouldAutoTranslateToLatAmSpanish(
    enabled: Boolean,
    isLoadingAddonSubtitles: Boolean,
    isOpeningOverlayVisible: Boolean,
    alreadyAttemptedForSession: Boolean,
    subtitleLanguageKeys: Collection<String>,
    hasTranslatableAddon: Boolean,
): Boolean {
    if (!enabled || isLoadingAddonSubtitles || isOpeningOverlayVisible || alreadyAttemptedForSession || !hasTranslatableAddon) {
        return false
    }
    val hasSpanish = subtitleLanguageKeys.any { key ->
        key != "__off__" && (
            SubtitleLanguageMatching.matchesLanguageCode(key, "es") ||
                SubtitleLanguageMatching.matchesLanguageCode(key, "es-419")
            )
    }
    return !hasSpanish
}

internal fun planTranslationBatches(
    cues: List<SubtitleSyncCue>,
    currentPositionMs: Long,
    batchSize: Int = 28,
): List<IntRange> {
    if (cues.isEmpty()) return emptyList()
    val safeBatch = batchSize.coerceAtLeast(1)
    val n = cues.size

    var centerIdx = cues.indexOfFirst { it.endTimeMs >= currentPositionMs }
    if (centerIdx < 0) centerIdx = n - 1

    val firstStart = (centerIdx - 4).coerceAtLeast(0)
    val firstEnd = (firstStart + safeBatch - 1).coerceAtMost(n - 1)
    val batches = ArrayList<IntRange>((n + safeBatch - 1) / safeBatch)
    batches += firstStart..firstEnd

    var pos = firstEnd + 1
    while (pos < n) {
        val end = (pos + safeBatch - 1).coerceAtMost(n - 1)
        batches += pos..end
        pos = end + 1
    }

    var revEnd = firstStart - 1
    val prefixRanges = ArrayList<IntRange>()
    while (revEnd >= 0) {
        val revStart = (revEnd - safeBatch + 1).coerceAtLeast(0)
        prefixRanges += revStart..revEnd
        revEnd = revStart - 1
    }
    batches += prefixRanges.reversed()
    return batches
}

internal fun pickTranslationSourceSubtitle(
    lastExternalUrl: String?,
    addonSubtitles: List<AddonSubtitle>,
): Pair<String, String?>? {
    val ext = lastExternalUrl?.trim()?.takeIf { it.isNotBlank() }
    if (ext != null && !ext.contains("translated_subtitles", ignoreCase = true)) {
        val matched = addonSubtitles.firstOrNull { it.url == ext }
        val lang = matched?.language
        val isAlreadySpanish = lang != null && (
            SubtitleLanguageMatching.matchesLanguageCode(lang, "es") ||
                SubtitleLanguageMatching.matchesLanguageCode(lang, "es-419")
            )
        if (!isAlreadySpanish) {
            return ext to lang
        }
    }

    fun isEnglish(sub: AddonSubtitle): Boolean {
        val norm = SubtitleLanguageMatching.normalizeLanguageCode(sub.language)
        return norm == "en" || norm.startsWith("en-")
    }

    fun isSpanish(sub: AddonSubtitle): Boolean =
        SubtitleLanguageMatching.matchesLanguageCode(sub.language, "es") ||
            SubtitleLanguageMatching.matchesLanguageCode(sub.language, "es-419")

    fun isHearingImpaired(sub: AddonSubtitle): Boolean {
        val hay = "${sub.title.orEmpty()} ${sub.label.orEmpty()} ${sub.display}".lowercase(Locale.ROOT)
        return hay.contains("sdh") || hay.contains("hearing") || hay.contains("[cc]")
    }

    val chosen = addonSubtitles.firstOrNull { isEnglish(it) && !isHearingImpaired(it) }
        ?: addonSubtitles.firstOrNull { isEnglish(it) }
        ?: addonSubtitles.firstOrNull { !isSpanish(it) }
        ?: addonSubtitles.firstOrNull()
        ?: return null

    return chosen.url to chosen.language
}

internal fun shouldResetTranslationStateOnCancel(phase: DesktopSubtitleTranslationPhase): Boolean =
    phase == DesktopSubtitleTranslationPhase.TRANSLATING ||
        phase == DesktopSubtitleTranslationPhase.PRIORITY_READY

internal object DesktopLatAmSubtitleTranslator {
    private val log = Logger.withTag("DesktopLatAmSubTranslator")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient: HttpClient by lazy {
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(12))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
    }

    private const val LATAM_PROMPT = """Traduce estos subtítulos de cine/series al español mexicano/latinoamericano natural y cotidiano.
Reglas estrictas:
1. Usa español hablado real de México/Latinoamérica ("tú", "ustedes", nunca "vosotros" ni modismos de España como "coche", "móvil", "ordenador", "gafas", "vale", "tío", "joder").
2. Evita doblaje acartonado o formal ("¡Rayos!", "¿Me estás tomando el pelo?"). Usa expresiones reales acordes al tono e intensidad de la escena ("¡No manches!", "¿Es neta?", "Mala mía", "¡Chale!", "Aguanta", "¿Qué demonios?", etc.).
3. Respeta etiquetas HTML como <i>...</i> y guiones de diálogo "- ". Mantén frases concisas y fáciles de leer.
4. Devuelve EXACTAMENTE el mismo número de líneas numeradas [N] en el mismo orden, sin explicaciones ni texto extra."""

    private val numberLineRegex = Regex("""^\s*\[?(\d+)\]?[:.)\s-]+(.*)$""")

    private val _state = MutableStateFlow(DesktopSubtitleTranslationState())
    val state: StateFlow<DesktopSubtitleTranslationState> = _state.asStateFlow()

    private val cacheDir: Path by lazy {
        DesktopStorage.cacheDir.resolve("translated_subtitles").also { Files.createDirectories(it) }
    }

    @Volatile
    private var activeJob: Job? = null

    fun cacheDirectory(): Path = cacheDir

    fun cancelActive() {
        activeJob?.cancel()
        activeJob = null
        if (shouldResetTranslationStateOnCancel(_state.value.phase)) {
            _state.value = DesktopSubtitleTranslationState()
        }
    }

    fun startTranslation(
        controller: NativePlayerController,
        currentPositionMs: Long,
    ) {
        activeJob?.cancel()
        val picked = pickTranslationSourceSubtitle(
            lastExternalUrl = controller.lastExternalSubtitleUrl,
            addonSubtitles = SubtitleRepository.addonSubtitles.value,
        )
        if (picked == null) {
            _state.value = DesktopSubtitleTranslationState(
                phase = DesktopSubtitleTranslationPhase.FAILED,
                message = "No hay subtítulo en inglés disponible para traducir.",
            )
            return
        }

        val (sourceUrl, languageHint) = picked
        val apiKey = DesktopSubtitleAiKeyStore.apiKey.value
        val provider = detectSubtitleAiProvider(apiKey)
        val cacheKey = sha256("$sourceUrl|${provider.cacheTag}|es-MX-v1")
        val finalCacheFile = cacheDir.resolve("$cacheKey.srt")
        val liveTempFile = cacheDir.resolve("${cacheKey}_live.srt")

        if (Files.isRegularFile(finalCacheFile) && runCatching { Files.size(finalCacheFile) > 32L }.getOrDefault(false)) {
            controller.setSubtitleUri(finalCacheFile.toAbsolutePath().toString())
            controller.setSubtitleVisible(true)
            _state.value = DesktopSubtitleTranslationState(
                phase = DesktopSubtitleTranslationPhase.COMPLETED,
                progressPercent = 100,
                providerLabel = provider.displayName,
                message = "Subtítulos en Español (MX) listos",
                sourceKey = sourceUrl,
            )
            return
        }

        _state.value = DesktopSubtitleTranslationState(
            phase = DesktopSubtitleTranslationPhase.TRANSLATING,
            progressPercent = 2,
            providerLabel = provider.displayName,
            message = "Preparando traducción (${provider.displayName})...",
            sourceKey = sourceUrl,
        )

        val launched = scope.launch(start = CoroutineStart.LAZY) {
            val currentJob = coroutineContext[Job]
            try {
                val rawSubtitle = loadSourceSubtitleText(sourceUrl, languageHint)
                if (rawSubtitle.isNullOrBlank()) {
                    _state.value = DesktopSubtitleTranslationState(
                        phase = DesktopSubtitleTranslationPhase.FAILED,
                        providerLabel = provider.displayName,
                        message = "No se pudo descargar el subtítulo base.",
                        sourceKey = sourceUrl,
                    )
                    return@launch
                }

                val cues = AutoSyncSubtitleCueParser.parse(rawSubtitle, sourceUrl)
                if (cues.isEmpty()) {
                    _state.value = DesktopSubtitleTranslationState(
                        phase = DesktopSubtitleTranslationPhase.FAILED,
                        providerLabel = provider.displayName,
                        message = "El subtítulo base no contiene líneas válidas.",
                        sourceKey = sourceUrl,
                    )
                    return@launch
                }

                val translated = arrayOfNulls<String>(cues.size)
                val writeLock = Any()
                val batchSize = if (provider == SubtitleAiProvider.FREE_NATURAL) 22 else 28
                val batches = planTranslationBatches(cues, currentPositionMs, batchSize)
                if (batches.isEmpty()) return@launch

                // 1. Priority batch right around the user's current playback timestamp
                val firstBatch = batches.first()
                translateRange(cues, firstBatch, translated, provider, apiKey, writeLock)
                val firstSrt = synchronized(writeLock) {
                    LatAmMexicanSubtitleNaturalizer.serializeSrt(cues, translated)
                }
                writeSrtAtomic(liveTempFile, firstSrt)
                val livePathStr = liveTempFile.toAbsolutePath().toString()
                SwingUtilities.invokeLater {
                    if (!controller.isReleasing && activeJob === currentJob) {
                        controller.setSubtitleUri(livePathStr)
                        controller.setSubtitleVisible(true)
                    }
                }

                val doneCount = AtomicInteger(firstBatch.count())
                val firstPct = ((doneCount.get() * 100) / cues.size).coerceIn(5, 99)
                _state.value = DesktopSubtitleTranslationState(
                    phase = if (batches.size == 1) DesktopSubtitleTranslationPhase.COMPLETED else DesktopSubtitleTranslationPhase.PRIORITY_READY,
                    progressPercent = if (batches.size == 1) 100 else firstPct,
                    providerLabel = provider.displayName,
                    message = if (batches.size == 1) {
                        "Subtítulos en Español (MX) listos"
                    } else {
                        "Español (MX) listo — traduciendo resto ($firstPct%)..."
                    },
                    sourceKey = sourceUrl,
                )

                // 2. Remaining batches in background (max 2 concurrent HTTP calls -> 0 CPU/GPU jitter)
                val remaining = batches.drop(1)
                if (remaining.isNotEmpty()) {
                    val sem = Semaphore(2)
                    val batchesCompleted = AtomicInteger(0)
                    coroutineScope {
                        remaining.map { range ->
                            async {
                                sem.withPermit {
                                    translateRange(cues, range, translated, provider, apiKey, writeLock)
                                    val completedCues = doneCount.addAndGet(range.count())
                                    val batchNum = batchesCompleted.incrementAndGet()
                                    val pct = ((completedCues * 100) / cues.size).coerceIn(10, 99)
                                    _state.value = _state.value.copy(
                                        progressPercent = pct,
                                        message = "Español (MX) listo — traduciendo resto ($pct%)...",
                                    )
                                    if (batchNum % 4 == 0) {
                                        synchronized(writeLock) {
                                            val srtText = LatAmMexicanSubtitleNaturalizer.serializeSrt(cues, translated)
                                            writeSrtAtomic(liveTempFile, srtText)
                                        }
                                        SwingUtilities.invokeLater {
                                            if (!controller.isReleasing && activeJob === currentJob) {
                                                controller.setSubtitleUri(livePathStr)
                                            }
                                        }
                                    }
                                }
                            }
                        }.awaitAll()
                    }
                }

                val completedSrt = synchronized(writeLock) {
                    LatAmMexicanSubtitleNaturalizer.serializeSrt(cues, translated)
                }
                writeSrtAtomic(finalCacheFile, completedSrt)
                runCatching { Files.deleteIfExists(liveTempFile) }
                val finalPathStr = finalCacheFile.toAbsolutePath().toString()
                SwingUtilities.invokeLater {
                    if (!controller.isReleasing && activeJob === currentJob) {
                        controller.setSubtitleUri(finalPathStr)
                        controller.setSubtitleVisible(true)
                    }
                }
                _state.value = DesktopSubtitleTranslationState(
                    phase = DesktopSubtitleTranslationPhase.COMPLETED,
                    progressPercent = 100,
                    providerLabel = provider.displayName,
                    message = "Subtítulos en Español (MX) listos",
                    sourceKey = sourceUrl,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.e(e) { "LatAm subtitle translation failed" }
                _state.value = DesktopSubtitleTranslationState(
                    phase = DesktopSubtitleTranslationPhase.FAILED,
                    providerLabel = provider.displayName,
                    message = "Error al traducir subtítulos: ${e.message ?: "fallo de red"}",
                    sourceKey = sourceUrl,
                )
            }
        }
        activeJob = launched
        launched.start()
    }

    private suspend fun loadSourceSubtitleText(url: String, languageHint: String?): String? {
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            val localPath = runCatching {
                if (url.startsWith("file://", ignoreCase = true)) Paths.get(URI(url)) else Paths.get(url)
            }.getOrNull() ?: return null
            if (!Files.isRegularFile(localPath)) return null
            return runCatching { Files.readString(localPath, StandardCharsets.UTF_8) }.getOrNull()
        }
        val resp = runCatching {
            AutoSyncSubtitleHttp.get(
                url = url,
                headers = emptyMap(),
                maxResponseBodyBytes = 8 * 1024 * 1024,
                languageHint = languageHint,
            )
        }.getOrNull() ?: return null
        return if (resp.status in 200..299 && resp.body.isNotBlank()) resp.body else null
    }

    private fun translateRange(
        cues: List<SubtitleSyncCue>,
        range: IntRange,
        out: Array<String?>,
        provider: SubtitleAiProvider,
        apiKey: String,
        writeLock: Any,
    ) {
        val slice = cues.subList(range.first, range.last + 1)
        val originals = slice.map { it.text.trim() }

        val aiTranslated = if (provider != SubtitleAiProvider.FREE_NATURAL && apiKey.isNotBlank()) {
            runCatching { translateWithLlm(originals, provider, apiKey) }.getOrNull()
        } else {
            null
        }

        val results = aiTranslated ?: translateFreeWithNaturalizer(originals)
        val naturalized = Array(slice.size) { offset ->
            val raw = results.getOrNull(offset)
            val orig = originals[offset]
            if (!raw.isNullOrBlank()) {
                LatAmMexicanSubtitleNaturalizer.naturalize(orig, raw)
            } else {
                orig
            }
        }
        synchronized(writeLock) {
            for (offset in naturalized.indices) {
                out[range.first + offset] = naturalized[offset]
            }
        }
    }

    private fun translateWithLlm(
        originals: List<String>,
        provider: SubtitleAiProvider,
        apiKey: String,
    ): List<String>? {
        val userPayload = buildString {
            originals.forEachIndexed { idx, cueText ->
                append('[').append(idx + 1).append("] ")
                append(cueText.replace('\n', ' ').trim())
                append('\n')
            }
        }

        val content: String = when (provider) {
            SubtitleAiProvider.GEMINI -> callGemini(apiKey, userPayload)
                ?: return null
            SubtitleAiProvider.GROQ -> callOpenAiCompatible(
                endpoint = "https://api.groq.com/openai/v1/chat/completions",
                model = "llama-3.3-70b-versatile",
                apiKey = apiKey,
                userPayload = userPayload,
                extraHeaders = emptyMap(),
            ) ?: return null
            SubtitleAiProvider.OPENROUTER -> callOpenAiCompatible(
                endpoint = "https://openrouter.ai/api/v1/chat/completions",
                model = "google/gemini-2.5-flash",
                apiKey = apiKey,
                userPayload = userPayload,
                extraHeaders = mapOf("HTTP-Referer" to "https://nuvio.app", "X-Title" to "Nuvio Desktop"),
            ) ?: return null
            SubtitleAiProvider.OPENAI -> callOpenAiCompatible(
                endpoint = "https://api.openai.com/v1/chat/completions",
                model = "gpt-4o-mini",
                apiKey = apiKey,
                userPayload = userPayload,
                extraHeaders = emptyMap(),
            ) ?: return null
            SubtitleAiProvider.FREE_NATURAL -> return null
        }

        val parsed = parseNumberedLines(content, originals.size) ?: return null
        return parsed
    }

    private fun callGemini(apiKey: String, userPayload: String): String? {
        val models = listOf("gemini-2.5-flash", "gemini-2.0-flash")
        val bodyJson = buildJsonObject {
            putJsonObject("systemInstruction") {
                putJsonArray("parts") {
                    add(buildJsonObject { put("text", LATAM_PROMPT) })
                }
            }
            putJsonArray("contents") {
                add(buildJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        add(buildJsonObject { put("text", userPayload) })
                    }
                })
            }
            putJsonObject("generationConfig") {
                put("temperature", 0.3)
            }
        }.toString()

        for (model in models) {
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=${
                URLEncoder.encode(apiKey, StandardCharsets.UTF_8)
            }"
            val req = HttpRequest.newBuilder(URI(url))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(bodyJson, StandardCharsets.UTF_8))
                .build()
            val resp = runCatching { httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)) }.getOrNull()
                ?: continue
            if (resp.statusCode() !in 200..299) {
                log.w { "Gemini model=$model HTTP ${resp.statusCode()}" }
                continue
            }
            val root = runCatching { json.parseToJsonElement(resp.body()).jsonObject }.getOrNull() ?: continue
            val text = root["candidates"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("content")
                ?.jsonObject?.get("parts")
                ?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("text")
                ?.jsonPrimitive?.contentOrNull
            if (!text.isNullOrBlank()) return text
        }
        return null
    }

    private fun callOpenAiCompatible(
        endpoint: String,
        model: String,
        apiKey: String,
        userPayload: String,
        extraHeaders: Map<String, String>,
    ): String? {
        val bodyJson = buildJsonObject {
            put("model", model)
            put("temperature", 0.3)
            putJsonArray("messages") {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", LATAM_PROMPT)
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userPayload)
                })
            }
        }.toString()

        val builder = HttpRequest.newBuilder(URI(endpoint))
            .timeout(Duration.ofSeconds(15))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $apiKey")
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        val req = builder
            .POST(HttpRequest.BodyPublishers.ofString(bodyJson, StandardCharsets.UTF_8))
            .build()

        val resp = runCatching { httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)) }.getOrNull()
            ?: return null
        if (resp.statusCode() !in 200..299) {
            log.w { "OpenAI-compatible endpoint=$endpoint HTTP ${resp.statusCode()}" }
            return null
        }
        val root = runCatching { json.parseToJsonElement(resp.body()).jsonObject }.getOrNull() ?: return null
        return root["choices"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("message")
            ?.jsonObject?.get("content")
            ?.jsonPrimitive?.contentOrNull
    }

    internal fun parseNumberedLines(response: String, expectedCount: Int): List<String>? {
        val byIndex = HashMap<Int, String>(expectedCount)
        for (line in response.lineSequence()) {
            val match = numberLineRegex.matchEntire(line.trim()) ?: continue
            val idx = match.groupValues[1].toIntOrNull() ?: continue
            if (idx in 1..expectedCount) {
                byIndex[idx] = match.groupValues[2].trim()
            }
        }
        if (byIndex.size >= (expectedCount * 3) / 4 && byIndex.isNotEmpty()) {
            return (1..expectedCount).map { idx -> byIndex[idx].orEmpty() }
        }
        return null
    }

    private fun translateFreeWithNaturalizer(originals: List<String>): List<String> {
        if (originals.isEmpty()) return emptyList()
        val results = MutableList(originals.size) { "" }

        // Pack into smaller URL-safe sub-chunks (~1,600 chars) separated by numeric sentinel lines
        var i = 0
        while (i < originals.size) {
            val chunkEnd = run {
                var end = i
                var charCount = 0
                while (end < originals.size && (end - i) < 12) {
                    val est = originals[end].length + 24
                    if (end > i && charCount + est > 1500) break
                    charCount += est
                    end++
                }
                end
            }
            val subSlice = originals.subList(i, chunkEnd)
            val packed = subSlice.mapIndexed { idx, txt ->
                val clean = txt.replace('\n', ' ').trim()
                if (idx == 0) clean else "\n###$idx###\n$clean"
            }.joinToString("")

            val translatedBlock = requestFreeGtxTranslate(packed)
            val splitParts = translatedBlock?.split(Regex("""\s*###\s*\d+\s*###\s*"""))
            if (splitParts != null && splitParts.size == subSlice.size) {
                for (k in subSlice.indices) {
                    results[i + k] = splitParts[k].trim()
                }
            } else {
                // Safe per-cue fallback if delimiter count mismatched
                for (k in subSlice.indices) {
                    results[i + k] = requestFreeGtxTranslate(subSlice[k].replace('\n', ' ').trim())
                        ?: subSlice[k]
                }
            }
            i = chunkEnd
        }
        return results
    }

    private fun requestFreeGtxTranslate(text: String): String? {
        if (text.isBlank()) return ""
        val encoded = URLEncoder.encode(text, StandardCharsets.UTF_8)
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=es-MX&dt=t&q=$encoded"
        val req = HttpRequest.newBuilder(URI(url))
            .timeout(Duration.ofSeconds(12))
            .header("User-Agent", "Mozilla/5.0")
            .GET()
            .build()
        val resp = runCatching { httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)) }.getOrNull()
            ?: return null
        if (resp.statusCode() !in 200..299) return null
        val root = runCatching { json.parseToJsonElement(resp.body()).jsonArray }.getOrNull() ?: return null
        val segments = root.getOrNull(0) as? JsonArray ?: return null
        val out = StringBuilder()
        for (seg: JsonElement in segments) {
            val segArr = seg as? JsonArray ?: continue
            val piece = (segArr.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: continue
            out.append(piece)
        }
        return out.toString().takeIf { it.isNotBlank() }
    }

    private fun writeSrtAtomic(target: Path, content: String) {
        Files.createDirectories(target.parent)
        val tmp = target.resolveSibling("${target.fileName}.tmp")
        Files.writeString(tmp, content, StandardCharsets.UTF_8)
        runCatching {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.getOrElse {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun sha256(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }
}
