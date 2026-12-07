package com.nuvio.app.features.home

internal expect object HomeCatalogDiskCache {
    fun load(profileId: Int): Map<String, HomeCatalogSection>
    fun saveAsync(profileId: Int, sectionsByCacheKey: Map<String, HomeCatalogSection>)
    fun clearAll()
}
