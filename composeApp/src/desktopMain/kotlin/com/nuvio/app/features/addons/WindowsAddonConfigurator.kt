package com.nuvio.app.features.addons

/**
 * Windows addon configuration runs directly inside Nuvio's native Compose
 * [AddonConfiguratorOverlayHost] (with built-in manifest/HTML form editing,
 * clipboard auto-capture, and external browser companion via Nuvio's registered
 * `stremio://` / `nuvio://` protocol handler) with zero Edge WebView2 runtime
 * or native DLL overhead.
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
