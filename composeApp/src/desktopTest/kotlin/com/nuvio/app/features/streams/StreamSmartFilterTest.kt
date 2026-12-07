package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StreamSmartFilterTest {
    private fun stream(
        name: String,
        description: String,
        addonName: String = "Torrentio",
        addonId: String = "addon:torrentio",
        infoHash: String? = null,
        fileIdx: Int? = null,
        url: String? = null,
        cached: Boolean = false,
        videoSize: Long? = null,
    ): StreamItem = StreamItem(
        name = name,
        description = description,
        url = url,
        infoHash = infoHash,
        fileIdx = fileIdx,
        addonName = addonName,
        addonId = addonId,
        behaviorHints = StreamBehaviorHints(videoSize = videoSize),
        debridCacheStatus = if (cached) {
            StreamDebridCacheStatus(
                providerId = "rd",
                providerName = "Real-Debrid",
                state = StreamDebridCacheState.CACHED,
            )
        } else {
            null
        },
    )

    @Test
    fun extractsResolutionHdrCachedMultiAudioSeedsAndSizeMetrics() {
        val uhd = stream(
            name = "Torrentio\n4K HDR10+",
            description = "Movie.2025.2160p.DV.Atmos.Multi.MKV\n👤 342 💾 18.5 GB",
            cached = true,
        )
        val m = extractStreamMetrics(uhd)
        assertEquals(2160, m.resolutionRank)
        assertTrue(m.isHdrOrDv)
        assertTrue(m.isCached)
        assertTrue(m.isMultiAudio)
        assertEquals(342, m.seeds)
        assertTrue(m.sizeBytes > 18L * 1024L * 1024L * 1024L)

        val plainHd = stream(
            name = "Comet\n1080p",
            description = "Movie.2025.1080p.WEB-DL\n👤 19 💾 1.4 GB",
        )
        val hd = extractStreamMetrics(plainHd)
        assertEquals(1080, hd.resolutionRank)
        assertFalse(hd.isHdrOrDv)
        assertFalse(hd.isCached)
        assertFalse(hd.isMultiAudio)
        assertEquals(19, hd.seeds)

        val ddp51 = extractStreamMetrics(
            stream(name = "1080p", description = "Movie.2025.1080p.DDP5.1.MKV"),
        )
        assertTrue(ddp51.isMultiAudio)
    }

    @Test
    fun deduplicatesAcrossAddonsKeepingBestCandidateAndSupportsFilterAndSort() {
        val sharedHash = "0123456789abcdef0123456789abcdef01234567"
        val t1 = stream(
            name = "4K HDR",
            description = "2160p HDR\n👤 50 💾 12.0 GB",
            addonName = "Torrentio",
            addonId = "addon:torrentio",
            infoHash = sharedHash,
            fileIdx = 0,
            cached = false,
        )
        val c1 = stream(
            name = "[RD+] 4K HDR",
            description = "2160p HDR\n👤 120 💾 12.0 GB",
            addonName = "Comet",
            addonId = "addon:comet",
            infoHash = sharedHash,
            fileIdx = 0,
            cached = true,
        )
        val hdSmall = stream(
            name = "1080p",
            description = "1080p\n👤 300 💾 1.5 GB",
            addonName = "MediaFusion",
            addonId = "addon:mf",
            infoHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        )

        val groups = listOf(
            AddonStreamGroup("Torrentio", "addon:torrentio", listOf(t1)),
            AddonStreamGroup("Comet", "addon:comet", listOf(c1)),
            AddonStreamGroup("MediaFusion", "addon:mf", listOf(hdSmall)),
        )

        val deduped = applyStreamSmartFilter(groups, StreamFilterSpec(deduplicate = true))
        assertEquals(1, deduped.duplicatesRemoved)
        assertEquals(0, deduped.groups[0].streams.size) // lower-score Torrentio copy removed
        assertEquals(1, deduped.groups[1].streams.size) // cached/higher-seed Comet copy kept

        val uhdOnly = applyStreamSmartFilter(
            groups,
            StreamFilterSpec(quality = StreamQualityFilter.Uhd4k, deduplicate = false),
        )
        assertEquals(2, uhdOnly.groups.sumOf { it.streams.size })
        assertTrue(uhdOnly.groups[2].streams.isEmpty())

        val combined = listOf(AddonStreamGroup("All", "addon:all", listOf(t1, hdSmall)))
        val sortedBySeeds = applyStreamSmartFilter(
            combined,
            StreamFilterSpec(sort = StreamSortMode.Seeds, deduplicate = false),
        )
        assertEquals(listOf("1080p", "4K HDR"), sortedBySeeds.groups.single().streams.map { it.name })

        val sortedSmallest = applyStreamSmartFilter(
            combined,
            StreamFilterSpec(sort = StreamSortMode.Smallest, deduplicate = false),
        )
        assertEquals(listOf("1080p", "4K HDR"), sortedSmallest.groups.single().streams.map { it.name })
    }
}
