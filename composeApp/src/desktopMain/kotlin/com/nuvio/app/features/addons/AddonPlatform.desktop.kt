package com.nuvio.app.features.addons

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.core.ui.LocalNuvioPlatformDensity
import com.nuvio.app.features.player.desktop.AwtNativeViewResolver
import java.awt.Canvas
import java.awt.Graphics
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.util.concurrent.atomic.AtomicLong
import javax.swing.SwingUtilities
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.network.DesktopIPv4FirstDns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.network_empty_response_body
import nuvio.composeapp.generated.resources.network_request_failed_http
import okhttp3.Cache
import okhttp3.CacheControl
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import org.jetbrains.compose.resources.getString
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.TimeUnit

internal actual object AddonStorage {
    private val store = DesktopStorage.store("nuvio_addons")
    private val json = Json { ignoreUnknownKeys = true }

    actual fun loadInstalledAddonUrls(profileId: Int): List<String> =
        store.getString("installed_addon_urls_$profileId")
            ?.let { payload -> runCatching { json.decodeFromString<List<String>>(payload) }.getOrNull() }
            ?: emptyList()

    actual fun saveInstalledAddonUrls(profileId: Int, urls: List<String>) {
        store.putString("installed_addon_urls_$profileId", json.encodeToString(urls))
    }

    actual fun loadAddonEnabledStates(profileId: Int): Map<String, Boolean> =
        store.getString("addon_enabled_states_$profileId")
            ?.let { payload -> runCatching { json.decodeFromString<Map<String, Boolean>>(payload) }.getOrNull() }
            ?: emptyMap()

    actual fun saveAddonEnabledStates(profileId: Int, states: Map<String, Boolean>) {
        store.putString("addon_enabled_states_$profileId", json.encodeToString(states))
    }
}

private const val ADDON_HTTP_CACHE_BYTES = 50L * 1024L * 1024L

internal val desktopHttpClient: OkHttpClient by lazy {
    val httpCache = runCatching {
        Cache(
            directory = DesktopStorage.cacheDir.resolve("addon_http").toFile(),
            maxSize = ADDON_HTTP_CACHE_BYTES,
        )
    }.getOrNull()

    OkHttpClient.Builder()
        .dns(DesktopIPv4FirstDns())
        .connectionPool(ConnectionPool(16, 3, TimeUnit.MINUTES))
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor { chain ->
            val request = chain.request()
            if (request.header("User-Agent") == null) {
                chain.proceed(
                    request.newBuilder()
                        .header(
                            "User-Agent",
                            "Nuvio/${AppVersionConfig.VERSION_NAME.ifBlank { "dev" }}",
                        )
                        .build(),
                )
            } else {
                chain.proceed(request)
            }
        }
        .apply {
            if (httpCache != null) {
                cache(httpCache)
            }
        }
        .build()
}

private const val truncationSuffix = "\n...[truncated]"

actual suspend fun httpGetText(url: String): String =
    executeTextRequest(
        method = "GET",
        url = url,
        headers = mapOf("Accept" to "application/json"),
    )

actual suspend fun httpPostJson(url: String, body: String): String =
    executeTextRequest(
        method = "POST",
        url = url,
        headers = mapOf(
            "Accept" to "application/json",
            "Content-Type" to "application/json",
        ),
        body = body,
    )

actual suspend fun httpGetTextWithHeaders(
    url: String,
    headers: Map<String, String>,
): String =
    executeTextRequest(
        method = "GET",
        url = url,
        headers = mapOf("Accept" to "application/json") + headers,
    )

actual suspend fun httpPostJsonWithHeaders(
    url: String,
    body: String,
    headers: Map<String, String>,
): String =
    executeTextRequest(
        method = "POST",
        url = url,
        headers = mapOf(
            "Accept" to "application/json",
            "Content-Type" to "application/json",
        ) + headers,
        body = body,
    )

actual suspend fun httpRequestRaw(
    method: String,
    url: String,
    headers: Map<String, String>,
    body: String,
    followRedirects: Boolean,
    maxResponseBodyBytes: Int,
    bodyBytes: ByteArray?,
): RawHttpResponse = withContext(Dispatchers.IO) {
    val client = if (followRedirects) {
        desktopHttpClient
    } else {
        desktopHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }
    val request = buildDesktopRequest(method, url, headers, body, bodyBytes)

    client.newCall(request).execute().use { response ->
        RawHttpResponse(
            status = response.code,
            statusText = response.message,
            url = response.request.url.toString(),
            body = readResponseBodyLimited(response.body, maxResponseBodyBytes),
            headers = response.headers.toMultimap().mapValues { (_, values) ->
                values.joinToString(",")
            }.mapKeys { (name, _) ->
                name.lowercase()
            },
        )
    }
}

private const val MAX_GET_RETRIES = 2
private const val BROWSER_FALLBACK_USER_AGENT =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"

private val javaFallbackHttpClient: HttpClient by lazy {
    HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NORMAL)
        .connectTimeout(Duration.ofSeconds(15))
        .build()
}

internal fun isRetryableAddonHttpStatus(code: Int): Boolean =
    code == 408 || code == 429 || code == 502 || code == 503 || code == 504 || code in 520..525

internal fun shouldUseBrowserFallbackOnRetry(code: Int): Boolean =
    code == 403 || code == 502 || code == 503 || code == 504 || code in 520..525

internal fun addonHttpRetryDelayMs(retryIndex: Int): Long =
    if (retryIndex <= 0) 750L else 1_500L

private fun expectsJsonPayload(headers: Map<String, String>): Boolean =
    headers.getHeaderIgnoreCase("Accept")?.contains("application/json", ignoreCase = true) == true

private fun isUnexpectedHtmlChallenge(payload: String, expectsJson: Boolean): Boolean =
    expectsJson && payload.trimStart().startsWith("<")

private fun formatAddonHttpFailureMessage(code: Int): String = when (code) {
    502, 503, 504, in 520..525 ->
        "HTTP $code: Addon server timed out or is temporarily busy. Please try again in a moment."
    else -> runBlocking { getString(Res.string.network_request_failed_http, code) }
}

private fun executeJavaHttpGetFallback(
    url: String,
    headers: Map<String, String>,
    expectsJson: Boolean,
): String? = runCatching {
    val encodedUrl = url.encodeUnsafeHttpUrlCharacters()
    val requestBuilder = HttpRequest.newBuilder()
        .uri(URI.create(encodedUrl))
        .timeout(Duration.ofSeconds(25))
        .GET()
    val sanitized = headers.withoutAcceptEncoding()
    sanitized.forEach { (key, value) ->
        if (key.isNotBlank() && value.isNotBlank()) {
            runCatching { requestBuilder.header(key, value) }
        }
    }
    if (sanitized.getHeaderIgnoreCase("User-Agent") == null) {
        requestBuilder.header("User-Agent", BROWSER_FALLBACK_USER_AGENT)
    }
    if (sanitized.getHeaderIgnoreCase("Accept") == null) {
        requestBuilder.header("Accept", "application/json, text/plain, */*")
    }
    val response = javaFallbackHttpClient.send(
        requestBuilder.build(),
        HttpResponse.BodyHandlers.ofString(Charsets.UTF_8),
    )
    val body = response.body().orEmpty()
    if (response.statusCode() in 200..299 && body.isNotBlank() && !isUnexpectedHtmlChallenge(body, expectsJson)) {
        body
    } else {
        null
    }
}.getOrNull()

private suspend fun executeTextRequest(
    method: String,
    url: String,
    headers: Map<String, String> = emptyMap(),
    body: String = "",
): String = withContext(Dispatchers.IO) {
    val normalizedMethod = method.trim().uppercase().ifBlank { "GET" }
    val isIdempotentGet = normalizedMethod == "GET"
    val maxAttempts = if (isIdempotentGet) 1 + MAX_GET_RETRIES else 1
    val bypassCache = headers.entries.any { (k, v) ->
        k.equals("Cache-Control", ignoreCase = true) && v.contains("no-cache", ignoreCase = true)
    }
    val expectsJson = expectsJsonPayload(headers)

    var useBrowserFallback = false
    var forceNetwork = bypassCache
    var lastError: Throwable? = null

    for (attempt in 0 until maxAttempts) {
        val effectiveHeaders = if (useBrowserFallback) {
            headers + mapOf(
                "User-Agent" to BROWSER_FALLBACK_USER_AGENT,
                "Accept" to "application/json, text/plain, */*",
            )
        } else {
            headers
        }
        val request = buildDesktopRequest(
            method = normalizedMethod,
            url = url,
            headers = effectiveHeaders,
            body = body,
            forceNetwork = forceNetwork,
        )
        try {
            desktopHttpClient.newCall(request).execute().use { response ->
                val payload = readResponseBody(response.body)
                if (response.isSuccessful) {
                    if (payload.isBlank()) {
                        throw IllegalStateException(runBlocking { getString(Res.string.network_empty_response_body) })
                    }
                    if (isUnexpectedHtmlChallenge(payload, expectsJson)) {
                        lastError = IllegalStateException("Unexpected HTML response from addon endpoint")
                        if (isIdempotentGet && attempt + 1 < maxAttempts) {
                            forceNetwork = true
                            useBrowserFallback = true
                            delay(addonHttpRetryDelayMs(attempt))
                            continue
                        }
                        break
                    }
                    return@withContext payload
                }
                val code = response.code
                val canRetry = isIdempotentGet &&
                    attempt + 1 < maxAttempts &&
                    (isRetryableAddonHttpStatus(code) || (!useBrowserFallback && code == 403))
                if (canRetry) {
                    forceNetwork = true
                    if (shouldUseBrowserFallbackOnRetry(code)) {
                        useBrowserFallback = true
                    }
                    delay(addonHttpRetryDelayMs(attempt))
                    continue
                }
                lastError = IllegalStateException(formatAddonHttpFailureMessage(code))
                if (isIdempotentGet && (code == 403 || isRetryableAddonHttpStatus(code))) {
                    break
                }
                throw lastError!!
            }
        } catch (error: IOException) {
            lastError = error
            val canRetry = isIdempotentGet && attempt + 1 < maxAttempts
            if (canRetry) {
                forceNetwork = true
                useBrowserFallback = true
                delay(addonHttpRetryDelayMs(attempt))
                continue
            }
            break
        }
    }

    if (isIdempotentGet) {
        executeJavaHttpGetFallback(url = url, headers = headers, expectsJson = expectsJson)?.let {
            return@withContext it
        }
    }
    throw (lastError ?: IllegalStateException("Request failed"))
}

private fun buildDesktopRequest(
    method: String,
    url: String,
    headers: Map<String, String>,
    body: String,
    bodyBytes: ByteArray? = null,
    forceNetwork: Boolean = false,
): Request {
    val normalizedMethod = method.trim().uppercase().ifBlank { "GET" }
    val sanitizedHeaders = headers.withoutAcceptEncoding()
    val builder = Request.Builder().url(url.encodeUnsafeHttpUrlCharacters())
    if (forceNetwork) {
        builder.cacheControl(CacheControl.FORCE_NETWORK)
    }
    sanitizedHeaders.forEach { (key, value) ->
        if (key.isNotBlank() && value.isNotBlank()) {
            builder.header(key, value)
        }
    }

    return if (requestAllowsBody(normalizedMethod)) {
        val contentType = sanitizedHeaders.getHeaderIgnoreCase("Content-Type")
            ?: if (normalizedMethod == "POST") "application/x-www-form-urlencoded" else "application/json"
        builder.method(
            normalizedMethod,
            (bodyBytes ?: body.toByteArray(Charsets.UTF_8)).toRequestBody(contentType.toMediaType()),
        )
    } else {
        builder.method(normalizedMethod, null)
    }.build()
}

private fun requestAllowsBody(method: String): Boolean =
    when (method.uppercase()) {
        "POST", "PUT", "PATCH", "DELETE" -> true
        else -> false
    }

private fun Map<String, String>.withoutAcceptEncoding(): Map<String, String> =
    entries
        .filterNot { (key, _) -> key.equals("Accept-Encoding", ignoreCase = true) }
        .associate { (key, value) -> key to value }

private fun Map<String, String>.getHeaderIgnoreCase(name: String): String? =
    entries.firstOrNull { (key, _) -> key.equals(name, ignoreCase = true) }?.value

private data class LimitedReadResult(
    val bytes: ByteArray,
    val truncated: Boolean,
)

private fun readAtMostBytes(stream: InputStream, maxBytes: Int): LimitedReadResult {
    val out = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
    val buffer = ByteArray(8 * 1024)
    var remaining = maxBytes
    var truncated = false

    while (remaining > 0) {
        val read = stream.read(buffer, 0, minOf(buffer.size, remaining))
        if (read <= 0) break
        out.write(buffer, 0, read)
        remaining -= read
    }

    if (remaining == 0) {
        truncated = stream.read() != -1
    }

    return LimitedReadResult(out.toByteArray(), truncated)
}

private fun readResponseBodyLimited(body: ResponseBody?, maxBytes: Int): String {
    if (body == null) return ""
    val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
    val readResult = body.byteStream().use { stream ->
        readAtMostBytes(stream, maxBytes.coerceAtLeast(0))
    }
    val decoded = runCatching {
        String(readResult.bytes, charset)
    }.getOrElse {
        String(readResult.bytes, Charsets.UTF_8)
    }
    return if (readResult.truncated) decoded + truncationSuffix else decoded
}

private fun readResponseBody(body: ResponseBody?): String {
    if (body == null) return ""
    val bytes = body.bytes()
    return runCatching {
        val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
        String(bytes, charset)
    }.getOrElse {
        String(bytes, Charsets.UTF_8)
    }
}

internal actual fun openAddonConfigurator(
    url: String,
    title: String,
    onInstallUrlCaptured: (String) -> Unit,
): Boolean = WindowsAddonConfigurator.open(
    url = url,
    title = title,
    onInstallUrlCaptured = onInstallUrlCaptured,
)

private val addonMarketplaceCachePath by lazy {
    DesktopStorage.cacheDir.resolve("addon_marketplace_cache.json")
}

internal actual fun loadAddonMarketplaceCache(): String? = runCatching {
    val path = addonMarketplaceCachePath
    if (Files.isRegularFile(path)) Files.readString(path, Charsets.UTF_8) else null
}.getOrNull()

internal actual fun saveAddonMarketplaceCache(payload: String) {
    runCatching {
        val path = addonMarketplaceCachePath
        path.parent?.let { Files.createDirectories(it) }
        Files.writeString(path, payload, Charsets.UTF_8)
    }
}

internal actual fun isEmbeddedAddonConfiguratorSupported(): Boolean =
    WindowsAddonConfigurator.isSupported()

@Composable
internal actual fun EmbeddedAddonWebView(
    url: String,
    controller: EmbeddedAddonWebViewController,
    onInstallUrlCaptured: (String) -> Unit,
    onNavigationStateChanged: (isLoading: Boolean, canGoBack: Boolean, currentUrl: String) -> Unit,
    onClosed: () -> Unit,
    modifier: Modifier,
) {
    val platformDensity = LocalNuvioPlatformDensity.current
    val latestOnCaptured by rememberUpdatedState(onInstallUrlCaptured)
    val latestOnStateChanged by rememberUpdatedState(onNavigationStateChanged)
    val latestOnClosed by rememberUpdatedState(onClosed)
    val handleRef = remember(url) { AtomicLong(0L) }

    val hostCanvas = remember(url) {
        object : Canvas() {
            private var attachedForUrl = false

            init {
                background = java.awt.Color(0x0D, 0x0D, 0x0D)
                addComponentListener(object : ComponentAdapter() {
                    override fun componentResized(e: ComponentEvent?) {
                        val h = handleRef.get()
                        if (h > 0L) {
                            WindowsAddonConfigurator.syncBounds(h)
                        }
                    }

                    override fun componentShown(e: ComponentEvent?) {
                        val h = handleRef.get()
                        if (h > 0L) {
                            WindowsAddonConfigurator.syncBounds(h)
                        }
                    }
                })
            }

            override fun paint(g: Graphics) {
                g.color = java.awt.Color(0x0D, 0x0D, 0x0D)
                g.fillRect(0, 0, width, height)
            }

            override fun addNotify() {
                super.addNotify()
                if (!attachedForUrl && isDisplayable) {
                    attachedForUrl = true
                    val parentHwnd = runCatching {
                        AwtNativeViewResolver.resolveNativeViewPointer(this)
                    }.getOrDefault(0L)
                    if (parentHwnd != 0L) {
                        var attachedHandle = 0L
                        val handle = WindowsAddonConfigurator.attachChild(
                            parentHwnd = parentHwnd,
                            url = url,
                            onInstallUrlCaptured = { captured ->
                                SwingUtilities.invokeLater { latestOnCaptured(captured) }
                            },
                            onNavigationStateChanged = { loading, canBack, curUrl ->
                                SwingUtilities.invokeLater {
                                    latestOnStateChanged(loading, canBack, curUrl)
                                }
                            },
                            onClosed = {
                                val h = attachedHandle
                                if (h > 0L) {
                                    handleRef.compareAndSet(h, 0L)
                                }
                                SwingUtilities.invokeLater { latestOnClosed() }
                            },
                        )
                        attachedHandle = handle
                        handleRef.set(handle)
                        controller.onGoBack = {
                            val h = handleRef.get()
                            if (h > 0L) WindowsAddonConfigurator.goBack(h)
                        }
                        controller.onReload = {
                            val h = handleRef.get()
                            if (h > 0L) WindowsAddonConfigurator.reload(h)
                        }
                        if (handle > 0L) {
                            WindowsAddonConfigurator.syncBounds(handle)
                        }
                    }
                }
            }

            override fun removeNotify() {
                attachedForUrl = false
                controller.onGoBack = null
                controller.onReload = null
                val h = handleRef.getAndSet(0L)
                if (h > 0L) {
                    WindowsAddonConfigurator.close(h)
                }
                super.removeNotify()
            }
        }
    }

    DisposableEffect(url) {
        onDispose {
            controller.onGoBack = null
            controller.onReload = null
            val h = handleRef.getAndSet(0L)
            if (h > 0L) {
                WindowsAddonConfigurator.close(h)
            }
        }
    }

    CompositionLocalProvider(LocalDensity provides platformDensity) {
        SwingPanel(
            factory = { hostCanvas },
            modifier = modifier,
            background = Color(0xFF0D0D0D),
        )
    }
}
