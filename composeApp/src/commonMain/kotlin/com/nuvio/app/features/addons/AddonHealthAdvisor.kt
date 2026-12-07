package com.nuvio.app.features.addons

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class AdvisorHealthStatus {
    Optimized,
    CanBeImproved,
    ActionRecommended,
}

enum class AdvisorSeverity(val weight: Int, val sortRank: Int) {
    ActionRequired(weight = 25, sortRank = 0),
    Recommended(weight = 18, sortRank = 1),
    Optimize(weight = 10, sortRank = 2),
    Tip(weight = 5, sortRank = 3),
}

enum class AdvisorCategory {
    Redundancy,
    Order,
    Duplicate,
    Search,
    Performance,
    Coverage,
}

sealed interface AdvisorAction {
    val label: String

    data class DisableAddon(
        val manifestUrl: String,
        val addonName: String,
        override val label: String,
    ) : AdvisorAction

    data class RemoveAddon(
        val manifestUrl: String,
        val addonName: String,
        override val label: String,
    ) : AdvisorAction

    data class MoveAddonAbove(
        val sourceManifestUrl: String,
        val targetManifestUrl: String,
        val sourceName: String,
        val targetName: String,
        override val label: String,
    ) : AdvisorAction

    data class MoveAddonBelow(
        val sourceManifestUrl: String,
        val targetManifestUrl: String,
        val sourceName: String,
        val targetName: String,
        override val label: String,
    ) : AdvisorAction

    data class OpenMarketplace(
        val category: AddonMarketplaceCategory,
        override val label: String,
    ) : AdvisorAction
}

data class AddonAdvisorSuggestion(
    val id: String,
    val title: String,
    val message: String,
    val badgeText: String,
    val category: AdvisorCategory,
    val severity: AdvisorSeverity,
    val primaryAddonName: String? = null,
    val secondaryAddonName: String? = null,
    val primaryAction: AdvisorAction? = null,
    val secondaryAction: AdvisorAction? = null,
    val tertiaryAction: AdvisorAction? = null,
)

data class AddonCoverageSummary(
    val hasMetadata: Boolean,
    val hasSearch: Boolean,
    val hasStreams: Boolean,
    val hasSubtitles: Boolean,
    val activeAddonCount: Int,
    val pendingManifestCount: Int,
)

data class AddonAdvisorReport(
    val status: AdvisorHealthStatus,
    val healthScore: Int,
    val suggestions: List<AddonAdvisorSuggestion>,
    val dismissedCount: Int,
    val coverage: AddonCoverageSummary,
)

internal enum class MetadataProviderTier(val rank: Int) {
    None(0),
    Specialty(1),
    Baseline(2),
    Enhanced(3),
    RichAggregator(4),
}

private data class IndexedAddonProfile(
    val listIndex: Int,
    val addon: ManagedAddon,
    val manifest: AddonManifest,
    val displayName: String,
    val shortName: String,
    val normalizedId: String,
    val normalizedEndpointKey: String,
    val metaTypes: Set<String>,
    val metaIdPrefixes: Set<String>,
    val searchTypes: Set<String>,
    val searchCatalogs: List<AddonCatalog>,
    val hasStreams: Boolean,
    val hasSubtitles: Boolean,
    val isCinemeta: Boolean,
    val metadataTier: MetadataProviderTier,
    val isAioStreams: Boolean,
    val matchedScraperKey: String?,
    val isHeavyStreamScraper: Boolean,
) {
    val coversMovieMeta: Boolean get() = "movie" in metaTypes
    val coversSeriesMeta: Boolean get() = "series" in metaTypes
    val coversCoreMeta: Boolean get() = coversMovieMeta && coversSeriesMeta
    val coversAnyCoreMeta: Boolean get() = coversMovieMeta || coversSeriesMeta

    val coversMovieSearch: Boolean get() = "movie" in searchTypes
    val coversSeriesSearch: Boolean get() = "series" in searchTypes
    val coversCoreSearch: Boolean get() = coversMovieSearch && coversSeriesSearch
}

object AddonAdvisorDismissalStore {
    private val _dismissedIds = MutableStateFlow<Set<String>>(emptySet())
    val dismissedIds: StateFlow<Set<String>> = _dismissedIds.asStateFlow()

    fun dismiss(suggestionId: String) {
        _dismissedIds.update { it + suggestionId }
    }

    fun resetAll() {
        _dismissedIds.value = emptySet()
    }
}

object AddonHealthAdvisor {

    private val knownScraperTokens = listOf(
        "torrentio" to "Torrentio",
        "comet" to "Comet",
        "mediafusion" to "MediaFusion",
        "jackettio" to "Jackettio",
        "knightcrawler" to "KnightCrawler",
        "annatar" to "Annatar",
        "stremthru" to "StremThru",
        "torbox" to "TorBox",
        "orion" to "Orion",
        "zilean" to "Zilean",
        "peerflix" to "Peerflix",
        "piratebay" to "ThePirateBay+",
        "tpb" to "ThePirateBay+",
        "yts" to "YTS",
        "nyaa" to "Nyaa",
        "1337x" to "1337x",
        "debridio" to "Debridio",
        "sootio" to "Sootio",
    )

    private val richAggregatorKeywords = listOf(
        "aiometadata",
        "aio-metadata",
        "aio metadata",
        "omni-meta",
        "metahub",
    )

    private val enhancedMetadataKeywords = listOf(
        "tmdb",
        "themoviedb",
        "the movie database",
        "rpdb",
        "ratingposterdb",
        "tvdb",
        "thetvdb",
        "cinemeta-plus",
        "cinemeta+",
        "mdblist",
        "trakt",
        "omdb",
        "simkl",
    )

    private val specialtyMetadataKeywords = listOf(
        "kitsu",
        "myanimelist",
        "anilist",
        "mal-",
        "anime",
        "iptv",
        "usa tv",
        "live tv",
    )

    fun analyze(
        addons: List<ManagedAddon>,
        dismissedIds: Set<String> = emptySet(),
        hasBuiltInStreamSource: Boolean = false,
    ): AddonAdvisorReport {
        val pendingCount = addons.count { it.enabled && it.manifest == null && it.isRefreshing }
        val activeProfiles = addons.mapIndexedNotNull { index, addon ->
            val manifest = addon.manifest ?: return@mapIndexedNotNull null
            if (!addon.enabled) return@mapIndexedNotNull null
            profileAddon(index, addon, manifest)
        }

        val coverage = AddonCoverageSummary(
            hasMetadata = activeProfiles.any { it.coversAnyCoreMeta },
            hasSearch = activeProfiles.any { it.searchTypes.isNotEmpty() },
            hasStreams = hasBuiltInStreamSource || activeProfiles.any { it.hasStreams },
            hasSubtitles = activeProfiles.any { it.hasSubtitles },
            activeAddonCount = activeProfiles.size,
            pendingManifestCount = pendingCount,
        )

        if (activeProfiles.isEmpty()) {
            return AddonAdvisorReport(
                status = AdvisorHealthStatus.Optimized,
                healthScore = 100,
                suggestions = emptyList(),
                dismissedCount = 0,
                coverage = coverage,
            )
        }

        val rawSuggestions = mutableListOf<AddonAdvisorSuggestion>()

        // 0. Detect addons explicitly marked configurationRequired (blank template manifests doing nothing).
        detectUnconfiguredAddons(
            addons = addons,
            profiles = activeProfiles,
            out = rawSuggestions,
        )

        // 1. Detect duplicate addon installations (same manifest ID or same normalized base endpoint).
        val duplicateUrls = detectDuplicateAddons(
            addons = addons,
            profiles = activeProfiles,
            out = rawSuggestions,
        )
        val uniqueProfiles = activeProfiles.filterNot { it.addon.manifestUrl in duplicateUrls }

        // 2. Detect redundant baseline metadata/search providers (e.g., Cinemeta superseded by TMDB / AIOMetadata).
        val redundantPairs = detectRedundantMetadataProviders(
            addons = addons,
            profiles = uniqueProfiles,
            out = rawSuggestions,
        )

        // 3. Detect suboptimal metadata priority order (lower-tier metadata provider placed above a richer one).
        detectMetadataPriorityOrder(
            profiles = uniqueProfiles,
            out = rawSuggestions,
        )

        // 4. Detect search clutter (3+ search providers for the same core type) & duplicate catalog collisions.
        detectSearchAndCatalogClutter(
            addons = addons,
            profiles = uniqueProfiles,
            redundantBaselineUrls = redundantPairs.map { it.first }.toSet(),
            out = rawSuggestions,
        )

        // 5. Detect overlapping stream scrapers (e.g. AIOStreams + standalone scrapers, or 4+ active scrapers).
        detectOverlappingStreamScrapers(
            addons = addons,
            profiles = uniqueProfiles,
            out = rawSuggestions,
        )

        // 6. Detect missing essential coverage (only once enabled manifests have finished loading).
        if (pendingCount == 0) {
            detectMissingEssentialCoverage(
                coverage = coverage,
                out = rawSuggestions,
            )
        }

        val orderedAll = rawSuggestions
            .distinctBy { it.id }
            .sortedWith(
                compareBy<AddonAdvisorSuggestion> { it.severity.sortRank }
                    .thenBy { it.category.ordinal }
                    .thenBy { it.id },
            )

        val visibleSuggestions = orderedAll.filterNot { it.id in dismissedIds }
        val dismissedActiveCount = orderedAll.size - visibleSuggestions.size

        val healthScore = (100 - visibleSuggestions.sumOf { it.severity.weight }).coerceIn(0, 100)
        val status = when {
            visibleSuggestions.any {
                it.severity == AdvisorSeverity.ActionRequired || it.severity == AdvisorSeverity.Recommended
            } -> AdvisorHealthStatus.ActionRecommended
            visibleSuggestions.isNotEmpty() -> AdvisorHealthStatus.CanBeImproved
            else -> AdvisorHealthStatus.Optimized
        }

        return AddonAdvisorReport(
            status = status,
            healthScore = healthScore,
            suggestions = visibleSuggestions,
            dismissedCount = dismissedActiveCount,
            coverage = coverage,
        )
    }

    /**
     * Safety guard: returns true only when disabling or removing [targetManifestUrl] will NOT
     * leave the user without an active metadata provider for movies or series they currently have covered.
     */
    fun canSafelyDeactivate(
        addons: List<ManagedAddon>,
        targetManifestUrl: String,
    ): Boolean {
        val activeProfiles = addons.mapIndexedNotNull { index, addon ->
            val manifest = addon.manifest ?: return@mapIndexedNotNull null
            if (!addon.enabled) return@mapIndexedNotNull null
            profileAddon(index, addon, manifest)
        }
        val target = activeProfiles.firstOrNull { it.addon.manifestUrl == targetManifestUrl } ?: return true
        if (!target.coversAnyCoreMeta) return true

        val remaining = activeProfiles.filterNot { it.addon.manifestUrl == targetManifestUrl }
        val needsMovie = target.coversMovieMeta
        val needsSeries = target.coversSeriesMeta

        val movieCovered = !needsMovie || remaining.any { it.coversMovieMeta }
        val seriesCovered = !needsSeries || remaining.any { it.coversSeriesMeta }
        return movieCovered && seriesCovered
    }

    private fun detectUnconfiguredAddons(
        addons: List<ManagedAddon>,
        profiles: List<IndexedAddonProfile>,
        out: MutableList<AddonAdvisorSuggestion>,
    ) {
        profiles.filter { it.manifest.behaviorHints.configurationRequired }.forEach { profile ->
            val canDeactivate = canSafelyDeactivate(addons, profile.addon.manifestUrl)
            out += AddonAdvisorSuggestion(
                id = "config-required:${profile.addon.manifestUrl}",
                title = "${profile.shortName} requires configuration",
                message = "${profile.displayName} is installed with its blank template URL (configurationRequired=true) and won't return results until configured or removed.",
                badgeText = "Setup Required",
                category = AdvisorCategory.Coverage,
                severity = AdvisorSeverity.ActionRequired,
                primaryAddonName = profile.displayName,
                primaryAction = if (canDeactivate) {
                    AdvisorAction.RemoveAddon(
                        manifestUrl = profile.addon.manifestUrl,
                        addonName = profile.displayName,
                        label = "Remove",
                    )
                } else {
                    null
                },
                secondaryAction = if (canDeactivate) {
                    AdvisorAction.DisableAddon(
                        manifestUrl = profile.addon.manifestUrl,
                        addonName = profile.displayName,
                        label = "Disable",
                    )
                } else {
                    null
                },
            )
        }
    }

    private fun detectDuplicateAddons(
        addons: List<ManagedAddon>,
        profiles: List<IndexedAddonProfile>,
        out: MutableList<AddonAdvisorSuggestion>,
    ): Set<String> {
        val duplicateUrls = mutableSetOf<String>()

        // Group by normalized manifest ID when present.
        val byId = profiles
            .filter { it.normalizedId.isNotBlank() }
            .groupBy { it.normalizedId }

        for ((_, group) in byId) {
            if (group.size < 2) continue
            val keeper = group.first()
            val extras = group.drop(1)
            extras.forEach { duplicateUrls += it.addon.manifestUrl }
            val removableExtra = extras.last()
            val canDeactivate = canSafelyDeactivate(addons, removableExtra.addon.manifestUrl)
            out += AddonAdvisorSuggestion(
                id = "duplicate-id:${keeper.normalizedId}",
                title = "Duplicate ${keeper.displayName} installed",
                message = "${keeper.displayName} is enabled ${group.size} times. Duplicate installations fire redundant network requests and repeat results across search and streams.",
                badgeText = "Duplicate",
                category = AdvisorCategory.Duplicate,
                severity = AdvisorSeverity.ActionRequired,
                primaryAddonName = keeper.displayName,
                primaryAction = if (canDeactivate) {
                    AdvisorAction.RemoveAddon(
                        manifestUrl = removableExtra.addon.manifestUrl,
                        addonName = removableExtra.displayName,
                        label = "Remove Duplicate",
                    )
                } else {
                    null
                },
                secondaryAction = if (canDeactivate) {
                    AdvisorAction.DisableAddon(
                        manifestUrl = removableExtra.addon.manifestUrl,
                        addonName = removableExtra.displayName,
                        label = "Disable Extra",
                    )
                } else {
                    null
                },
            )
        }

        // Also catch same normalized base endpoint (scheme/query variants) even if IDs differ slightly.
        val remaining = profiles.filterNot { it.addon.manifestUrl in duplicateUrls }
        val byEndpoint = remaining
            .filter { it.normalizedEndpointKey.isNotBlank() }
            .groupBy { it.normalizedEndpointKey }

        for ((endpointKey, group) in byEndpoint) {
            if (group.size < 2) continue
            val keeper = group.first()
            val extras = group.drop(1)
            extras.forEach { duplicateUrls += it.addon.manifestUrl }
            val removableExtra = extras.last()
            val canDeactivate = canSafelyDeactivate(addons, removableExtra.addon.manifestUrl)
            out += AddonAdvisorSuggestion(
                id = "duplicate-url:$endpointKey",
                title = "Same addon endpoint added twice",
                message = "${keeper.displayName} and ${removableExtra.displayName} point to the same addon server. Keeping both causes duplicate lookups.",
                badgeText = "Duplicate",
                category = AdvisorCategory.Duplicate,
                severity = AdvisorSeverity.ActionRequired,
                primaryAddonName = keeper.displayName,
                secondaryAddonName = removableExtra.displayName,
                primaryAction = if (canDeactivate) {
                    AdvisorAction.RemoveAddon(
                        manifestUrl = removableExtra.addon.manifestUrl,
                        addonName = removableExtra.displayName,
                        label = "Remove Duplicate",
                    )
                } else {
                    null
                },
                secondaryAction = if (canDeactivate) {
                    AdvisorAction.DisableAddon(
                        manifestUrl = removableExtra.addon.manifestUrl,
                        addonName = removableExtra.displayName,
                        label = "Disable Extra",
                    )
                } else {
                    null
                },
            )
        }

        return duplicateUrls
    }

    private fun detectRedundantMetadataProviders(
        addons: List<ManagedAddon>,
        profiles: List<IndexedAddonProfile>,
        out: MutableList<AddonAdvisorSuggestion>,
    ): List<Pair<String, String>> {
        val coreMetaProviders = profiles.filter { it.coversCoreMeta }
        if (coreMetaProviders.size < 2) return emptyList()

        val redundantPairs = mutableListOf<Pair<String, String>>()

        for (candidate in coreMetaProviders) {
            // Only suggest retiring baseline providers (like Cinemeta) or lower-tier providers
            // when a strictly richer provider covers both core metadata AND core search.
            if (candidate.metadataTier > MetadataProviderTier.Baseline) continue
            if (!canSafelyDeactivate(addons, candidate.addon.manifestUrl)) continue

            val betterReplacement = coreMetaProviders
                .filter { other ->
                    other.addon.manifestUrl != candidate.addon.manifestUrl &&
                        other.metadataTier.rank > candidate.metadataTier.rank &&
                        other.coversCoreMeta &&
                        (!candidate.coversCoreSearch || other.coversCoreSearch)
                }
                .maxWithOrNull(
                    compareBy<IndexedAddonProfile> { it.metadataTier.rank }
                        .thenBy { it.coversCoreSearch }
                        .thenBy { -it.listIndex },
                )
                ?: continue

            redundantPairs += candidate.addon.manifestUrl to betterReplacement.addon.manifestUrl

            val coversSearchToo = candidate.coversCoreSearch && betterReplacement.coversCoreSearch
            val title = if (candidate.isCinemeta) {
                "You don't need ${candidate.shortName}"
            } else {
                "${candidate.shortName} is redundant"
            }
            val message = if (coversSearchToo) {
                "${betterReplacement.displayName} already provides richer search & metadata for Movies and Series. Keeping ${candidate.displayName} active adds duplicate search rows and slower lookups."
            } else {
                "${betterReplacement.displayName} already provides richer metadata for Movies and Series. Keeping ${candidate.displayName} active adds extra metadata overhead."
            }

            val isOrderedAboveBetter = candidate.listIndex < betterReplacement.listIndex
            out += AddonAdvisorSuggestion(
                id = "redundant-meta:${candidate.addon.manifestUrl}->${betterReplacement.addon.manifestUrl}",
                title = title,
                message = message,
                badgeText = "Redundant",
                category = AdvisorCategory.Redundancy,
                severity = AdvisorSeverity.Recommended,
                primaryAddonName = betterReplacement.displayName,
                secondaryAddonName = candidate.displayName,
                primaryAction = AdvisorAction.DisableAddon(
                    manifestUrl = candidate.addon.manifestUrl,
                    addonName = candidate.displayName,
                    label = "Disable ${candidate.shortName}",
                ),
                secondaryAction = AdvisorAction.RemoveAddon(
                    manifestUrl = candidate.addon.manifestUrl,
                    addonName = candidate.displayName,
                    label = "Remove",
                ),
                tertiaryAction = if (isOrderedAboveBetter) {
                    AdvisorAction.MoveAddonBelow(
                        sourceManifestUrl = candidate.addon.manifestUrl,
                        targetManifestUrl = betterReplacement.addon.manifestUrl,
                        sourceName = candidate.displayName,
                        targetName = betterReplacement.displayName,
                        label = "Keep Below",
                    )
                } else {
                    null
                },
            )
        }

        return redundantPairs
    }

    private fun detectMetadataPriorityOrder(
        profiles: List<IndexedAddonProfile>,
        out: MutableList<AddonAdvisorSuggestion>,
    ) {
        val coreMetaProviders = profiles.filter { it.coversCoreMeta && it.metadataTier.rank >= MetadataProviderTier.Baseline.rank }
        if (coreMetaProviders.size < 2) return

        // Find the best-tier core metadata provider; if any lower-tier core metadata provider sits above it,
        // recommend moving the richer provider above the highest misplaced lower-tier provider.
        val highestTierRank = coreMetaProviders.maxOf { it.metadataTier.rank }
        val topTierProvider = coreMetaProviders
            .filter { it.metadataTier.rank == highestTierRank }
            .minByOrNull { it.listIndex }
            ?: return

        val highestLowerAbove = coreMetaProviders
            .filter { other ->
                other.metadataTier.rank < topTierProvider.metadataTier.rank &&
                    other.listIndex < topTierProvider.listIndex
            }
            .minByOrNull { it.listIndex }
            ?: return

        out += AddonAdvisorSuggestion(
            id = "meta-order:${topTierProvider.addon.manifestUrl}->${highestLowerAbove.addon.manifestUrl}",
            title = "Prioritize ${topTierProvider.shortName} over ${highestLowerAbove.shortName}",
            message = "Nuvio resolves metadata from top to bottom. Moving ${topTierProvider.displayName} above ${highestLowerAbove.displayName} ensures richer artwork, ratings, and details load first.",
            badgeText = "Order",
            category = AdvisorCategory.Order,
            severity = AdvisorSeverity.Optimize,
            primaryAddonName = topTierProvider.displayName,
            secondaryAddonName = highestLowerAbove.displayName,
            primaryAction = AdvisorAction.MoveAddonAbove(
                sourceManifestUrl = topTierProvider.addon.manifestUrl,
                targetManifestUrl = highestLowerAbove.addon.manifestUrl,
                sourceName = topTierProvider.displayName,
                targetName = highestLowerAbove.displayName,
                label = "Move ${topTierProvider.shortName} Up",
            ),
        )
    }

    private fun detectSearchAndCatalogClutter(
        addons: List<ManagedAddon>,
        profiles: List<IndexedAddonProfile>,
        redundantBaselineUrls: Set<String>,
        out: MutableList<AddonAdvisorSuggestion>,
    ) {
        val movieSearchers = profiles.filter { it.coversMovieSearch }
        val seriesSearchers = profiles.filter { it.coversSeriesSearch }

        val clutteredTypes = buildList {
            if (movieSearchers.size >= 3) add("Movies")
            if (seriesSearchers.size >= 3) add("Series")
        }

        if (clutteredTypes.isNotEmpty()) {
            val allCluttered = (movieSearchers + seriesSearchers).distinctBy { it.addon.manifestUrl }
            val namesPreview = formatNameList(allCluttered.map { it.shortName })
            val typeSummary = clutteredTypes.joinToString(" & ")

            // Pick a safe lowest-tier extra search provider to offer a 1-click cleanup if one isn't already flagged.
            val candidateToTrim = allCluttered
                .filterNot { it.addon.manifestUrl in redundantBaselineUrls }
                .sortedWith(
                    compareBy<IndexedAddonProfile> { it.metadataTier.rank }
                        .thenByDescending { it.listIndex },
                )
                .firstOrNull { candidate ->
                    !candidate.hasStreams &&
                        !candidate.hasSubtitles &&
                        canSafelyDeactivate(addons, candidate.addon.manifestUrl)
                }

            out += AddonAdvisorSuggestion(
                id = "search-clutter:${clutteredTypes.joinToString(",").lowercase()}",
                title = "${allCluttered.size} overlapping search providers",
                message = "$namesPreview all register search catalogs for $typeSummary. Every search queries all of them and stacks duplicate result rows.",
                badgeText = "Search",
                category = AdvisorCategory.Search,
                severity = AdvisorSeverity.Optimize,
                primaryAction = candidateToTrim?.let { trim ->
                    AdvisorAction.DisableAddon(
                        manifestUrl = trim.addon.manifestUrl,
                        addonName = trim.displayName,
                        label = "Disable ${trim.shortName}",
                    )
                },
            )
        }

        // Detect identical catalog IDs or exact duplicate catalog names across distinct non-redundant addons.
        val nonRedundantProfiles = profiles.filterNot { it.addon.manifestUrl in redundantBaselineUrls }
        val catalogsByExactId = linkedMapOf<Pair<String, String>, MutableList<Pair<IndexedAddonProfile, AddonCatalog>>>()
        for (profile in nonRedundantProfiles) {
            val seenInAddon = mutableSetOf<Pair<String, String>>()
            for (catalog in profile.manifest.catalogs) {
                val key = catalog.type.trim().lowercase() to catalog.id.trim().lowercase()
                if (key.second.isBlank() || !seenInAddon.add(key)) continue
                catalogsByExactId.getOrPut(key) { mutableListOf() }.add(profile to catalog)
            }
        }

        val duplicateCatalogCollisions = catalogsByExactId.entries
            .filter { (_, entries) -> entries.size >= 2 }
            .take(3)

        if (duplicateCatalogCollisions.isNotEmpty() && clutteredTypes.isEmpty()) {
            val sampleNames = duplicateCatalogCollisions
                .map { (_, entries) -> entries.first().second.name.ifBlank { entries.first().second.id } }
                .distinct()
            val involvedAddons = duplicateCatalogCollisions
                .flatMap { (_, entries) -> entries.map { it.first.shortName } }
                .distinct()

            out += AddonAdvisorSuggestion(
                id = "duplicate-catalogs:${duplicateCatalogCollisions.joinToString(",") { "${it.key.first}:${it.key.second}" }}",
                title = "Duplicate catalog rows detected",
                message = "${formatNameList(involvedAddons)} expose identical catalogs (${formatNameList(sampleNames)}). This can create repeated shelves on Home and Discover.",
                badgeText = "Catalogs",
                category = AdvisorCategory.Search,
                severity = AdvisorSeverity.Tip,
            )
        }
    }

    private fun detectOverlappingStreamScrapers(
        addons: List<ManagedAddon>,
        profiles: List<IndexedAddonProfile>,
        out: MutableList<AddonAdvisorSuggestion>,
    ) {
        val streamAddons = profiles.filter { it.hasStreams }
        if (streamAddons.size < 2) return

        val aioStreams = streamAddons.firstOrNull { it.isAioStreams }
        val standaloneScrapers = streamAddons.filter { !it.isAioStreams && it.matchedScraperKey != null }

        if (aioStreams != null && standaloneScrapers.isNotEmpty()) {
            val aioText = "${aioStreams.manifest.name} ${aioStreams.manifest.description}".lowercase()
            val explicitlyWrapped = standaloneScrapers.filter { scraper ->
                val token = scraper.matchedScraperKey ?: return@filter false
                aioText.contains(token)
            }
            val overlapped = explicitlyWrapped.ifEmpty {
                if (standaloneScrapers.size >= 2) standaloneScrapers else emptyList()
            }

            if (overlapped.isNotEmpty()) {
                val names = formatNameList(overlapped.map { it.shortName })
                val singleRemovable = overlapped.singleOrNull()?.takeIf {
                    canSafelyDeactivate(addons, it.addon.manifestUrl)
                }
                val isExplicit = explicitlyWrapped.isNotEmpty()
                out += AddonAdvisorSuggestion(
                    id = "aio-stream-overlap:${aioStreams.addon.manifestUrl}:${overlapped.joinToString(",") { it.normalizedId }}",
                    title = "Overlapping stream scrapers with ${aioStreams.shortName}",
                    message = if (isExplicit) {
                        "${aioStreams.displayName} appears to already wrap $names. Disabling the standalone copy prevents duplicate stream links and speeds up loading."
                    } else {
                        "${aioStreams.displayName} is active alongside $names. If you already enabled those inside ${aioStreams.shortName}, disabling the standalone copies speeds up stream loading."
                    },
                    badgeText = "Performance",
                    category = AdvisorCategory.Performance,
                    severity = if (isExplicit) AdvisorSeverity.Optimize else AdvisorSeverity.Tip,
                    primaryAddonName = aioStreams.displayName,
                    secondaryAddonName = overlapped.first().displayName,
                    primaryAction = singleRemovable?.let { standalone ->
                        AdvisorAction.DisableAddon(
                            manifestUrl = standalone.addon.manifestUrl,
                            addonName = standalone.displayName,
                            label = "Disable ${standalone.shortName}",
                        )
                    },
                )
            }
        }

        val heavyScrapers = streamAddons.filter { it.isHeavyStreamScraper || it.matchedScraperKey != null }
        val effectiveScraperCount = maxOf(heavyScrapers.size, streamAddons.size)
        if (effectiveScraperCount >= 4) {
            out += AddonAdvisorSuggestion(
                id = "heavy-stream-stack:$effectiveScraperCount",
                title = "$effectiveScraperCount stream providers active at once",
                message = "Querying $effectiveScraperCount stream scrapers on every title can slow down stream discovery. Keeping your top 2–3 fastest scrapers enabled usually feels snappier.",
                badgeText = "Tip",
                category = AdvisorCategory.Performance,
                severity = AdvisorSeverity.Tip,
            )
        }
    }

    private fun detectMissingEssentialCoverage(
        coverage: AddonCoverageSummary,
        out: MutableList<AddonAdvisorSuggestion>,
    ) {
        if (!coverage.hasMetadata) {
            out += AddonAdvisorSuggestion(
                id = "missing-metadata",
                title = "No metadata provider active",
                message = "None of your enabled addons provide Movie or Series metadata. Install a metadata addon like TMDB or Cinemeta so titles, episodes, and search work reliably.",
                badgeText = "Missing",
                category = AdvisorCategory.Coverage,
                severity = AdvisorSeverity.ActionRequired,
                primaryAction = AdvisorAction.OpenMarketplace(
                    category = AddonMarketplaceCategory.Metadata,
                    label = "Browse Metadata",
                ),
            )
        }

        if (!coverage.hasStreams) {
            out += AddonAdvisorSuggestion(
                id = "missing-streams",
                title = "No stream provider installed",
                message = "You have metadata/catalogs active, but no enabled stream addon. Install a stream provider from the Marketplace to play movies and shows.",
                badgeText = "Missing",
                category = AdvisorCategory.Coverage,
                severity = AdvisorSeverity.Recommended,
                primaryAction = AdvisorAction.OpenMarketplace(
                    category = AddonMarketplaceCategory.TopRated,
                    label = "Browse Streams",
                ),
            )
        }

        if (!coverage.hasSubtitles) {
            out += AddonAdvisorSuggestion(
                id = "missing-subtitles",
                title = "No subtitle addon installed",
                message = "Adding a subtitle provider like OpenSubtitles v3 gives you instant multi-language subtitles when streams don't include embedded tracks.",
                badgeText = "Tip",
                category = AdvisorCategory.Coverage,
                severity = AdvisorSeverity.Tip,
                primaryAction = AdvisorAction.OpenMarketplace(
                    category = AddonMarketplaceCategory.Subtitles,
                    label = "Browse Subtitles",
                ),
            )
        }
    }

    private fun profileAddon(
        index: Int,
        addon: ManagedAddon,
        manifest: AddonManifest,
    ): IndexedAddonProfile {
        val displayName = addon.userSetName?.takeIf { it.isNotBlank() && it != manifest.name }
            ?: manifest.name.ifBlank { addon.manifestUrl }
        val shortName = shortenAddonName(displayName)
        val normalizedId = manifest.id.trim().lowercase()
        val combinedText = "$normalizedId ${manifest.name} ${manifest.description} ${addon.manifestUrl}".lowercase()

        val metaResources = manifest.resources.filter { it.name.equals("meta", ignoreCase = true) }
        val metaTypes = metaResources
            .flatMap { resource -> resource.types.ifEmpty { manifest.types } }
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()
        val metaIdPrefixes = metaResources
            .flatMap { resource -> resource.idPrefixes.ifEmpty { manifest.idPrefixes } }
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()

        val searchCatalogs = manifest.catalogs.filter { catalog ->
            catalog.extra.any { it.name.equals("search", ignoreCase = true) } &&
                catalog.extra.none { it.isRequired && !it.name.equals("search", ignoreCase = true) }
        }
        val searchTypes = searchCatalogs
            .map { it.type.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()

        val hasStreams = manifest.resources.any { it.name.equals("stream", ignoreCase = true) }
        val hasSubtitles = manifest.resources.any { it.name.equals("subtitles", ignoreCase = true) }

        val isCinemeta = normalizedId == "com.linvo.cinemeta" ||
            normalizedId.contains("cinemeta") && !combinedText.contains("cinemeta-plus") && !combinedText.contains("cinemeta+") ||
            addon.manifestUrl.contains("v3-cinemeta.strem.io", ignoreCase = true)

        val metadataTier = classifyMetadataTier(
            isCinemeta = isCinemeta,
            metaTypes = metaTypes,
            metaIdPrefixes = metaIdPrefixes,
            searchTypes = searchTypes,
            combinedText = combinedText,
            manifest = manifest,
        )

        val isAioStreams = hasStreams && (
            normalizedId.contains("aiostreams") ||
                normalizedId.contains("aio-streams") ||
                manifest.name.contains("aiostreams", ignoreCase = true) ||
                manifest.name.contains("aio streams", ignoreCase = true) ||
                addon.manifestUrl.contains("aiostreams", ignoreCase = true)
            )

        val matchedScraperKey = if (hasStreams && !isAioStreams) {
            knownScraperTokens.firstOrNull { (token, _) ->
                normalizedId.contains(token) ||
                    manifest.name.contains(token, ignoreCase = true) ||
                    addon.manifestUrl.contains(token, ignoreCase = true)
            }?.first
        } else {
            null
        }

        val isHeavyStreamScraper = hasStreams && (
            manifest.behaviorHints.p2p ||
                matchedScraperKey != null ||
                combinedText.contains("torrent") ||
                combinedText.contains("debrid") ||
                combinedText.contains("magnet")
            )

        return IndexedAddonProfile(
            listIndex = index,
            addon = addon,
            manifest = manifest,
            displayName = displayName,
            shortName = shortName,
            normalizedId = normalizedId,
            normalizedEndpointKey = normalizeEndpointKey(addon.manifestUrl),
            metaTypes = metaTypes,
            metaIdPrefixes = metaIdPrefixes,
            searchTypes = searchTypes,
            searchCatalogs = searchCatalogs,
            hasStreams = hasStreams,
            hasSubtitles = hasSubtitles,
            isCinemeta = isCinemeta,
            metadataTier = metadataTier,
            isAioStreams = isAioStreams,
            matchedScraperKey = matchedScraperKey,
            isHeavyStreamScraper = isHeavyStreamScraper,
        )
    }

    private fun classifyMetadataTier(
        isCinemeta: Boolean,
        metaTypes: Set<String>,
        metaIdPrefixes: Set<String>,
        searchTypes: Set<String>,
        combinedText: String,
        manifest: AddonManifest,
    ): MetadataProviderTier {
        if (metaTypes.isEmpty()) return MetadataProviderTier.None

        val coversCore = "movie" in metaTypes && "series" in metaTypes
        if (!coversCore) return MetadataProviderTier.Specialty

        if (isCinemeta) return MetadataProviderTier.Baseline

        if (richAggregatorKeywords.any { combinedText.contains(it) }) {
            return MetadataProviderTier.RichAggregator
        }

        if (enhancedMetadataKeywords.any { combinedText.contains(it) }) {
            return MetadataProviderTier.Enhanced
        }

        val hasMultiPrefixEnrichment = metaIdPrefixes.any {
            it.startsWith("tmdb") || it.startsWith("tvdb") || it.startsWith("trakt")
        }
        val advertisesRichMetadata = combinedText.contains("ratings") ||
            combinedText.contains("posters") ||
            combinedText.contains("translated") ||
            combinedText.contains("localized") ||
            combinedText.contains("rich metadata")

        if (hasMultiPrefixEnrichment || (advertisesRichMetadata && "movie" in searchTypes && "series" in searchTypes)) {
            return MetadataProviderTier.Enhanced
        }

        if (specialtyMetadataKeywords.any { combinedText.contains(it) } && manifest.catalogs.none { it.type.equals("movie", ignoreCase = true) }) {
            return MetadataProviderTier.Specialty
        }

        return MetadataProviderTier.Baseline
    }

    private fun normalizeEndpointKey(manifestUrl: String): String {
        val withoutScheme = manifestUrl
            .trim()
            .lowercase()
            .removePrefix("https://")
            .removePrefix("http://")
            .removePrefix("stremio://")
            .removePrefix("nuvio://")
            .substringBefore("#")
            .substringBefore("?")
            .trimEnd('/')
        return withoutScheme.removeSuffix("/manifest.json").trimEnd('/')
    }

    private fun shortenAddonName(name: String): String {
        val trimmed = name.trim()
        return when {
            trimmed.equals("The Movie Database Addon", ignoreCase = true) -> "TMDB"
            trimmed.startsWith("The Movie Database", ignoreCase = true) -> "TMDB"
            trimmed.length <= 22 -> trimmed
            else -> trimmed.take(20).trimEnd() + "…"
        }
    }

    private fun formatNameList(names: List<String>): String {
        val distinct = names.distinct()
        return when (distinct.size) {
            0 -> ""
            1 -> distinct[0]
            2 -> "${distinct[0]} and ${distinct[1]}"
            3 -> "${distinct[0]}, ${distinct[1]}, and ${distinct[2]}"
            else -> "${distinct[0]}, ${distinct[1]}, ${distinct[2]} +${distinct.size - 3} more"
        }
    }
}
