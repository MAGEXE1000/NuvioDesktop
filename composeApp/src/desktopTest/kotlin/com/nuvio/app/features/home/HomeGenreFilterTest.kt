package com.nuvio.app.features.home

import com.nuvio.app.features.catalog.CatalogTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeGenreFilterTest {
    private fun section(key: String, vararg items: MetaPreview): HomeCatalogSection = HomeCatalogSection(
        key = key,
        title = key,
        subtitle = "Test",
        addonName = "Test",
        target = CatalogTarget.Addon(
            manifestUrl = "https://example.com/manifest.json",
            contentType = "movie",
            catalogId = key,
            supportsPagination = true,
        ),
        items = items.toList(),
        availableItemCount = items.size,
        hasMore = true,
    )

    @Test
    fun normalizesCompoundAndAliasGenresCleanly() {
        assertEquals(listOf("Sci-Fi"), normalizeHomeGenreLabels("Science Fiction"))
        assertEquals(listOf("Sci-Fi", "Fantasy"), normalizeHomeGenreLabels("Sci-Fi & Fantasy"))
        assertEquals(listOf("Action", "Adventure"), normalizeHomeGenreLabels("Action & Adventure"))
        assertEquals(listOf("War"), normalizeHomeGenreLabels("War & Politics"))
        assertEquals(listOf("Horror"), normalizeHomeGenreLabels(" Horror "))
    }

    @Test
    fun extractsCuratedGenresFirstAndFiltersSectionsAccurately() {
        val horrorMovie = MetaPreview("h1", "movie", "Terrifier", genres = listOf("Horror", "Thriller"))
        val scifiActionMovie = MetaPreview("s1", "movie", "Dune", genres = listOf("Science Fiction", "Action & Adventure"))
        val comedySeries = MetaPreview("c1", "series", "Rick and Morty", genres = listOf("Animation", "Comedy"))
        val mysteryOnly1 = MetaPreview("w1", "movie", "Unknown", genres = listOf("Western"))
        val western2 = MetaPreview("w2", "movie", "Unforgiven", genres = listOf("Western"))
        val western3 = MetaPreview("w3", "movie", "Shane", genres = listOf("Western"))

        val s1 = section("movies", horrorMovie, scifiActionMovie, mysteryOnly1)
        val s2 = section("shows", comedySeries, western2, western3)

        val genres = extractAvailableHomeGenres(listOf(s1, s2))
        assertTrue("Action" in genres)
        assertTrue("Horror" in genres)
        assertTrue("Sci-Fi" in genres)
        assertTrue("Western" in genres)
        assertTrue(genres.indexOf("Action") < genres.indexOf("Western"))

        val map = mapOf(s1.key to s1, s2.key to s2)
        val horrorOnly = filterHomeSectionsByGenre(map, "Horror")
        assertEquals(setOf("movies"), horrorOnly.keys)
        assertEquals(listOf("h1"), horrorOnly.getValue("movies").items.map { it.id })
        assertFalse(horrorOnly.getValue("movies").hasMore)

        val scifiOnly = filterHomeSectionsByGenre(map, "Sci-Fi")
        assertEquals(listOf("s1"), scifiOnly.getValue("movies").items.map { it.id })

        assertEquals(map, filterHomeSectionsByGenre(map, null))

        val scifiAndActionMovies = filterHomeSections(
            sectionsMap = map,
            selectedGenres = setOf("Sci-Fi", "Action"),
            mediaTypeFilter = HomeMediaTypeFilter.Movies,
        )
        assertEquals(listOf("s1"), scifiAndActionMovies.getValue("movies").items.map { it.id })
        assertFalse("shows" in scifiAndActionMovies)

        val seriesOnly = filterHomeSections(
            sectionsMap = map,
            selectedGenres = emptySet(),
            mediaTypeFilter = HomeMediaTypeFilter.Series,
        )
        assertEquals(setOf("shows"), seriesOnly.keys)
        assertEquals(listOf("c1"), seriesOnly.getValue("shows").items.map { it.id })

        val picked = pickSurpriseHomeItem(
            sectionsMap = map,
            selectedGenres = setOf("Comedy"),
            mediaTypeFilter = HomeMediaTypeFilter.Series,
            randomIndex = { 0 },
        )
        assertEquals("c1", picked?.id)
    }
}
