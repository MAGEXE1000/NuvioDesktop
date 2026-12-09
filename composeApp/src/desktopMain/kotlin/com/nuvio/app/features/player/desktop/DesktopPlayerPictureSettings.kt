package com.nuvio.app.features.player.desktop

import com.nuvio.app.core.storage.DesktopStorage
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class DesktopToneMappingMode(
    val mpvValue: String,
    val label: String,
) {
    Bt2390("bt.2390", "BT.2390 (Auto)"),
    Spline("spline", "Spline"),
    Reinhard("reinhard", "Reinhard"),
    Hable("hable", "Hable"),
    Clip("clip", "Clip / Raw"),
}

internal data class DesktopVideoPictureState(
    val toneMapping: DesktopToneMappingMode = DesktopToneMappingMode.Bt2390,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val gamma: Int = 0,
    val sharpen: Float = 0f,
)

internal data class DesktopPlayerLiveStats(
    val streamingModeLabel: String = "",
    val videoCodec: String = "",
    val resolution: String = "",
    val fps: String = "",
    val hwDecoder: String = "",
    val primaries: String = "",
    val toneMapping: String = "",
    val audioCodec: String = "",
    val bitrateMbps: String = "",
    val bufferedAheadSec: String = "",
    val droppedFrames: String = "",
    val presentedFpsText: String = "",
    val frameJitterText: String = "",
    val p2pSpeedText: String = "",
    val p2pPeersText: String = "",
)

internal object DesktopPlayerPictureSettings {
    private val store by lazy { DesktopStorage.store("nuvio_player_picture") }
    private val _uiState = MutableStateFlow(loadStoredState())
    val uiState: StateFlow<DesktopVideoPictureState> = _uiState.asStateFlow()

    fun setToneMapping(mode: DesktopToneMappingMode) {
        updateState(_uiState.value.copy(toneMapping = mode))
    }

    fun setBrightness(value: Int) {
        updateState(_uiState.value.copy(brightness = value.coerceIn(-50, 50)))
    }

    fun setContrast(value: Int) {
        updateState(_uiState.value.copy(contrast = value.coerceIn(-50, 50)))
    }

    fun setSaturation(value: Int) {
        updateState(_uiState.value.copy(saturation = value.coerceIn(-50, 50)))
    }

    fun setGamma(value: Int) {
        updateState(_uiState.value.copy(gamma = value.coerceIn(-50, 50)))
    }

    fun setSharpen(value: Float) {
        val rounded = ((value.coerceIn(0f, 1.5f) * 20f).toInt() / 20f)
        updateState(_uiState.value.copy(sharpen = rounded))
    }

    fun reset() {
        updateState(DesktopVideoPictureState())
    }

    private fun updateState(next: DesktopVideoPictureState) {
        _uiState.value = next
        saveState(next)
    }

    private fun loadStoredState(): DesktopVideoPictureState = runCatching {
        val tone = store.getString("tone_mapping")
            ?.let { raw -> DesktopToneMappingMode.entries.firstOrNull { it.mpvValue == raw } }
            ?: DesktopToneMappingMode.Bt2390
        DesktopVideoPictureState(
            toneMapping = tone,
            brightness = (store.getString("brightness")?.toIntOrNull() ?: 0).coerceIn(-50, 50),
            contrast = (store.getString("contrast")?.toIntOrNull() ?: 0).coerceIn(-50, 50),
            saturation = (store.getString("saturation")?.toIntOrNull() ?: 0).coerceIn(-50, 50),
            gamma = (store.getString("gamma")?.toIntOrNull() ?: 0).coerceIn(-50, 50),
            sharpen = (store.getString("sharpen")?.toFloatOrNull() ?: 0f).coerceIn(0f, 1.5f),
        )
    }.getOrDefault(DesktopVideoPictureState())

    private fun saveState(state: DesktopVideoPictureState) {
        runCatching {
            store.putString("tone_mapping", state.toneMapping.mpvValue)
            store.putString("brightness", state.brightness.toString())
            store.putString("contrast", state.contrast.toString())
            store.putString("saturation", state.saturation.toString())
            store.putString("gamma", state.gamma.toString())
            store.putString("sharpen", String.format(Locale.US, "%.2f", state.sharpen))
        }
    }
}

internal fun applyVideoPictureToHandle(
    handle: Long,
    state: DesktopVideoPictureState,
    setter: (Long, String, String) -> Unit,
) {
    if (handle == 0L) return
    setter(handle, "tone-mapping", state.toneMapping.mpvValue)
    setter(handle, "brightness", state.brightness.coerceIn(-50, 50).toString())
    setter(handle, "contrast", state.contrast.coerceIn(-50, 50).toString())
    setter(handle, "saturation", state.saturation.coerceIn(-50, 50).toString())
    setter(handle, "gamma", state.gamma.coerceIn(-50, 50).toString())
    setter(handle, "sharpen", String.format(Locale.US, "%.2f", state.sharpen.coerceIn(0f, 1.5f)))
}
