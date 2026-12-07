package com.nuvio.app.features.player

import com.nuvio.app.features.streams.StreamItem
import kotlin.concurrent.Volatile

internal fun interface NextEpisodeStreamPrewarmer {
    suspend fun prewarm(stream: StreamItem)
}

internal object NextEpisodePrewarmerRegistry {
    @Volatile
    var prewarmer: NextEpisodeStreamPrewarmer? = null
}
