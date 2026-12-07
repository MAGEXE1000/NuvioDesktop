package com.nuvio.app.features.preload

import com.nuvio.app.core.storage.DesktopStorage
import java.io.File
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class DesktopPreloadStore(
    private val store: DesktopStorage.Store = DesktopStorage.store("nuvio_desktop_preloads"),
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun loadItems(preloadsDir: File): List<PreloadItem> {
        val raw = store.getString(KEY_ITEMS_V1)?.takeIf { it.isNotBlank() } ?: return emptyList()
        val decoded = runCatching { json.decodeFromString<List<PreloadItem>>(raw) }
            .getOrDefault(emptyList())
        return decoded.map { item -> reconcileRestoredItem(item, preloadsDir) }
    }

    fun saveItems(items: List<PreloadItem>) {
        val sanitized = items.map { item ->
            item.copy(
                speedBytesPerSec = 0L,
                peers = 0,
                seeds = 0,
            )
        }
        val encoded = json.encodeToString(sanitized)
        store.putString(KEY_ITEMS_V1, encoded)
    }

    private fun reconcileRestoredItem(
        item: PreloadItem,
        preloadsDir: File,
    ): PreloadItem {
        val base = item.copy(
            speedBytesPerSec = 0L,
            peers = 0,
            seeds = 0,
        )
        val reconciledDirect = if (base.sourceKind == PreloadSourceKind.DIRECT_HTTP) {
            val cacheFile = base.localCachePath?.let(::File)
                ?: File(preloadsDir, defaultPreloadCacheFileName(base))
            val tailFile = tailCacheFileFor(cacheFile)
            val diskBytes = cacheFile.takeIf { it.exists() && it.isFile }?.length()?.coerceAtLeast(0L) ?: 0L
            val tailBytes = tailFile.takeIf { it.exists() && it.isFile }?.length()?.coerceAtLeast(0L) ?: 0L
            val effectiveTarget = computePreloadTargetBytes(base.totalBytes, base.targetPercent)
            val statusAfterDiskCheck = when {
                base.status == PreloadStatus.Ready && diskBytes <= 0L -> PreloadStatus.Paused
                base.status == PreloadStatus.Ready &&
                    effectiveTarget != null &&
                    diskBytes < effectiveTarget -> PreloadStatus.Paused
                else -> base.status
            }
            base.copy(
                localCachePath = cacheFile.absolutePath,
                downloadedBytes = diskBytes,
                tailCachedBytes = tailBytes,
                targetBytes = effectiveTarget ?: base.targetBytes,
                status = statusAfterDiskCheck,
            )
        } else {
            base
        }

        val finalStatus = when (reconciledDirect.status) {
            PreloadStatus.Preloading, PreloadStatus.Queued -> {
                val target = reconciledDirect.effectiveTargetBytes
                if (target != null && target > 0L && reconciledDirect.downloadedBytes >= target) {
                    PreloadStatus.Ready
                } else {
                    PreloadStatus.Paused
                }
            }
            else -> reconciledDirect.status
        }

        return reconciledDirect.copy(
            status = finalStatus,
            errorMessage = if (finalStatus == PreloadStatus.Failed) reconciledDirect.errorMessage else null,
        )
    }

    companion object {
        private const val KEY_ITEMS_V1 = "preload_items_v1"
    }
}

internal fun defaultPreloadCacheFileName(item: PreloadItem): String {
    val ext = inferPreloadExtension(item.torrentFilename ?: item.sourceUrl ?: item.streamTitle)
    val safeId = item.id.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "preload" }
    return "$safeId.$ext"
}

internal fun tailCacheFileFor(cacheFile: File): File =
    File(cacheFile.parentFile, "${cacheFile.name}.tail")

internal fun inferPreloadExtension(hint: String?): String {
    val candidate = hint
        ?.substringBefore('?')
        ?.substringBefore('#')
        ?.substringAfterLast('/')
        ?.substringAfterLast('.', "")
        ?.lowercase()
        ?.trim()
        .orEmpty()
    return when (candidate) {
        "mkv", "mp4", "m4v", "webm", "mov", "avi", "ts", "m2ts" -> candidate
        else -> "mkv"
    }
}
