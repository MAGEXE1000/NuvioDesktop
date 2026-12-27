package com.nuvio.app.features.usenet

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal interface UsenetPreferences {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

/**
 * The last Usenet startup's timings, kept on this device for the diagnostics page: elapsed marks
 * and the engine's own report, in NuvioTV's format. No link, release name or provider detail.
 */
internal object UsenetStartupReports {
    const val PREFERENCES = "usenet_startup_diagnostics"
    private const val KEY = "lastReport"
    private var preferences: UsenetPreferences? = null
    private val state = MutableStateFlow("")
    val latest: StateFlow<String> = state.asStateFlow()

    @Synchronized
    fun initialize(store: UsenetPreferences) {
        if (preferences != null) return
        preferences = store
        state.value = store.getString(KEY).orEmpty()
    }

    @Synchronized
    fun save(report: String) {
        state.value = report
        preferences?.putString(KEY, report)
    }

    @Synchronized
    fun clear() {
        state.value = ""
        preferences?.remove(KEY)
    }
}
