package com.nuvio.app.features.home

internal actual object HomeCatalogDiskCache {
    actual fun load(profileId: Int): Map<String, HomeCatalogSection> = emptyMap()
    actual fun saveAsync(profileId: Int, sectionsByCacheKey: Map<String, HomeCatalogSection>) = Unit
    actual fun clearAll() = Unit
}
