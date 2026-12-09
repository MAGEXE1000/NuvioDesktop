package com.nuvio.app.features.addons

import co.touchlab.kermit.Logger
import com.nuvio.app.core.deeplink.unwrapStremioWebAddonInstallUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.TimeSource

private const val STREMIO_ADDONS_NET_URL = "https://stremio-addons.net/api/v0/addons"
private const val STREMIO_ADDONS_NET_MIRROR_URL = "https://beta.stremio-addons.net/api/v0/addons"
private const val OFFICIAL_STREMIO_COLLECTION_URL = "https://api.strem.io/addonscollection.json"
private const val MARKETPLACE_BROWSER_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
private const val STREMIO_ADDONS_NET_PAGE_LIMIT = 100
private const val STREMIO_ADDONS_NET_MAX_PAGES = 8

enum class AddonsPageTab {
    Installed,
    Marketplace,
}

enum class AddonMarketplaceSort(val label: String) {
    Popular("Most Popular"),
    Alphabetical("A–Z"),
}

enum class AddonMarketplaceCategory(val label: String) {
    All("All"),
    TopRated("Top Rated"),
    ReadyToInstall("1-Click Install"),
    Movies("Movies"),
    TvShows("TV Shows"),
    Torrents("Torrents"),
    HttpStreams("HTTP Streams"),
    Debrid("Debrid"),
    Subtitles("Subtitles"),
    Metadata("Metadata"),
    Anime("Anime"),
    LiveTv("Live TV"),
    Tracking("Tracking"),
}

data class MarketplaceAddon(
    val id: String,
    val name: String,
    val version: String?,
    val description: String,
    val logoUrl: String?,
    val manifestUrl: String,
    val configureUrl: String?,
    val stars: Int,
    val categories: Set<AddonMarketplaceCategory>,
    val types: List<String>,
    val resources: List<String>,
    val configurable: Boolean,
    val configurationRequired: Boolean,
    val sourceLabel: String,
)

data class AddonMarketplaceUiState(
    val activeTab: AddonsPageTab = AddonsPageTab.Installed,
    val allItems: List<MarketplaceAddon> = emptyList(),
    val isLoading: Boolean = false,
    val hasLoadedRemote: Boolean = false,
    val errorMessage: String? = null,
    val searchQuery: String = "",
    val selectedCategory: AddonMarketplaceCategory = AddonMarketplaceCategory.All,
    val sort: AddonMarketplaceSort = AddonMarketplaceSort.Popular,
    val installingUrls: Set<String> = emptySet(),
)

internal data class ParsedStremioAddonsNetPage(
    val items: List<MarketplaceAddon>,
    val totalPages: Int,
)

@Serializable
internal data class CachedMarketplacePayload(
    val communityPages: List<String> = emptyList(),
    val officialPayload: String? = null,
)

private val marketplaceJson = Json { ignoreUnknownKeys = true }

internal fun encodeMarketplaceCachePayload(cache: CachedMarketplacePayload): String =
    marketplaceJson.encodeToString(CachedMarketplacePayload.serializer(), cache)

internal fun decodeMarketplaceCachePayload(raw: String?): List<MarketplaceAddon>? {
    if (raw.isNullOrBlank()) return null
    val cached = runCatching {
        marketplaceJson.decodeFromString(CachedMarketplacePayload.serializer(), raw)
    }.getOrNull() ?: return null
    val community = cached.communityPages.flatMap { parseStremioAddonsNetPage(it).items }
    val official = cached.officialPayload?.let(::parseOfficialStremioCollection).orEmpty()
    if (community.isEmpty() && official.isEmpty()) return null
    return mergeMarketplaceAddons(
        community = community,
        official = official,
        curated = CuratedMarketplaceFallbackAddons,
    )
}

internal fun parseStremioAddonsNetPage(payload: String): ParsedStremioAddonsNetPage {
    val root = runCatching { marketplaceJson.parseToJsonElement(payload).jsonObject }.getOrNull()
        ?: return ParsedStremioAddonsNetPage(emptyList(), 1)
    val totalPages = root["pagination"]
        ?.let { it as? JsonObject }
        ?.get("totalPages")
        ?.let { it as? JsonPrimitive }
        ?.intOrNull
        ?.coerceAtLeast(1)
        ?: 1
    val addonsArray = root["addons"] as? JsonArray
        ?: return ParsedStremioAddonsNetPage(emptyList(), totalPages)

    val items = buildList {
        for (element in addonsArray) {
            val obj = element as? JsonObject ?: continue
            if (obj.boolean("nsfw") == true) continue
            val manifest = obj["manifest"] as? JsonObject ?: continue
            val rawUrl = obj.string("manifestUrl")
                ?: obj.string("transportUrl")
                ?: continue
            parseMarketplaceAddonEntry(
                rawManifestUrl = rawUrl,
                manifest = manifest,
                stars = obj.int("stars") ?: 0,
                explicitConfigureUrl = obj.string("configureUrl"),
                explicitCategories = obj.parseApiCategories(),
                sourceLabel = "Community",
            )?.let(::add)
        }
    }
    return ParsedStremioAddonsNetPage(items = items, totalPages = totalPages)
}

internal fun parseOfficialStremioCollection(payload: String): List<MarketplaceAddon> {
    val array = runCatching { marketplaceJson.parseToJsonElement(payload).jsonArray }.getOrNull()
        ?: return emptyList()
    return buildList {
        for (element in array) {
            val obj = element as? JsonObject ?: continue
            val manifest = obj["manifest"] as? JsonObject ?: continue
            val rawUrl = obj.string("transportUrl") ?: obj.string("manifestUrl") ?: continue
            parseMarketplaceAddonEntry(
                rawManifestUrl = rawUrl,
                manifest = manifest,
                stars = 0,
                explicitConfigureUrl = null,
                explicitCategories = emptySet(),
                sourceLabel = "Stremio",
            )?.let(::add)
        }
    }
}

internal fun mergeMarketplaceAddons(
    community: List<MarketplaceAddon>,
    official: List<MarketplaceAddon>,
    curated: List<MarketplaceAddon> = CuratedMarketplaceFallbackAddons,
): List<MarketplaceAddon> {
    val byUrl = LinkedHashMap<String, MarketplaceAddon>()
    val urlKeyById = HashMap<String, String>()

    fun insert(candidate: MarketplaceAddon) {
        val urlKey = canonicalMarketplaceUrlKey(candidate.manifestUrl)
        if (urlKey.isEmpty()) return
        val idKey = candidate.id.trim().lowercase().takeIf { it.isNotEmpty() }
        val existingUrlKey = byUrl[urlKey]?.let { urlKey } ?: idKey?.let { urlKeyById[it] }
        val existing = existingUrlKey?.let { byUrl[it] }
        if (existing == null) {
            byUrl[urlKey] = candidate
            if (idKey != null) urlKeyById[idKey] = urlKey
            return
        }
        val merged = mergeTwoAddonEntries(existing, candidate)
        val mergedUrlKey = canonicalMarketplaceUrlKey(merged.manifestUrl)
        if (existingUrlKey != mergedUrlKey) {
            byUrl.remove(existingUrlKey)
        }
        byUrl[mergedUrlKey] = merged
        if (idKey != null) urlKeyById[idKey] = mergedUrlKey
    }

    // Seed with curated stars first so known top addons retain rich defaults even if a remote
    // registry returns stars=0, then overlay live community & official registries.
    curated.forEach(::insert)
    community.forEach(::insert)
    official.forEach(::insert)

    return byUrl.values.toList()
}

internal fun filterAndSortMarketplaceAddons(
    items: List<MarketplaceAddon>,
    query: String,
    category: AddonMarketplaceCategory,
    sort: AddonMarketplaceSort,
): List<MarketplaceAddon> {
    val trimmedQuery = query.trim().lowercase()
    val filtered = items.asSequence().filter { item ->
        val matchesCategory = when (category) {
            AddonMarketplaceCategory.All -> true
            AddonMarketplaceCategory.TopRated -> item.stars >= 50 || item.sourceLabel == "Curated"
            AddonMarketplaceCategory.ReadyToInstall -> !item.configurationRequired
            else -> category in item.categories
        }
        if (!matchesCategory) return@filter false
        if (trimmedQuery.isEmpty()) return@filter true

        item.name.lowercase().contains(trimmedQuery) ||
            item.description.lowercase().contains(trimmedQuery) ||
            item.categories.any { it.label.lowercase().contains(trimmedQuery) } ||
            item.types.any { it.lowercase().contains(trimmedQuery) } ||
            item.resources.any { it.lowercase().contains(trimmedQuery) }
    }

    val sorted = when (sort) {
        AddonMarketplaceSort.Popular -> filtered.sortedWith(
            compareByDescending<MarketplaceAddon> { it.stars }
                .thenByDescending { !it.configurationRequired }
                .thenBy { it.name.lowercase() },
        )
        AddonMarketplaceSort.Alphabetical -> filtered.sortedWith(
            compareBy<MarketplaceAddon> { it.name.lowercase() }
                .thenByDescending { it.stars },
        )
    }.toList()

    if (category == AddonMarketplaceCategory.TopRated && sort == AddonMarketplaceSort.Popular && sorted.size > 60) {
        return sorted.take(60)
    }
    return sorted
}

internal fun canonicalMarketplaceUrlKey(url: String): String =
    url.trim().substringBefore("#").trimEnd('/').lowercase()

private fun parseMarketplaceAddonEntry(
    rawManifestUrl: String,
    manifest: JsonObject,
    stars: Int,
    explicitConfigureUrl: String?,
    explicitCategories: Set<AddonMarketplaceCategory>,
    sourceLabel: String,
): MarketplaceAddon? {
    val trimmedUrl = rawManifestUrl.trim()
    if (!trimmedUrl.startsWith("http://", ignoreCase = true) &&
        !trimmedUrl.startsWith("https://", ignoreCase = true)
    ) {
        return null
    }
    if (trimmedUrl.contains("stremio-addons.net/api/manifest.json", ignoreCase = true)) {
        return null
    }

    val behaviorHints = manifest["behaviorHints"] as? JsonObject
    if (behaviorHints?.boolean("adult") == true) return null

    val name = manifest.string("name")?.trim()?.takeIf(String::isNotEmpty) ?: return null
    val id = manifest.string("id")?.trim().orEmpty()
    val version = manifest.string("version")?.trim()?.takeIf(String::isNotEmpty)
    val description = manifest.string("description")?.trim().orEmpty()
    val logoUrl = (manifest.string("logo") ?: manifest.string("icon"))
        ?.trim()
        ?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }

    val configurable = behaviorHints?.boolean("configurable") == true ||
        (manifest["config"] as? JsonArray)?.isNotEmpty() == true
    val configurationRequired = behaviorHints?.boolean("configurationRequired") == true
    val isP2p = behaviorHints?.boolean("p2p") == true

    val types = manifest.stringList("types")
    val resources = parseManifestResourceNames(manifest["resources"])
    val normalizedManifestUrl = ensureMarketplaceManifestUrl(trimmedUrl)
    val resolvedConfigureUrl = explicitConfigureUrl?.trim()?.takeIf(String::isNotEmpty)
        ?: if (configurable || configurationRequired) {
            normalizedManifestUrl.substringBefore("?").removeSuffix("/manifest.json").trimEnd('/') + "/configure"
        } else {
            null
        }

    val inferred = inferAddonCategories(
        name = name,
        description = description,
        types = types,
        resources = resources,
        isP2p = isP2p,
    )

    return MarketplaceAddon(
        id = id,
        name = name,
        version = version,
        description = description,
        logoUrl = logoUrl,
        manifestUrl = normalizedManifestUrl,
        configureUrl = resolvedConfigureUrl,
        stars = stars.coerceAtLeast(0),
        categories = (explicitCategories + inferred),
        types = types,
        resources = resources,
        configurable = configurable,
        configurationRequired = configurationRequired,
        sourceLabel = sourceLabel,
    )
}

private fun mergeTwoAddonEntries(first: MarketplaceAddon, second: MarketplaceAddon): MarketplaceAddon {
    val primary = when {
        second.stars > first.stars -> second
        first.stars > second.stars -> first
        second.description.length > first.description.length -> second
        else -> first
    }
    val secondary = if (primary === first) second else first
    return primary.copy(
        version = primary.version ?: secondary.version,
        description = primary.description.ifBlank { secondary.description },
        logoUrl = primary.logoUrl ?: secondary.logoUrl,
        configureUrl = primary.configureUrl ?: secondary.configureUrl,
        stars = maxOf(primary.stars, secondary.stars),
        categories = primary.categories + secondary.categories,
        types = primary.types.ifEmpty { secondary.types },
        resources = primary.resources.ifEmpty { secondary.resources },
        configurable = primary.configurable || secondary.configurable,
        configurationRequired = primary.configurationRequired && secondary.configurationRequired,
    )
}

private fun inferAddonCategories(
    name: String,
    description: String,
    types: List<String>,
    resources: List<String>,
    isP2p: Boolean,
): Set<AddonMarketplaceCategory> = buildSet {
    val text = "$name $description".lowercase()
    val lowerTypes = types.map { it.lowercase() }
    val lowerResources = resources.map { it.lowercase() }

    if ("movie" in lowerTypes) add(AddonMarketplaceCategory.Movies)
    if ("series" in lowerTypes) add(AddonMarketplaceCategory.TvShows)
    if ("anime" in lowerTypes || "anime" in text || "kitsu" in text || "nyaa" in text) {
        add(AddonMarketplaceCategory.Anime)
    }
    if ("tv" in lowerTypes || "channel" in lowerTypes || "live tv" in text || "iptv" in text) {
        add(AddonMarketplaceCategory.LiveTv)
    }
    if ("subtitles" in lowerResources) add(AddonMarketplaceCategory.Subtitles)
    if ("player" in lowerResources || "library" in lowerResources || "trakt" in text || "simkl" in text || "watch history" in text) {
        add(AddonMarketplaceCategory.Tracking)
    }
    if ("stream" !in lowerResources && ("catalog" in lowerResources || "meta" in lowerResources)) {
        add(AddonMarketplaceCategory.Metadata)
    }
    if (isP2p || "torrent" in text || "yts" in text || "1337x" in text || "magnet" in text || "nyaa" in text) {
        add(AddonMarketplaceCategory.Torrents)
    }
    if ("debrid" in text || "real-debrid" in text || "torbox" in text || "alldebrid" in text || "premiumize" in text) {
        add(AddonMarketplaceCategory.Debrid)
    }
    if ("stream" in lowerResources && AddonMarketplaceCategory.Torrents !in this && AddonMarketplaceCategory.LiveTv !in this) {
        add(AddonMarketplaceCategory.HttpStreams)
    }
}

private fun JsonObject.parseApiCategories(): Set<AddonMarketplaceCategory> {
    val array = this["categories"] as? JsonArray ?: return emptySet()
    return buildSet {
        for (element in array) {
            val raw = when (element) {
                is JsonObject -> element.string("name") ?: element.string("slug")
                is JsonPrimitive -> element.contentOrNull
                else -> null
            }?.trim()?.lowercase() ?: continue
            when {
                raw == "movies" -> add(AddonMarketplaceCategory.Movies)
                raw == "tv shows" || raw == "tv+shows" || raw == "series" -> add(AddonMarketplaceCategory.TvShows)
                raw == "torrents" -> add(AddonMarketplaceCategory.Torrents)
                raw == "http streams" || raw == "http+streams" -> add(AddonMarketplaceCategory.HttpStreams)
                raw.contains("debrid") -> add(AddonMarketplaceCategory.Debrid)
                raw == "subtitles" -> add(AddonMarketplaceCategory.Subtitles)
                raw == "metadata" -> add(AddonMarketplaceCategory.Metadata)
                raw == "anime" -> add(AddonMarketplaceCategory.Anime)
                raw == "live tv" || raw == "live+tv" -> add(AddonMarketplaceCategory.LiveTv)
                raw == "tracking" -> add(AddonMarketplaceCategory.Tracking)
            }
        }
    }
}

private fun parseManifestResourceNames(element: JsonElement?): List<String> {
    val array = element as? JsonArray ?: return emptyList()
    return buildList {
        for (entry in array) {
            when (entry) {
                is JsonPrimitive -> entry.contentOrNull?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
                is JsonObject -> entry.string("name")?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
                else -> Unit
            }
        }
    }.distinct()
}

private fun JsonObject.stringList(name: String): List<String> {
    val array = this[name] as? JsonArray ?: return emptyList()
    return array.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
}

private fun JsonObject.string(name: String): String? =
    (this[name] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.boolean(name: String): Boolean? =
    (this[name] as? JsonPrimitive)?.booleanOrNull

private fun JsonObject.int(name: String): Int? =
    (this[name] as? JsonPrimitive)?.intOrNull

private fun ensureMarketplaceManifestUrl(url: String): String {
    val path = url.substringBefore("?").trimEnd('/')
    val query = url.substringAfter("?", "")
    val withSuffix = if (path.endsWith(".json", ignoreCase = true)) path else "$path/manifest.json"
    return if (query.isEmpty()) withSuffix else "$withSuffix?$query"
}

internal val CuratedMarketplaceFallbackAddons: List<MarketplaceAddon> = listOf(
    MarketplaceAddon(
        id = "com.stremio.torrentio.addon",
        name = "Torrentio",
        version = "0.0.15",
        description = "Provides torrent & Debrid streams from YTS, EZTV, 1337x, RARBG, NyaaSi, TorrentGalaxy, Rutracker and more.",
        logoUrl = "https://torrentio.strem.fun/images/logo_v1.png",
        manifestUrl = "https://torrentio.strem.fun/manifest.json",
        configureUrl = "https://torrentio.strem.fun/configure",
        stars = 2537,
        categories = setOf(AddonMarketplaceCategory.Movies, AddonMarketplaceCategory.TvShows, AddonMarketplaceCategory.Torrents, AddonMarketplaceCategory.Debrid, AddonMarketplaceCategory.Anime),
        types = listOf("movie", "series", "anime"),
        resources = listOf("stream"),
        configurable = true,
        configurationRequired = false,
        sourceLabel = "Curated",
    ),
    MarketplaceAddon(
        id = "com.elfhosted.comet",
        name = "Comet | ElfHosted",
        version = "2.0.0",
        description = "Fast Stremio torrent & Debrid stream scraper powered by ElfHosted with cached Debrid support.",
        logoUrl = "https://comet.elfhosted.com/static/favicon.png",
        manifestUrl = "https://comet.elfhosted.com/manifest.json",
        configureUrl = "https://comet.elfhosted.com/configure",
        stars = 998,
        categories = setOf(AddonMarketplaceCategory.Movies, AddonMarketplaceCategory.TvShows, AddonMarketplaceCategory.Torrents, AddonMarketplaceCategory.Debrid, AddonMarketplaceCategory.Anime),
        types = listOf("movie", "series", "anime"),
        resources = listOf("stream"),
        configurable = true,
        configurationRequired = false,
        sourceLabel = "Curated",
    ),
    MarketplaceAddon(
        id = "com.linvo.streamingcatalogs",
        name = "Streaming Catalogs",
        version = "1.0.0",
        description = "Browse Netflix, Prime Video, Disney+, HBO Max, Apple TV+, Paramount+ and Hulu trending rows.",
        logoUrl = "https://cyberflix.elfhosted.com/logo.png",
        manifestUrl = "https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club/manifest.json",
        configureUrl = "https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club/configure",
        stars = 948,
        categories = setOf(AddonMarketplaceCategory.Movies, AddonMarketplaceCategory.TvShows, AddonMarketplaceCategory.Metadata),
        types = listOf("movie", "series"),
        resources = listOf("catalog"),
        configurable = true,
        configurationRequired = false,
        sourceLabel = "Curated",
    ),
    MarketplaceAddon(
        id = "mediafusion.elfhosted",
        name = "MediaFusion | ElfHosted",
        version = "4.0.0",
        description = "Universal Stremio addon for P2P torrents, Debrid providers, live TV events and international catalogs.",
        logoUrl = "https://mediafusion.elfhosted.com/static/images/mediafusion_logo.png",
        manifestUrl = "https://mediafusion.elfhosted.com/manifest.json",
        configureUrl = "https://mediafusion.elfhosted.com/configure",
        stars = 858,
        categories = setOf(AddonMarketplaceCategory.Movies, AddonMarketplaceCategory.TvShows, AddonMarketplaceCategory.Torrents, AddonMarketplaceCategory.Debrid, AddonMarketplaceCategory.LiveTv),
        types = listOf("movie", "series", "tv"),
        resources = listOf("catalog", "stream", "meta"),
        configurable = true,
        configurationRequired = false,
        sourceLabel = "Curated",
    ),
    MarketplaceAddon(
        id = "org.stremio.tmdb",
        name = "The Movie Database Addon",
        version = "3.1.7",
        description = "Rich TMDB metadata, localized titles, trending movie/series catalogs, ratings, and posters.",
        logoUrl = "https://www.themoviedb.org/assets/2/v4/logos/v2/blue_square_2-d537fb228cf3ded904ef09b136fe3fec72548ebc1fea3fbbd1ad9e36364db38b.svg",
        manifestUrl = "https://tmdb.elfhosted.com/manifest.json",
        configureUrl = "https://tmdb.elfhosted.com/configure",
        stars = 501,
        categories = setOf(AddonMarketplaceCategory.Movies, AddonMarketplaceCategory.TvShows, AddonMarketplaceCategory.Metadata),
        types = listOf("movie", "series"),
        resources = listOf("catalog", "meta"),
        configurable = true,
        configurationRequired = false,
        sourceLabel = "Curated",
    ),
    MarketplaceAddon(
        id = "com.torrentsdb",
        name = "TorrentsDB",
        version = "1.0.0",
        description = "High-availability torrent & Debrid stream provider across movies, series, and anime.",
        logoUrl = null,
        manifestUrl = "https://torrentsdb.com/manifest.json",
        configureUrl = "https://torrentsdb.com/configure",
        stars = 409,
        categories = setOf(AddonMarketplaceCategory.Movies, AddonMarketplaceCategory.TvShows, AddonMarketplaceCategory.Torrents, AddonMarketplaceCategory.Anime),
        types = listOf("movie", "series", "anime"),
        resources = listOf("stream"),
        configurable = true,
        configurationRequired = false,
        sourceLabel = "Curated",
    ),
    MarketplaceAddon(
        id = "org.stremio.opensubtitlesv3",
        name = "OpenSubtitles v3",
        version = "1.0.0",
        description = "Official community OpenSubtitles v3 addon delivering multi-language subtitles automatically.",
        logoUrl = "https://opensubtitles-v3.strem.io/logo.png",
        manifestUrl = "https://opensubtitles-v3.strem.io/manifest.json",
        configureUrl = null,
        stars = 350,
        categories = setOf(AddonMarketplaceCategory.Subtitles, AddonMarketplaceCategory.Movies, AddonMarketplaceCategory.TvShows),
        types = listOf("movie", "series"),
        resources = listOf("subtitles"),
        configurable = false,
        configurationRequired = false,
        sourceLabel = "Curated",
    ),
    MarketplaceAddon(
        id = "io.wyzie.subs",
        name = "Wyzie Subs",
        version = "1.0.0",
        description = "Multi-source subtitle aggregator (OpenSubtitles, SubDL, SubSource, Podnapisi) with strong Spanish & Latin American coverage.",
        logoUrl = null,
        manifestUrl = "https://stremio.wyzie.io/manifest.json",
        configureUrl = "https://stremio.wyzie.io/configure",
        stars = 320,
        categories = setOf(AddonMarketplaceCategory.Subtitles, AddonMarketplaceCategory.Movies, AddonMarketplaceCategory.TvShows),
        types = listOf("movie", "series"),
        resources = listOf("subtitles"),
        configurable = true,
        configurationRequired = true,
        sourceLabel = "Curated",
    ),
    MarketplaceAddon(
        id = "aiometadata.elfhosted",
        name = "AIO Metadata",
        version = "1.0.0",
        description = "Unified metadata, catalogs, and ratings aggregator combining TMDB, TVDB, and AniList.",
        logoUrl = "https://aiometadata.elfhosted.com/logo.png",
        manifestUrl = "https://aiometadata.elfhosted.com/manifest.json",
        configureUrl = "https://aiometadata.elfhosted.com/configure",
        stars = 214,
        categories = setOf(AddonMarketplaceCategory.Metadata, AddonMarketplaceCategory.Movies, AddonMarketplaceCategory.TvShows),
        types = listOf("movie", "series"),
        resources = listOf("catalog", "meta"),
        configurable = true,
        configurationRequired = false,
        sourceLabel = "Curated",
    ),
    MarketplaceAddon(
        id = "mov.peerflix",
        name = "Peerflix",
        version = "1.0.0",
        description = "Fast P2P and Debrid stream indexer supporting multi-language movies and TV series.",
        logoUrl = "https://peerflix.mov/logo.png",
        manifestUrl = "https://peerflix.mov/manifest.json",
        configureUrl = "https://peerflix.mov/configure",
        stars = 199,
        categories = setOf(AddonMarketplaceCategory.Torrents, AddonMarketplaceCategory.Debrid, AddonMarketplaceCategory.Movies, AddonMarketplaceCategory.TvShows),
        types = listOf("movie", "series"),
        resources = listOf("stream"),
        configurable = true,
        configurationRequired = false,
        sourceLabel = "Curated",
    ),
    MarketplaceAddon(
        id = "community.anime.kitsu",
        name = "Anime Kitsu",
        version = "1.0.0",
        description = "Trending, seasonal, and searchable anime catalog powered by Kitsu metadata.",
        logoUrl = "https://anime-kitsu.strem.fun/logo.png",
        manifestUrl = "https://anime-kitsu.strem.fun/manifest.json",
        configureUrl = null,
        stars = 180,
        categories = setOf(AddonMarketplaceCategory.Anime, AddonMarketplaceCategory.Metadata),
        types = listOf("anime", "series", "movie"),
        resources = listOf("catalog", "meta"),
        configurable = false,
        configurationRequired = false,
        sourceLabel = "Curated",
    ),
    MarketplaceAddon(
        id = "io.wyzie.subs",
        name = "Wyzie Subs",
        version = "1.0.0",
        description = "Multi-source subtitle aggregator (OpenSubtitles, SubDL, SubSource, Podnapisi) with strong Spanish & Latin American coverage.",
        logoUrl = null,
        manifestUrl = "https://stremio.wyzie.io/manifest.json",
        configureUrl = "https://stremio.wyzie.io/configure",
        stars = 320,
        categories = setOf(AddonMarketplaceCategory.Subtitles, AddonMarketplaceCategory.Movies, AddonMarketplaceCategory.TvShows),
        types = listOf("movie", "series"),
        resources = listOf("subtitles"),
        configurable = true,
        configurationRequired = true,
        sourceLabel = "Curated",
    ),
)

internal object AddonMarketplaceRepository {
    private val log = Logger.withTag("AddonMarketplace")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _uiState = MutableStateFlow(
        AddonMarketplaceUiState(allItems = CuratedMarketplaceFallbackAddons),
    )
    val uiState: StateFlow<AddonMarketplaceUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null
    private var diskCacheChecked = false

    private fun seedFromDiskCacheIfNeeded() {
        if (diskCacheChecked) return
        diskCacheChecked = true
        val cachedItems = decodeMarketplaceCachePayload(loadAddonMarketplaceCache()) ?: return
        if (cachedItems.size > CuratedMarketplaceFallbackAddons.size) {
            _uiState.update { state ->
                if (state.hasLoadedRemote) {
                    state
                } else {
                    state.copy(allItems = cachedItems)
                }
            }
        }
    }

    fun ensureLoaded() {
        seedFromDiskCacheIfNeeded()
        val current = _uiState.value
        if (current.hasLoadedRemote || current.isLoading) return
        refresh(force = false)
    }

    fun selectTab(tab: AddonsPageTab) {
        _uiState.update { it.copy(activeTab = tab) }
        if (tab == AddonsPageTab.Marketplace) {
            ensureLoaded()
        }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun selectCategory(category: AddonMarketplaceCategory) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun setSort(sort: AddonMarketplaceSort) {
        _uiState.update { it.copy(sort = sort) }
    }

    private suspend fun fetchMarketplaceRegistryJson(
        url: String,
        forceRefresh: Boolean,
    ): String {
        val headers = buildMap {
            put("User-Agent", MARKETPLACE_BROWSER_USER_AGENT)
            put("Accept", "application/json, text/plain, */*")
            if (forceRefresh) {
                put("Cache-Control", "no-cache")
            }
        }
        return httpGetTextWithHeaders(url = url, headers = headers)
    }

    private suspend fun fetchCommunityPageWithFallback(
        page: Int,
        forceRefresh: Boolean,
        preferredBaseUrl: String? = null,
    ): Triple<ParsedStremioAddonsNetPage, String, String>? {
        val candidates = if (preferredBaseUrl != null) {
            listOf(preferredBaseUrl, STREMIO_ADDONS_NET_URL, STREMIO_ADDONS_NET_MIRROR_URL).distinct()
        } else {
            listOf(STREMIO_ADDONS_NET_URL, STREMIO_ADDONS_NET_MIRROR_URL)
        }
        for (baseUrl in candidates) {
            val url = "$baseUrl?page=$page&limit=$STREMIO_ADDONS_NET_PAGE_LIMIT"
            val result = runCatching {
                val payload = fetchMarketplaceRegistryJson(url = url, forceRefresh = forceRefresh)
                payload to parseStremioAddonsNetPage(payload)
            }
            val pair = result.getOrNull()
            if (pair != null && pair.second.items.isNotEmpty()) {
                return Triple(pair.second, baseUrl, pair.first)
            }
            result.exceptionOrNull()?.let { error ->
                log.w(error) { "Community addon registry request failed for $url" }
            }
        }
        return null
    }

    fun refresh(force: Boolean = true) {
        seedFromDiskCacheIfNeeded()
        if (!force && (_uiState.value.isLoading || _uiState.value.hasLoadedRemote)) return
        refreshJob?.cancel()
        refreshJob = scope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            try {
                var communityItems: List<MarketplaceAddon> = emptyList()
                val communityRawPages = mutableListOf<String>()
                var totalCommunityPages = 1
                var workingCommunityBaseUrl: String? = null
                var officialItems: List<MarketplaceAddon> = emptyList()
                var officialRawPayload: String? = null
                var anyRemoteSucceeded = false

                coroutineScope {
                    val page1Deferred = async {
                        fetchCommunityPageWithFallback(page = 1, forceRefresh = force)
                    }
                    val officialDeferred = async {
                        runCatching {
                            val payload = fetchMarketplaceRegistryJson(
                                url = OFFICIAL_STREMIO_COLLECTION_URL,
                                forceRefresh = force,
                            )
                            val parsed = parseOfficialStremioCollection(payload)
                            if (parsed.isEmpty()) null else payload to parsed
                        }.onFailure { error ->
                            log.w(error) { "Official Stremio collection registry request failed" }
                        }.getOrNull()
                    }

                    val page1 = page1Deferred.await()
                    if (page1 != null) {
                        anyRemoteSucceeded = true
                        communityItems = page1.first.items
                        totalCommunityPages = page1.first.totalPages.coerceIn(1, STREMIO_ADDONS_NET_MAX_PAGES)
                        workingCommunityBaseUrl = page1.second
                        communityRawPages += page1.third
                    }
                    val official = officialDeferred.await()
                    if (official != null) {
                        anyRemoteSucceeded = true
                        officialRawPayload = official.first
                        officialItems = official.second
                    }
                }

                if (anyRemoteSucceeded) {
                    val quickMerged = mergeMarketplaceAddons(
                        community = communityItems,
                        official = officialItems,
                        curated = CuratedMarketplaceFallbackAddons,
                    )
                    _uiState.update {
                        it.copy(
                            allItems = quickMerged,
                            hasLoadedRemote = true,
                            errorMessage = null,
                        )
                    }
                }

                if (totalCommunityPages > 1 && workingCommunityBaseUrl != null) {
                    val extraPages = coroutineScope {
                        (2..totalCommunityPages).map { page ->
                            async {
                                runCatching {
                                    val payload = fetchMarketplaceRegistryJson(
                                        url = "$workingCommunityBaseUrl?page=$page&limit=$STREMIO_ADDONS_NET_PAGE_LIMIT",
                                        forceRefresh = force,
                                    )
                                    val parsed = parseStremioAddonsNetPage(payload).items
                                    if (parsed.isEmpty()) null else payload to parsed
                                }.getOrNull()
                            }
                        }.awaitAll()
                    }
                    extraPages.filterNotNull().forEach { (rawPage, parsedItems) ->
                        communityRawPages += rawPage
                        communityItems = communityItems + parsedItems
                    }
                    val fullMerged = mergeMarketplaceAddons(
                        community = communityItems,
                        official = officialItems,
                        curated = CuratedMarketplaceFallbackAddons,
                    )
                    _uiState.update {
                        it.copy(
                            allItems = fullMerged,
                            hasLoadedRemote = true,
                            errorMessage = null,
                        )
                    }
                } else if (!anyRemoteSucceeded) {
                    val hasCachedItems = _uiState.value.allItems.size > CuratedMarketplaceFallbackAddons.size
                    _uiState.update {
                        it.copy(
                            errorMessage = if (hasCachedItems) {
                                "Couldn't reach online addon registries — showing cached catalog."
                            } else {
                                "Couldn't reach online addon registries — showing built-in essentials."
                            },
                        )
                    }
                }

                if (anyRemoteSucceeded) {
                    saveAddonMarketplaceCache(
                        encodeMarketplaceCachePayload(
                            CachedMarketplacePayload(
                                communityPages = communityRawPages,
                                officialPayload = officialRawPayload,
                            ),
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                log.w(error) { "Marketplace refresh failed" }
                _uiState.update {
                    it.copy(
                        errorMessage = error.message ?: "Failed to refresh addon marketplace",
                    )
                }
            } finally {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    suspend fun installMarketplaceAddon(item: MarketplaceAddon): AddAddonResult {
        val url = item.manifestUrl
        _uiState.update { it.copy(installingUrls = it.installingUrls + url) }
        return try {
            AddonRepository.addAddon(url)
        } finally {
            _uiState.update { it.copy(installingUrls = it.installingUrls - url) }
        }
    }
}

sealed interface AddonHealthStatus {
    data object Idle : AddonHealthStatus
    data object Checking : AddonHealthStatus
    data class Healthy(val latencyMs: Long) : AddonHealthStatus
    data class Failed(val message: String, val latencyMs: Long) : AddonHealthStatus
}

object AddonHealthRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _statuses = MutableStateFlow<Map<String, AddonHealthStatus>>(emptyMap())
    val statuses: StateFlow<Map<String, AddonHealthStatus>> = _statuses.asStateFlow()

    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    private var checkJob: Job? = null

    fun checkAll(addons: List<ManagedAddon>) {
        checkJob?.cancel()
        if (addons.isEmpty()) {
            _statuses.value = emptyMap()
            _isChecking.value = false
            return
        }
        checkJob = scope.launch {
            _isChecking.value = true
            _statuses.value = addons.associate { it.manifestUrl to AddonHealthStatus.Checking }
            try {
                coroutineScope {
                    addons.map { addon ->
                        async {
                            val start = TimeSource.Monotonic.markNow()
                            val result = runCatching { httpGetText(addon.manifestUrl) }
                            val elapsedMs = start.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L)
                            val status = result.fold(
                                onSuccess = { body ->
                                    if (body.trimStart().startsWith("{")) {
                                        AddonHealthStatus.Healthy(elapsedMs)
                                    } else {
                                        AddonHealthStatus.Failed("Invalid manifest", elapsedMs)
                                    }
                                },
                                onFailure = { error ->
                                    AddonHealthStatus.Failed(
                                        error.message ?: "Request failed",
                                        elapsedMs,
                                    )
                                },
                            )
                            _statuses.update { it + (addon.manifestUrl to status) }
                        }
                    }.awaitAll()
                }
            } finally {
                _isChecking.value = false
            }
        }
    }
}

private val clipboardUrlRegex = Regex(
    """((?:nuvio|stremio|https?)://[^\s"'<>]+/manifest\.json(?:\?[^\s"'<>]*)?)""",
    RegexOption.IGNORE_CASE,
)

private val clipboardWebStremioRegex = Regex(
    """(https?://(?:web\.stremio\.com|app\.strem\.io|staging\.strem\.io)/[^\s"'<>]+)""",
    RegexOption.IGNORE_CASE,
)

internal fun extractInstallableAddonManifestUrl(clipboardText: String?): String? {
    val raw = clipboardText?.trim()?.trim('"', '\'')?.takeIf { it.isNotEmpty() } ?: return null
    clipboardWebStremioRegex.find(raw)?.groupValues?.getOrNull(1)?.let { webUrl ->
        unwrapStremioWebAddonInstallUrl(webUrl)?.let { return it }
    }
    val match = clipboardUrlRegex.find(raw)?.groupValues?.get(1) ?: return null
    val normalized = when {
        match.startsWith("stremio://", ignoreCase = true) -> "https://" + match.substring("stremio://".length)
        match.startsWith("nuvio://", ignoreCase = true) -> "https://" + match.substring("nuvio://".length)
        else -> match
    }
    val encoded = normalized.encodeUnsafeHttpUrlCharacters()
    return encoded.takeIf {
        (it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)) &&
            !it.startsWith("https://stremio-addons.net/api/manifest.json", ignoreCase = true)
    }
}

private val backupJsonPretty = Json { prettyPrint = true; ignoreUnknownKeys = true }

internal fun exportInstalledAddonsJson(addons: List<ManagedAddon>): String {
    val root = buildJsonObject {
        put("version", 1)
        put(
            "addons",
            buildJsonArray {
                addons.forEach { addon ->
                    addJsonObject {
                        put("name", addon.displayTitle)
                        put("url", addon.manifestUrl)
                        put("enabled", addon.enabled)
                    }
                }
            },
        )
    }
    return backupJsonPretty.encodeToString(JsonObject.serializer(), root)
}

internal fun parseImportedAddonUrls(payload: String): List<String> {
    val trimmed = payload.trim()
    if (trimmed.isEmpty()) return emptyList()

    val collected = LinkedHashMap<String, String>()
    fun record(rawCandidate: String?) {
        val candidate = rawCandidate?.trim()?.trim('"', '\'', ',') ?: return
        if (candidate.isEmpty()) return
        val httpsCandidate = if (candidate.startsWith("stremio://", ignoreCase = true)) {
            "https://" + candidate.substring("stremio://".length)
        } else {
            candidate
        }
        if (!httpsCandidate.startsWith("https://", ignoreCase = true) &&
            !httpsCandidate.startsWith("http://", ignoreCase = true)
        ) {
            return
        }
        val finalUrl = if (httpsCandidate.substringBefore('?').endsWith("/manifest.json", ignoreCase = true)) {
            httpsCandidate
        } else {
            val base = httpsCandidate.substringBefore('?').trimEnd('/')
            val query = httpsCandidate.substringAfter('?', "")
            if (query.isEmpty()) "$base/manifest.json" else "$base/manifest.json?$query"
        }
        collected.putIfAbsent(canonicalMarketplaceUrlKey(finalUrl), finalUrl)
    }

    val parsedElement = runCatching { backupJsonPretty.parseToJsonElement(trimmed) }.getOrNull()
    when (parsedElement) {
        is JsonObject -> {
            val arr = parsedElement["addons"] as? JsonArray
            arr?.forEach { elem ->
                when (elem) {
                    is JsonPrimitive -> record(elem.contentOrNull)
                    is JsonObject -> record(elem.string("url") ?: elem.string("manifestUrl") ?: elem.string("transportUrl"))
                    else -> Unit
                }
            }
        }
        is JsonArray -> {
            parsedElement.forEach { elem ->
                when (elem) {
                    is JsonPrimitive -> record(elem.contentOrNull)
                    is JsonObject -> record(elem.string("url") ?: elem.string("manifestUrl") ?: elem.string("transportUrl"))
                    else -> Unit
                }
            }
        }
        else -> Unit
    }

    if (collected.isEmpty()) {
        trimmed.split(Regex("""[\r\n,]+""")).forEach { line ->
            val extracted = extractInstallableAddonManifestUrl(line) ?: line.trim()
            record(extracted)
        }
    }

    return collected.values.toList()
}
