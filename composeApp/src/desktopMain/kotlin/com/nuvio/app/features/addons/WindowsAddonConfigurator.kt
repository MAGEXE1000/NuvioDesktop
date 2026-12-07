package com.nuvio.app.features.addons

import com.nuvio.app.core.nativeopt.WindowsRustCore
import com.nuvio.app.core.storage.DesktopCache
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.player.desktop.AwtNativeViewResolver
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import java.awt.Window
import java.io.File
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

private fun interface OnUrlCapturedCallback : Callback {
    fun invoke(urlUtf8: Pointer?, userData: Long)
}

private fun interface OnStateChangedCallback : Callback {
    fun invoke(isLoading: Int, canGoBack: Int, urlUtf8: Pointer?, userData: Long)
}

private fun interface OnClosedCallback : Callback {
    fun invoke(userData: Long)
}

private interface NuvioAddonWebViewLibrary : Library {
    fun nuvio_addon_webview_is_supported(): Int
    fun nuvio_addon_webview_open(
        ownerHwnd: Long,
        urlUtf8: ByteArray,
        titleUtf8: ByteArray,
        userDataDirUtf8: ByteArray?,
        onUrlCaptured: OnUrlCapturedCallback,
        onClosed: OnClosedCallback,
        userData: Long,
    ): Long

    fun nuvio_addon_webview_attach_child(
        parentHwnd: Long,
        urlUtf8: ByteArray,
        userDataDirUtf8: ByteArray?,
        onUrlCaptured: OnUrlCapturedCallback,
        onStateChanged: OnStateChangedCallback,
        onClosed: OnClosedCallback,
        userData: Long,
    ): Long

    fun nuvio_addon_webview_sync_bounds(handle: Long)
    fun nuvio_addon_webview_go_back(handle: Long)
    fun nuvio_addon_webview_reload(handle: Long)
    fun nuvio_addon_webview_close(handle: Long)
}

internal object WindowsAddonConfigurator {
    private const val WEBVIEW_DLL_NAME = "nuvio_addon_webview.dll"
    private const val LOADER_DLL_NAME = "WebView2Loader.dll"

    private data class ActiveSession(
        val onUrlCaptured: OnUrlCapturedCallback,
        val onStateChanged: OnStateChangedCallback?,
        val onClosed: OnClosedCallback,
    )

    private val library: NuvioAddonWebViewLibrary? by lazy { loadLibrary() }
    private val nextSessionToken = AtomicLong(1L)
    private val activeSessions = ConcurrentHashMap<Long, ActiveSession>()

    fun isSupported(): Boolean {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return false
        val lib = library ?: return false
        return runCatching { lib.nuvio_addon_webview_is_supported() == 1 }.getOrDefault(false)
    }

    fun open(
        url: String,
        title: String,
        onInstallUrlCaptured: (String) -> Unit,
    ): Boolean {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return false
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return false
        val lib = library ?: return false
        val supported = runCatching { lib.nuvio_addon_webview_is_supported() == 1 }.getOrDefault(false)
        if (!supported) return false

        val ownerHwnd = resolveActiveOwnerHwnd()
        val userDataDir = resolveUserDataDir()

        val token = nextSessionToken.getAndIncrement()
        val capturedCb = OnUrlCapturedCallback { urlPtr, _ ->
            val captured = runCatching { urlPtr?.getString(0L, "UTF-8")?.trim().orEmpty() }
                .getOrDefault("")
            if (captured.isNotEmpty()) {
                runCatching { onInstallUrlCaptured(captured) }
                if (ownerHwnd != 0L) {
                    runCatching { WindowsRustCore.bringWindowToFront(ownerHwnd) }
                }
            }
        }
        val closedCb = OnClosedCallback { sessionToken ->
            activeSessions.remove(sessionToken)
        }

        val session = ActiveSession(
            onUrlCaptured = capturedCb,
            onStateChanged = null,
            onClosed = closedCb,
        )
        activeSessions[token] = session

        val handle = runCatching {
            lib.nuvio_addon_webview_open(
                ownerHwnd = ownerHwnd,
                urlUtf8 = cleanUrl.toNullTerminatedUtf8(),
                titleUtf8 = title.ifBlank { "Configure Addon — Nuvio" }.toNullTerminatedUtf8(),
                userDataDirUtf8 = userDataDir?.toNullTerminatedUtf8(),
                onUrlCaptured = session.onUrlCaptured,
                onClosed = session.onClosed,
                userData = token,
            )
        }.getOrDefault(0L)

        if (handle <= 0L) {
            activeSessions.remove(token)
            return false
        }
        return true
    }

    fun attachChild(
        parentHwnd: Long,
        url: String,
        onInstallUrlCaptured: (String) -> Unit,
        onNavigationStateChanged: (isLoading: Boolean, canGoBack: Boolean, currentUrl: String) -> Unit,
        onClosed: () -> Unit,
    ): Long {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS || parentHwnd == 0L) return 0L
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return 0L
        val lib = library ?: return 0L
        val supported = runCatching { lib.nuvio_addon_webview_is_supported() == 1 }.getOrDefault(false)
        if (!supported) return 0L

        val userDataDir = resolveUserDataDir()
        val token = nextSessionToken.getAndIncrement()
        val capturedCb = OnUrlCapturedCallback { urlPtr, _ ->
            val captured = runCatching { urlPtr?.getString(0L, "UTF-8")?.trim().orEmpty() }
                .getOrDefault("")
            if (captured.isNotEmpty()) {
                runCatching { onInstallUrlCaptured(captured) }
            }
        }
        val stateCb = OnStateChangedCallback { isLoading, canGoBack, urlPtr, _ ->
            val currentUrl = runCatching { urlPtr?.getString(0L, "UTF-8")?.trim().orEmpty() }
                .getOrDefault("")
            runCatching { onNavigationStateChanged(isLoading != 0, canGoBack != 0, currentUrl) }
        }
        val closedCb = OnClosedCallback { sessionToken ->
            activeSessions.remove(sessionToken)
            runCatching { onClosed() }
        }

        val session = ActiveSession(
            onUrlCaptured = capturedCb,
            onStateChanged = stateCb,
            onClosed = closedCb,
        )
        activeSessions[token] = session

        val handle = runCatching {
            lib.nuvio_addon_webview_attach_child(
                parentHwnd = parentHwnd,
                urlUtf8 = cleanUrl.toNullTerminatedUtf8(),
                userDataDirUtf8 = userDataDir?.toNullTerminatedUtf8(),
                onUrlCaptured = session.onUrlCaptured,
                onStateChanged = stateCb,
                onClosed = session.onClosed,
                userData = token,
            )
        }.getOrDefault(0L)

        if (handle <= 0L) {
            activeSessions.remove(token)
            return 0L
        }
        return handle
    }

    fun syncBounds(handle: Long) {
        if (handle <= 0L) return
        val lib = library ?: return
        runCatching { lib.nuvio_addon_webview_sync_bounds(handle) }
    }

    fun goBack(handle: Long) {
        if (handle <= 0L) return
        val lib = library ?: return
        runCatching { lib.nuvio_addon_webview_go_back(handle) }
    }

    fun reload(handle: Long) {
        if (handle <= 0L) return
        val lib = library ?: return
        runCatching { lib.nuvio_addon_webview_reload(handle) }
    }

    fun close(handle: Long) {
        if (handle <= 0L) return
        val lib = library ?: return
        runCatching { lib.nuvio_addon_webview_close(handle) }
    }

    private fun resolveUserDataDir(): String? =
        runCatching {
            DesktopStorage.cacheDir.resolve("webview2")
                .also { Files.createDirectories(it) }
                .toAbsolutePath()
                .toString()
        }.getOrNull()

    private fun resolveActiveOwnerHwnd(): Long {
        val window = Window.getWindows().firstOrNull { it.isDisplayable && it.isShowing } ?: return 0L
        return runCatching { AwtNativeViewResolver.resolveNativeViewPointer(window) }.getOrDefault(0L)
    }

    private fun String.toNullTerminatedUtf8(): ByteArray {
        val utf8 = toByteArray(Charsets.UTF_8)
        return ByteArray(utf8.size + 1).apply {
            System.arraycopy(utf8, 0, this, 0, utf8.size)
        }
    }

    private fun loadLibrary(): NuvioAddonWebViewLibrary? {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return null
        val (dllFile, loaderFile) = resolveDllPair() ?: return null
        return runCatching {
            if (loaderFile != null && loaderFile.isFile) {
                runCatching { System.load(loaderFile.absolutePath) }
            }
            Native.load(dllFile.absolutePath, NuvioAddonWebViewLibrary::class.java)
        }.getOrNull()
    }

    private fun resolveDllPair(): Pair<File, File?>? {
        val resourcesDir = System.getProperty("compose.application.resources.dir")
            ?.takeIf(String::isNotBlank)
            ?.let(::File)
        val searchDirs = listOfNotNull(
            resourcesDir?.resolve("native/windows"),
            File("composeApp/src/desktopMain/native/windows/runtime"),
            File("src/desktopMain/native/windows/runtime"),
            File("native-rust/nuvio_addon_webview/target/release"),
            File("../native-rust/nuvio_addon_webview/target/release"),
        )
        for (dir in searchDirs) {
            val dll = dir.resolve(WEBVIEW_DLL_NAME)
            if (dll.isFile) {
                val loader = dir.resolve(LOADER_DLL_NAME).takeIf(File::isFile)
                return dll to loader
            }
        }

        val dllRes = WindowsAddonConfigurator::class.java.getResource("/native/windows/$WEBVIEW_DLL_NAME")
            ?: return null
        val loaderRes = WindowsAddonConfigurator::class.java.getResource("/native/windows/$LOADER_DLL_NAME")
        return runCatching {
            val resources = buildMap {
                put(WEBVIEW_DLL_NAME, dllRes)
                if (loaderRes != null) put(LOADER_DLL_NAME, loaderRes)
            }
            val dir = DesktopCache.installVersionedResources(
                namespace = "addon-webview/windows",
                resources = resources,
            ).toFile()
            val dll = dir.resolve(WEBVIEW_DLL_NAME).takeIf(File::isFile) ?: return@runCatching null
            val loader = dir.resolve(LOADER_DLL_NAME).takeIf(File::isFile)
            dll to loader
        }.getOrNull()
    }
}
