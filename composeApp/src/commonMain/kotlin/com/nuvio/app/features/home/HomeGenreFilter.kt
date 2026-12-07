package com.nuvio.app.features.home

private val CuratedHomeGenrePriority = listOf(
    "Action",
    "Horror",
    "Sci-Fi",
    "Thriller",
    "Comedy",
    "Drama",
    "Animation",
    "Adventure",
    "Crime",
    "Fantasy",
    "Mystery",
    "Romance",
    "Documentary",
    "Family",
)

private val CuratedGenreAliases = mapOf(
    "science fiction" to listOf("Sci-Fi"),
    "sci fi" to listOf("Sci-Fi"),
    "sci-fi" to listOf("Sci-Fi"),
    "scifi" to listOf("Sci-Fi"),
    "sci-fi & fantasy" to listOf("Sci-Fi", "Fantasy"),
    "science fiction & fantasy" to listOf("Sci-Fi", "Fantasy"),
    "action & adventure" to listOf("Action", "Adventure"),
    "war & politics" to listOf("War"),
    "kids" to listOf("Family"),
)

private val CuratedCanonicalByLower = CuratedHomeGenrePriority.associateBy { it.lowercase() }

/** Normalizes raw catalog genre tags (including TMDB compound names) into clean chip labels. */
internal fun normalizeHomeGenreLabels(rawGenre: String): List<String> {
    val trimmed = rawGenre.trim()
    if (trimmed.isEmpty()) return emptyList()
    val lower = trimmed.lowercase()
    CuratedGenreAliases[lower]?.let { return it }
    CuratedCanonicalByLower[lower]?.let { return listOf(it) }
    if ('&' in trimmed) {
        val parts = trimmed.split('&')
            .flatMap(::normalizeHomeGenreLabels)
            .distinct()
        if (parts.isNotEmpty()) return parts
    }
    return listOf(trimmed)
}

internal enum class HomeMediaTypeFilter(val label: String) {
    All("All Types"),
    Movies("Movies"),
    Series("Series"),
}

internal fun MetaPreview.matchesHomeGenre(selectedGenre: String?): Boolean {
    val target = selectedGenre?.trim()?.takeIf(String::isNotEmpty) ?: return true
    return matchesHomeGenres(setOf(target))
}

internal fun MetaPreview.matchesHomeGenres(selectedGenres: Set<String>): Boolean {
    val targets = selectedGenres.asSequence()
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
        .toList()
    if (targets.isEmpty()) return true
    val normalized = genres.asSequence()
        .flatMap(::normalizeHomeGenreLabels)
        .mapTo(HashSet()) { it.lowercase() }
    return targets.all { it in normalized }
}

internal fun MetaPreview.matchesHomeMediaType(mediaTypeFilter: HomeMediaTypeFilter): Boolean {
    val normalizedType = type.trim().lowercase()
    return when (mediaTypeFilter) {
        HomeMediaTypeFilter.All -> true
        HomeMediaTypeFilter.Movies -> normalizedType == "movie" || normalizedType == "movies"
        HomeMediaTypeFilter.Series -> normalizedType == "series" ||
            normalizedType == "show" ||
            normalizedType == "shows" ||
            normalizedType == "tv" ||
            normalizedType == "anime"
    }
}

/**
 * Extracts filter chips from loaded catalog sections, prioritizing popular curated genres first
 * and filling remaining slots with other common genres in the user's catalog.
 */
internal fun extractAvailableHomeGenres(
    sections: List<HomeCatalogSection>,
    maxGenres: Int = 14,
): List<String> {
    if (sections.isEmpty() || maxGenres <= 0) return emptyList()
    val counts = LinkedHashMap<String, Int>()
    for (section in sections) {
        for (item in section.items) {
            val seenForItem = HashSet<String>()
            for (rawGenre in item.genres) {
                for (label in normalizeHomeGenreLabels(rawGenre)) {
                    if (seenForItem.add(label)) {
                        counts[label] = (counts[label] ?: 0) + 1
                    }
                }
            }
        }
    }
    if (counts.isEmpty()) return emptyList()

    val selected = mutableListOf<String>()
    for (preferred in CuratedHomeGenrePriority) {
        if (selected.size >= maxGenres) break
        if ((counts[preferred] ?: 0) >= 1) {
            selected += preferred
        }
    }
    if (selected.size < maxGenres) {
        val remaining = counts.entries
            .asSequence()
            .filter { (label, count) -> label !in selected && count >= 3 }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
        for (extra in remaining) {
            if (selected.size >= maxGenres) break
            selected += extra
        }
    }
    return selected
}

internal fun filterHomeSectionsByGenre(
    sectionsMap: Map<String, HomeCatalogSection>,
    selectedGenre: String?,
): Map<String, HomeCatalogSection> {
    val target = selectedGenre?.trim()?.takeIf(String::isNotEmpty) ?: return sectionsMap
    return filterHomeSections(
        sectionsMap = sectionsMap,
        selectedGenres = setOf(target),
        mediaTypeFilter = HomeMediaTypeFilter.All,
    )
}

internal fun filterHomeSections(
    sectionsMap: Map<String, HomeCatalogSection>,
    selectedGenres: Set<String>,
    mediaTypeFilter: HomeMediaTypeFilter,
): Map<String, HomeCatalogSection> {
    if (selectedGenres.isEmpty() && mediaTypeFilter == HomeMediaTypeFilter.All) {
        return sectionsMap
    }
    val filtered = LinkedHashMap<String, HomeCatalogSection>(sectionsMap.size)
    for ((key, section) in sectionsMap) {
        val matchingItems = section.items.filter { item ->
            item.matchesHomeMediaType(mediaTypeFilter) && item.matchesHomeGenres(selectedGenres)
        }
        if (matchingItems.isNotEmpty()) {
            filtered[key] = section.copy(
                items = matchingItems,
                availableItemCount = matchingItems.size,
                hasMore = false,
            )
        }
    }
    return filtered
}

internal fun pickSurpriseHomeItem(
    sectionsMap: Map<String, HomeCatalogSection>,
    selectedGenres: Set<String>,
    mediaTypeFilter: HomeMediaTypeFilter,
    randomIndex: (Int) -> Int = { size -> kotlin.random.Random.nextInt(size) },
): MetaPreview? {
    val filtered = filterHomeSections(sectionsMap, selectedGenres, mediaTypeFilter)
    val candidates = ArrayList<MetaPreview>()
    val seenKeys = HashSet<String>()
    for (section in filtered.values) {
        for (item in section.items) {
            val key = "${item.type.lowercase()}:${item.id.trim()}"
            if (seenKeys.add(key)) {
                candidates += item
            }
        }
    }
    if (candidates.isEmpty()) return null
    val idx = randomIndex(candidates.size).coerceIn(0, candidates.lastIndex)
    return candidates[idx]
}
