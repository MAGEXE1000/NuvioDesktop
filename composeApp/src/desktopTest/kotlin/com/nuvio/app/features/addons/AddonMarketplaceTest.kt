package com.nuvio.app.features.addons

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AddonMarketplaceTest {
    @Test
    fun parsesStremioAddonsNetPageExcludingNsfwAndDirectoryMeta() {
        val payload = """
            {
              "addons": [
                {
                  "manifestUrl": "https://torrentio.strem.fun/manifest.json",
                  "stars": 2537,
                  "nsfw": false,
                  "categories": [],
                  "configureUrl": "https://torrentio.strem.fun/configure",
                  "manifest": {
                    "id": "com.stremio.torrentio.addon",
                    "name": "Torrentio",
                    "version": "0.0.15",
                    "description": "Provides torrent streams from YTS, EZTV and 1337x",
                    "types": ["movie", "series"],
                    "resources": ["stream"],
                    "behaviorHints": { "configurable": true, "configurationRequired": false }
                  }
                },
                {
                  "manifestUrl": "https://nsfw.example.com/manifest.json",
                  "stars": 999,
                  "nsfw": true,
                  "categories": [{"name": "nsfw", "slug": "nsfw"}],
                  "manifest": {
                    "id": "org.nsfw",
                    "name": "NSFW Addon",
                    "types": ["movie"],
                    "resources": ["stream"]
                  }
                },
                {
                  "manifestUrl": "https://stremio-addons.net/api/manifest.json",
                  "stars": 427,
                  "nsfw": false,
                  "manifest": {
                    "id": "net.stremio-addons",
                    "name": "stremio-addons.net",
                    "types": ["movie"],
                    "resources": ["catalog"]
                  }
                }
              ],
              "pagination": { "totalPages": 6 }
            }
        """.trimIndent()

        val parsed = parseStremioAddonsNetPage(payload)
        assertEquals(6, parsed.totalPages)
        assertEquals(1, parsed.items.size)
        val torrentio = parsed.items.single()
        assertEquals("Torrentio", torrentio.name)
        assertEquals(2537, torrentio.stars)
        assertEquals("https://torrentio.strem.fun/configure", torrentio.configureUrl)
        assertFalse(torrentio.configurationRequired)
        assertTrue(AddonMarketplaceCategory.Torrents in torrentio.categories)
        assertTrue(AddonMarketplaceCategory.Movies in torrentio.categories)
        assertTrue(AddonMarketplaceCategory.TvShows in torrentio.categories)
    }

    @Test
    fun parsesOfficialCollectionAndMergesDeduplicatedResults() {
        val officialPayload = """
            [
              {
                "transportUrl": "https://torrentio.strem.fun/manifest.json",
                "manifest": {
                  "id": "com.stremio.torrentio.addon",
                  "name": "Torrentio Official Duplicate",
                  "version": "0.0.14",
                  "types": ["movie", "series"],
                  "resources": ["stream"]
                }
              },
              {
                "transportUrl": "https://opensubtitles-v3.strem.io/manifest.json",
                "manifest": {
                  "id": "org.stremio.opensubtitlesv3",
                  "name": "OpenSubtitles v3",
                  "version": "1.0.0",
                  "description": "Multi-language subtitles",
                  "types": ["movie", "series"],
                  "resources": ["subtitles"]
                }
              },
              {
                "transportUrl": "https://adult.example.org/manifest.json",
                "manifest": {
                  "id": "org.adult",
                  "name": "Adult",
                  "behaviorHints": { "adult": true },
                  "types": ["movie"],
                  "resources": ["stream"]
                }
              }
            ]
        """.trimIndent()

        val official = parseOfficialStremioCollection(officialPayload)
        assertEquals(2, official.size)
        assertTrue(AddonMarketplaceCategory.Subtitles in official[1].categories)

        val communityTorrentio = MarketplaceAddon(
            id = "com.stremio.torrentio.addon",
            name = "Torrentio",
            version = "0.0.15",
            description = "Torrent streams",
            logoUrl = null,
            manifestUrl = "https://torrentio.strem.fun/manifest.json/",
            configureUrl = "https://torrentio.strem.fun/configure",
            stars = 2537,
            categories = setOf(AddonMarketplaceCategory.Torrents),
            types = listOf("movie", "series"),
            resources = listOf("stream"),
            configurable = true,
            configurationRequired = false,
            sourceLabel = "Community",
        )

        val merged = mergeMarketplaceAddons(
            community = listOf(communityTorrentio),
            official = official,
            curated = emptyList(),
        )
        assertEquals(2, merged.size)
        val mergedTorrentio = merged.first { it.id == "com.stremio.torrentio.addon" }
        assertEquals("Torrentio", mergedTorrentio.name)
        assertEquals(2537, mergedTorrentio.stars)
        assertTrue(AddonMarketplaceCategory.Movies in mergedTorrentio.categories)
    }

    @Test
    fun filtersByCategorySearchAndSortsByPopularityOrName() {
        val a = MarketplaceAddon(
            id = "id.a",
            name = "Alpha Streams",
            version = "1.0.0",
            description = "HTTPS streams for movies",
            logoUrl = null,
            manifestUrl = "https://alpha.example.com/manifest.json",
            configureUrl = null,
            stars = 15,
            categories = setOf(AddonMarketplaceCategory.HttpStreams, AddonMarketplaceCategory.Movies),
            types = listOf("movie"),
            resources = listOf("stream"),
            configurable = false,
            configurationRequired = false,
            sourceLabel = "Community",
        )
        val b = MarketplaceAddon(
            id = "id.b",
            name = "Zeta Subs",
            version = "1.0.0",
            description = "Subtitles addon",
            logoUrl = null,
            manifestUrl = "https://zeta.example.com/manifest.json",
            configureUrl = "https://zeta.example.com/configure",
            stars = 400,
            categories = setOf(AddonMarketplaceCategory.Subtitles),
            types = listOf("movie"),
            resources = listOf("subtitles"),
            configurable = true,
            configurationRequired = true,
            sourceLabel = "Community",
        )

        val readyOnly = filterAndSortMarketplaceAddons(
            items = listOf(a, b),
            query = "",
            category = AddonMarketplaceCategory.ReadyToInstall,
            sort = AddonMarketplaceSort.Popular,
        )
        assertEquals(listOf("Alpha Streams"), readyOnly.map { it.name })

        val topRated = filterAndSortMarketplaceAddons(
            items = listOf(a, b),
            query = "",
            category = AddonMarketplaceCategory.TopRated,
            sort = AddonMarketplaceSort.Popular,
        )
        assertEquals(listOf("Zeta Subs"), topRated.map { it.name })

        val popularAll = filterAndSortMarketplaceAddons(
            items = listOf(a, b),
            query = "",
            category = AddonMarketplaceCategory.All,
            sort = AddonMarketplaceSort.Popular,
        )
        assertEquals(listOf("Zeta Subs", "Alpha Streams"), popularAll.map { it.name })

        val alphaAll = filterAndSortMarketplaceAddons(
            items = listOf(b, a),
            query = "sub",
            category = AddonMarketplaceCategory.All,
            sort = AddonMarketplaceSort.Alphabetical,
        )
        assertEquals(listOf("Zeta Subs"), alphaAll.map { it.name })
    }

    @Test
    fun extractsClipboardManifestUrlAndRoundTripsBackupJson() {
        assertEquals(
            "https://torrentio.strem.fun/manifest.json",
            extractInstallableAddonManifestUrl("  stremio://torrentio.strem.fun/manifest.json  "),
        )
        assertEquals(
            "https://comet.elfhosted.com/abc/manifest.json?foo=1",
            extractInstallableAddonManifestUrl("\"https://comet.elfhosted.com/abc/manifest.json?foo=1\""),
        )
        assertEquals(null, extractInstallableAddonManifestUrl("hello world"))

        val addons = listOf(
            ManagedAddon("https://torrentio.strem.fun/manifest.json"),
            ManagedAddon("https://opensubtitles-v3.strem.io/manifest.json", enabled = false),
        )
        val exported = exportInstalledAddonsJson(addons)
        val reimported = parseImportedAddonUrls(exported)
        assertEquals(
            listOf(
                "https://torrentio.strem.fun/manifest.json",
                "https://opensubtitles-v3.strem.io/manifest.json",
            ),
            reimported,
        )

        val plainUrls = parseImportedAddonUrls("stremio://a.example.com\nhttps://b.example.com/manifest.json")
        assertEquals(
            listOf(
                "https://a.example.com/manifest.json",
                "https://b.example.com/manifest.json",
            ),
            plainUrls,
        )
    }

    @Test
    fun rejectsHtmlChallengesAndRoundTripsMarketplaceCachePayload() {
        val htmlChallenge = "<!DOCTYPE html><html><title>Just a moment...</title></html>"
        assertTrue(parseStremioAddonsNetPage(htmlChallenge).items.isEmpty())
        assertTrue(parseOfficialStremioCollection(htmlChallenge).isEmpty())
        assertEquals(null, decodeMarketplaceCachePayload(htmlChallenge))

        val communityJson = """
            {
              "pagination": { "totalPages": 1 },
              "addons": [
                {
                  "manifestUrl": "https://cached.example.com/manifest.json",
                  "stars": 42,
                  "manifest": {
                    "id": "cached.addon",
                    "name": "Cached Test Addon",
                    "version": "1.0.0",
                    "description": "Loaded offline from cache",
                    "types": ["movie"],
                    "resources": ["stream"]
                  }
                }
              ]
            }
        """.trimIndent()
        val encoded = encodeMarketplaceCachePayload(
            CachedMarketplacePayload(
                communityPages = listOf(communityJson),
                officialPayload = null,
            ),
        )
        val decoded = decodeMarketplaceCachePayload(encoded)
        assertTrue(decoded != null && decoded.any { it.id == "cached.addon" && it.stars == 42 })
    }
}
