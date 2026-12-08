package com.nuvio.app.features.addons

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

internal expect object AddonStorage {
    fun loadInstalledAddonUrls(profileId: Int): List<String>
    fun saveInstalledAddonUrls(profileId: Int, urls: List<String>)
    fun loadAddonEnabledStates(profileId: Int): Map<String, Boolean>
    fun saveAddonEnabledStates(profileId: Int, states: Map<String, Boolean>)
}

data class RawHttpResponse(
    val status: Int,
    val statusText: String,
    val url: String,
    val body: String,
    val headers: Map<String, String>,
    /** The response body before charset decoding. */
    val bodyBytes: ByteArray = body.encodeToByteArray(),
)

/** Default safety limit for generic and plugin-provided HTTP responses. */
internal const val DefaultRawHttpResponseMaxBytes = 1024 * 1024

expect suspend fun httpGetText(url: String): String

expect suspend fun httpPostJson(url: String, body: String): String

expect suspend fun httpGetTextWithHeaders(
    url: String,
    headers: Map<String, String>,
): String

expect suspend fun httpPostJsonWithHeaders(
    url: String,
    body: String,
    headers: Map<String, String>,
): String

expect suspend fun httpRequestRaw(
    method: String,
    url: String,
    headers: Map<String, String>,
    body: String,
    followRedirects: Boolean = true,
    maxResponseBodyBytes: Int = DefaultRawHttpResponseMaxBytes,
    /** When present, sends these bytes verbatim instead of UTF-8 encoding [body]. */
    bodyBytes: ByteArray? = null,
): RawHttpResponse

internal expect fun openAddonConfigurator(
    url: String,
    title: String,
    onInstallUrlCaptured: (String) -> Unit,
): Boolean

internal expect fun loadAddonMarketplaceCache(): String?

internal expect fun saveAddonMarketplaceCache(payload: String)

internal class EmbeddedAddonWebViewController {
    internal var onGoBack: (() -> Unit)? = null
    internal var onReload: (() -> Unit)? = null

    fun goBack() {
        onGoBack?.invoke()
    }

    fun reload() {
        onReload?.invoke()
    }
}

internal expect fun isEmbeddedAddonConfiguratorSupported(): Boolean

@Composable
internal expect fun EmbeddedAddonWebView(
    url: String,
    controller: EmbeddedAddonWebViewController,
    onInstallUrlCaptured: (String) -> Unit,
    onNavigationStateChanged: (isLoading: Boolean, canGoBack: Boolean, currentUrl: String) -> Unit,
    onClosed: () -> Unit,
    modifier: Modifier,
)
