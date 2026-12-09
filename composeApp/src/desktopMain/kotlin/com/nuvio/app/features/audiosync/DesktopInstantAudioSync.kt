package com.nuvio.app.features.audiosync

import com.nuvio.app.features.autosync.AutoSyncMpvAudioFallback
import com.nuvio.app.features.autosync.AutoSyncPreferencesRepository
import com.nuvio.app.features.autosync.AutoSyncState
import com.nuvio.app.features.autosync.AutoSyncSubtitleCandidate
import com.nuvio.app.features.autosync.AutoSyncSubtitleTextRetimer
import com.nuvio.app.features.autosync.AutoSyncSyncedSubtitle
import com.nuvio.app.features.autosync.AutomaticSubtitleSync
import com.nuvio.app.features.autosync.LIBMPV_AUTOSYNC_FILE_PREFIX
import com.nuvio.app.features.player.SubtitleLanguageMatching
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class FastSyncCandidate(
    val url: String,
    val body: String,
    val track: SubtitleSpeechTrack,
)

internal data class FastSyncMatch(
    val candidate: FastSyncCandidate,
    val estimate: SubtitleAudioAligner.Estimate,
    val switched: Boolean,
)

internal fun planFastBurstSpots(
    track: SubtitleSpeechTrack,
    positionMs: Long,
    durationMs: Long,
    spotMs: Long = 16_000L,
): List<Long> {
    val safeSpotMs = spotMs.coerceAtLeast(4_000L)
    val trackEndMs = track.endsMs.lastOrNull() ?: 0L
    val effectiveDurationMs = maxOf(durationMs, trackEndMs)
    if (effectiveDurationMs < safeSpotMs) return emptyList()
    val maxStart = (effectiveDurationMs - safeSpotMs).coerceAtLeast(0L)
    val safePos = positionMs.coerceIn(0L, maxStart)

    fun dialogueCoverageScore(fromMs: Long, toMs: Long): Double {
        if (track.size == 0) return 0.0
        var total = 0.0
        var cues = 0
        for (i in track.startsMs.indices) {
            val s = track.startsMs[i]
            val e = track.endsMs[i]
            if (e <= fromMs) continue
            if (s >= toMs) break
            total += (minOf(e, toMs) - maxOf(s, fromMs)).coerceAtLeast(0L)
            cues++
        }
        return total + cues * 400.0
    }

    fun pickDensestWindow(windowStart: Long, windowEnd: Long, fallback: Long): Long {
        val lo = windowStart.coerceIn(0L, maxStart)
        val hi = windowEnd.coerceIn(lo, maxStart)
        if (track.size == 0 || hi <= lo) return fallback.coerceIn(0L, maxStart)
        var bestStart = fallback.coerceIn(0L, maxStart)
        var bestScore = dialogueCoverageScore(bestStart, bestStart + safeSpotMs)
        var t = lo
        while (t <= hi) {
            val score = dialogueCoverageScore(t, t + safeSpotMs)
            if (score > bestScore) {
                bestScore = score
                bestStart = t
            }
            t += 4_000L
        }
        return bestStart
    }

    val radiusMs = 180_000L
    val spot1 = pickDensestWindow(
        windowStart = (safePos - radiusMs).coerceAtLeast(0L),
        windowEnd = (safePos + radiusMs).coerceAtMost(maxStart),
        fallback = safePos,
    )

    if (effectiveDurationMs < safeSpotMs * 3L) {
        return listOf(spot1)
    }

    val forwardTarget = (spot1 + (effectiveDurationMs * 0.42).toLong())
    val spot2Center = if (forwardTarget <= maxStart) {
        forwardTarget
    } else {
        (spot1 - (effectiveDurationMs * 0.42).toLong()).coerceAtLeast(0L)
    }
    val spot2 = pickDensestWindow(
        windowStart = (spot2Center - radiusMs).coerceAtLeast(0L),
        windowEnd = (spot2Center + radiusMs).coerceAtMost(maxStart),
        fallback = spot2Center,
    )

    return if (abs(spot2 - spot1) >= safeSpotMs * 2L) {
        listOf(spot1, spot2)
    } else {
        listOf(spot1)
    }
}

internal fun isFastAudioMatchConfident(estimate: SubtitleAudioAligner.Estimate): Boolean {
    if (estimate.atSearchEdge || estimate.cueCount < 4) return false
    return (estimate.peak >= 0.22 && estimate.prominence >= 0.08) ||
        (abs(estimate.shiftMs) <= 8_000.0 && estimate.peak >= 0.18 && estimate.prominence >= 0.06)
}

internal fun evaluateFastAudioCandidates(
    prepared: SubtitleAudioAligner.PreparedSpeech,
    primary: FastSyncCandidate,
    alternatives: List<FastSyncCandidate>,
): FastSyncMatch? {
    val primaryEstimate = prepared.estimate(primary.track, SubtitleAudioAligner.CANDIDATE_SCALES)
    if (primaryEstimate != null && isFastAudioMatchConfident(primaryEstimate)) {
        return FastSyncMatch(candidate = primary, estimate = primaryEstimate, switched = false)
    }

    var bestAlt: FastSyncMatch? = null
    for (alt in alternatives) {
        if (alt.url == primary.url || alt.track.size < 4) continue
        val est = prepared.estimate(alt.track, SubtitleAudioAligner.CANDIDATE_SCALES) ?: continue
        if (!isFastAudioMatchConfident(est)) continue
        if (bestAlt == null || est.peak > bestAlt.estimate.peak) {
            bestAlt = FastSyncMatch(candidate = alt, estimate = est, switched = true)
        }
    }
    return bestAlt
}

/**
 * Instant burst audio-based subtitle sync triggered ONLY on explicit user button press.
 *
 * Samples 1-2 short dialogue-dense 16s spots using untimed libmpv PCM decode in parallel, runs
 * lightweight Silero VAD + FFT Pearson correlation on CPU (~100ms), caches the resulting speech
 * timeline per stream URL so repeat syncs are near-instant (<50ms), and searches up to 6
 * same-language alternatives if the chosen subtitle belongs to a mismatched release.
 */
internal class DesktopInstantAudioSync(
    private val scope: CoroutineScope,
    private val host: MpvSpotAudioSyncHost,
    private val sourceUrl: String,
    private val sourceHeaders: Map<String, String>,
    private val getSubtitleHeaders: (String) -> Map<String, String>,
    private val log: (String) -> Unit,
) : AutoSyncMpvAudioFallback {

    @Volatile
    private var candidates: List<AutoSyncSubtitleCandidate> = emptyList()

    @Volatile
    private var appliedListener: ((subtitleUrl: String, delayMs: Int) -> Unit)? = null

    private var activeJob: Job? = null
    private var statusRun: AutoSyncSyncedSubtitle.Status? = null
    private var runToken: Long = 0L

    override fun setCandidates(candidates: List<AutoSyncSubtitleCandidate>) {
        this.candidates = candidates.distinctBy { it.url }
    }

    override fun setAppliedListener(listener: ((subtitleUrl: String, delayMs: Int) -> Unit)?) {
        appliedListener = listener
    }

    override fun arm() = arm(onDemand = false)

    override fun arm(onDemand: Boolean) {
        // On-demand only; sampling starts inside takeOver(url).
    }

    override fun disarm() {
        stop(restoreOriginalOnMpv = false)
    }

    override fun takeOver(url: String): Boolean {
        stop(restoreOriginalOnMpv = false)
        val token = ++runToken
        val run = AutoSyncSyncedSubtitle.start(url)
        statusRun = run
        val job = scope.launch {
            var completedOk = false
            try {
                completedOk = withTimeoutOrNull(TOTAL_SYNC_TIMEOUT_MS) {
                    runBurstSync(url, token)
                } == true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                log("instant audio sync failed: ${error.message}")
            } finally {
                if (!completedOk && token == runToken) {
                    AutoSyncSyncedSubtitle.mark(url, AutoSyncState.FAILED)
                }
            }
        }
        job.invokeOnCompletion {
            AutoSyncSyncedSubtitle.end(run)
            if (statusRun === run) statusRun = null
        }
        activeJob = job
        return true
    }

    override fun stop(restoreOriginalOnMpv: Boolean) {
        runToken++
        activeJob?.cancel()
        activeJob = null
        AutoSyncSyncedSubtitle.end(statusRun)
        statusRun = null
    }

    override fun release() {
        stop(restoreOriginalOnMpv = false)
        appliedListener = null
    }

    private suspend fun runBurstSync(url: String, token: Long): Boolean {
        val candidate = candidates.firstOrNull { it.url == url }
        val headers = candidate?.headers?.ifEmpty { getSubtitleHeaders(url) } ?: getSubtitleHeaders(url)
        val primaryBody = try {
            withContext(Dispatchers.IO) {
                AutomaticSubtitleSync.downloadSubtitleBody(
                    url = url,
                    headers = headers,
                    languageHint = candidate?.language,
                )
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            log("could not download $url for instant sync: ${error.message}")
            return false
        }
        if (token != runToken) return false

        val primaryTrack = withContext(Dispatchers.Default) {
            SubtitleSpeechTrack.fromCues(SpotAudioSyncEngine.dialogueOf(primaryBody, url))
        }
        if (primaryTrack.size < MIN_TRACK_CUES) {
            log("subtitle has only ${primaryTrack.size} cues; cannot audio-sync")
            return false
        }
        val primary = FastSyncCandidate(url = url, body = primaryBody, track = primaryTrack)

        val timeline = timelineFor(sourceUrl)
        val minFrames = (MIN_CACHED_SPEECH_SEC * 1_000.0 / SpeechTimeline.FRAME_DURATION_MS).toInt()
        if (timeline.knownFrameCount() < minFrames) {
            val posMs = host.positionMs().coerceAtLeast(0L)
            val durMs = host.durationMs().coerceAtLeast(0L)
            val spots = planFastBurstSpots(
                track = primaryTrack,
                positionMs = posMs,
                durationMs = durMs,
                spotMs = BURST_SPOT_MS,
            )
            if (spots.isEmpty()) {
                log("no suitable dialogue spot found for instant sync")
                return false
            }
            val audioLang = host.selectedAudioLanguage()
            val decodedSpots = coroutineScope {
                spots.map { spotStartMs ->
                    async(Dispatchers.IO) {
                        LibmpvSpotReader.readSingleSpot(
                            url = sourceUrl,
                            headers = sourceHeaders,
                            spotStartMs = spotStartMs,
                            spotMs = BURST_SPOT_MS,
                            audioLanguage = audioLang,
                            maxWallMs = SPOT_DECODE_WALL_MS,
                            isCancelled = { token != runToken },
                        )
                    }
                }.awaitAll().filterNotNull()
            }
            if (token != runToken) return false
            if (decodedSpots.isEmpty()) {
                log("instant sync failed to decode any audio spots")
                return false
            }
            withContext(Dispatchers.Default) {
                val analyzer = SpeechAnalyzer(SileroVad(SileroVadBundle.load()), timeline)
                decodedSpots.sortedBy { it.startMs }.forEach { spot ->
                    ensureActive()
                    analyzer.reset()
                    analyzer.accept(spot.samples, spot.samples.size, VAD_SAMPLE_RATE, spot.startMs * 1_000L)
                }
            }
        }
        if (token != runToken) return false

        val prepared = withContext(Dispatchers.Default) {
            val segments = timeline.segments()
            if (segments.isEmpty()) null else SubtitleAudioAligner.prepare(segments, -MAX_SHIFT_MS, MAX_SHIFT_MS)
        } ?: run {
            log("instant sync could not prepare speech envelope")
            return false
        }

        var match = withContext(Dispatchers.Default) {
            evaluateFastAudioCandidates(prepared, primary, emptyList())
        }

        if (match == null && token == runToken) {
            val targetLanguage = candidate?.language?.takeIf { it.isNotBlank() }
            val sameLangAlts = candidates
                .asSequence()
                .filter { it.url.isNotBlank() && it.url != url }
                .filter { alt ->
                    targetLanguage == null ||
                        SubtitleLanguageMatching.matchesLanguageCode(alt.language, targetLanguage)
                }
                .distinctBy { it.url }
                .take(MAX_ALTERNATIVE_CANDIDATES)
                .toList()

            if (sameLangAlts.isNotEmpty()) {
                val downloadedAlts = coroutineScope {
                    sameLangAlts.map { alt ->
                        async(Dispatchers.IO) {
                            runCatching {
                                val altHeaders = alt.headers.ifEmpty { getSubtitleHeaders(alt.url) }
                                val body = AutomaticSubtitleSync.downloadSubtitleBody(
                                    url = alt.url,
                                    headers = altHeaders,
                                    languageHint = alt.language,
                                )
                                val track = SubtitleSpeechTrack.fromCues(SpotAudioSyncEngine.dialogueOf(body, alt.url))
                                FastSyncCandidate(alt.url, body, track)
                            }.getOrNull()
                        }
                    }.awaitAll().filterNotNull()
                }
                if (token != runToken) return false
                match = withContext(Dispatchers.Default) {
                    evaluateFastAudioCandidates(prepared, primary, downloadedAlts)
                }
            }
        }

        if (token != runToken || match == null) {
            return false
        }

        val winner = match
        val est = winner.estimate
        val tolerance = AutoSyncPreferencesRepository.syncToleranceMs.value
        val withinTolerance = !winner.switched &&
            tolerance > 0 &&
            abs(est.shiftMs) <= tolerance &&
            abs(est.scale - 1.0) < 1e-6

        if (!withinTolerance) {
            val syncModel = SubtitleSyncModel(
                listOf(SubtitleSyncSegment(0L, est.scale, est.shiftMs)),
            )
            val retimed = withContext(Dispatchers.Default) {
                AutoSyncSubtitleTextRetimer.retime(winner.candidate.body, SyncModelTimeMapping(syncModel))
            } ?: return false
            val prefix = "${LIBMPV_AUTOSYNC_FILE_PREFIX}fast_${winner.candidate.url.hashCode().toUInt().toString(16)}_"
            val ext = when {
                retimed.trimStart().startsWith("WEBVTT") -> "vtt"
                retimed.contains("[Events]", ignoreCase = true) -> "ass"
                else -> "srt"
            }
            val path = host.writeSubtitleFile(
                fileName = "$prefix${retimed.hashCode().toUInt().toString(16)}.$ext",
                stalePrefix = prefix,
                content = retimed,
            ) ?: return false
            if (token != runToken) return false
            host.replaceSubtitle(url, path)
        }

        host.setSubtitleDelayMs(0)
        appliedListener?.invoke(winner.candidate.url, 0)
        AutoSyncSyncedSubtitle.mark(
            winner.candidate.url,
            if (withinTolerance) AutoSyncState.NOT_NEEDED else AutoSyncState.SYNCED,
        )
        log("instant audio sync locked url=${winner.candidate.url} switched=${winner.switched} shift=${est.shiftMs} scale=${est.scale} peak=${est.peak}")
        return true
    }

    private companion object {
        const val BURST_SPOT_MS = 16_000L
        const val SPOT_DECODE_WALL_MS = 7_500L
        const val TOTAL_SYNC_TIMEOUT_MS = 12_000L
        const val VAD_SAMPLE_RATE = 16_000
        const val MIN_CACHED_SPEECH_SEC = 12.0
        const val MAX_SHIFT_MS = 60_000.0
        const val MIN_TRACK_CUES = 6
        const val MAX_ALTERNATIVE_CANDIDATES = 6

        private val timelineCacheLock = Any()
        private val timelineCache = object : LinkedHashMap<String, SpeechTimeline>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SpeechTimeline>?): Boolean = size > 2
        }

        fun timelineFor(sourceUrl: String): SpeechTimeline = synchronized(timelineCacheLock) {
            timelineCache.getOrPut(sourceUrl) { SpeechTimeline() }
        }
    }
}
