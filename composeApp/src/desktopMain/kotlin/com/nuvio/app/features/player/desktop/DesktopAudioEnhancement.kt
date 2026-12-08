package com.nuvio.app.features.player.desktop

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.player.NightMode

internal data class DesktopAudioEnhancementState(
    val nightMode: NightMode = NightMode.OFF,
    val voiceBoost: Boolean = false,
    val amplificationDb: Int = 0,
) {
    val isModified: Boolean
        get() = nightMode != NightMode.OFF || voiceBoost || amplificationDb > 0
}

internal object DesktopAudioEnhancementStore {
    private const val VOICE_BOOST_KEY = "voice_boost"
    private val store by lazy { DesktopStorage.store("nuvio_desktop_player_audio") }

    fun loadVoiceBoost(): Boolean = store.getBoolean(VOICE_BOOST_KEY) == true

    fun saveVoiceBoost(enabled: Boolean) {
        if (enabled) {
            store.putBoolean(VOICE_BOOST_KEY, true)
        } else {
            store.remove(VOICE_BOOST_KEY)
        }
    }
}

/**
 * Builds the libmpv `af` filter chain string combining Night Mode dynamic range compression,
 * Dialogue/Voice Boost EQ, and Volume Boost + peak limiter. Returns `""` when all enhancements are off.
 */
internal fun buildMpvAudioFilterGraph(state: DesktopAudioEnhancementState): String {
    val parts = buildList {
        when (state.nightMode) {
            NightMode.OFF -> Unit
            NightMode.LIGHT ->
                add("acompressor=threshold=-16dB:ratio=2.5:attack=20:release=200:makeup=2dB,dynaudnorm=f=150:g=13:p=0.90:m=4")
            NightMode.MEDIUM ->
                add("acompressor=threshold=-20dB:ratio=4:attack=15:release=180:makeup=4dB,dynaudnorm=f=150:g=13:p=0.88:m=6")
            NightMode.STRONG ->
                add("acompressor=threshold=-24dB:ratio=6:attack=10:release=160:makeup=6dB,dynaudnorm=f=150:g=11:p=0.85:m=8")
        }
        if (state.voiceBoost) {
            add("highpass=f=100,equalizer=f=2400:t=q:w=1.2:g=4.5,equalizer=f=3800:t=q:w=1.4:g=2.5")
        }
        val clampedDb = state.amplificationDb.coerceIn(0, 12)
        if (clampedDb > 0) {
            add("volume=${clampedDb}dB")
        }
        if (state.voiceBoost || clampedDb > 0) {
            add("alimiter=limit=0.95:attack=5:release=50")
        }
    }
    return if (parts.isEmpty()) "" else "lavfi=[${parts.joinToString(",")}]"
}
