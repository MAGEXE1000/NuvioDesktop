package com.nuvio.app.features.home

import com.nuvio.app.core.nativeopt.WindowsRustCore
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.catalog.CatalogTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

internal const val MAX_CACHED_HOME_SECTIONS = 24
internal const val MAX_CACHED_HOME_ITEMS_PER_SECTION = 24

@Serializable
private data class CachedHomeCatalogSnapshotDto(
    val version: Int = 1,
    val sections: List<CachedHomeSectionEntryDto> = emptyList(),
)

@Serializable
private data class CachedHomeSectionEntryDto(
    val cacheKey: String,
    val key: String,
    val title: String,
    val subtitle: String,
    val addonName: String,
    val target: CachedCatalogTargetDto,
    val items: List<CachedMetaPreviewDto>,
    val availableItemCount: Int,
    val hasMore: Boolean,
)

@Serializable
private data class CachedCatalogTargetDto(
    val kind: String,
    val manifestUrl: String = "",
    val contentType: String,
    val catalogId: String = "",
    val genre: String? = null,
    val supportsPagination: Boolean = false,
    val connectionId: String = "",
    val libraryId: String? = null,
    val collectionId: String? = null,
)

@Serializable
private data class CachedMetaPreviewDto(
    val id: String,
    val type: String,
    val name: String,
    val poster: String? = null,
    val banner: String? = null,
    val logo: String? = null,
    val posterShape: String = PosterShape.Poster.name,
    val releaseInfo: String? = null,
    val rawReleaseDate: String? = null,
    val imdbRating: String? = null,
    val rawPosterUrl: String? = null,
    val landscapePoster: String? = null,
    val rawLandscapePosterUrl: String? = null,
    val ageRating: String? = null,
    val runtime: String? = null,
)

internal class DesktopHomeCatalogDiskCacheStore(
    private val cacheDirectory: Path,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }
    private val fileLock = Any()

    fun load(profileId: Int): Map<String, HomeCatalogSection> {
        val rustFile = rustCacheFile(profileId)
        val legacyFile = cacheFile(profileId)
        val raw = synchronized(fileLock) {
            val rustBytes = if (WindowsRustCore.isAvailable && Files.isRegularFile(rustFile)) {
                WindowsRustCore.readCacheVerified(rustFile)
            } else {
                null
            }
            when {
                rustBytes != null -> rustBytes.toString(Charsets.UTF_8)
                Files.isRegularFile(legacyFile) -> runCatching { Files.readString(legacyFile) }.getOrNull()
                else -> null
            }
        } ?: return emptyMap()

        val snapshot = runCatching { json.decodeFromString<CachedHomeCatalogSnapshotDto>(raw) }.getOrNull()
            ?: return emptyMap()
        if (snapshot.version != 1) return emptyMap()

        val result = linkedMapOf<String, HomeCatalogSection>()
        for (entry in snapshot.sections) {
            val target = entry.target.toDomain() ?: continue
            val items = entry.items.map { it.toDomain() }
            if (items.isEmpty()) continue
            result[entry.cacheKey] = HomeCatalogSection(
                key = entry.key,
                title = entry.title,
                subtitle = entry.subtitle,
                addonName = entry.addonName,
                target = target,
                items = items,
                availableItemCount = entry.availableItemCount,
                hasMore = entry.hasMore,
            )
        }
        return result
    }

    fun save(profileId: Int, sectionsByCacheKey: Map<String, HomeCatalogSection>) {
        if (sectionsByCacheKey.isEmpty()) return
        val entries = sectionsByCacheKey.entries
            .asSequence()
            .filter { (_, section) ->
                section.items.isNotEmpty() &&
                    (section.target is CatalogTarget.Addon || section.target is CatalogTarget.Server)
            }
            .take(MAX_CACHED_HOME_SECTIONS)
            .mapNotNull { (cacheKey, section) ->
                val targetDto = section.target.toDto() ?: return@mapNotNull null
                CachedHomeSectionEntryDto(
                    cacheKey = cacheKey,
                    key = section.key,
                    title = section.title,
                    subtitle = section.subtitle,
                    addonName = section.addonName,
                    target = targetDto,
                    items = section.items.take(MAX_CACHED_HOME_ITEMS_PER_SECTION).map { it.toDto() },
                    availableItemCount = section.availableItemCount,
                    hasMore = section.hasMore,
                )
            }
            .toList()
        if (entries.isEmpty()) return

        val payload = runCatching {
            json.encodeToString(CachedHomeCatalogSnapshotDto(version = 1, sections = entries))
        }.getOrNull() ?: return

        val rustFile = rustCacheFile(profileId)
        val file = cacheFile(profileId)
        synchronized(fileLock) {
            if (WindowsRustCore.isAvailable &&
                WindowsRustCore.writeCacheAtomic(rustFile, payload.toByteArray(Charsets.UTF_8))
            ) {
                return
            }
            runCatching {
                Files.createDirectories(file.parent)
                val tempFile = Files.createTempFile(file.parent, file.fileName.toString(), ".tmp")
                try {
                    Files.writeString(tempFile, payload)
                    runCatching {
                        Files.move(
                            tempFile,
                            file,
                            StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING,
                        )
                    }.getOrElse {
                        Files.move(tempFile, file, StandardCopyOption.REPLACE_EXISTING)
                    }
                } finally {
                    Files.deleteIfExists(tempFile)
                }
            }
        }
    }

    fun clearAll() {
        synchronized(fileLock) {
            if (!Files.isDirectory(cacheDirectory)) return
            runCatching {
                Files.list(cacheDirectory).use { stream ->
                    stream
                        .filter { path ->
                            val name = path.fileName.toString()
                            name.startsWith("home-catalog-cache-p") &&
                                (name.endsWith(".json") || name.endsWith(".nuvc"))
                        }
                        .forEach { path -> runCatching { Files.deleteIfExists(path) } }
                }
            }
        }
    }

    private fun cacheFile(profileId: Int): Path =
        cacheDirectory.resolve("home-catalog-cache-p$profileId.json")

    private fun rustCacheFile(profileId: Int): Path =
        cacheDirectory.resolve("home-catalog-cache-p$profileId.nuvc")
}

private fun CatalogTarget.toDto(): CachedCatalogTargetDto? = when (this) {
    is CatalogTarget.Addon -> CachedCatalogTargetDto(
        kind = "addon",
        manifestUrl = manifestUrl,
        contentType = contentType,
        catalogId = catalogId,
        genre = genre,
        supportsPagination = supportsPagination,
    )
    is CatalogTarget.Server -> CachedCatalogTargetDto(
        kind = "server",
        contentType = contentType,
        supportsPagination = supportsPagination,
        connectionId = connectionId,
        libraryId = libraryId,
        collectionId = collectionId,
    )
    is CatalogTarget.Library,
    is CatalogTarget.CollectionSource,
    -> null
}

private fun CachedCatalogTargetDto.toDomain(): CatalogTarget? = when (kind) {
    "addon" -> CatalogTarget.Addon(
        manifestUrl = manifestUrl,
        contentType = contentType,
        catalogId = catalogId,
        genre = genre,
        supportsPagination = supportsPagination,
    )
    "server" -> CatalogTarget.Server(
        connectionId = connectionId,
        libraryId = libraryId,
        contentType = contentType,
        collectionId = collectionId,
    )
    else -> null
}

private fun MetaPreview.toDto(): CachedMetaPreviewDto = CachedMetaPreviewDto(
    id = id,
    type = type,
    name = name,
    poster = poster,
    banner = banner,
    logo = logo,
    posterShape = posterShape.name,
    releaseInfo = releaseInfo,
    rawReleaseDate = rawReleaseDate,
    imdbRating = imdbRating,
    rawPosterUrl = rawPosterUrl,
    landscapePoster = landscapePoster,
    rawLandscapePosterUrl = rawLandscapePosterUrl,
    ageRating = ageRating,
    runtime = runtime,
)

private fun CachedMetaPreviewDto.toDomain(): MetaPreview = MetaPreview(
    id = id,
    type = type,
    name = name,
    poster = poster,
    banner = banner,
    logo = logo,
    posterShape = runCatching { PosterShape.valueOf(posterShape) }.getOrDefault(PosterShape.Poster),
    releaseInfo = releaseInfo,
    rawReleaseDate = rawReleaseDate,
    imdbRating = imdbRating,
    rawPosterUrl = rawPosterUrl,
    landscapePoster = landscapePoster,
    rawLandscapePosterUrl = rawLandscapePosterUrl,
    ageRating = ageRating,
    runtime = runtime,
)

internal actual object HomeCatalogDiskCache {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store by lazy { DesktopHomeCatalogDiskCacheStore(DesktopStorage.cacheDir) }
    private var pendingSaveJob: Job? = null

    actual fun load(profileId: Int): Map<String, HomeCatalogSection> =
        store.load(profileId)

    actual fun saveAsync(profileId: Int, sectionsByCacheKey: Map<String, HomeCatalogSection>) {
        val snapshot = sectionsByCacheKey.toMap()
        pendingSaveJob?.cancel()
        pendingSaveJob = ioScope.launch {
            delay(250L)
            store.save(profileId, snapshot)
        }
    }

    actual fun clearAll() {
        pendingSaveJob?.cancel()
        pendingSaveJob = null
        store.clearAll()
    }
}
