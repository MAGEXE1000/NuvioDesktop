package com.nuvio.app

import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.nuvio.app.features.autosync.AutoSyncPreferencesDesktop
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.SwingWindow
import androidx.compose.ui.configureSwingGlobalsForCompose
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import co.touchlab.kermit.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.deeplink.handleAppUrl
import com.nuvio.app.core.diagnostics.SentryInitializer
import com.nuvio.app.core.nativeopt.WindowsRustCore
import com.nuvio.app.core.storage.DesktopJnaBootstrap
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.window.DesktopSystemTrayIcon
import com.nuvio.app.core.window.shouldHideWindowToTray
import com.nuvio.app.core.ui.AppPresenceState
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.PresenceSnapshot
import com.nuvio.app.core.ui.ProvideDesktopWindowInsets
import com.nuvio.app.core.ui.platformTouchScroll
import com.nuvio.app.features.discordrpc.DiscordPresenceManager
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.plugins.configureDesktopQuickJsLibrary
import com.nuvio.app.features.player.DesktopNextEpisodePrewarmer
import com.nuvio.app.features.player.NextEpisodePrewarmerRegistry
import com.nuvio.app.features.player.PlatformPlayerSurface
import com.nuvio.app.features.player.PlayerCommand
import com.nuvio.app.features.player.PlayerControllerBridge
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.desktop.DesktopAppFullscreenController
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture
import com.nuvio.app.features.player.desktop.DesktopWindowGeometry
import com.nuvio.app.features.player.desktop.DesktopWindowModeStorage
import com.nuvio.app.features.player.desktop.AwtNativeViewResolver
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import com.nuvio.app.features.player.desktop.alignWindowsSkiaCanvasToClientRect
import com.nuvio.app.features.player.desktop.applyNativeDesktopWindowChrome
import com.nuvio.app.features.player.desktop.configureMacosWindowBeforePeer
import com.nuvio.app.features.player.desktop.installDesktopAppFullscreenShortcuts
import com.nuvio.app.features.player.desktop.installWindowsSkiaCanvasAlignment
import com.nuvio.app.features.player.desktop.macosTitleBarDoubleClick
import com.nuvio.app.features.player.desktop.MacosAppMenuBar
import com.nuvio.app.features.player.desktop.preloadNativePlayerBridgeAsync
import com.nuvio.app.features.player.desktop.registerDesktopAppFullscreenToggle
import com.nuvio.app.features.player.desktop.trackMaximizedBoundsForCurrentScreen
import com.nuvio.app.features.preload.DesktopPreloadManager
import com.nuvio.app.features.preload.DesktopPreloadManagerRegistry
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.settings.AppIconPlatform
import com.nuvio.app.features.settings.AppIconRepository
import com.nuvio.app.features.settings.DesktopPerformanceControl
import com.nuvio.app.features.settings.DesktopPerformanceControlRegistry
import com.nuvio.app.features.settings.DesktopTraySettings
import com.nuvio.app.features.settings.WindowsAppShortcutIconUpdater
import com.nuvio.app.features.settings.applyDesktopRendererPreference
import com.nuvio.app.features.settings.transparentPreviewResource
import com.nuvio.app.features.usenet.DesktopUsenetEngineHost
import com.nuvio.app.features.usenet.UsenetPlatform
import java.awt.Component
import java.awt.Container
import java.awt.Desktop
import java.awt.Frame
import java.awt.Image
import java.awt.Window
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.awt.Color as AwtColor
import javax.imageio.ImageIO
import javax.swing.JComponent
import javax.swing.SwingUtilities
import kotlin.system.exitProcess
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.desktop_tray_open
import nuvio.composeapp.generated.resources.desktop_tray_quit

private val NuvioDesktopNativeBackground = AwtColor(0x0D, 0x0D, 0x0D)
private const val MacosDarkAquaAppearance = "NSAppearanceNameDarkAqua"
private val log = Logger.withTag("DesktopMain")

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    if (System.getenv("NUVIO_ALLOW_MULTI_INSTANCE") != "1") {
        DesktopSingleInstanceManager.acquireOrExit(DesktopStorage.rootDir, args)
    }
    // On Linux, initialize GTK BEFORE AWT/Compose/Skia to prevent GdkDisplayManager
    // type registration conflict (Skiko partially loads GDK without full GTK init).
    if (System.getProperty("os.name", "").lowercase().contains("linux")) {
        runCatching { NativePlayerBridge.initGtkEarly() }
    }
    applyDesktopRendererPreference()
    ensureComposeSmoothScrollingDisabled()
    configureDesktopChrome()
    configureLinuxSwingGlobalsBeforeAwt()
    handleDesktopLaunchArgs(args)
    // Load cached profile data synchronously so the profile color is available
    // on the very first Compose frame (matching Android's SharedPreferences behavior).
    ProfileRepository.loadCachedProfiles()
    AppIconRepository.ensureLoaded()
    DesktopPerformanceControlRegistry.current = DesktopPerformanceControl
    DesktopPreloadManagerRegistry.current = DesktopPreloadManager
    NextEpisodePrewarmerRegistry.prewarmer = DesktopNextEpisodePrewarmer
    // Defer all non-frame-1 services and heavy native DLL loads (libmpv/player_bridge) until
    // after the window has opened, painted frame 1, and hydrated Home without DLL loader lock
    // or AV-scan contention.
    Thread {
        runCatching { Thread.sleep(2_500L) }
        runCatching { DesktopJnaBootstrap.configure() }
        runCatching { DesktopPerformanceControl.applyEngineTuningOnStartup() }
        runCatching { configureDesktopQuickJsLibrary() }
        runCatching { installDesktopOpenUriHandler() }
        runCatching { registerWindowsProtocolHandlers() }
        runCatching { AutoSyncPreferencesDesktop.initialize() }
        runCatching { DesktopPreloadManager.ensureLoaded() }
        runCatching { PlayerSettingsRepository.refreshDesktopExternalPlayer() }
        runCatching { P2pStreamingEngine.pruneIdleCachesNow() }
        if (System.getenv("NUVIO_ENABLE_SENTRY") == "1") {
            runCatching { SentryInitializer.start() }
        }
        runCatching { Thread.sleep(3_000L) }
        runCatching { DesktopPerformanceControl.applyStartupSettings() }
        preloadNativePlayerBridgeAsync()
        if (System.getenv("NUVIO_DISABLE_DISCORD_RPC") != "1") {
            runCatching { DiscordPresenceManager.start() }
        }
    }.apply {
        name = "nuvio-desktop-deferred-init"
        isDaemon = true
        priority = Thread.NORM_PRIORITY - 1
        start()
    }

    application {
        val appIconState by AppIconRepository.state.collectAsState()
        val closeToTrayEnabled by DesktopTraySettings.closeToTray.collectAsState()
        val trayController = remember { mutableStateOf<DesktopSystemTrayIcon?>(null) }
        val mainWindow = remember { mutableStateOf<ComposeWindow?>(null) }
        val trayOpenLabel = stringResource(Res.string.desktop_tray_open)
        val trayQuitLabel = stringResource(Res.string.desktop_tray_quit)
        val smokePlayerUrl = (
            System.getProperty("nuvio.desktop.smokePlayerUrl")
                ?: System.getenv("NUVIO_DESKTOP_SMOKE_PLAYER_URL")
            )
            ?.takeIf { it.isNotBlank() }
        val wasFullscreenOnLastExit = remember {
            val saved = DesktopWindowModeStorage.loadWasFullscreen()
            if (DesktopHostOs.current == DesktopHostOs.WINDOWS && saved) {
                DesktopWindowModeStorage.saveWasFullscreen(false)
            }
            saved
        }
        val wasMaximizedOnLastExit = remember { DesktopWindowModeStorage.loadWasMaximized() }
        val savedGeometry = remember { DesktopWindowModeStorage.loadWindowedGeometry() }
        val restoresMaximizedWindowPlacement = DesktopHostOs.current != DesktopHostOs.MACOS
        val initialPlacement = when {
            wasFullscreenOnLastExit && DesktopHostOs.current != DesktopHostOs.WINDOWS -> {
                WindowPlacement.Fullscreen
            }
            wasMaximizedOnLastExit == false && savedGeometry != null -> {
                WindowPlacement.Floating
            }
            restoresMaximizedWindowPlacement -> {
                WindowPlacement.Maximized
            }
            else -> WindowPlacement.Floating
        }
        val isStartingMaximizedOrFullscreen =
            initialPlacement == WindowPlacement.Maximized || initialPlacement == WindowPlacement.Fullscreen
        val maxScreenBounds = remember {
            runCatching {
                java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            }.getOrNull()
        }
        val initialWidth = when {
            isStartingMaximizedOrFullscreen && maxScreenBounds != null -> maxScreenBounds.width.dp
            savedGeometry != null -> savedGeometry.width.dp
            else -> 1280.dp
        }
        val initialHeight = when {
            isStartingMaximizedOrFullscreen && maxScreenBounds != null -> maxScreenBounds.height.dp
            savedGeometry != null -> savedGeometry.height.dp
            else -> 820.dp
        }
        val windowState = rememberWindowState(
            width = initialWidth,
            height = initialHeight,
            position = savedGeometry?.let { WindowPosition.Absolute(x = it.x.dp, y = it.y.dp) }
                ?: WindowPosition.PlatformDefault,
            // Windows fullscreen is emulated natively (see DesktopAppFullscreenController)
            // rather than driven by WindowPlacement, so it's restored separately below.
            placement = initialPlacement,
        )
        val fullscreenController = remember { DesktopAppFullscreenController() }
        val closing = remember { AtomicBoolean(false) }
        val quitApplication: () -> Unit = {
            if (closing.compareAndSet(false, true)) {
                trayController.value?.let { controller ->
                    runCatching { controller.remove() }
                    trayController.value = null
                }
                Window.getWindows().forEach { openWindow ->
                    runCatching {
                        openWindow.isVisible = false
                        openWindow.dispose()
                    }
                }
                exitApplication()
                Thread({
                    runCatching { Thread.sleep(2_500L) }
                    Runtime.getRuntime().halt(0)
                }, "nuvio-shutdown-watchdog").apply {
                    isDaemon = true
                    start()
                }
                Thread({
                    runCatching { WindowsRustCore.setPlaybackQos(false) }
                    runCatching { UsenetPlatform.onAppBackgrounded() }
                    runCatching { DesktopUsenetEngineHost.stopAll() }
                    runCatching { DiscordPresenceManager.shutdown(500L) }
                    runCatching { DesktopPreloadManager.shutdownBlocking(800L) }
                    runCatching { P2pStreamingEngine.shutdownBlocking(1_200L) }
                    runCatching { SentryInitializer.close() }
                    runCatching { DesktopSingleInstanceManager.release() }
                    exitProcess(0)
                }, "nuvio-shutdown-exit").apply {
                    isDaemon = true
                    start()
                }
            }
        }
        val closeApplication: () -> Unit = {
            val window = mainWindow.value
            if (
                window != null &&
                shouldHideWindowToTray(
                    closeToTrayEnabled = closeToTrayEnabled,
                    trayIconInstalled = trayController.value?.isInstalled == true,
                )
            ) {
                val isPlaying = (AppPresenceState.current.value as? PresenceSnapshot.Player)?.isPlaying == true
                if (DesktopPlayerPictureInPicture.isEnabled) {
                    runCatching { DesktopPlayerPictureInPicture.clear() }
                }
                if (isPlaying) {
                    runCatching { PlayerControllerBridge.dispatch(PlayerCommand.TogglePlayback) }
                }
                window.isVisible = false
            } else {
                quitApplication()
            }
        }

        SwingWindow(
            onCloseRequest = closeApplication,
            title = if (smokePlayerUrl == null) "Nuvio" else "Nuvio Player Smoke",
            state = windowState,
            icon = if (DesktopHostOs.current == DesktopHostOs.WINDOWS) {
                null
            } else {
                painterResource(appIconState.selected.transparentPreviewResource)
            },
            init = { composeWindow ->
                configureMacosWindowBeforePeer(composeWindow)
                applyDarkNativeBackground(composeWindow)
            },
        ) {
            MacosAppMenuBar(
                onCloseRequest = closeApplication,
                onMinimizeRequest = { windowState.isMinimized = true },
            )
            SideEffect {
                mainWindow.value = window
                applyDarkNativeBackground(window)
            }
            LaunchedEffect(
                window,
                appIconState.selected,
                closeToTrayEnabled,
                trayOpenLabel,
                trayQuitLabel,
            ) {
                if (!closeToTrayEnabled || !DesktopTraySettings.isSupported) return@LaunchedEffect
                val image = withContext(Dispatchers.IO) {
                    loadDesktopTrayImage(appIconState.selected.key)
                }
                if (image == null) {
                    DesktopTraySettings.setCloseToTray(false)
                    return@LaunchedEffect
                }
                val controller = DesktopSystemTrayIcon(
                    image = image,
                    openLabel = trayOpenLabel,
                    quitLabel = trayQuitLabel,
                )
                try {
                    val installed = withContext(Dispatchers.Main) {
                        controller.install(
                            onOpen = {
                                SwingUtilities.invokeLater {
                                    windowState.isMinimized = false
                                    (window as? Frame)?.let { frame ->
                                        val state = frame.extendedState
                                        if ((state and Frame.ICONIFIED) != 0) {
                                            frame.extendedState = state and Frame.ICONIFIED.inv()
                                        }
                                    }
                                    window.isVisible = true
                                    if (DesktopHostOs.current == DesktopHostOs.WINDOWS && window.isDisplayable) {
                                        runCatching {
                                            val hwnd = AwtNativeViewResolver.resolveNativeViewPointer(window)
                                            WindowsRustCore.bringWindowToFront(hwnd)
                                        }
                                    }
                                    window.toFront()
                                    window.requestFocus()
                                }
                            },
                            onQuit = { SwingUtilities.invokeLater { quitApplication() } },
                        )
                    }
                    if (installed) {
                        trayController.value = controller
                    } else {
                        DesktopTraySettings.setCloseToTray(false)
                        return@LaunchedEffect
                    }
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        SwingUtilities.invokeLater {
                            controller.remove()
                            if (trayController.value === controller) {
                                trayController.value = null
                            }
                        }
                    }
                }
            }
            LaunchedEffect(window, appIconState.selected) {
                val selectedIcon = appIconState.selected
                val (images, icoFile) = withContext(Dispatchers.IO) {
                    val imgs = AppIconPlatform.loadWindowIconImages(selectedIcon)
                    val ico = if (DesktopHostOs.current == DesktopHostOs.WINDOWS) {
                        WindowsAppShortcutIconUpdater.extractIconFile(selectedIcon)
                    } else {
                        null
                    }
                    imgs to ico
                }
                SwingUtilities.invokeLater {
                    if (images.isNotEmpty()) {
                        window.iconImages = images
                    }
                    if (DesktopHostOs.current == DesktopHostOs.WINDOWS && icoFile != null && window.isDisplayable) {
                        runCatching {
                            val hwnd = AwtNativeViewResolver.resolveNativeViewPointer(window)
                            if (hwnd != 0L) {
                                WindowsRustCore.setWindowIcon(hwnd, icoFile)
                            }
                        }
                    }
                }
            }
            LaunchedEffect(windowState) {
                snapshotFlow { windowState.isMinimized }
                    .distinctUntilChanged()
                    .collect { minimized ->
                        if (minimized) {
                            runCatching {
                                SingletonImageLoader.get(PlatformContext.INSTANCE).memoryCache?.clear()
                            }
                            withContext(Dispatchers.IO) {
                                WindowsRustCore.trimWorkingSet()
                            }
                        }
                    }
            }

            LaunchedEffect(window) {
                if (DesktopHostOs.current == DesktopHostOs.WINDOWS) {
                    withContext(Dispatchers.IO) {
                        runCatching { DesktopJnaBootstrap.configure() }
                        runCatching { WindowsRustCore.isAvailable }
                    }
                }
                applyNativeDesktopWindowChrome(window)
                if (DesktopHostOs.current == DesktopHostOs.WINDOWS) {
                    SwingUtilities.invokeLater {
                        applyDarkNativeBackground(window)
                        if (window.isDisplayable) {
                            runCatching {
                                val hwnd = AwtNativeViewResolver.resolveNativeViewPointer(window)
                                WindowsRustCore.ensureTaskbarWindow(hwnd)
                            }
                            window.toFront()
                            window.requestFocus()
                            alignWindowsSkiaCanvasToClientRect(window)
                            window.repaint()
                        }
                    }
                    delay(180L)
                    SwingUtilities.invokeLater {
                        alignWindowsSkiaCanvasToClientRect(window)
                    }
                }
                installLinuxExtendedMouseButtons()
                installWindowsTouchScroll()
                // Windows fullscreen is emulated natively and isn't reflected by
                // WindowPlacement. Do not auto-restore borderless fullscreen on cold Windows startup.
                if (DesktopHostOs.current != DesktopHostOs.WINDOWS) {
                    fullscreenController.applyRestoredFullscreenState(window, windowState, wasFullscreenOnLastExit)
                }
            }
            LaunchedEffect(windowState) {
                // Covers OS-driven placement changes too (e.g. the native macOS
                // green-button fullscreen toggle), not just our own shortcuts.
                if (DesktopHostOs.current != DesktopHostOs.WINDOWS) {
                    snapshotFlow { windowState.placement }
                        .collect { placement ->
                            DesktopWindowModeStorage.saveWasFullscreen(placement == WindowPlacement.Fullscreen)
                        }
                }
            }
            LaunchedEffect(windowState) {
                // Only persist geometry while windowed: fullscreen/native-Windows-fullscreen
                // coordinates aren't a meaningful "windowed position" to restore later.
                snapshotFlow { Triple(windowState.placement, windowState.position, windowState.size) }
                    .collect { (placement, position, size) ->
                        val isFullscreen = fullscreenController.isFullscreen(window, windowState)
                        if (!isFullscreen && restoresMaximizedWindowPlacement) {
                            DesktopWindowModeStorage.saveWasMaximized(placement == WindowPlacement.Maximized)
                        }
                        val isWindowed = placement == WindowPlacement.Floating && !isFullscreen && !windowState.isMinimized
                        if (isWindowed && position.isSpecified) {
                            DesktopWindowModeStorage.saveWindowedGeometry(
                                DesktopWindowGeometry(
                                    x = position.x.value,
                                    y = position.y.value,
                                    width = size.width.value,
                                    height = size.height.value,
                                ),
                            )
                        }
                    }
            }
            DisposableEffect(window, windowState) {
                val unregisterFullscreenToggle = registerDesktopAppFullscreenToggle(
                    handler = { targetWindow ->
                        if (targetWindow == null || targetWindow === window) {
                            fullscreenController.toggle(window, windowState)
                            DesktopWindowModeStorage.saveWasFullscreen(
                                fullscreenController.isFullscreen(window, windowState),
                            )
                        }
                    },
                    isFullscreen = { targetWindow ->
                        (targetWindow == null || targetWindow === window) &&
                            fullscreenController.isFullscreen(window, windowState)
                    },
                )
                val uninstallFullscreenShortcuts = installDesktopAppFullscreenShortcuts(
                    window = window,
                    onForceQuit = quitApplication,
                )
                val uninstallCanvasAlignment = installWindowsSkiaCanvasAlignment(window)
                val untrackMaximizedBounds = window.trackMaximizedBoundsForCurrentScreen()
                DesktopSingleInstanceManager.registerActivationHandler { forwardedArgs ->
                    if (forwardedArgs.isNotEmpty()) {
                        handleDesktopLaunchArgs(forwardedArgs.toTypedArray())
                    }
                    SwingUtilities.invokeLater {
                        windowState.isMinimized = false
                        (window as? Frame)?.let { frame ->
                            val state = frame.extendedState
                            if ((state and Frame.ICONIFIED) != 0) {
                                frame.extendedState = state and Frame.ICONIFIED.inv()
                            }
                        }
                        if (!window.isVisible) {
                            window.isVisible = true
                        }
                        if (DesktopHostOs.current == DesktopHostOs.WINDOWS) {
                            runCatching {
                                val hwnd = AwtNativeViewResolver.resolveNativeViewPointer(window)
                                WindowsRustCore.bringWindowToFront(hwnd)
                            }
                        }
                        window.toFront()
                        window.requestFocus()
                    }
                }
                onDispose {
                    DesktopSingleInstanceManager.registerActivationHandler { }
                    fullscreenController.dispose(window)
                    uninstallFullscreenShortcuts()
                    uninstallCanvasAlignment()
                    untrackMaximizedBounds()
                    unregisterFullscreenToggle()
                }
            }

            if (smokePlayerUrl == null) {
                ClickableHandCursor(window)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .platformTouchScroll()
                        .macosTitleBarDoubleClick(window = window, windowState = windowState),
                ) {
                    ProvideDesktopWindowInsets(
                        isFullscreen = windowState.placement == WindowPlacement.Fullscreen,
                    ) {
                        DesktopSmoothWheelScroll {
                            MiddleClickAutoscroll { App() }
                        }
                    }
                }
            } else {
                // The player surface reads LocalNuvioPlatformDensity, which only
                // NuvioTheme provides — the bare smoke harness must supply it too.
                NuvioTheme {
                    PlatformPlayerSurface(
                        sourceUrl = smokePlayerUrl,
                        modifier = Modifier.fillMaxSize(),
                        onControllerReady = {},
                        onSnapshot = {},
                        onError = {},
                    )
                }
            }
        }
    }
}

private fun applyDarkNativeBackground(window: ComposeWindow) {
    window.background = NuvioDesktopNativeBackground
    window.rootPane?.let { root ->
        root.background = NuvioDesktopNativeBackground
        root.isOpaque = true
        root.layeredPane?.let { layered ->
            layered.background = NuvioDesktopNativeBackground
            layered.isOpaque = true
        }
    }
    window.contentPane?.let { content ->
        content.background = NuvioDesktopNativeBackground
        (content as? JComponent)?.isOpaque = true
    }
    applyDarkNativeBackgroundRecursive(window)
}

private fun applyDarkNativeBackgroundRecursive(component: Component) {
    if (component.background != NuvioDesktopNativeBackground) {
        component.background = NuvioDesktopNativeBackground
    }
    if (component is Container) {
        for (i in 0 until component.componentCount) {
            applyDarkNativeBackgroundRecursive(component.getComponent(i))
        }
    }
}

private fun loadDesktopTrayImage(iconKey: String): Image? {
    val path = "icons/app-icon-$iconKey-transparent.png"
    val stream = Thread.currentThread().contextClassLoader.getResourceAsStream(path)
    if (stream == null) {
        log.e { "Missing tray icon resource: $path" }
        return null
    }

    return try {
        val image = stream.use(ImageIO::read)
        if (image == null || image.width <= 0 || image.height <= 0) {
            log.e { "Invalid tray icon image: $path" }
            null
        } else {
            image
        }
    } catch (error: IOException) {
        log.e(error) { "Failed to read tray icon resource: $path" }
        null
    }
}

private fun configureDesktopChrome() {
    if (System.getProperty("os.name").contains("mac", ignoreCase = true)) {
        System.setProperty("apple.awt.application.appearance", MacosDarkAquaAppearance)
        // AWT only installs a window's JMenuBar in the macOS screen menu bar when this is set
        // before AWT starts; otherwise it would be drawn inside our full-window-content window.
        System.setProperty("apple.laf.useScreenMenuBar", "true")
    }
}

// application {} applies Compose's Swing globals, which on Linux include Skiko's
// display-scale detection (it sets sun.java2d.uiScale). AWT reads that property
// once, when its graphics environment starts, and installDesktopOpenUriHandler()
// starts it before application {} runs, which left the UI at 1x on HiDPI Linux
// desktops (#514). Apply the globals before anything touches AWT.
@OptIn(ExperimentalComposeUiApi::class)
private fun configureLinuxSwingGlobalsBeforeAwt() {
    if (DesktopHostOs.current != DesktopHostOs.LINUX) return
    if (System.getProperty("compose.application.configure.swing.globals") != "true") return
    // Skiko's detection overwrites sun.java2d.uiScale, so keep an explicitly
    // set scale (the documented #514 workaround) working by skipping it.
    configureSwingGlobalsForCompose(
        useAutoDpiOnLinux = System.getProperty("sun.java2d.uiScale") == null &&
            System.getProperty("skiko.linux.autodpi", "true") == "true",
    )
}

private fun installDesktopOpenUriHandler() {
    if (!Desktop.isDesktopSupported()) return
    val desktop = runCatching { Desktop.getDesktop() }.getOrNull() ?: return
    if (!desktop.isSupported(Desktop.Action.APP_OPEN_URI)) return

    runCatching {
        desktop.setOpenURIHandler { event ->
            event.uri
                ?.toString()
                ?.trim()
                ?.takeIf(::isDesktopAppUrl)
                ?.let(::handleAppUrl)
        }
    }
}

private fun handleDesktopLaunchArgs(args: Array<String>) {
    args.asSequence()
        .map(String::trim)
        .filter(::isDesktopAppUrl)
        .forEach(::handleAppUrl)
}

private fun isDesktopAppUrl(value: String): Boolean =
    value.startsWith("nuvio://", ignoreCase = true) ||
        value.startsWith("stremio://", ignoreCase = true)
