package com.nuvio.app.features.home

import com.nuvio.app.features.catalog.CatalogTarget
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeCatalogDiskCacheTest {
    @Test
    fun round_trips_addon_and_server_sections_isolated_by_profile() {
        val dir = Files.createTempDirectory("home-catalog-disk-cache-test")
        try {
            val store = DesktopHomeCatalogDiskCacheStore(dir)
            val addonSection = HomeCatalogSection(
                key = "addon_popular",
                title = "Popular Movies",
                subtitle = "Cinemeta",
                addonName = "Cinemeta",
                target = CatalogTarget.Addon(
                    manifestUrl = "https://v3-cinemeta.strem.io/manifest.json",
                    contentType = "movie",
                    catalogId = "top",
                    supportsPagination = true,
                ),
                items = listOf(
                    MetaPreview(
                        id = "tt1234567",
                        type = "movie",
                        name = "Example Movie",
                        poster = "https://image.tmdb.org/t/p/w500/poster.jpg",
                        posterShape = PosterShape.Poster,
                        imdbRating = "8.1",
                    ),
                ),
                availableItemCount = 100,
                hasMore = true,
            )
            val serverSection = HomeCatalogSection(
                key = "server_recent",
                title = "Recently Added",
                subtitle = "Home Server",
                addonName = "Home Server",
                target = CatalogTarget.Server(
                    connectionId = "conn-1",
                    libraryId = "lib-1",
                    contentType = "series",
                ),
                items = listOf(
                    MetaPreview(
                        id = "srv-1",
                        type = "series",
                        name = "Server Show",
                        posterShape = PosterShape.Landscape,
                    ),
                ),
                availableItemCount = 1,
                hasMore = false,
            )

            store.save(
                profileId = 1,
                sectionsByCacheKey = linkedMapOf(
                    "k1" to addonSection,
                    "k2" to serverSection,
                ),
            )

            val loadedProfile1 = store.load(profileId = 1)
            assertEquals(2, loadedProfile1.size)
            assertEquals(addonSection, loadedProfile1["k1"])
            assertEquals(serverSection, loadedProfile1["k2"])

            val loadedProfile2 = store.load(profileId = 2)
            assertTrue(loadedProfile2.isEmpty())

            store.clearAll()
            assertTrue(store.load(profileId = 1).isEmpty())
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun enforces_section_and_item_bounds_on_save() {
        val dir = Files.createTempDirectory("home-catalog-disk-cache-bounds-test")
        try {
            val store = DesktopHomeCatalogDiskCacheStore(dir)
            val manyItems = (1..40).map { idx ->
                MetaPreview(id = "id-$idx", type = "movie", name = "Movie $idx")
            }
            val manySections = (1..32).associate { secIdx ->
                "cache-$secIdx" to HomeCatalogSection(
                    key = "key-$secIdx",
                    title = "Row $secIdx",
                    subtitle = "Addon",
                    addonName = "Addon",
                    target = CatalogTarget.Addon(
                        manifestUrl = "https://example.com/manifest.json",
                        contentType = "movie",
                        catalogId = "cat-$secIdx",
                    ),
                    items = manyItems,
                )
            }

            store.save(profileId = 7, sectionsByCacheKey = manySections)
            val loaded = store.load(profileId = 7)

            assertEquals(MAX_CACHED_HOME_SECTIONS, loaded.size)
            loaded.values.forEach { section ->
                assertEquals(MAX_CACHED_HOME_ITEMS_PER_SECTION, section.items.size)
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
