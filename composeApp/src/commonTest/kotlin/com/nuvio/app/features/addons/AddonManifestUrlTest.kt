package com.nuvio.app.features.addons

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AddonManifestUrlTest {
    @Test
    fun strips_configure_suffix_and_appends_manifest_json() {
        assertEquals(
            "https://torrentio.strem.fun/manifest.json",
            normalizeManifestUrl("https://torrentio.strem.fun/configure"),
        )
        assertEquals(
            "https://torrentio.strem.fun/manifest.json",
            normalizeManifestUrl("https://torrentio.strem.fun/configure/manifest.json"),
        )
        assertEquals(
            "https://addon.example.com/custom-config/manifest.json?lang=en",
            normalizeManifestUrl("https://addon.example.com/custom-config/configure/?lang=en#top"),
        )
        assertEquals(
            "https://torrentio.strem.fun/providers=yts%7Clanguage=spanish/manifest.json",
            normalizeManifestUrl("\"https://web.stremio.com/#/addons?addon=https%3A%2F%2Ftorrentio.strem.fun%2Fproviders%3Dyts%7Clanguage%3Dspanish%2Fmanifest.json\""),
        )
    }

    @Test
    fun builds_clean_configure_url_without_doubling_configure_segment() {
        assertEquals(
            "https://torrentio.strem.fun/configure",
            "https://torrentio.strem.fun/configure/manifest.json".toConfigureUrl(),
        )
        assertEquals(
            "https://torrentio.strem.fun/configure",
            "https://torrentio.strem.fun/manifest.json?foo=bar#baz".toConfigureUrl(),
        )
        assertEquals(
            "https://torrentio.strem.fun/configure",
            "https://torrentio.strem.fun/configure/".toConfigureUrl(),
        )
        assertEquals(
            "https://tmdb.elfhosted.com/configure",
            "https://94c8cb9f702d-tmdb-addon.baby-beamup.club/manifest.json".toConfigureUrl(),
        )
        assertEquals(
            "https://tmdb.elfhosted.com/%7B%22language%22%3A%22en-US%22%7D/configure",
            "https://94c8cb9f702d-tmdb-addon.baby-beamup.club/%7B%22language%22%3A%22en-US%22%7D/manifest.json".toConfigureUrl(),
        )
    }

    @Test
    fun computes_tmdb_elfhosted_mirror_fallback_preserving_config_path() {
        assertEquals(
            "https://tmdb.elfhosted.com/%7B%22language%22%3A%22en-US%22%7D/manifest.json",
            mirrorFallbackManifestUrl("https://94c8cb9f702d-tmdb-addon.baby-beamup.club/%7B%22language%22%3A%22en-US%22%7D/manifest.json"),
        )
        assertNull(mirrorFallbackManifestUrl("https://torrentio.strem.fun/manifest.json"))
    }

    @Test
    fun extracts_clipboard_urls_with_pipes_and_web_stremio_wrapper() {
        assertEquals(
            "https://torrentio.strem.fun/providers=yts,eztv%7Clanguage=spanish,latino/manifest.json",
            extractInstallableAddonManifestUrl("stremio://torrentio.strem.fun/providers=yts,eztv|language=spanish,latino/manifest.json"),
        )
        assertEquals(
            "https://torrentio.strem.fun/providers=yts%7Clanguage=spanish/manifest.json",
            extractInstallableAddonManifestUrl("https://web.stremio.com/#/addons?addon=https%3A%2F%2Ftorrentio.strem.fun%2Fproviders%3Dyts%7Clanguage%3Dspanish%2Fmanifest.json"),
        )
    }

    @Test
    fun reconfigures_existing_addon_in_place_by_manifest_id_preserving_order_and_settings() {
        val oldTorrentio = ManagedAddon(
            manifestUrl = "https://torrentio.strem.fun/configure/manifest.json",
            manifest = AddonManifest(
                id = "com.stremio.torrentio.addon",
                name = "Torrentio",
                description = "Old",
                version = "0.0.15",
                resources = emptyList(),
                types = listOf("movie"),
                transportUrl = "https://torrentio.strem.fun/configure/manifest.json",
            ),
            userSetName = "My Torrentio",
            enabled = true,
        )
        val other = ManagedAddon(
            manifestUrl = "https://catalog.nuvio.tv/manifest.json",
            manifest = AddonManifest(
                id = "com.nuvio.tmdb.catalogs",
                name = "Nuvio Catalog",
                description = "",
                version = "1.0.0",
                resources = emptyList(),
                types = listOf("movie"),
                transportUrl = "https://catalog.nuvio.tv/manifest.json",
            ),
        )
        val newUrl = "https://torrentio.strem.fun/providers=yts%7Clanguage=spanish,latino/manifest.json"
        val newManifest = oldTorrentio.manifest!!.copy(description = "Configured", transportUrl = newUrl)

        val (updatedList, updated) = upsertOrReconfigureAddon(
            addons = listOf(other, oldTorrentio),
            manifestUrl = newUrl,
            manifest = newManifest,
        )
        assertTrue(updated)
        assertEquals(2, updatedList.size)
        assertEquals(other.manifestUrl, updatedList[0].manifestUrl)
        assertEquals(newUrl, updatedList[1].manifestUrl)
        assertEquals("My Torrentio", updatedList[1].userSetName)
        assertTrue(updatedList[1].enabled)
        assertEquals("Configured", updatedList[1].manifest?.description)
    }

    @Test
    fun handles_case_insensitive_schemes_and_custom_json_endpoints() {
        assertEquals(
            "https://example.com/manifest.json",
            normalizeManifestUrl("STREMIO://example.com/manifest.json"),
        )
        assertEquals(
            "https://example.com/manifest.json",
            normalizeManifestUrl("nuvio://example.com"),
        )
        assertEquals(
            "http://localhost:7000/manifest.json",
            normalizeManifestUrl("HTTP://localhost:7000"),
        )
        assertEquals(
            "https://example.com/addon.json",
            normalizeManifestUrl("https://example.com/addon.json"),
        )
    }

    @Test
    fun computes_fallback_url_only_when_different_from_normalized() {
        assertNull(
            fallbackManifestUrlIfDifferent(
                "https://example.com/manifest.json",
                "https://example.com/manifest.json",
            ),
        )
        assertEquals(
            "https://example.com/v1/addon",
            fallbackManifestUrlIfDifferent(
                "https://example.com/v1/addon#frag",
                "https://example.com/v1/addon/manifest.json",
            ),
        )
    }
}
