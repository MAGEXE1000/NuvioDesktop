package com.nuvio.app.features.settings

import com.nuvio.app.core.storage.DesktopStorage

import com.nuvio.app.core.nativeopt.WindowsRustCore
import com.nuvio.app.features.player.desktop.AwtNativeViewResolver
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.nuvio.app.DesktopSingleInstanceManager
import java.awt.Window
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.system.exitProcess

internal actual object AppIconPlatform {
    actual val isSupported: Boolean = true
    actual val requiresCloseConfirmation: Boolean = true

    private val store = DesktopStorage.store("nuvio_app_icon")
    private const val selectedIconKey = "selected_icon"
    private const val selectedIconKeyKey = "selected_icon_key"

    actual fun loadSelectedIconKey(): String? = store.getString(selectedIconKeyKey)

    actual fun saveSelectedIconKey(key: String) = store.putString(selectedIconKeyKey, key)

    actual fun currentIconName(): String? = store.getString(selectedIconKey)

    actual suspend fun activateIcon(name: String?): Boolean {
        val option = AppIconOption.fromPlatformName(name)
        store.putString(selectedIconKey, name)
        saveSelectedIconKey(option.key)
        when (DesktopHostOs.current) {
            DesktopHostOs.WINDOWS -> {
                val icoFile = withContext(Dispatchers.IO) {
                    WindowsAppShortcutIconUpdater.update(option)
                        ?: WindowsAppShortcutIconUpdater.extractIconFile(option)
                }
                val awtIcons = withContext(Dispatchers.IO) { loadWindowIconImages(option) }
                SwingUtilities.invokeLater {
                    Window.getWindows().forEach { win ->
                        if (win.isDisplayable) {
                            if (awtIcons.isNotEmpty()) {
                                win.iconImages = awtIcons
                            }
                            if (icoFile != null) {
                                runCatching {
                                    val hwnd = AwtNativeViewResolver.resolveNativeViewPointer(win)
                                    if (hwnd != 0L) {
                                        WindowsRustCore.setWindowIcon(hwnd, icoFile)
                                    }
                                }
                            }
                        }
                    }
                }
                restartWindowsApp()
            }
            DesktopHostOs.MACOS -> {
                MacAppIconUpdater.updateAsync(option) {
                    MacAppIconUpdater.restartAsync()
                }
            }
            else -> Unit
        }
        return true
    }

    internal fun loadWindowIconImages(icon: AppIconOption): List<BufferedImage> {
        val iconPath = "icons/app-icon-${icon.key}-transparent.png"
        val base = runCatching {
            WindowsAppShortcutIconUpdater.openResourceStream(iconPath)?.use { stream ->
                ImageIO.read(stream)
            }
        }.getOrNull() ?: return emptyList()
        val sizes = listOf(16, 24, 32, 48, 64, 128, 256)
        return sizes.map { size ->
            if (base.width == size && base.height == size) {
                base
            } else {
                BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB).also { scaled ->
                    val g = scaled.createGraphics()
                    try {
                        g.setRenderingHint(
                            java.awt.RenderingHints.KEY_INTERPOLATION,
                            java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC,
                        )
                        g.setRenderingHint(
                            java.awt.RenderingHints.KEY_RENDERING,
                            java.awt.RenderingHints.VALUE_RENDER_QUALITY,
                        )
                        g.setRenderingHint(
                            java.awt.RenderingHints.KEY_ANTIALIASING,
                            java.awt.RenderingHints.VALUE_ANTIALIAS_ON,
                        )
                        g.drawImage(base, 0, 0, size, size, null)
                    } finally {
                        g.dispose()
                    }
                }
            }
        }
    }

    internal fun resolveWindowsLauncherPath(): Path? {
        val jpackageAppPath = System.getProperty("jpackage.app-path")
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let { Paths.get(it) }
        val appHome = System.getProperty("compose.application.home")?.let { Paths.get(it) }
        val installedLauncher = appHome?.parent?.resolve("Nuvio.exe")
        val parentLauncher = ProcessHandle.current().parent().orElse(null)?.info()?.command()?.orElse(null)?.let { Paths.get(it) }
        val currentLauncher = ProcessHandle.current().info().command().orElse(null)?.let { Paths.get(it) }
        val candidates = listOfNotNull(jpackageAppPath, installedLauncher, parentLauncher, currentLauncher)
        return candidates.firstOrNull {
            Files.isRegularFile(it) && it.fileName.toString().equals("Nuvio.exe", ignoreCase = true)
        } ?: candidates.firstOrNull(Files::isRegularFile)
    }

    private fun restartWindowsApp() {
        Thread({
            runCatching {
                Thread.sleep(350)
                val launcher = resolveWindowsLauncherPath() ?: return@runCatching
                // Release single-instance lock BEFORE spawning the new process so the relaunched
                // Nuvio.exe acquires ownership immediately instead of exiting into this dying PID.
                DesktopSingleInstanceManager.release()
                ProcessBuilder(launcher.toString()).start()
                exitProcess(0)
            }
        }, "Nuvio Windows app restart").apply {
            isDaemon = false
            start()
        }
    }
}