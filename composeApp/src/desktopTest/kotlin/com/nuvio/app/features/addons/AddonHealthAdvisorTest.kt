package com.nuvio.app.features.addons

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AddonHealthAdvisorTest {

    @Test
    fun cinemetaAboveTmdbFlagsBothRedundancyAndPriorityOrder() {
        val cinemeta = cinemetaAddon()
        val tmdb = tmdbAddon()
        val addons = listOf(cinemeta, tmdb, torrentioAddon(), openSubtitlesAddon())

        val report = AddonHealthAdvisor.analyze(addons)

        assertEquals(AdvisorHealthStatus.ActionRecommended, report.status)
        assertTrue(report.healthScore < 100)

        val redundant = report.suggestions.firstOrNull { it.category == AdvisorCategory.Redundancy }
        assertNotNull(redundant, "Expected Cinemeta redundancy suggestion")
        assertEquals("Redundant", redundant.badgeText)
        assertTrue(redundant.message.contains("The Movie Database Addon"))
        assertTrue(redundant.message.contains("Cinemeta"))

        val primary = assertIs<AdvisorAction.DisableAddon>(redundant.primaryAction)
        assertEquals(cinemeta.manifestUrl, primary.manifestUrl)
        val secondary = assertIs<AdvisorAction.RemoveAddon>(redundant.secondaryAction)
        assertEquals(cinemeta.manifestUrl, secondary.manifestUrl)
        val tertiary = assertIs<AdvisorAction.MoveAddonBelow>(redundant.tertiaryAction)
        assertEquals(cinemeta.manifestUrl, tertiary.sourceManifestUrl)
        assertEquals(tmdb.manifestUrl, tertiary.targetManifestUrl)

        val order = report.suggestions.firstOrNull { it.category == AdvisorCategory.Order }
        assertNotNull(order, "Expected metadata priority order suggestion")
        assertEquals("Order", order.badgeText)
        val moveUp = assertIs<AdvisorAction.MoveAddonAbove>(order.primaryAction)
        assertEquals(tmdb.manifestUrl, moveUp.sourceManifestUrl)
        assertEquals(cinemeta.manifestUrl, moveUp.targetManifestUrl)

        // After moving TMDB above Cinemeta, only redundancy remains (and Keep Below is no longer needed).
        val reorderedReport = AddonHealthAdvisor.analyze(listOf(tmdb, cinemeta, torrentioAddon(), openSubtitlesAddon()))
        assertNull(reorderedReport.suggestions.firstOrNull { it.category == AdvisorCategory.Order })
        val reorderedRedundant = reorderedReport.suggestions.firstOrNull { it.category == AdvisorCategory.Redundancy }
        assertNotNull(reorderedRedundant)
        assertNull(reorderedRedundant.tertiaryAction)
    }

    @Test
    fun cinemetaAloneNeverSuggestsRemovingOnlyMetadataProvider() {
        val cinemeta = cinemetaAddon()

        // Cinemeta with streams & subtitles is completely healthy.
        val healthyAddons = listOf(cinemeta, torrentioAddon(), openSubtitlesAddon())
        val healthyReport = AddonHealthAdvisor.analyze(healthyAddons)
        assertEquals(AdvisorHealthStatus.Optimized, healthyReport.status)
        assertEquals(100, healthyReport.healthScore)
        assertTrue(healthyReport.suggestions.isEmpty())
        assertFalse(AddonHealthAdvisor.canSafelyDeactivate(healthyAddons, cinemeta.manifestUrl))

        // Cinemeta completely alone must still never suggest removing/disabling Cinemeta.
        val soloAddons = listOf(cinemeta)
        val soloReport = AddonHealthAdvisor.analyze(soloAddons)
        assertFalse(AddonHealthAdvisor.canSafelyDeactivate(soloAddons, cinemeta.manifestUrl))
        assertTrue(soloReport.suggestions.none { it.category == AdvisorCategory.Redundancy })
        assertTrue(soloReport.suggestions.none { it.category == AdvisorCategory.Order })
        assertTrue(soloReport.suggestions.none { it.primaryAction is AdvisorAction.RemoveAddon })
        assertTrue(soloReport.suggestions.none { it.primaryAction is AdvisorAction.DisableAddon })

        // Specialty anime metadata addon (Kitsu) must NOT mark Cinemeta as redundant.
        val withAnime = listOf(cinemeta, kitsuAnimeAddon(), torrentioAddon(), openSubtitlesAddon())
        val animeReport = AddonHealthAdvisor.analyze(withAnime)
        assertEquals(AdvisorHealthStatus.Optimized, animeReport.status)
        assertTrue(animeReport.suggestions.isEmpty())
    }

    @Test
    fun cinemetaWithAioMetadataDetectsRedundancyAndClearsWhenDisabled() {
        val cinemeta = cinemetaAddon()
        val aioMetadata = aioMetadataAddon()
        val addons = listOf(cinemeta, aioMetadata, torrentioAddon(), openSubtitlesAddon())

        val report = AddonHealthAdvisor.analyze(addons)
        assertEquals(AdvisorHealthStatus.ActionRecommended, report.status)

        val redundant = report.suggestions.firstOrNull { it.category == AdvisorCategory.Redundancy }
        assertNotNull(redundant)
        assertTrue(redundant.message.contains("AIOMetadata"))
        assertTrue(AddonHealthAdvisor.canSafelyDeactivate(addons, cinemeta.manifestUrl))

        val order = report.suggestions.firstOrNull { it.category == AdvisorCategory.Order }
        assertNotNull(order)
        val moveUp = assertIs<AdvisorAction.MoveAddonAbove>(order.primaryAction)
        assertEquals(aioMetadata.manifestUrl, moveUp.sourceManifestUrl)

        // Disabling Cinemeta resolves both suggestions immediately.
        val afterDisable = AddonHealthAdvisor.analyze(
            listOf(cinemeta.copy(enabled = false), aioMetadata, torrentioAddon(), openSubtitlesAddon()),
        )
        assertEquals(AdvisorHealthStatus.Optimized, afterDisable.status)
        assertEquals(100, afterDisable.healthScore)
        assertTrue(afterDisable.suggestions.isEmpty())
    }

    @Test
    fun detectsDuplicateSearchCatalogsAndThreeOrMoreSearchProviders() {
        val tmdb = tmdbAddon()
        val traktSearch = customMetadataSearchAddon(
            id = "org.trakt.catalogs",
            name = "Trakt Search",
            url = "https://trakt.example.com/manifest.json",
            includeMeta = false,
            catalogId = "trakt.popular",
            catalogName = "Popular",
        )
        val cyberflix = customMetadataSearchAddon(
            id = "org.cyberflix.catalogs",
            name = "Cyberflix",
            url = "https://cyberflix.example.com/manifest.json",
            includeMeta = false,
            catalogId = "cyberflix.popular",
            catalogName = "Trending",
        )
        val addons = listOf(tmdb, traktSearch, cyberflix, torrentioAddon(), openSubtitlesAddon())

        val report = AddonHealthAdvisor.analyze(addons)
        val searchClutter = report.suggestions.firstOrNull { it.category == AdvisorCategory.Search }
        assertNotNull(searchClutter, "Expected search clutter suggestion when 3+ search providers exist")
        assertTrue(searchClutter.title.contains("3"))
        assertTrue(searchClutter.message.contains("TMDB"))
        assertTrue(searchClutter.message.contains("Trakt Search"))
        assertTrue(searchClutter.message.contains("Cyberflix"))

        // Also test identical catalog ID collision between two addons.
        val catA = customMetadataSearchAddon(
            id = "org.catalog.one",
            name = "Catalog One",
            url = "https://cat-one.example.com/manifest.json",
            includeMeta = false,
            includeSearch = false,
            catalogId = "top-movies",
            catalogName = "Top Movies",
        )
        val catB = customMetadataSearchAddon(
            id = "org.catalog.two",
            name = "Catalog Two",
            url = "https://cat-two.example.com/manifest.json",
            includeMeta = false,
            includeSearch = false,
            catalogId = "top-movies",
            catalogName = "Top Movies",
        )
        val dupCatalogReport = AddonHealthAdvisor.analyze(
            listOf(tmdb, catA, catB, torrentioAddon(), openSubtitlesAddon()),
        )
        val dupCatalogSuggestion = dupCatalogReport.suggestions.firstOrNull { it.id.startsWith("duplicate-catalogs:") }
        assertNotNull(dupCatalogSuggestion, "Expected duplicate catalog collision tip")
        assertTrue(dupCatalogSuggestion.message.contains("Catalog One"))
        assertTrue(dupCatalogSuggestion.message.contains("Catalog Two"))
    }

    @Test
    fun detectsDuplicateAddonIdsAndSameEndpointInstalls() {
        val torrentioA = torrentioAddon(url = "https://torrentio.strem.fun/providers=yts/manifest.json")
        val torrentioB = torrentioAddon(url = "https://torrentio.strem.fun/providers=1337x/manifest.json")
        val addons = listOf(tmdbAddon(), torrentioA, torrentioB, openSubtitlesAddon())

        val report = AddonHealthAdvisor.analyze(addons)
        assertEquals(AdvisorHealthStatus.ActionRecommended, report.status)
        val duplicate = report.suggestions.firstOrNull { it.category == AdvisorCategory.Duplicate }
        assertNotNull(duplicate, "Expected duplicate addon ID detection")
        assertEquals(AdvisorSeverity.ActionRequired, duplicate.severity)
        val remove = assertIs<AdvisorAction.RemoveAddon>(duplicate.primaryAction)
        assertEquals(torrentioB.manifestUrl, remove.manifestUrl)

        // Same base endpoint with scheme/query variation and different manifest IDs.
        val epA = streamAddon(
            id = "org.comet.instance1",
            name = "Comet Primary",
            url = "https://comet.elfhosted.com/manifest.json",
        )
        val epB = streamAddon(
            id = "org.comet.instance2",
            name = "Comet Mirror",
            url = "http://comet.elfhosted.com/manifest.json?lang=en",
        )
        val endpointReport = AddonHealthAdvisor.analyze(listOf(tmdbAddon(), epA, epB, openSubtitlesAddon()))
        assertNotNull(endpointReport.suggestions.firstOrNull { it.id.startsWith("duplicate-url:") })
    }

    @Test
    fun detectsOverlappingStreamScrapersAndHeavyScraperStack() {
        val aioStreams = streamAddon(
            id = "org.viren070.aiostreams",
            name = "AIOStreams",
            url = "https://aiostreams.elfhosted.com/manifest.json",
            description = "Unified streams wrapping Torrentio, Comet, and MediaFusion",
        )
        val torrentio = torrentioAddon()
        val report = AddonHealthAdvisor.analyze(listOf(tmdbAddon(), aioStreams, torrentio, openSubtitlesAddon()))

        val overlap = report.suggestions.firstOrNull { it.id.startsWith("aio-stream-overlap:") }
        assertNotNull(overlap, "Expected AIOStreams + Torrentio overlap suggestion")
        assertEquals(AdvisorCategory.Performance, overlap.category)
        val disable = assertIs<AdvisorAction.DisableAddon>(overlap.primaryAction)
        assertEquals(torrentio.manifestUrl, disable.manifestUrl)

        // 4+ standalone scrapers triggers heavy stream stack performance tip.
        val heavyReport = AddonHealthAdvisor.analyze(
            listOf(
                tmdbAddon(),
                torrentioAddon(),
                streamAddon("org.comet", "Comet", "https://comet.example.com/manifest.json", p2p = true),
                streamAddon("org.mediafusion", "MediaFusion", "https://mediafusion.example.com/manifest.json", p2p = true),
                streamAddon("org.jackettio", "Jackettio", "https://jackettio.example.com/manifest.json", p2p = true),
                openSubtitlesAddon(),
            ),
        )
        val heavyTip = heavyReport.suggestions.firstOrNull { it.id.startsWith("heavy-stream-stack:") }
        assertNotNull(heavyTip, "Expected heavy scraper stack tip for 4+ scrapers")
        assertEquals(AdvisorSeverity.Tip, heavyTip.severity)
    }

    @Test
    fun detectsMissingEssentialCoverageAndRespectsBuiltInStreamsAndPendingManifests() {
        // Missing metadata provider.
        val noMetaReport = AddonHealthAdvisor.analyze(listOf(torrentioAddon(), openSubtitlesAddon()))
        val missingMeta = noMetaReport.suggestions.firstOrNull { it.id == "missing-metadata" }
        assertNotNull(missingMeta)
        assertEquals(AdvisorSeverity.ActionRequired, missingMeta.severity)
        assertIs<AdvisorAction.OpenMarketplace>(missingMeta.primaryAction)

        // Missing streams and subtitles.
        val onlyMetaReport = AddonHealthAdvisor.analyze(listOf(cinemetaAddon()))
        assertNotNull(onlyMetaReport.suggestions.firstOrNull { it.id == "missing-streams" })
        assertNotNull(onlyMetaReport.suggestions.firstOrNull { it.id == "missing-subtitles" })

        // Built-in Usenet satisfies stream coverage.
        val withBuiltInUsenet = AddonHealthAdvisor.analyze(
            addons = listOf(cinemetaAddon(), openSubtitlesAddon()),
            hasBuiltInStreamSource = true,
        )
        assertNull(withBuiltInUsenet.suggestions.firstOrNull { it.id == "missing-streams" })
        assertEquals(AdvisorHealthStatus.Optimized, withBuiltInUsenet.status)

        // While another enabled addon is still refreshing, don't emit false missing-coverage warnings.
        val pendingAddon = ManagedAddon(
            manifestUrl = "https://torrentio.strem.fun/manifest.json",
            manifest = null,
            enabled = true,
            isRefreshing = true,
        )
        val loadingReport = AddonHealthAdvisor.analyze(listOf(cinemetaAddon(), pendingAddon))
        assertNull(loadingReport.suggestions.firstOrNull { it.id == "missing-streams" })
        assertEquals(1, loadingReport.coverage.pendingManifestCount)
    }

    @Test
    fun fullyOptimizedSetupAndDismissalFilteringWorkDeterministically() {
        val optimized = listOf(tmdbAddon(), torrentioAddon(), openSubtitlesAddon())
        val report = AddonHealthAdvisor.analyze(optimized)

        assertEquals(AdvisorHealthStatus.Optimized, report.status)
        assertEquals(100, report.healthScore)
        assertTrue(report.suggestions.isEmpty())
        assertTrue(report.coverage.hasMetadata)
        assertTrue(report.coverage.hasSearch)
        assertTrue(report.coverage.hasStreams)
        assertTrue(report.coverage.hasSubtitles)

        // Dismissing all suggestions transitions an actionable setup cleanly to Optimized.
        val actionable = listOf(cinemetaAddon(), tmdbAddon(), torrentioAddon(), openSubtitlesAddon())
        val initial = AddonHealthAdvisor.analyze(actionable)
        assertTrue(initial.suggestions.size >= 2)

        val dismissedIds = initial.suggestions.map { it.id }.toSet()
        val afterDismiss = AddonHealthAdvisor.analyze(actionable, dismissedIds = dismissedIds)
        assertEquals(AdvisorHealthStatus.Optimized, afterDismiss.status)
        assertEquals(100, afterDismiss.healthScore)
        assertTrue(afterDismiss.suggestions.isEmpty())
        assertEquals(initial.suggestions.size, afterDismiss.dismissedCount)
    }

    private fun cinemetaAddon(
        url: String = "https://v3-cinemeta.strem.io/manifest.json",
    ): ManagedAddon = ManagedAddon(
        manifestUrl = url,
        manifest = AddonManifest(
            id = "com.linvo.cinemeta",
            name = "Cinemeta",
            description = "The official addon for movie and series catalogs",
            version = "3.0.13",
            resources = listOf(
                AddonResource("catalog", listOf("movie", "series")),
                AddonResource("meta", listOf("movie", "series"), listOf("tt")),
            ),
            types = listOf("movie", "series"),
            idPrefixes = listOf("tt"),
            catalogs = listOf(
                AddonCatalog("movie", "top", "Popular", listOf(AddonExtraProperty("search"))),
                AddonCatalog("series", "top", "Popular", listOf(AddonExtraProperty("search"))),
            ),
            transportUrl = url,
        ),
    )

    private fun tmdbAddon(
        url: String = "https://94c8cb9f702d-tmdb-addon.baby-beamup.club/manifest.json",
    ): ManagedAddon = ManagedAddon(
        manifestUrl = url,
        manifest = AddonManifest(
            id = "pw.ers.tmdb",
            name = "The Movie Database Addon",
            description = "Rich TMDB metadata, localized posters, ratings, and search",
            version = "2.4.0",
            resources = listOf(
                AddonResource("catalog", listOf("movie", "series")),
                AddonResource("meta", listOf("movie", "series"), listOf("tmdb:", "tt")),
            ),
            types = listOf("movie", "series"),
            idPrefixes = listOf("tmdb:", "tt"),
            catalogs = listOf(
                AddonCatalog("movie", "tmdb.top", "Popular", listOf(AddonExtraProperty("search"))),
                AddonCatalog("series", "tmdb.top", "Popular", listOf(AddonExtraProperty("search"))),
            ),
            behaviorHints = AddonBehaviorHints(configurable = true),
            transportUrl = url,
        ),
    )

    private fun aioMetadataAddon(
        url: String = "https://aiometadata.elfhosted.com/manifest.json",
    ): ManagedAddon = ManagedAddon(
        manifestUrl = url,
        manifest = AddonManifest(
            id = "org.aiometadata.addon",
            name = "AIOMetadata",
            description = "Unified TMDB, TVDB, and RPDB metadata aggregator with search",
            version = "1.8.0",
            resources = listOf(
                AddonResource("catalog", listOf("movie", "series")),
                AddonResource("meta", listOf("movie", "series"), listOf("tt", "tmdb:", "tvdb:")),
            ),
            types = listOf("movie", "series"),
            idPrefixes = listOf("tt", "tmdb:", "tvdb:"),
            catalogs = listOf(
                AddonCatalog("movie", "aio.search", "Movies", listOf(AddonExtraProperty("search"))),
                AddonCatalog("series", "aio.search", "Series", listOf(AddonExtraProperty("search"))),
            ),
            behaviorHints = AddonBehaviorHints(configurable = true),
            transportUrl = url,
        ),
    )

    private fun kitsuAnimeAddon(
        url: String = "https://anime-kitsu.strem.fun/manifest.json",
    ): ManagedAddon = ManagedAddon(
        manifestUrl = url,
        manifest = AddonManifest(
            id = "community.anime.kitsu",
            name = "Anime Kitsu",
            description = "Anime catalog and metadata from Kitsu",
            version = "1.0.0",
            resources = listOf(
                AddonResource("catalog", listOf("anime")),
                AddonResource("meta", listOf("anime"), listOf("kitsu:")),
            ),
            types = listOf("anime"),
            idPrefixes = listOf("kitsu:"),
            catalogs = listOf(
                AddonCatalog("anime", "kitsu-anime-list", "Anime", listOf(AddonExtraProperty("search"))),
            ),
            transportUrl = url,
        ),
    )

    private fun torrentioAddon(
        url: String = "https://torrentio.strem.fun/manifest.json",
    ): ManagedAddon = streamAddon(
        id = "com.stremio.torrentio.addon",
        name = "Torrentio",
        url = url,
        description = "Provides torrent streams from scraped torrent providers",
        p2p = true,
    )

    private fun streamAddon(
        id: String,
        name: String,
        url: String,
        description: String = "Stream provider",
        p2p: Boolean = false,
    ): ManagedAddon = ManagedAddon(
        manifestUrl = url,
        manifest = AddonManifest(
            id = id,
            name = name,
            description = description,
            version = "1.0.0",
            resources = listOf(
                AddonResource("stream", listOf("movie", "series"), listOf("tt")),
            ),
            types = listOf("movie", "series"),
            idPrefixes = listOf("tt"),
            behaviorHints = AddonBehaviorHints(p2p = p2p),
            transportUrl = url,
        ),
    )

    private fun openSubtitlesAddon(
        url: String = "https://opensubtitles-v3.strem.io/manifest.json",
    ): ManagedAddon = ManagedAddon(
        manifestUrl = url,
        manifest = AddonManifest(
            id = "org.stremio.opensubtitlesv3",
            name = "OpenSubtitles v3",
            description = "Multi-language subtitles",
            version = "1.0.0",
            resources = listOf(
                AddonResource("subtitles", listOf("movie", "series"), listOf("tt")),
            ),
            types = listOf("movie", "series"),
            idPrefixes = listOf("tt"),
            transportUrl = url,
        ),
    )

    private fun customMetadataSearchAddon(
        id: String,
        name: String,
        url: String,
        includeMeta: Boolean,
        includeSearch: Boolean = true,
        catalogId: String,
        catalogName: String,
    ): ManagedAddon = ManagedAddon(
        manifestUrl = url,
        manifest = AddonManifest(
            id = id,
            name = name,
            description = "Custom catalog provider",
            version = "1.0.0",
            resources = buildList {
                add(AddonResource("catalog", listOf("movie", "series")))
                if (includeMeta) add(AddonResource("meta", listOf("movie", "series"), listOf("tt")))
            },
            types = listOf("movie", "series"),
            catalogs = listOf(
                AddonCatalog(
                    type = "movie",
                    id = catalogId,
                    name = catalogName,
                    extra = if (includeSearch) listOf(AddonExtraProperty("search")) else emptyList(),
                ),
                AddonCatalog(
                    type = "series",
                    id = catalogId,
                    name = catalogName,
                    extra = if (includeSearch) listOf(AddonExtraProperty("search")) else emptyList(),
                ),
            ),
            transportUrl = url,
        ),
    )
}
