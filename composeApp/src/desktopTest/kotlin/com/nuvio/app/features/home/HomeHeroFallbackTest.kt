package com.nuvio.app.features.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeHeroFallbackTest {

    private fun def(
        key: String,
        type: String,
        catalogId: String = key.substringAfterLast(':'),
    ): HomeCatalogDefinition = HomeCatalogDefinition(
        key = key,
        defaultTitle = catalogId,
        catalogName = catalogId,
        addonName = "TMDB",
        manifestUrl = "https://example.com/manifest.json",
        type = type,
        catalogId = catalogId,
        supportsPagination = true,
        descriptorSignature = "$key|sig",
    )

    @Test
    fun autoSelectReplacementPromotesOneMovieAndOneSeriesCatalog() {
        val selected = autoSelectReplacementHeroSourceKeys(
            candidates = listOf(
                HeroCandidateCatalog("collection_1", type = "", isCollection = true, enabled = true),
                HeroCandidateCatalog("tmdb:movie:disabled", type = "movie", enabled = false),
                HeroCandidateCatalog("tmdb:movie:popular", type = "movie", enabled = true),
                HeroCandidateCatalog("tmdb:movie:trending", type = "movie", enabled = true),
                HeroCandidateCatalog("tmdb:series:popular", type = "series", enabled = true),
                HeroCandidateCatalog("tmdb:series:trending", type = "series", enabled = true),
            ),
            limit = 2,
        )

        assertEquals(setOf("tmdb:movie:popular", "tmdb:series:popular"), selected)
    }

    @Test
    fun autoSelectReplacementFillsSecondSlotWhenOnlyMoviesExist() {
        val selected = autoSelectReplacementHeroSourceKeys(
            candidates = listOf(
                HeroCandidateCatalog("tmdb:movie:1", type = "movie", enabled = true),
                HeroCandidateCatalog("tmdb:movie:2", type = "movie", enabled = true),
            ),
            limit = 2,
        )

        assertEquals(setOf("tmdb:movie:1", "tmdb:movie:2"), selected)
    }

    @Test
    fun resolveEffectiveHeroDefinitionsFallsBackWhenAllStoredHeroFlagsAreFalse() {
        val tmdbMovie = def("com.nuvio.tmdb.catalogs:movie:trending-movies", type = "movie")
        val tmdbSeries = def("com.nuvio.tmdb.catalogs:series:trending-series", type = "series")
        val tmdbComedy = def("com.nuvio.tmdb.catalogs:movie:comedy-movies", type = "movie")
        val defs = listOf(tmdbMovie, tmdbComedy, tmdbSeries)

        val prefs = mapOf(
            tmdbMovie.key to HomeCatalogPreference(customTitle = "", enabled = true, heroSourceEnabled = false, order = 0),
            tmdbComedy.key to HomeCatalogPreference(customTitle = "", enabled = true, heroSourceEnabled = false, order = 1),
            tmdbSeries.key to HomeCatalogPreference(customTitle = "", enabled = true, heroSourceEnabled = false, order = 2),
        )

        val resolved = resolveEffectiveHeroDefinitions(
            definitions = defs,
            preferences = prefs,
            hasLoadedItems = { true },
        )

        assertEquals(
            listOf(tmdbMovie.key, tmdbSeries.key),
            resolved.map { it.key },
        )
    }

    @Test
    fun normalizeCatalogPreferencesHealsHeroSourcesAfterRemovingCinemeta() {
        val preRemoval = mapOf(
            "com.nuvio.tmdb.catalogs:movie:trending" to StoredHomeCatalogPreference(
                key = "com.nuvio.tmdb.catalogs:movie:trending",
                enabled = true,
                heroSourceEnabled = false,
                order = 0,
            ),
            "com.nuvio.tmdb.catalogs:series:trending" to StoredHomeCatalogPreference(
                key = "com.nuvio.tmdb.catalogs:series:trending",
                enabled = true,
                heroSourceEnabled = false,
                order = 1,
            ),
            "com.linvo.cinemeta:movie:top" to StoredHomeCatalogPreference(
                key = "com.linvo.cinemeta:movie:top",
                enabled = true,
                heroSourceEnabled = true,
                order = 2,
            ),
            "com.linvo.cinemeta:series:top" to StoredHomeCatalogPreference(
                key = "com.linvo.cinemeta:series:top",
                enabled = true,
                heroSourceEnabled = true,
                order = 3,
            ),
        )

        val remainingDefs = listOf(
            def("com.nuvio.tmdb.catalogs:movie:trending", type = "movie"),
            def("com.nuvio.tmdb.catalogs:series:trending", type = "series"),
        )

        val healed = normalizeCatalogPreferencesMap(
            current = preRemoval,
            definitions = remainingDefs,
            collectionDefinitions = emptyList(),
            heroEnabled = true,
        )

        assertTrue(healed.getValue("com.nuvio.tmdb.catalogs:movie:trending").heroSourceEnabled)
        assertTrue(healed.getValue("com.nuvio.tmdb.catalogs:series:trending").heroSourceEnabled)
        assertFalse(healed.getValue("com.linvo.cinemeta:movie:top").heroSourceEnabled)
        assertFalse(healed.getValue("com.linvo.cinemeta:series:top").heroSourceEnabled)
    }

    @Test
    fun normalizeCatalogPreferencesDoesNotPromoteHeroSourcesWhenHeroDisabled() {
        val preRemoval = mapOf(
            "com.nuvio.tmdb.catalogs:movie:trending" to StoredHomeCatalogPreference(
                key = "com.nuvio.tmdb.catalogs:movie:trending",
                enabled = true,
                heroSourceEnabled = false,
                order = 0,
            ),
            "com.linvo.cinemeta:movie:top" to StoredHomeCatalogPreference(
                key = "com.linvo.cinemeta:movie:top",
                enabled = true,
                heroSourceEnabled = true,
                order = 1,
            ),
        )

        val healed = normalizeCatalogPreferencesMap(
            current = preRemoval,
            definitions = listOf(def("com.nuvio.tmdb.catalogs:movie:trending", type = "movie")),
            collectionDefinitions = emptyList(),
            heroEnabled = false,
        )

        assertFalse(healed.getValue("com.nuvio.tmdb.catalogs:movie:trending").heroSourceEnabled)
    }
}
