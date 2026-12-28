package com.nuvio.app.features.addons

import com.nuvio.app.core.deeplink.unwrapStremioWebAddonInstallUrl
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

internal enum class AddonConfigEncoding {
    /** Standard Stremio Addon SDK: https://host/{percentEncodedJson}/manifest.json */
    StremioJsonPath,

    /** Pipe-delimited key=value pairs: https://host/k1=v1|k2=v2/manifest.json */
    PipeKeyValuePath,

    /** Base64/Base64URL JSON segment: https://host/{base64Json}/manifest.json */
    Base64JsonPath,

    /** Query parameters: https://host/manifest.json?k1=v1&k2=v2 */
    QueryParams,
}

internal data class DecodedAddonConfig(
    val baseUrl: String,
    val encoding: AddonConfigEncoding,
    val values: Map<String, String>,
    val booleanKeys: Set<String> = emptySet(),
    val rawJsonObject: JsonObject? = null,
    val hasConfigSegment: Boolean = false,
    val base64UrlSafe: Boolean = false,
)

internal data class BuiltInAddonConfigPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val encoding: AddonConfigEncoding,
    val fields: List<AddonConfigField>,
    val isTorrentio: Boolean = false,
)

internal data class AddonDirectInstallLink(
    val label: String,
    val manifestUrl: String,
)

internal data class ParsedConfigurePage(
    val fields: List<AddonConfigField> = emptyList(),
    val initialValues: Map<String, String> = emptyMap(),
    val detectedEncoding: AddonConfigEncoding? = null,
    val directInstallLinks: List<AddonDirectInstallLink> = emptyList(),
    val isCloudflareChallenge: Boolean = false,
    val isSpaShell: Boolean = false,
    val pageTitle: String? = null,
)

private val configJson = Json { ignoreUnknownKeys = true }

internal const val TORRENTIO_DEBRID_SERVICE_KEY = "__torrentio_debrid_service"
internal const val TORRENTIO_DEBRID_API_KEY = "__torrentio_debrid_key"

private val torrentioDebridKeys = setOf(
    "realdebrid",
    "alldebrid",
    "premiumize",
    "debridlink",
    "offcloud",
    "torbox",
    "easydebrid",
    "putio",
)

internal fun isTruthyConfigValue(value: String?): Boolean {
    val normalized = value?.trim()?.lowercase() ?: return false
    return normalized == "true" ||
        normalized == "on" ||
        normalized == "checked" ||
        normalized == "1" ||
        normalized == "yes"
}

internal fun formatConfigKeyAsTitle(key: String): String {
    val trimmed = key.trim()
    if (trimmed.isEmpty()) return "Option"
    val known = mapOf(
        "apikey" to "API Key",
        "api_key" to "API Key",
        "rpdbkey" to "RPDB API Key",
        "rpdb_key" to "RPDB API Key",
        "realdebrid" to "Real-Debrid API Key",
        "alldebrid" to "AllDebrid API Key",
        "premiumize" to "Premiumize API Key",
        "debridlink" to "Debrid-Link API Key",
        "offcloud" to "Offcloud API Key",
        "torbox" to "TorBox API Key",
        "easydebrid" to "EasyDebrid API Key",
        "qualityfilter" to "Exclude Qualities",
        "debridoptions" to "Debrid Options",
        "include_adult" to "Include Adult Content",
        "provide_imdbid" to "Provide IMDb IDs",
        "searchenabled" to "Enable Search",
    )[trimmed.lowercase()]
    if (known != null) return known

    val spaced = trimmed
        .replace(Regex("""[_\-.]+"""), " ")
        .replace(Regex("""([a-z0-9])([A-Z])"""), "$1 $2")
        .trim()
    return spaced.split(Regex("""\s+""")).joinToString(" ") { word ->
        when (word.lowercase()) {
            "api", "id", "url", "tmdb", "imdb", "tvdb", "rpdb", "p2p", "hdr" -> word.uppercase()
            else -> word.replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase() else ch.toString() }
        }
    }
}

internal fun normalizeStremioInstallUrl(rawInput: String): String? {
    val trimmed = rawInput.trim().trim('"', '\'')
    if (trimmed.isBlank()) return null

    unwrapStremioWebAddonInstallUrl(trimmed)?.let { return it }

    val lower = trimmed.lowercase()
    val hasExplicitScheme = lower.startsWith("https://") ||
        lower.startsWith("http://") ||
        lower.startsWith("stremio://") ||
        lower.startsWith("nuvio://")

    if (!hasExplicitScheme) {
        val hostPart = trimmed.substringBefore('/').substringBefore('?')
        if (!hostPart.contains('.') && !hostPart.startsWith("localhost", ignoreCase = true)) {
            return null
        }
    }

    return runCatching { normalizeManifestUrl(trimmed) }.getOrNull()?.takeIf { normalized ->
        (normalized.startsWith("https://", ignoreCase = true) || normalized.startsWith("http://", ignoreCase = true)) &&
            extractHostLabel(normalized).isNotBlank()
    }
}

internal fun decodeAddonConfigFromUrl(url: String): DecodedAddonConfig {
    val trimmed = url.trim().trim('"', '\'')
    val unwrapped = unwrapStremioWebAddonInstallUrl(trimmed) ?: trimmed
    val normalizedScheme = when {
        unwrapped.startsWith("stremio://", ignoreCase = true) -> "https://" + unwrapped.substring("stremio://".length)
        unwrapped.startsWith("nuvio://", ignoreCase = true) -> "https://" + unwrapped.substring("nuvio://".length)
        unwrapped.startsWith("http://", ignoreCase = true) || unwrapped.startsWith("https://", ignoreCase = true) -> unwrapped
        else -> "https://$unwrapped"
    }

    val withoutFragment = normalizedScheme.substringBefore("#")
    val rawQuery = withoutFragment.substringAfter("?", "")
    var pathPart = withoutFragment.substringBefore("?").trimEnd('/')

    when {
        pathPart.endsWith("/configure/manifest.json", ignoreCase = true) ->
            pathPart = pathPart.dropLast("/configure/manifest.json".length).trimEnd('/')
        pathPart.endsWith("/manifest.json", ignoreCase = true) ->
            pathPart = pathPart.dropLast("/manifest.json".length).trimEnd('/')
        pathPart.endsWith("/configure", ignoreCase = true) ->
            pathPart = pathPart.dropLast("/configure".length).trimEnd('/')
    }

    val schemeEnd = pathPart.indexOf("://")
    val firstSlashAfterHost = if (schemeEnd >= 0) pathPart.indexOf('/', schemeEnd + 3) else -1
    if (firstSlashAfterHost >= 0) {
        val lastSlash = pathPart.lastIndexOf('/')
        val candidateSegment = pathPart.substring(lastSlash + 1)
        val parentBase = pathPart.substring(0, lastSlash).trimEnd('/')

        if (candidateSegment.isNotBlank()) {
            // 1. URL-encoded JSON object path segment (standard Stremio SDK / TMDB)
            val percentDecoded = percentDecodeUtf8(candidateSegment, plusAsSpace = false).trim()
            if (percentDecoded.startsWith("{") && percentDecoded.endsWith("}")) {
                val parsedObj = runCatching { configJson.parseToJsonElement(percentDecoded).jsonObject }.getOrNull()
                if (parsedObj != null) {
                    val (values, boolKeys) = extractValuesFromJsonObject(parsedObj)
                    return DecodedAddonConfig(
                        baseUrl = parentBase,
                        encoding = AddonConfigEncoding.StremioJsonPath,
                        values = values,
                        booleanKeys = boolKeys,
                        rawJsonObject = parsedObj,
                        hasConfigSegment = true,
                    )
                }
            }

            // 2. Pipe-delimited key=value segment (Torrentio, Peerflix, TorrentsDB, etc.)
            parsePipeKeyValueSegment(percentDecoded)?.let { kvMap ->
                return DecodedAddonConfig(
                    baseUrl = parentBase,
                    encoding = AddonConfigEncoding.PipeKeyValuePath,
                    values = kvMap,
                    hasConfigSegment = true,
                )
            }

            // 3. Base64 / Base64URL-encoded JSON object segment (Comet, AIOStreams, etc.)
            decodeBase64JsonSegment(candidateSegment)?.let { (parsedObj, urlSafe) ->
                val (values, boolKeys) = extractValuesFromJsonObject(parsedObj)
                return DecodedAddonConfig(
                    baseUrl = parentBase,
                    encoding = AddonConfigEncoding.Base64JsonPath,
                    values = values,
                    booleanKeys = boolKeys,
                    rawJsonObject = parsedObj,
                    hasConfigSegment = true,
                    base64UrlSafe = urlSafe,
                )
            }
        }
    }

    // 4. Query parameters fallback (?key=value&...)
    if (rawQuery.isNotBlank()) {
        val queryValues = parseQueryStringParams(rawQuery)
        if (queryValues.isNotEmpty()) {
            return DecodedAddonConfig(
                baseUrl = pathPart,
                encoding = AddonConfigEncoding.QueryParams,
                values = queryValues,
                hasConfigSegment = true,
            )
        }
    }

    return DecodedAddonConfig(
        baseUrl = pathPart,
        encoding = AddonConfigEncoding.StremioJsonPath,
        values = emptyMap(),
        hasConfigSegment = false,
    )
}

internal fun encodeAddonConfigToManifestUrl(
    baseUrl: String,
    encoding: AddonConfigEncoding,
    fields: List<AddonConfigField>,
    values: Map<String, String>,
    existingDecoded: DecodedAddonConfig? = null,
    isTorrentioPreset: Boolean = false,
): String {
    val cleanBase = baseUrl
        .trim()
        .substringBefore("#")
        .substringBefore("?")
        .trimEnd('/')
        .removeSuffix("/manifest.json")
        .removeSuffix("/configure")
        .trimEnd('/')

    return when (encoding) {
        AddonConfigEncoding.StremioJsonPath -> {
            val merged = buildMergedJsonConfig(fields, values, existingDecoded)
            if (merged.isEmpty()) {
                "$cleanBase/manifest.json".encodeUnsafeHttpUrlCharacters()
            } else {
                val jsonString = configJson.encodeToString(JsonObject.serializer(), merged)
                "$cleanBase/${jsonString.encodeAddonPathSegment()}/manifest.json"
            }
        }

        AddonConfigEncoding.Base64JsonPath -> {
            val merged = buildMergedJsonConfig(fields, values, existingDecoded)
            if (merged.isEmpty()) {
                "$cleanBase/manifest.json".encodeUnsafeHttpUrlCharacters()
            } else {
                val jsonBytes = configJson.encodeToString(JsonObject.serializer(), merged).encodeToByteArray()
                val encoded = encodeBase64(jsonBytes, urlSafe = existingDecoded?.base64UrlSafe == true)
                "$cleanBase/$encoded/manifest.json"
            }
        }

        AddonConfigEncoding.PipeKeyValuePath -> {
            val ordered = LinkedHashMap<String, String>()
            val managedKeys = fields.mapTo(HashSet()) { it.key }
            if (isTorrentioPreset) {
                managedKeys.addAll(torrentioDebridKeys)
            }
            existingDecoded?.values?.forEach { (k, v) ->
                if (k !in managedKeys && v.isNotBlank()) {
                    ordered[k] = v
                }
            }
            fields.forEach { field ->
                if (isTorrentioPreset && (field.key == TORRENTIO_DEBRID_SERVICE_KEY || field.key == TORRENTIO_DEBRID_API_KEY)) {
                    return@forEach
                }
                val raw = values[field.key]?.trim().orEmpty()
                when (field.type) {
                    AddonConfigFieldType.Checkbox -> {
                        if (isTruthyConfigValue(raw)) {
                            ordered[field.key] = "true"
                        }
                    }
                    else -> {
                        if (raw.isNotEmpty()) {
                            ordered[field.key] = raw
                        }
                    }
                }
            }
            if (isTorrentioPreset) {
                val service = values[TORRENTIO_DEBRID_SERVICE_KEY]?.trim()?.lowercase().orEmpty()
                val apiKey = values[TORRENTIO_DEBRID_API_KEY]?.trim().orEmpty()
                if (service.isNotEmpty() && apiKey.isNotEmpty()) {
                    ordered[service] = apiKey
                }
            }
            if (ordered.isEmpty()) {
                "$cleanBase/manifest.json".encodeUnsafeHttpUrlCharacters()
            } else {
                val segment = ordered.entries.joinToString("|") { (k, v) ->
                    "${encodePipeToken(k)}=${encodePipeToken(v)}"
                }
                "$cleanBase/$segment/manifest.json".encodeUnsafeHttpUrlCharacters()
            }
        }

        AddonConfigEncoding.QueryParams -> {
            val ordered = LinkedHashMap<String, String>()
            val managedKeys = fields.mapTo(HashSet()) { it.key }
            existingDecoded?.values?.forEach { (k, v) ->
                if (k !in managedKeys && v.isNotBlank()) {
                    ordered[k] = v
                }
            }
            fields.forEach { field ->
                val raw = values[field.key]?.trim().orEmpty()
                when (field.type) {
                    AddonConfigFieldType.Checkbox -> {
                        if (isTruthyConfigValue(raw)) {
                            ordered[field.key] = "true"
                        }
                    }
                    else -> {
                        if (raw.isNotEmpty()) {
                            ordered[field.key] = raw
                        }
                    }
                }
            }
            if (ordered.isEmpty()) {
                "$cleanBase/manifest.json".encodeUnsafeHttpUrlCharacters()
            } else {
                val query = ordered.entries.joinToString("&") { (k, v) ->
                    "${k.encodeAddonPathSegment()}=${v.encodeAddonPathSegment()}"
                }
                "$cleanBase/manifest.json?$query".encodeUnsafeHttpUrlCharacters()
            }
        }
    }
}

internal fun validateAddonConfig(
    fields: List<AddonConfigField>,
    values: Map<String, String>,
): Map<String, String> {
    val errors = LinkedHashMap<String, String>()
    fields.forEach { field ->
        val raw = values[field.key]?.trim().orEmpty()
        when (field.type) {
            AddonConfigFieldType.Checkbox -> {
                if (field.required && !isTruthyConfigValue(raw)) {
                    errors[field.key] = "${field.title} is required"
                }
            }
            AddonConfigFieldType.Number -> {
                if (field.required && raw.isEmpty()) {
                    errors[field.key] = "${field.title} is required"
                } else if (raw.isNotEmpty() && raw.toDoubleOrNull() == null) {
                    errors[field.key] = "Enter a valid number"
                }
            }
            else -> {
                if (field.required && raw.isEmpty()) {
                    errors[field.key] = "${field.title} is required"
                }
            }
        }
    }
    if (fields.any { it.key == TORRENTIO_DEBRID_API_KEY }) {
        val debridService = values[TORRENTIO_DEBRID_SERVICE_KEY]?.trim().orEmpty()
        val debridApiKey = values[TORRENTIO_DEBRID_API_KEY]?.trim().orEmpty()
        if (debridService.isNotEmpty() && debridApiKey.isEmpty() && TORRENTIO_DEBRID_API_KEY !in errors) {
            errors[TORRENTIO_DEBRID_API_KEY] = "Debrid API Key is required for the selected provider"
        }
    }
    return errors
}

internal fun resolveBuiltInAddonConfigPreset(
    addonId: String?,
    url: String,
): BuiltInAddonConfigPreset? {
    val host = extractHostLabel(url).lowercase()
    val normalizedId = addonId?.trim()?.lowercase().orEmpty()

    if (host == "torrentio.strem.fun" || normalizedId == "com.stremio.torrentio.addon") {
        return BuiltInAddonConfigPreset(
            id = "torrentio",
            title = "Torrentio Built-In Configurator",
            subtitle = "Configure providers, language priority, quality filters, and optional Debrid API key directly in Nuvio.",
            encoding = AddonConfigEncoding.PipeKeyValuePath,
            isTorrentio = true,
            fields = listOf(
                AddonConfigField(
                    key = "sort",
                    type = AddonConfigFieldType.Select,
                    title = "Sort Order",
                    defaultValue = "qualitysize",
                    options = listOf(
                        AddonConfigOption("qualitysize", "By quality then seeders/size"),
                        AddonConfigOption("quality", "By quality then seeders"),
                        AddonConfigOption("size", "By size"),
                        AddonConfigOption("seeders", "By seeders"),
                    ),
                ),
                AddonConfigField(
                    key = "language",
                    type = AddonConfigFieldType.Select,
                    title = "Priority Foreign Language",
                    defaultValue = "",
                    options = listOf(
                        AddonConfigOption("", "None (Default)"),
                        AddonConfigOption("spanish", "Spanish"),
                        AddonConfigOption("latino", "Latino Spanish"),
                        AddonConfigOption("spanish,latino", "Spanish & Latino"),
                        AddonConfigOption("french", "French"),
                        AddonConfigOption("german", "German"),
                        AddonConfigOption("italian", "Italian"),
                        AddonConfigOption("portuguese", "Portuguese"),
                        AddonConfigOption("russian", "Russian"),
                        AddonConfigOption("japanese", "Japanese"),
                        AddonConfigOption("korean", "Korean"),
                        AddonConfigOption("hindi", "Hindi"),
                        AddonConfigOption("multi", "Multi Audio"),
                    ),
                ),
                AddonConfigField(
                    key = "qualityfilter",
                    type = AddonConfigFieldType.Text,
                    title = "Exclude Qualities / Formats",
                    defaultValue = "",
                    placeholder = "e.g. scr,cam,unknown,3d",
                    description = "Comma-separated exclusions (brremux, hdrall, dolbyvision, 4k, 1080p, 720p, 480p, scr, cam, unknown).",
                ),
                AddonConfigField(
                    key = "limit",
                    type = AddonConfigFieldType.Number,
                    title = "Max Results Per Quality",
                    defaultValue = "",
                    placeholder = "Unlimited",
                    description = "Leave blank for unlimited results per resolution.",
                ),
                AddonConfigField(
                    key = TORRENTIO_DEBRID_SERVICE_KEY,
                    type = AddonConfigFieldType.Select,
                    title = "Debrid Provider",
                    defaultValue = "",
                    options = listOf(
                        AddonConfigOption("", "None (P2P Torrents)"),
                        AddonConfigOption("realdebrid", "Real-Debrid"),
                        AddonConfigOption("alldebrid", "AllDebrid"),
                        AddonConfigOption("premiumize", "Premiumize"),
                        AddonConfigOption("debridlink", "Debrid-Link"),
                        AddonConfigOption("offcloud", "Offcloud"),
                        AddonConfigOption("torbox", "TorBox"),
                        AddonConfigOption("easydebrid", "EasyDebrid"),
                        AddonConfigOption("putio", "Put.io"),
                    ),
                ),
                AddonConfigField(
                    key = TORRENTIO_DEBRID_API_KEY,
                    type = AddonConfigFieldType.Password,
                    title = "Debrid API Key",
                    defaultValue = "",
                    placeholder = "Paste your Debrid API token (optional for P2P)",
                ),
                AddonConfigField(
                    key = "debridoptions",
                    type = AddonConfigFieldType.Select,
                    title = "Debrid Options",
                    defaultValue = "",
                    options = listOf(
                        AddonConfigOption("", "Default"),
                        AddonConfigOption("nodownloadlinks", "Don't show download to debrid links"),
                        AddonConfigOption("nocatalog", "Don't show debrid catalog"),
                        AddonConfigOption("nodownloadlinks,nocatalog", "Hide download links & debrid catalog"),
                    ),
                ),
                AddonConfigField(
                    key = "providers",
                    type = AddonConfigFieldType.Text,
                    title = "Torrent Providers",
                    defaultValue = "yts,eztv,rarbg,1337x,thepiratebay,kickasstorrents,torrentgalaxy,magnetdl,horriblesubs,nyaasi,tokyotosho,anidex",
                    placeholder = "yts,eztv,1337x,torrentgalaxy,nyaasi",
                    description = "Comma-separated provider list.",
                ),
            ),
        )
    }

    if (host == TMDB_ELFHOSTED_HOST || host == TMDB_BEAMUP_HOST || normalizedId == "org.stremio.tmdb") {
        return BuiltInAddonConfigPreset(
            id = "tmdb",
            title = "TMDB Addon Built-In Configurator",
            subtitle = "Configure metadata language, optional RPDB poster ratings key, and catalog preferences.",
            encoding = AddonConfigEncoding.StremioJsonPath,
            fields = listOf(
                AddonConfigField(
                    key = "language",
                    type = AddonConfigFieldType.Select,
                    title = "Metadata Language",
                    defaultValue = "en-US",
                    options = listOf(
                        AddonConfigOption("en-US", "English (US)"),
                        AddonConfigOption("es-MX", "Spanish (Mexico / LatAm)"),
                        AddonConfigOption("es-ES", "Spanish (Spain)"),
                        AddonConfigOption("pt-BR", "Portuguese (Brazil)"),
                        AddonConfigOption("fr-FR", "French"),
                        AddonConfigOption("de-DE", "German"),
                        AddonConfigOption("it-IT", "Italian"),
                        AddonConfigOption("ja-JP", "Japanese"),
                        AddonConfigOption("ko-KR", "Korean"),
                        AddonConfigOption("ru-RU", "Russian"),
                    ),
                ),
                AddonConfigField(
                    key = "rpdbkey",
                    type = AddonConfigFieldType.Password,
                    title = "RPDB API Key (Optional)",
                    defaultValue = "",
                    placeholder = "Optional RatingPosterDB key for poster badges",
                ),
                AddonConfigField(
                    key = "include_adult",
                    type = AddonConfigFieldType.Checkbox,
                    title = "Include Adult Content",
                    defaultValue = "false",
                ),
                AddonConfigField(
                    key = "provide_imdbId",
                    type = AddonConfigFieldType.Checkbox,
                    title = "Provide IMDb IDs",
                    defaultValue = "true",
                    description = "Improves stream addon compatibility for TMDB items.",
                ),
                AddonConfigField(
                    key = "searchEnabled",
                    type = AddonConfigFieldType.Checkbox,
                    title = "Enable TMDB Search",
                    defaultValue = "true",
                ),
            ),
        )
    }

    return null
}

internal fun buildInitialConfigValues(
    fields: List<AddonConfigField>,
    decoded: DecodedAddonConfig?,
    isTorrentioPreset: Boolean = false,
): Map<String, String> {
    val result = LinkedHashMap<String, String>()
    val existing = decoded?.values.orEmpty()

    fields.forEach { field ->
        val decodedValue = existing[field.key]
        val initial = when {
            decodedValue != null -> {
                if (field.type == AddonConfigFieldType.Checkbox) {
                    if (isTruthyConfigValue(decodedValue)) "true" else "false"
                } else {
                    decodedValue
                }
            }
            field.type == AddonConfigFieldType.Checkbox -> {
                if (decoded?.hasConfigSegment == true) {
                    "false"
                } else if (isTruthyConfigValue(field.defaultValue)) {
                    "true"
                } else {
                    "false"
                }
            }
            field.defaultValue != null -> field.defaultValue
            field.type == AddonConfigFieldType.Select -> field.options.firstOrNull()?.value.orEmpty()
            else -> ""
        }
        result[field.key] = initial
    }

    if (isTorrentioPreset && existing.isNotEmpty()) {
        val detectedDebrid = existing.entries.firstOrNull { (k, v) ->
            k.lowercase() in torrentioDebridKeys && v.isNotBlank()
        }
        if (detectedDebrid != null) {
            result[TORRENTIO_DEBRID_SERVICE_KEY] = detectedDebrid.key.lowercase()
            result[TORRENTIO_DEBRID_API_KEY] = detectedDebrid.value
        }
    }

    return result
}

internal fun buildEditableFieldsFromDecodedConfig(decoded: DecodedAddonConfig): List<AddonConfigField> {
    if (!decoded.hasConfigSegment || decoded.values.isEmpty()) return emptyList()
    return decoded.values.entries.mapNotNull { (key, value) ->
        if (key.isBlank()) return@mapNotNull null
        val lowerKey = key.lowercase()
        val isSecret = lowerKey.contains("key") ||
            lowerKey.contains("token") ||
            lowerKey.contains("pass") ||
            lowerKey.contains("secret") ||
            lowerKey in torrentioDebridKeys
        val isBool = key in decoded.booleanKeys ||
            value.equals("true", ignoreCase = true) ||
            value.equals("false", ignoreCase = true) ||
            value.equals("on", ignoreCase = true)
        val type = when {
            isBool -> AddonConfigFieldType.Checkbox
            isSecret -> AddonConfigFieldType.Password
            else -> AddonConfigFieldType.Text
        }
        AddonConfigField(
            key = key,
            type = type,
            title = formatConfigKeyAsTitle(key),
            defaultValue = if (type == AddonConfigFieldType.Checkbox) {
                if (isTruthyConfigValue(value)) "true" else "false"
            } else {
                value
            },
        )
    }
}

private val htmlTitleRegex = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val htmlLabelForRegex = Regex("""<label\b[^>]*\bfor\s*=\s*["']([^"']+)["'][^>]*>(.*?)</label>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val htmlInputRegex = Regex("""<input\b([^>]*)/?>""", RegexOption.IGNORE_CASE)
private val htmlSelectRegex = Regex("""<select\b([^>]*)>(.*?)</select>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val htmlOptionRegex = Regex("""<option\b([^>]*)>(.*?)</option>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val htmlTextareaRegex = Regex("""<textarea\b([^>]*)>(.*?)</textarea>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val htmlAnchorRegex = Regex("""<a\b([^>]*\bhref\s*=\s*["']([^"']+)["'][^>]*)>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val htmlAttrRegex = Regex("""([a-zA-Z0-9_:\-]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+)))?""")
private val htmlTagStripRegex = Regex("""<[^>]+>""")

internal fun parseAddonConfigureHtml(
    configureUrl: String,
    html: String,
): ParsedConfigurePage {
    if (html.isBlank()) return ParsedConfigurePage()

    val lower = html.lowercase()
    val pageTitle = htmlTitleRegex.find(html)?.groupValues?.getOrNull(1)
        ?.let(::cleanHtmlText)
        ?.takeIf { it.isNotBlank() }

    val isCloudflare = lower.contains("just a moment...") ||
        lower.contains("cf-browser-verification") ||
        lower.contains("/cdn-cgi/challenge-platform") ||
        lower.contains("challenges.cloudflare.com/turnstile")

    if (isCloudflare) {
        return ParsedConfigurePage(
            isCloudflareChallenge = true,
            pageTitle = pageTitle,
        )
    }

    val labelsByFor = LinkedHashMap<String, String>()
    htmlLabelForRegex.findAll(html).forEach { match ->
        val targetId = match.groupValues[1].trim()
        val text = cleanHtmlText(match.groupValues[2])
        if (targetId.isNotEmpty() && text.isNotEmpty()) {
            labelsByFor[targetId] = text
        }
    }

    val fields = mutableListOf<AddonConfigField>()
    val initialValues = LinkedHashMap<String, String>()
    val seenKeys = HashSet<String>()

    htmlInputRegex.findAll(html).forEach { match ->
        val attrs = parseHtmlAttributes(match.groupValues[1])
        val rawType = attrs["type"]?.lowercase()?.ifBlank { "text" } ?: "text"
        if (rawType in setOf("hidden", "submit", "button", "reset", "image", "file")) return@forEach
        val key = attrs["name"]?.takeIf(String::isNotBlank)
            ?: attrs["id"]?.takeIf(String::isNotBlank)
            ?: return@forEach
        if (!seenKeys.add(key)) return@forEach

        val id = attrs["id"].orEmpty()
        val title = labelsByFor[id]
            ?: labelsByFor[key]
            ?: attrs["aria-label"]?.takeIf(String::isNotBlank)
            ?: attrs["placeholder"]?.takeIf(String::isNotBlank)
            ?: formatConfigKeyAsTitle(key)
        val fieldType = when (rawType) {
            "password" -> AddonConfigFieldType.Password
            "number", "range" -> AddonConfigFieldType.Number
            "checkbox" -> AddonConfigFieldType.Checkbox
            else -> AddonConfigFieldType.Text
        }
        val required = attrs.containsKey("required")
        val defaultVal = if (fieldType == AddonConfigFieldType.Checkbox) {
            if (attrs.containsKey("checked")) "true" else "false"
        } else {
            attrs["value"].orEmpty()
        }
        fields += AddonConfigField(
            key = key,
            type = fieldType,
            title = title,
            defaultValue = defaultVal,
            required = required,
            placeholder = attrs["placeholder"]?.takeIf(String::isNotBlank),
        )
        initialValues[key] = defaultVal
    }

    htmlSelectRegex.findAll(html).forEach { match ->
        val attrs = parseHtmlAttributes(match.groupValues[1])
        val key = attrs["name"]?.takeIf(String::isNotBlank)
            ?: attrs["id"]?.takeIf(String::isNotBlank)
            ?: return@forEach
        if (!seenKeys.add(key)) return@forEach

        val id = attrs["id"].orEmpty()
        val title = labelsByFor[id]
            ?: labelsByFor[key]
            ?: attrs["aria-label"]?.takeIf(String::isNotBlank)
            ?: formatConfigKeyAsTitle(key)
        val options = mutableListOf<AddonConfigOption>()
        var selectedValue: String? = null
        htmlOptionRegex.findAll(match.groupValues[2]).forEach { optMatch ->
            val optAttrs = parseHtmlAttributes(optMatch.groupValues[1])
            val optLabel = cleanHtmlText(optMatch.groupValues[2])
            val optValue = optAttrs["value"] ?: optLabel
            if (optLabel.isNotBlank() || optValue.isNotBlank()) {
                options += AddonConfigOption(value = optValue, label = optLabel.ifBlank { optValue })
                if (optAttrs.containsKey("selected") && selectedValue == null) {
                    selectedValue = optValue
                }
            }
        }
        if (options.isEmpty()) return@forEach
        val defaultVal = selectedValue ?: options.first().value
        fields += AddonConfigField(
            key = key,
            type = AddonConfigFieldType.Select,
            title = title,
            defaultValue = defaultVal,
            options = options,
            required = attrs.containsKey("required"),
        )
        initialValues[key] = defaultVal
    }

    htmlTextareaRegex.findAll(html).forEach { match ->
        val attrs = parseHtmlAttributes(match.groupValues[1])
        val key = attrs["name"]?.takeIf(String::isNotBlank)
            ?: attrs["id"]?.takeIf(String::isNotBlank)
            ?: return@forEach
        if (!seenKeys.add(key)) return@forEach

        val id = attrs["id"].orEmpty()
        val title = labelsByFor[id]
            ?: labelsByFor[key]
            ?: attrs["placeholder"]?.takeIf(String::isNotBlank)
            ?: formatConfigKeyAsTitle(key)
        val defaultVal = cleanHtmlText(match.groupValues[2])
        fields += AddonConfigField(
            key = key,
            type = AddonConfigFieldType.Text,
            title = title,
            defaultValue = defaultVal,
            required = attrs.containsKey("required"),
            placeholder = attrs["placeholder"]?.takeIf(String::isNotBlank),
        )
        initialValues[key] = defaultVal
    }

    val directLinks = LinkedHashMap<String, AddonDirectInstallLink>()
    htmlAnchorRegex.findAll(html).forEach { match ->
        val href = match.groupValues[2].trim()
        val anchorText = cleanHtmlText(match.groupValues[3])
        if (href.startsWith("stremio://", ignoreCase = true) ||
            href.startsWith("nuvio://", ignoreCase = true) ||
            href.contains("/manifest.json", ignoreCase = true) ||
            href.contains("web.stremio.com/#/addons", ignoreCase = true)
        ) {
            val resolvedHref = resolveRelativeConfigureLink(configureUrl, href)
            val normalized = normalizeStremioInstallUrl(resolvedHref)
            if (normalized != null && !normalized.equals(normalizeStremioInstallUrl(configureUrl), ignoreCase = true)) {
                val label = anchorText.ifBlank { "Install Preset" }
                directLinks.putIfAbsent(normalized.lowercase(), AddonDirectInstallLink(label = label, manifestUrl = normalized))
            }
        }
    }

    val detectedEncoding = detectEncodingFromConfigureHtml(lower)
    val isSpa = fields.isEmpty() && (
        lower.contains("id=\"root\"") ||
            lower.contains("id='root'") ||
            lower.contains("id=\"app\"") ||
            lower.contains("id='app'") ||
            lower.contains("__next_data__") ||
            lower.contains("__nuxt__") ||
            lower.contains("type=\"module\"")
        )

    return ParsedConfigurePage(
        fields = fields,
        initialValues = initialValues,
        detectedEncoding = detectedEncoding,
        directInstallLinks = directLinks.values.toList(),
        isCloudflareChallenge = false,
        isSpaShell = isSpa,
        pageTitle = pageTitle,
    )
}

private fun detectEncodingFromConfigureHtml(lowerHtml: String): AddonConfigEncoding? = when {
    lowerHtml.contains("encodeuricomponent(json.stringify") ||
        lowerHtml.contains("id=\"mainform\"") ||
        lowerHtml.contains("id='mainform'") ||
        lowerHtml.contains("stremio-addon-sdk") -> AddonConfigEncoding.StremioJsonPath
    lowerHtml.contains("btoa(") && lowerHtml.contains("manifest.json") -> AddonConfigEncoding.Base64JsonPath
    (lowerHtml.contains(".join('|')") || lowerHtml.contains(".join(\"|\")")) &&
        lowerHtml.contains("manifest.json") -> AddonConfigEncoding.PipeKeyValuePath
    Regex("""<form\b[^>]*method\s*=\s*["']get["']""", RegexOption.IGNORE_CASE).containsMatchIn(lowerHtml) ->
        AddonConfigEncoding.QueryParams
    else -> null
}

private fun resolveRelativeConfigureLink(baseUrl: String, href: String): String = when {
    href.startsWith("http://", ignoreCase = true) ||
        href.startsWith("https://", ignoreCase = true) ||
        href.startsWith("stremio://", ignoreCase = true) ||
        href.startsWith("nuvio://", ignoreCase = true) -> href
    href.startsWith("//") -> "https:$href"
    href.startsWith("/") -> {
        val scheme = baseUrl.substringBefore("://", "https")
        val host = extractHostLabel(baseUrl)
        "$scheme://$host$href"
    }
    else -> {
        val parent = baseUrl.substringBefore("?").substringBeforeLast('/', baseUrl)
        "$parent/$href"
    }
}

private fun parseHtmlAttributes(raw: String): Map<String, String> {
    val map = LinkedHashMap<String, String>()
    htmlAttrRegex.findAll(raw).forEach { match ->
        val name = match.groupValues[1].lowercase()
        val value = match.groupValues[2].ifEmpty {
            match.groupValues[3].ifEmpty { match.groupValues[4] }
        }
        map[name] = decodeBasicHtmlEntities(value)
    }
    return map
}

private fun cleanHtmlText(raw: String): String =
    decodeBasicHtmlEntities(htmlTagStripRegex.replace(raw, " "))
        .replace(Regex("""\s+"""), " ")
        .trim()

private fun decodeBasicHtmlEntities(text: String): String = text
    .replace("&amp;", "&")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&apos;", "'")
    .replace("&nbsp;", " ")

private fun buildMergedJsonConfig(
    fields: List<AddonConfigField>,
    values: Map<String, String>,
    existingDecoded: DecodedAddonConfig?,
): JsonObject {
    val managedKeys = fields.mapTo(HashSet()) { it.key }
    val existingObj = existingDecoded?.rawJsonObject
    val booleanKeys = existingDecoded?.booleanKeys.orEmpty()

    return buildJsonObject {
        existingObj?.forEach { (k, v) ->
            if (k !in managedKeys) {
                put(k, v)
            }
        }
        fields.forEach { field ->
            val raw = values[field.key]?.trim().orEmpty()
            when (field.type) {
                AddonConfigFieldType.Checkbox -> {
                    val checked = isTruthyConfigValue(raw)
                    val useJsonBoolean = field.key in booleanKeys
                    val usesTrueFalseString = field.defaultValue.equals("true", ignoreCase = true) ||
                        field.defaultValue.equals("false", ignoreCase = true)
                    when {
                        useJsonBoolean -> put(field.key, checked)
                        usesTrueFalseString -> put(field.key, if (checked) "true" else "false")
                        checked -> put(field.key, "on")
                        else -> Unit // Standard Stremio SDK omits unchecked checkboxes
                    }
                }
                AddonConfigFieldType.Number -> {
                    if (raw.isNotEmpty()) {
                        val existingPrimitive = existingObj?.get(field.key) as? JsonPrimitive
                        val wasNumericJson = existingPrimitive != null && !existingPrimitive.isString
                        if (wasNumericJson) {
                            raw.toLongOrNull()?.let { put(field.key, it) }
                                ?: raw.toDoubleOrNull()?.let { put(field.key, it) }
                                ?: put(field.key, raw)
                        } else {
                            put(field.key, raw)
                        }
                    }
                }
                else -> {
                    if (raw.isNotEmpty()) {
                        put(field.key, raw)
                    } else if (field.required) {
                        put(field.key, "")
                    }
                }
            }
        }
    }
}

private fun extractValuesFromJsonObject(obj: JsonObject): Pair<Map<String, String>, Set<String>> {
    val values = LinkedHashMap<String, String>()
    val boolKeys = HashSet<String>()
    obj.forEach { (key, element) ->
        when (element) {
            is JsonPrimitive -> {
                if (!element.isString && element.booleanOrNull != null) {
                    boolKeys.add(key)
                    values[key] = element.booleanOrNull.toString()
                } else {
                    element.contentOrNull?.let { values[key] = it }
                }
            }
            is JsonArray -> {
                val joined = element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(",")
                if (joined.isNotEmpty()) values[key] = joined
            }
            else -> Unit
        }
    }
    return values to boolKeys
}

private fun parsePipeKeyValueSegment(decodedSegment: String): Map<String, String>? {
    if (!decodedSegment.contains('=')) return null
    val parts = decodedSegment.split('|').filter { it.isNotBlank() }
    if (parts.isEmpty()) return null
    val map = LinkedHashMap<String, String>()
    val keyPattern = Regex("""^[A-Za-z0-9_.\-]+$""")
    for (part in parts) {
        val eqIdx = part.indexOf('=')
        if (eqIdx <= 0) return null
        val key = part.substring(0, eqIdx).trim()
        val value = part.substring(eqIdx + 1)
        if (!keyPattern.matches(key)) return null
        map[key] = percentDecodeUtf8(value, plusAsSpace = false)
    }
    return map.takeIf { it.isNotEmpty() }
}

private fun parseQueryStringParams(rawQuery: String): Map<String, String> {
    val map = LinkedHashMap<String, String>()
    rawQuery.split('&').forEach { part ->
        if (part.isBlank()) return@forEach
        val eqIdx = part.indexOf('=')
        if (eqIdx <= 0) return@forEach
        val key = percentDecodeUtf8(part.substring(0, eqIdx), plusAsSpace = true).trim()
        val value = percentDecodeUtf8(part.substring(eqIdx + 1), plusAsSpace = true)
        if (key.isNotEmpty()) {
            map[key] = value
        }
    }
    return map
}

private fun encodePipeToken(value: String): String =
    buildString(value.length) {
        value.forEach { ch ->
            when (ch) {
                '|' -> append("%7C")
                '/' -> append("%2F")
                '?' -> append("%3F")
                '#' -> append("%23")
                ' ' -> append("%20")
                else -> append(ch)
            }
        }
    }

@OptIn(ExperimentalEncodingApi::class)
private fun decodeBase64JsonSegment(segment: String): Pair<JsonObject, Boolean>? {
    val unescaped = percentDecodeUtf8(segment, plusAsSpace = false).trim()
    if (unescaped.length < 8) return null
    val isUrlSafe = unescaped.contains('-') || unescaped.contains('_')
    val validChars = unescaped.all { ch ->
        ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '+' || ch == '/' || ch == '-' || ch == '_' || ch == '='
    }
    if (!validChars) return null

    val normalized = unescaped.replace('-', '+').replace('_', '/')
    val padded = when (normalized.length % 4) {
        0 -> normalized
        2 -> "$normalized=="
        3 -> "$normalized="
        else -> return null
    }
    val bytes = runCatching { Base64.decode(padded) }.getOrNull() ?: return null
    val text = runCatching { bytes.decodeToString() }.getOrNull()?.trim() ?: return null
    if (!text.startsWith("{") || !text.endsWith("}")) return null
    val obj = runCatching { configJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return null
    return obj to isUrlSafe
}

@OptIn(ExperimentalEncodingApi::class)
private fun encodeBase64(bytes: ByteArray, urlSafe: Boolean): String {
    val standard = Base64.encode(bytes)
    return if (urlSafe) {
        standard.replace('+', '-').replace('/', '_').trimEnd('=')
    } else {
        standard.replace("/", "%2F")
    }
}

internal fun percentDecodeUtf8(input: String, plusAsSpace: Boolean = false): String {
    if (!input.contains('%') && (!plusAsSpace || !input.contains('+'))) return input
    val out = ArrayList<Byte>(input.length)
    var i = 0
    while (i < input.length) {
        val ch = input[i]
        when {
            ch == '%' && i + 2 < input.length -> {
                val hi = hexVal(input[i + 1])
                val lo = hexVal(input[i + 2])
                if (hi >= 0 && lo >= 0) {
                    out.add(((hi shl 4) or lo).toByte())
                    i += 3
                } else {
                    out.add(ch.code.toByte())
                    i += 1
                }
            }
            ch == '+' && plusAsSpace -> {
                out.add(' '.code.toByte())
                i += 1
            }
            else -> {
                ch.toString().encodeToByteArray().forEach { out.add(it) }
                i += 1
            }
        }
    }
    return ByteArray(out.size) { out[it] }.decodeToString()
}

private fun hexVal(ch: Char): Int = when (ch) {
    in '0'..'9' -> ch - '0'
    in 'a'..'f' -> ch - 'a' + 10
    in 'A'..'F' -> ch - 'A' + 10
    else -> -1
}
