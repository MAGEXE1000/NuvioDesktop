package com.nuvio.app.features.player.desktop

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.player.PlayerResizeMode
import java.util.Locale
import kotlin.math.abs

internal data class SeriesPlaybackMemory(
    val speed: Float? = null,
    val resizeModeName: String? = null,
)

internal fun deriveSeriesMemoryKey(
    title: String,
    isSeries: Boolean,
): String? {
    if (!isSeries) return null
    val normalized = title.trim().lowercase(Locale.ROOT)
    if (normalized.isEmpty()) return null
    return "series:$normalized"
}

internal object DesktopSeriesPlaybackMemory {
    private const val STORE_NAME = "nuvio_series_playback_memory"
    private const val KEY_SPEED_PREFIX = "speed."
    private const val KEY_RESIZE_PREFIX = "resize."
    private val store by lazy { DesktopStorage.store(STORE_NAME) }

    fun load(seriesKey: String): SeriesPlaybackMemory? {
        val speed = runCatching { store.getFloat("$KEY_SPEED_PREFIX$seriesKey") }
            .getOrNull()
            ?.takeIf { it in 0.25f..3.0f }
        val resize = runCatching { store.getString("$KEY_RESIZE_PREFIX$seriesKey") }
            .getOrNull()
            ?.takeIf { name -> PlayerResizeMode.entries.any { it.name == name } }
        if (speed == null && resize == null) return null
        return SeriesPlaybackMemory(speed = speed, resizeModeName = resize)
    }

    fun saveSpeed(seriesKey: String, speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3.0f)
        val key = "$KEY_SPEED_PREFIX$seriesKey"
        runCatching {
            if (abs(clamped - 1.0f) < 0.01f) {
                store.remove(key)
            } else {
                store.putFloat(key, clamped)
            }
        }
    }

    fun saveResizeModeName(seriesKey: String, modeName: String) {
        val key = "$KEY_RESIZE_PREFIX$seriesKey"
        runCatching {
            if (modeName == PlayerResizeMode.Fit.name) {
                store.remove(key)
            } else if (PlayerResizeMode.entries.any { it.name == modeName }) {
                store.putString(key, modeName)
            }
        }
    }
}

internal data class EndCreditsVideoTransform(
    val scale: Float,
    val translationX: Float,
    val translationY: Float,
    val cornerRadiusDp: Float,
)

internal fun computeEndCreditsVideoTransform(
    progress: Float,
    containerW: Float,
    containerH: Float,
): EndCreditsVideoTransform {
    val p = progress.coerceIn(0f, 1f)
    if (p <= 0.0001f || containerW <= 0f || containerH <= 0f) {
        return EndCreditsVideoTransform(
            scale = 1f,
            translationX = 0f,
            translationY = 0f,
            cornerRadiusDp = 0f,
        )
    }
    val targetScale = 0.54f
    val scale = 1f - (1f - targetScale) * p
    val targetLeft = containerW * 0.045f * p
    val targetTop = containerH * 0.08f * p
    // graphicsLayer scales around center (containerW/2, containerH/2)
    val tx = targetLeft - containerW * (1f - scale) * 0.5f
    val ty = targetTop - containerH * (1f - scale) * 0.5f
    return EndCreditsVideoTransform(
        scale = scale,
        translationX = tx,
        translationY = ty,
        cornerRadiusDp = 16f * p,
    )
}
