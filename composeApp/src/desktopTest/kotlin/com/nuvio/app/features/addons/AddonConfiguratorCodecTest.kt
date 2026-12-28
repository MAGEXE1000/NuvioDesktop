package com.nuvio.app.features.addons

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AddonConfiguratorCodecTest {

    @Test
    fun parsesStremioManifestV3ConfigFieldsAndMarksConfigurable() {
        val payload = """
            {
              "id": "org.example.configurable",
              "name": "Example Configurable Addon",
              "version": "1.2.0",
              "description": "Tests manifest v3 config parsing",
              "types": ["movie", "series"],
              "resources": ["stream"],
              "config": [
                {
                  "key": "apiKey",
                  "type": "password",
                  "title": "API Key",
                  "required": true,
                  "placeholder": "Paste key"
                },
                {
                  "key": "language",
                  "type": "select",
                  "title": "Preferred Language",
                  "options": ["English", "Spanish", "French"],
                  "default": "Spanish"
                },
                {
                  "key": "region",
                  "type": "select",
                  "options": [
                    { "value": "us", "label": "United States" },
                    { "value": "mx", "label": "Mexico" }
                  ],
                  "default": "mx"
                },
                {
                  "key": "maxResults",
                  "type": "number",
                  "default": 15
                },
                {
                  "key": "includeAdult",
                  "type": "checkbox",
                  "title": "Include Adult",
                  "default": "checked"
                },
                {
                  "key": "customTag",
                  "type": "text",
                  "default": "nuvio"
                }
              ]
            }
        """.trimIndent()

        val manifest = AddonManifestParser.parse("https://example.com/manifest.json", payload)
        assertTrue(manifest.isConfigurable)
        assertEquals(6, manifest.config.size)

        val apiKey = manifest.config[0]
        assertEquals("apiKey", apiKey.key)
        assertEquals(AddonConfigFieldType.Password, apiKey.type)
        assertEquals("API Key", apiKey.title)
        assertTrue(apiKey.required)
        assertEquals("Paste key", apiKey.placeholder)

        val language = manifest.config[1]
        assertEquals(AddonConfigFieldType.Select, language.type)
        assertEquals(listOf("English", "Spanish", "French"), language.options.map { it.value })
        assertEquals("Spanish", language.defaultValue)

        val region = manifest.config[2]
        assertEquals("Region", region.title)
        assertEquals(
            listOf(AddonConfigOption("us", "United States"), AddonConfigOption("mx", "Mexico")),
            region.options,
        )

        val maxResults = manifest.config[3]
        assertEquals(AddonConfigFieldType.Number, maxResults.type)
        assertEquals("Max Results", maxResults.title)
        assertEquals("15", maxResults.defaultValue)

        val includeAdult = manifest.config[4]
        assertEquals(AddonConfigFieldType.Checkbox, includeAdult.type)
        assertEquals("checked", includeAdult.defaultValue)
    }

    @Test
    fun encodesAndDecodesStremioJsonPathPreservingExtraKeys() {
        val originalUrl =
            "https://tmdb.elfhosted.com/%7B%22language%22%3A%22en-US%22%2C%22include_adult%22%3Afalse%2C%22catalogs%22%3A%5B%22trending%22%5D%7D/manifest.json"

        val decoded = decodeAddonConfigFromUrl(originalUrl)
        assertTrue(decoded.hasConfigSegment)
        assertEquals(AddonConfigEncoding.StremioJsonPath, decoded.encoding)
        assertEquals("https://tmdb.elfhosted.com", decoded.baseUrl)
        assertEquals("en-US", decoded.values["language"])
        assertEquals("false", decoded.values["include_adult"])
        assertTrue("include_adult" in decoded.booleanKeys)

        val fields = listOf(
            AddonConfigField(key = "language", type = AddonConfigFieldType.Select, title = "Language"),
            AddonConfigField(key = "include_adult", type = AddonConfigFieldType.Checkbox, title = "Adult"),
            AddonConfigField(key = "rpdbkey", type = AddonConfigFieldType.Password, title = "RPDB Key"),
        )
        val encoded = encodeAddonConfigToManifestUrl(
            baseUrl = decoded.baseUrl,
            encoding = decoded.encoding,
            fields = fields,
            values = mapOf(
                "language" to "es-MX",
                "include_adult" to "true",
                "rpdbkey" to "t0-free-rpdb",
            ),
            existingDecoded = decoded,
        )

        assertTrue(encoded.startsWith("https://tmdb.elfhosted.com/"))
        assertTrue(encoded.endsWith("/manifest.json"))

        val roundTripped = decodeAddonConfigFromUrl(encoded)
        assertEquals("es-MX", roundTripped.values["language"])
        assertEquals("true", roundTripped.values["include_adult"])
        assertEquals("t0-free-rpdb", roundTripped.values["rpdbkey"])
        // Untouched array field from existing JSON must survive reconfiguration intact.
        assertEquals("trending", roundTripped.values["catalogs"])
        assertTrue("include_adult" in roundTripped.booleanKeys)
    }

    @Test
    fun encodesAndDecodesTorrentioPipePresetAndSwitchesDebridCleanly() {
        val installedUrl =
            "https://torrentio.strem.fun/providers=yts,eztv%7Csort=seeders%7Clanguage=spanish%7Crealdebrid=OLD_RD_KEY/manifest.json"
        val preset = resolveBuiltInAddonConfigPreset("com.stremio.torrentio.addon", installedUrl)
        assertNotNull(preset)
        assertTrue(preset.isTorrentio)

        val decoded = decodeAddonConfigFromUrl(installedUrl)
        assertTrue(decoded.hasConfigSegment)
        assertEquals(AddonConfigEncoding.PipeKeyValuePath, decoded.encoding)
        assertEquals("https://torrentio.strem.fun", decoded.baseUrl)
        assertEquals("OLD_RD_KEY", decoded.values["realdebrid"])

        val initial = buildInitialConfigValues(
            fields = preset.fields,
            decoded = decoded,
            isTorrentioPreset = true,
        )
        assertEquals("realdebrid", initial[TORRENTIO_DEBRID_SERVICE_KEY])
        assertEquals("OLD_RD_KEY", initial[TORRENTIO_DEBRID_API_KEY])
        assertEquals("seeders", initial["sort"])
        assertEquals("spanish", initial["language"])

        val updatedValues = initial.toMutableMap().apply {
            this[TORRENTIO_DEBRID_SERVICE_KEY] = "torbox"
            this[TORRENTIO_DEBRID_API_KEY] = "NEW_TB_TOKEN"
            this["limit"] = "3"
        }
        val rebuiltUrl = encodeAddonConfigToManifestUrl(
            baseUrl = decoded.baseUrl,
            encoding = preset.encoding,
            fields = preset.fields,
            values = updatedValues,
            existingDecoded = decoded,
            isTorrentioPreset = true,
        )

        val reDecoded = decodeAddonConfigFromUrl(rebuiltUrl)
        assertEquals(AddonConfigEncoding.PipeKeyValuePath, reDecoded.encoding)
        assertNull(reDecoded.values["realdebrid"], "Old debrid provider key must be cleared on switch")
        assertEquals("NEW_TB_TOKEN", reDecoded.values["torbox"])
        assertEquals("3", reDecoded.values["limit"])
        assertEquals("seeders", reDecoded.values["sort"])
        assertTrue(rebuiltUrl.contains("%7C"))
    }

    @Test
    fun encodesAndDecodesBase64JsonAndQueryParamsWithoutMisclassifyingPlainPaths() {
        // Base64URL-encoded {"debridService":"realdebrid","debridApiKey":"abc123","maxResultsPerResolution":4}
        val base64Segment =
            "eyJkZWJyaWRTZXJ2aWNlIjoicmVhbGRlYnJpZCIsImRlYnJpZEFwaUtleSI6ImFiYzEyMyIsIm1heFJlc3VsdHNQZXJSZXNvbHV0aW9uIjo0fQ"
        val cometUrl = "https://comet.elfhosted.com/$base64Segment/manifest.json"
        val decodedB64 = decodeAddonConfigFromUrl(cometUrl)
        assertTrue(decodedB64.hasConfigSegment)
        assertEquals(AddonConfigEncoding.Base64JsonPath, decodedB64.encoding)
        assertEquals("https://comet.elfhosted.com", decodedB64.baseUrl)
        assertEquals("realdebrid", decodedB64.values["debridService"])
        assertEquals("abc123", decodedB64.values["debridApiKey"])
        assertEquals("4", decodedB64.values["maxResultsPerResolution"])

        val b64Fields = buildEditableFieldsFromDecodedConfig(decodedB64)
        assertTrue(b64Fields.any { it.key == "debridApiKey" && it.type == AddonConfigFieldType.Password })

        val reEncodedB64 = encodeAddonConfigToManifestUrl(
            baseUrl = decodedB64.baseUrl,
            encoding = decodedB64.encoding,
            fields = b64Fields,
            values = decodedB64.values + ("debridApiKey" to "xyz789"),
            existingDecoded = decodedB64,
        )
        val roundTrippedB64 = decodeAddonConfigFromUrl(reEncodedB64)
        assertEquals(AddonConfigEncoding.Base64JsonPath, roundTrippedB64.encoding)
        assertEquals("xyz789", roundTrippedB64.values["debridApiKey"])

        // Query params
        val queryUrl = "https://subs.example.com/manifest.json?lang=es&hearingImpaired=true"
        val decodedQuery = decodeAddonConfigFromUrl(queryUrl)
        assertTrue(decodedQuery.hasConfigSegment)
        assertEquals(AddonConfigEncoding.QueryParams, decodedQuery.encoding)
        assertEquals("es", decodedQuery.values["lang"])
        assertEquals("true", decodedQuery.values["hearingImpaired"])

        // Plain non-config path segment must NOT be treated as config
        val plainUrl = "https://free.nebulapro.xyz/sports/i/free/manifest.json"
        val decodedPlain = decodeAddonConfigFromUrl(plainUrl)
        assertFalse(decodedPlain.hasConfigSegment)
        assertEquals("https://free.nebulapro.xyz/sports/i/free", decodedPlain.baseUrl)
        assertTrue(decodedPlain.values.isEmpty())
    }

    @Test
    fun normalizesStremioNuvioAndWebStremioInstallUrls() {
        assertEquals(
            "https://torrentio.strem.fun/providers=yts%7Csort=seeders/manifest.json",
            normalizeStremioInstallUrl("stremio://torrentio.strem.fun/providers=yts|sort=seeders/manifest.json"),
        )
        assertEquals(
            "https://addon.example.com/manifest.json",
            normalizeStremioInstallUrl("nuvio://addon.example.com"),
        )
        assertEquals(
            "https://comet.elfhosted.com/abc/manifest.json",
            normalizeStremioInstallUrl("https://web.stremio.com/#/addons?addon=https%3A%2F%2Fcomet.elfhosted.com%2Fabc%2Fmanifest.json"),
        )
        assertNull(normalizeStremioInstallUrl("not a url at all"))
        assertNull(normalizeStremioInstallUrl("   "))
    }

    @Test
    fun validatesRequiredAndNumericConfigFields() {
        val fields = listOf(
            AddonConfigField(key = "apiKey", type = AddonConfigFieldType.Password, title = "API Key", required = true),
            AddonConfigField(key = "limit", type = AddonConfigFieldType.Number, title = "Max Results", required = false),
            AddonConfigField(key = "accept", type = AddonConfigFieldType.Checkbox, title = "Accept Terms", required = true),
        )

        val invalid = validateAddonConfig(
            fields = fields,
            values = mapOf("apiKey" to "   ", "limit" to "abc", "accept" to "false"),
        )
        assertEquals(3, invalid.size)
        assertTrue("apiKey" in invalid)
        assertTrue("limit" in invalid)
        assertTrue("accept" in invalid)

        val valid = validateAddonConfig(
            fields = fields,
            values = mapOf("apiKey" to "secret", "limit" to "5", "accept" to "true"),
        )
        assertTrue(valid.isEmpty())
    }

    @Test
    fun validatesTorrentioDebridApiKeyWhenProviderSelected() {
        val preset = resolveBuiltInAddonConfigPreset(
            addonId = "com.stremio.torrentio.addon",
            url = "https://torrentio.strem.fun/manifest.json",
        )
        assertNotNull(preset)

        val missingKey = validateAddonConfig(
            fields = preset.fields,
            values = mapOf(
                TORRENTIO_DEBRID_SERVICE_KEY to "realdebrid",
                TORRENTIO_DEBRID_API_KEY to "   ",
            ),
        )
        assertTrue(TORRENTIO_DEBRID_API_KEY in missingKey)

        val noProvider = validateAddonConfig(
            fields = preset.fields,
            values = mapOf(
                TORRENTIO_DEBRID_SERVICE_KEY to "",
                TORRENTIO_DEBRID_API_KEY to "",
            ),
        )
        assertTrue(noProvider.isEmpty())

        val validWithKey = validateAddonConfig(
            fields = preset.fields,
            values = mapOf(
                TORRENTIO_DEBRID_SERVICE_KEY to "realdebrid",
                TORRENTIO_DEBRID_API_KEY to "RD_TOKEN_123",
            ),
        )
        assertTrue(validWithKey.isEmpty())
    }

    @Test
    fun parsesStaticConfigureHtmlDetectsCloudflareSpaAndDirectInstallLinks() {
        val sdkHtml = """
            <html>
              <head><title>Custom Addon Config</title></head>
              <body>
                <form id="mainForm">
                  <label for="token">API Token</label>
                  <input id="token" name="token" type="password" required placeholder="Enter token" />
                  <label for="lang">Language</label>
                  <select id="lang" name="lang">
                    <option value="en">English</option>
                    <option value="es" selected>Spanish</option>
                  </select>
                  <label for="hd">HD Only</label>
                  <input id="hd" name="hd" type="checkbox" checked />
                </form>
                <a href="stremio://custom.example.com/preset-es/manifest.json">Spanish Preset</a>
                <script>
                  const link = encodeURIComponent(JSON.stringify(config));
                </script>
              </body>
            </html>
        """.trimIndent()

        val parsedSdk = parseAddonConfigureHtml("https://custom.example.com/configure", sdkHtml)
        assertFalse(parsedSdk.isCloudflareChallenge)
        assertFalse(parsedSdk.isSpaShell)
        assertEquals("Custom Addon Config", parsedSdk.pageTitle)
        assertEquals(AddonConfigEncoding.StremioJsonPath, parsedSdk.detectedEncoding)
        assertEquals(3, parsedSdk.fields.size)
        assertEquals("API Token", parsedSdk.fields[0].title)
        assertEquals(AddonConfigFieldType.Password, parsedSdk.fields[0].type)
        assertTrue(parsedSdk.fields[0].required)
        assertEquals("true", parsedSdk.initialValues["hd"])
        assertEquals("es", parsedSdk.initialValues["lang"])
        assertEquals(1, parsedSdk.directInstallLinks.size)
        assertEquals(
            "https://custom.example.com/preset-es/manifest.json",
            parsedSdk.directInstallLinks.single().manifestUrl,
        )

        val cloudflareHtml = "<!DOCTYPE html><html><head><title>Just a moment...</title></head><body><script src=\"/cdn-cgi/challenge-platform/h/b/orchestrate\"></script></body></html>"
        val parsedCf = parseAddonConfigureHtml("https://cf.example.com/configure", cloudflareHtml)
        assertTrue(parsedCf.isCloudflareChallenge)
        assertTrue(parsedCf.fields.isEmpty())

        val spaHtml = "<!DOCTYPE html><html><head><title>Comet</title></head><body><div id=\"root\"></div><script type=\"module\" src=\"/assets/index.js\"></script></body></html>"
        val parsedSpa = parseAddonConfigureHtml("https://comet.elfhosted.com/configure", spaHtml)
        assertFalse(parsedSpa.isCloudflareChallenge)
        assertTrue(parsedSpa.isSpaShell)
        assertTrue(parsedSpa.fields.isEmpty())
    }

    @Test
    fun reconfiguresExistingAddonInPlaceByReplacingManifestUrlEvenWhenManifestWasNull() {
        val brokenOld = ManagedAddon(
            manifestUrl = "https://addon.example.com/old-config/manifest.json",
            manifest = null,
            userSetName = "My Addon",
            enabled = true,
            errorMessage = "HTTP 401",
        )
        val other = ManagedAddon(
            manifestUrl = "https://other.example.com/manifest.json",
            manifest = AddonManifest(
                id = "org.other",
                name = "Other",
                description = "",
                version = "1.0.0",
                resources = emptyList(),
                types = listOf("movie"),
                transportUrl = "https://other.example.com/manifest.json",
            ),
        )
        val newUrl = "https://addon.example.com/%7B%22apiKey%22%3A%22valid%22%7D/manifest.json"
        val newManifest = AddonManifest(
            id = "org.example.newid",
            name = "Fixed Addon",
            description = "Working",
            version = "1.0.0",
            resources = emptyList(),
            types = listOf("movie"),
            transportUrl = newUrl,
        )

        val (updatedAddons, updated) = upsertOrReconfigureAddon(
            addons = listOf(other, brokenOld),
            manifestUrl = newUrl,
            manifest = newManifest,
            replacingManifestUrl = brokenOld.manifestUrl,
        )
        assertTrue(updated)
        assertEquals(2, updatedAddons.size)
        assertEquals(other.manifestUrl, updatedAddons[0].manifestUrl)
        assertEquals(newUrl, updatedAddons[1].manifestUrl)
        assertEquals("My Addon", updatedAddons[1].userSetName)
        assertNull(updatedAddons[1].errorMessage)
    }

    @Test
    fun hostStateDismissesOverlayWhenExternalInstallMatchesHost() {
        AddonConfiguratorHostState.open(
            AddonConfiguratorSession(
                url = "https://comet.elfhosted.com/configure",
                manifestUrl = "https://comet.elfhosted.com/manifest.json",
                addonName = "Comet",
            ),
        )
        assertNotNull(AddonConfiguratorHostState.session.value)

        // Different host must NOT dismiss the open session.
        AddonConfiguratorHostState.onExternalAddonInstalled("https://other.example.com/manifest.json")
        assertNotNull(AddonConfiguratorHostState.session.value)

        // Matching host dismisses cleanly.
        AddonConfiguratorHostState.onExternalAddonInstalled("https://comet.elfhosted.com/abc123/manifest.json")
        assertNull(AddonConfiguratorHostState.session.value)
    }
}
