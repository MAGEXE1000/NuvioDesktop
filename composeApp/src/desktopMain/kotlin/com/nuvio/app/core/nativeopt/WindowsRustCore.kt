package com.nuvio.app.core.nativeopt

import com.nuvio.app.core.storage.DesktopCache
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.LongByReference
import java.io.File
import java.nio.file.Path

private interface NuvioRustCoreLibrary : Library {
    fun nuvio_rust_core_version(): Int
    fun nuvio_trim_working_set(): Int
    fun nuvio_set_playback_qos(active: Int): Int
    fun nuvio_apply_window_chrome(
        hwnd: Long,
        darkMode: Int,
        captionRgb: Int,
        borderRgb: Int,
        textRgb: Int,
    ): Int
    fun nuvio_ensure_taskbar_window(hwnd: Long): Int
    fun nuvio_set_tool_window(hwnd: Long): Int
    fun nuvio_bring_window_to_front(hwnd: Long): Int
    fun nuvio_allow_set_foreground_window(pid: Int): Int
    fun nuvio_set_window_icon(hwnd: Long, icoPathPtr: ByteArray, icoPathLen: Long): Int
    fun nuvio_notify_shell_icon_change(): Int
    fun nuvio_notify_shell_item_updated(pathPtr: ByteArray, pathLen: Long): Int
    fun nuvio_cache_write_atomic(
        pathPtr: ByteArray,
        pathLen: Long,
        dataPtr: ByteArray,
        dataLen: Long,
    ): Int

    fun nuvio_cache_read_verified(
        pathPtr: ByteArray,
        pathLen: Long,
        outBuf: Pointer?,
        outCap: Long,
        outLen: LongByReference,
    ): Int
}

internal object WindowsRustCore {
    private const val DLL_NAME = "nuvio_rust_core.dll"
    private const val EXPECTED_VERSION = 1

    private val library: NuvioRustCoreLibrary? by lazy { loadLibrary() }

    @Volatile
    var isPlaybackActive: Boolean = false
        private set

    val isAvailable: Boolean
        get() = library != null

    fun version(): Int = runCatching { library?.nuvio_rust_core_version() ?: 0 }.getOrDefault(0)

    fun trimWorkingSet(): Boolean {
        val lib = library ?: return false
        return runCatching { lib.nuvio_trim_working_set() == 1 }.getOrDefault(false)
    }

    fun setPlaybackQos(active: Boolean): Boolean {
        isPlaybackActive = active
        val lib = library ?: return false
        return runCatching { lib.nuvio_set_playback_qos(if (active) 1 else 0) == 1 }.getOrDefault(false)
    }

    fun applyWindowChrome(
        windowHwnd: Long,
        darkMode: Boolean,
        captionColorRgb: Int,
        borderColorRgb: Int,
        textColorRgb: Int,
    ): Boolean {
        if (windowHwnd == 0L) return false
        val lib = library ?: return false
        return runCatching {
            lib.nuvio_apply_window_chrome(
                hwnd = windowHwnd,
                darkMode = if (darkMode) 1 else 0,
                captionRgb = captionColorRgb,
                borderRgb = borderColorRgb,
                textRgb = textColorRgb,
            ) == 1
        }.getOrDefault(false)
    }

    fun ensureTaskbarWindow(windowHwnd: Long): Boolean {
        if (windowHwnd == 0L) return false
        val lib = library ?: return false
        return runCatching { lib.nuvio_ensure_taskbar_window(windowHwnd) == 1 }.getOrDefault(false)
    }

    fun setToolWindow(windowHwnd: Long): Boolean {
        if (windowHwnd == 0L) return false
        val lib = library ?: return false
        return runCatching { lib.nuvio_set_tool_window(windowHwnd) == 1 }.getOrDefault(false)
    }

    fun bringWindowToFront(windowHwnd: Long): Boolean {
        if (windowHwnd == 0L) return false
        val lib = library ?: return false
        return runCatching { lib.nuvio_bring_window_to_front(windowHwnd) == 1 }.getOrDefault(false)
    }

    fun allowSetForegroundWindow(pid: Long): Boolean {
        if (pid <= 0L || pid > Int.MAX_VALUE.toLong()) return false
        val lib = library ?: return false
        return runCatching { lib.nuvio_allow_set_foreground_window(pid.toInt()) == 1 }.getOrDefault(false)
    }

    fun setWindowIcon(windowHwnd: Long, icoFile: Path): Boolean {
        if (windowHwnd == 0L) return false
        val lib = library ?: return false
        val pathBytes = icoFile.toAbsolutePath().toString().toByteArray(Charsets.UTF_8)
        if (pathBytes.isEmpty()) return false
        return runCatching {
            lib.nuvio_set_window_icon(
                hwnd = windowHwnd,
                icoPathPtr = pathBytes,
                icoPathLen = pathBytes.size.toLong(),
            ) == 1
        }.getOrDefault(false)
    }

    fun notifyShellIconChange(): Boolean {
        val lib = library ?: return false
        return runCatching { lib.nuvio_notify_shell_icon_change() == 1 }.getOrDefault(false)
    }

    fun notifyShellItemUpdated(path: Path): Boolean {
        val lib = library ?: return false
        val pathBytes = path.toAbsolutePath().toString().toByteArray(Charsets.UTF_8)
        if (pathBytes.isEmpty()) return false
        return runCatching {
            lib.nuvio_notify_shell_item_updated(
                pathPtr = pathBytes,
                pathLen = pathBytes.size.toLong(),
            ) == 1
        }.getOrDefault(false)
    }

    fun writeCacheAtomic(path: Path, bytes: ByteArray): Boolean {
        val lib = library ?: return false
        val pathBytes = path.toAbsolutePath().toString().toByteArray(Charsets.UTF_8)
        if (pathBytes.isEmpty()) return false
        return runCatching {
            lib.nuvio_cache_write_atomic(
                pathPtr = pathBytes,
                pathLen = pathBytes.size.toLong(),
                dataPtr = bytes,
                dataLen = bytes.size.toLong(),
            ) == 1
        }.getOrDefault(false)
    }

    fun readCacheVerified(path: Path): ByteArray? {
        val lib = library ?: return null
        val pathBytes = path.toAbsolutePath().toString().toByteArray(Charsets.UTF_8)
        if (pathBytes.isEmpty()) return null
        return runCatching {
            val neededRef = LongByReference(0L)
            val probe = lib.nuvio_cache_read_verified(
                pathPtr = pathBytes,
                pathLen = pathBytes.size.toLong(),
                outBuf = null,
                outCap = 0L,
                outLen = neededRef,
            )
            val size = neededRef.value
            if (probe != -2 || size < 0L || size > 64L * 1024L * 1024L) {
                return@runCatching if (probe == 1 && size == 0L) ByteArray(0) else null
            }
            if (size == 0L) return@runCatching ByteArray(0)

            val buffer = Memory(size)
            val actualRef = LongByReference(0L)
            val readRc = lib.nuvio_cache_read_verified(
                pathPtr = pathBytes,
                pathLen = pathBytes.size.toLong(),
                outBuf = buffer,
                outCap = size,
                outLen = actualRef,
            )
            if (readRc != 1) return@runCatching null
            val actual = actualRef.value.toInt()
            buffer.getByteArray(0L, actual)
        }.getOrNull()
    }

    private fun loadLibrary(): NuvioRustCoreLibrary? {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return null
        com.nuvio.app.core.storage.DesktopJnaBootstrap.configure()
        val dllPath = resolveDllFile() ?: return null
        return runCatching {
            val loaded = Native.load(dllPath.absolutePath, NuvioRustCoreLibrary::class.java)
            loaded.takeIf { it.nuvio_rust_core_version() == EXPECTED_VERSION }
        }.getOrNull()
    }

    private fun resolveDllFile(): File? {
        val resourcesDir = System.getProperty("compose.application.resources.dir")
            ?.takeIf(String::isNotBlank)
            ?.let(::File)
        val candidates = listOfNotNull(
            resourcesDir?.resolve("native/windows/$DLL_NAME"),
            File("composeApp/src/desktopMain/native/windows/runtime/$DLL_NAME"),
            File("src/desktopMain/native/windows/runtime/$DLL_NAME"),
            File("native-rust/nuvio_rust_core/target/release/$DLL_NAME"),
            File("../native-rust/nuvio_rust_core/target/release/$DLL_NAME"),
        )
        candidates.firstOrNull { it.isFile }?.let { return it }

        val resourceUrl = WindowsRustCore::class.java.getResource("/native/windows/$DLL_NAME") ?: return null
        return runCatching {
            val dir = DesktopCache.installVersionedResources(
                namespace = "rust-core/windows",
                resources = mapOf(DLL_NAME to resourceUrl),
            ).toFile()
            dir.resolve(DLL_NAME).takeIf(File::isFile)
        }.getOrNull()
    }
}
