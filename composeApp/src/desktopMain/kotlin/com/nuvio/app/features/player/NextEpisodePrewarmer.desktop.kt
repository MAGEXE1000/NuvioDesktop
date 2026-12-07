package com.nuvio.app.features.player

import co.touchlab.kermit.Logger
import com.nuvio.app.features.addons.desktopHttpClient
import com.nuvio.app.features.p2p.P2pSettingsRepository
import com.nuvio.app.features.p2p.P2pStreamRequest
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.streams.StreamItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request

internal object DesktopNextEpisodePrewarmer : NextEpisodeStreamPrewarmer {
    private val log = Logger.withTag("NextEpisodePrewarm")

    override suspend fun prewarm(stream: StreamItem) {
        val hash = stream.p2pInfoHash
        if (!hash.isNullOrBlank() && P2pSettingsRepository.uiState.value.p2pEnabled) {
            P2pStreamingEngine.prewarmTorrent(
                P2pStreamRequest(
                    infoHash = hash,
                    fileIdx = stream.p2pFileIdx,
                    filename = stream.behaviorHints.filename,
                    trackers = stream.p2pTrackers,
                ),
            )
            return
        }
        val directUrl = stream.playableDirectUrl?.takeIf {
            it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
        } ?: return

        withTimeoutOrNull(8_000L) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val reqBuilder = Request.Builder()
                        .url(directUrl)
                        .get()
                        .header("Range", "bytes=0-524287")
                    stream.behaviorHints.proxyHeaders?.request?.forEach { (k, v) ->
                        if (k.isNotBlank()) reqBuilder.header(k, v)
                    }
                    desktopHttpClient.newCall(reqBuilder.build()).execute().use { response ->
                        response.body?.source()?.use { source ->
                            val buf = ByteArray(16_384)
                            var total = 0L
                            while (total < 524_288L) {
                                val read = source.read(buf, 0, buf.size)
                                if (read <= 0) break
                                total += read
                            }
                            log.i { "Pre-warmed direct next-episode stream bytes=$total status=${response.code}" }
                        }
                    }
                }
            }
        }
    }
}
