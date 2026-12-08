package com.nuvio.app.features.addons

/**
 * Windows addon configuration opens in the user's system browser via Nuvio's registered
 * `stremio://` / `nuvio://` protocol handler and clipboard detector with zero Edge WebView2
 * runtime or native DLL overhead.
 */
@Suppress("UNUSED_PARAMETER")
internal object WindowsAddonConfigurator {
    fun isSupported(): Boolean = false

    fun open(
        url: String,
        title: String,
        onInstallUrlCaptured: (String) -> Unit,
    ): Boolean = false

    fun attachChild(
        parentHwnd: Long,
        url: String,
        onInstallUrlCaptured: (String) -> Unit,
        onNavigationStateChanged: (isLoading: Boolean, canGoBack: Boolean, currentUrl: String) -> Unit,
        onClosed: () -> Unit,
    ): Long = 0L

    fun syncBounds(handle: Long) = Unit

    fun goBack(handle: Long) = Unit

    fun reload(handle: Long) = Unit

    fun close(handle: Long) = Unit
}
