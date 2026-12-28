package com.nuvio.app.features.player.desktop

import androidx.compose.ui.unit.IntSize
import co.touchlab.kermit.Logger
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.settings.AppIconRepository
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Image
import java.awt.Insets
import java.awt.KeyboardFocusManager
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import javax.imageio.ImageIO
import javax.swing.SwingUtilities
import javax.swing.Timer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/** Persists the user's preferred PiP miniplayer width across sessions. */
internal object DesktopPlayerPipStorage {
    private const val PipWidthKey = "pip_window_width"
    private const val PersistDelayMs = 250

    private val store = DesktopStorage.store("nuvio_player_runtime")
    private var pendingWidth: Int? = null

    private val persistTimer = Timer(PersistDelayMs) {
        pendingWidth?.let { width ->
            store.putInt(PipWidthKey, width)
            pendingWidth = null
        }
    }.apply {
        isRepeats = false
    }

    fun loadPreferredWidth(): Int =
        desktopPipClampPersistedWidth(store.getInt(PipWidthKey))

    fun savePreferredWidth(width: Int, immediate: Boolean = false) {
        val clamped = desktopPipClampPersistedWidth(width)
        if (immediate) {
            persistTimer.stop()
            pendingWidth = null
            store.putInt(PipWidthKey, clamped)
        } else {
            pendingWidth = clamped
            persistTimer.restart()
        }
    }
}

/** Coordinates the independent PiP window without moving the Compose/AWT Canvas. */
internal object DesktopPlayerPictureInPicture {
    private val log = Logger.withTag("DesktopPlayerPiP")
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    @Volatile
    var isEnabled: Boolean = false
        private set

    private var host: NativePlayerHost? = null
    private var controller: NativePlayerController? = null
    internal var pipWindow: DesktopPlayerPipWindow? = null
    private var windowTitle = ""
    private var lastVideoSize = IntSize.Zero
    private var transition = false
    private var lastToggleAtMs = 0L

    @Volatile
    private var cachedIconKey: String? = null

    @Volatile
    private var cachedIconImage: Image? = null

    fun setHost(value: NativePlayerHost) = onEdt {
        host = value
    }

    fun setController(value: NativePlayerController) = onEdt {
        controller = value
    }

    fun onSurfaceCreated(player: NativePlayerController) {
        if (!isEnabled || controller !== player) return
        val pipHost = pipWindow?.videoHolderPanel ?: return
        if (!player.reparentSurface(pipHost)) {
            log.w { "failed to attach the new player surface to PiP" }
            clear()
        }
    }

    fun setWindowTitle(title: String) = onEdt {
        windowTitle = title
        pipWindow?.updateWindowTitle(title)
    }

    fun update(isPlaying: Boolean, videoSize: IntSize) = onEdt {
        lastVideoSize = videoSize
        pipWindow?.let { window ->
            if (videoSize.width > 0 && videoSize.height > 0) {
                val ratio = videoSize.width.toFloat() / videoSize.height.toFloat()
                if (abs(window.aspectRatio - ratio) < DESKTOP_PIP_ASPECT_EPSILON) return@let
                window.aspectRatio = ratio
                runCatching {
                    val windowPointer = AwtNativeViewResolver.resolveNativeViewPointer(window)
                    NativePlayerBridge.setWindowAspectRatio(windowPointer, ratio)
                }.onFailure { error -> log.w(error) { "failed to update PiP aspect ratio" } }
                if (!window.isInteracting) {
                    val nextBounds = desktopPipBoundsForAspectRatioClamped(
                        bounds = window.bounds,
                        ratio = ratio,
                        workArea = window.currentWorkArea(),
                    )
                    window.applyWindowBounds(nextBounds, notifyResized = true)
                    window.revalidate()
                }
            }
        }
    }

    fun toggle() = onEdt {
        if (!isSupportedHost()) return@onEdt
        if (transition) return@onEdt
        val now = System.currentTimeMillis()
        if (now - lastToggleAtMs < 300L) return@onEdt
        lastToggleAtMs = now
        log.d { "toggle enabled=$isEnabled host=${host != null} controller=${controller != null}" }
        if (isEnabled) restoreOnEdt() else enterOnEdt()
    }

    fun clear() = onEdt {
        if (transition || !isEnabled) return@onEdt
        restoreOnEdt()
    }

    fun release() = onEdt {
        transition = true
        try {
            val window = pipWindow
            pipWindow = null
            isEnabled = false
            controller?.setPictureInPictureActive(false)
            if (window != null) {
                disposePipWindowOnEdt(window, persistSize = true)
            }
            host = null
            controller = null
            lastVideoSize = IntSize.Zero
            notifyChanged()
        } finally {
            transition = false
        }
    }

    fun isInteracting(): Boolean = pipWindow?.isInteracting == true

    fun hitTestResizeEdge(
        x: Int,
        y: Int,
        surfaceWidth: Int,
        surfaceHeight: Int,
        scale: Float = 1f,
    ): DesktopPipResizeEdge =
        pipWindow?.hitTestResizeEdge(x, y, surfaceWidth, surfaceHeight, scale)
            ?: DesktopPipResizeEdge.NONE

    fun beginInteractiveResize(edge: DesktopPipResizeEdge, screenX: Int, screenY: Int) = onEdt {
        pipWindow?.beginInteractiveResize(edge, screenX, screenY)
    }

    fun updateInteractiveResize(screenX: Int, screenY: Int) = onEdt {
        pipWindow?.updateInteractiveResize(screenX, screenY)
    }

    fun endInteractiveResize() = onEdt {
        pipWindow?.endInteractiveResize()
    }

    fun beginInteractiveMove(screenX: Int, screenY: Int) = onEdt {
        pipWindow?.beginInteractiveMove(screenX, screenY)
    }

    fun updateInteractiveMove(screenX: Int, screenY: Int) = onEdt {
        pipWindow?.updateInteractiveMove(screenX, screenY)
    }

    fun endInteractiveMove() = onEdt {
        pipWindow?.endInteractiveMove()
    }

    private fun enterOnEdt() {
        val mainHost = host ?: return
        val player = controller ?: return
        if (!mainHost.isDisplayable) return

        transition = true
        try {
            val owner = SwingUtilities.getWindowAncestor(mainHost) ?: currentWindow()
            val ratio = videoAspectRatio()
            val window = DesktopPlayerPipWindow(
                ownerWindow = null,
                onCloseRequested = ::clear,
                onResized = { controller?.layoutNativeSubviews() },
                onFocusGained = { controller?.requestKeyboardFocus() },
                onResizeCommitted = { width ->
                    DesktopPlayerPipStorage.savePreferredWidth(width, immediate = true)
                },
                onNativeWidthObserved = { width ->
                    DesktopPlayerPipStorage.savePreferredWidth(width, immediate = false)
                },
            ).apply {
                aspectRatio = ratio
                updateWindowTitle(windowTitle)
                bounds = computeDefaultBounds(owner, ratio)
                isAlwaysOnTop = true
                isVisible = true
            }
            pipWindow = window
            applyWindowIconAsync(window)

            runCatching {
                val windowPointer = AwtNativeViewResolver.resolveNativeViewPointer(window)
                NativePlayerBridge.setWindowAspectRatio(windowPointer, window.aspectRatio)
                NativePlayerBridge.setWindowResizable(windowPointer, true)
                window.applySleekWindowsFrame(windowPointer)
                window.validate()
            }.onFailure { error -> log.w(error) { "failed to enable PiP native resize" } }

            val pipHost = window.videoHolderPanel
            log.d { "created window displayable=${window.isDisplayable} visible=${window.isVisible} pipHostDisplayable=${pipHost.isDisplayable}" }
            if (!pipHost.isDisplayable) {
                pipWindow = null
                disposePipWindowOnEdt(window, persistSize = false)
                return
            }
            if (!player.reparentSurface(pipHost)) {
                log.w { "native surface reparent failed; closing PiP window" }
                pipWindow = null
                disposePipWindowOnEdt(window, persistSize = false)
                return
            }
            player.setPictureInPictureActive(true)
            player.layoutNativeSubviews()
            isEnabled = true
            log.d { "PiP entered bounds=${window.bounds}" }
            notifyChanged()
            window.toFront()
            window.requestFocus()
        } finally {
            transition = false
        }
    }

    private fun restoreOnEdt() {
        val window = pipWindow ?: return
        val mainHost = host
        val player = controller

        transition = true
        try {
            pipWindow = null
            isEnabled = false
            if (mainHost != null && mainHost.isDisplayable && player != null) {
                val restored = player.reparentSurface(mainHost)
                log.d { "restoring PiP native surface success=$restored" }
                player.layoutNativeSubviews()
                SwingUtilities.invokeLater { controller?.layoutNativeSubviews() }
                mainHost.requestFocusInWindow()
            }
            player?.setPictureInPictureActive(false)
            disposePipWindowOnEdt(window, persistSize = true)
            notifyChanged()
        } finally {
            transition = false
        }
    }

    private fun disposePipWindowOnEdt(window: DesktopPlayerPipWindow, persistSize: Boolean) {
        if (persistSize && window.width >= DESKTOP_PIP_MIN_WIDTH) {
            DesktopPlayerPipStorage.savePreferredWidth(window.width, immediate = true)
        }
        runCatching {
            if (window.isDisplayable) {
                val windowPointer = AwtNativeViewResolver.resolveNativeViewPointer(window)
                NativePlayerBridge.setWindowResizable(windowPointer, false)
            }
        }
        window.isVisible = false
        window.dispose()
    }

    private fun applyWindowIconAsync(window: DesktopPlayerPipWindow) {
        val iconKey = runCatching {
            AppIconRepository.ensureLoaded()
            AppIconRepository.state.value.selected.key
        }.getOrNull() ?: return

        val cached = cachedIconImage
        if (cached != null && cachedIconKey == iconKey) {
            window.iconImages = listOf(cached)
            return
        }

        Thread({
            val loaded = runCatching {
                val iconPath = "icons/app-icon-$iconKey-transparent.png"
                val stream = Thread.currentThread().contextClassLoader.getResourceAsStream(iconPath)
                stream?.use { ImageIO.read(it) }
            }.onFailure { error ->
                log.w(error) { "failed to load PiP window icon key=$iconKey" }
            }.getOrNull() ?: return@Thread

            cachedIconKey = iconKey
            cachedIconImage = loaded
            SwingUtilities.invokeLater {
                if (pipWindow === window && window.isDisplayable) {
                    window.iconImages = listOf(loaded)
                }
            }
        }, "nuvio-pip-icon").apply {
            isDaemon = true
            start()
        }
    }

    private fun isSupportedHost(): Boolean =
        DesktopHostOs.current == DesktopHostOs.WINDOWS ||
            DesktopHostOs.current == DesktopHostOs.MACOS

    private fun videoAspectRatio(): Float =
        if (lastVideoSize.width > 0 && lastVideoSize.height > 0) {
            lastVideoSize.width.toFloat() / lastVideoSize.height.toFloat()
        } else {
            16f / 9f
        }

    private fun computeDefaultBounds(window: Window?, aspectRatio: Float): Rectangle {
        val configuration = window?.graphicsConfiguration
            ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
        val screen = configuration.bounds
        val insets = ToolkitInsets.get(configuration)
        val workArea = Rectangle(
            screen.x + insets.left,
            screen.y + insets.top,
            (screen.width - insets.left - insets.right).coerceAtLeast(1),
            (screen.height - insets.top - insets.bottom).coerceAtLeast(1),
        )
        val preferredWidth = DesktopPlayerPipStorage.loadPreferredWidth()
        return desktopPipInitialBounds(
            workArea = workArea,
            preferredWidth = preferredWidth,
            aspectRatio = aspectRatio,
        )
    }

    private fun currentWindow(): Window? =
        KeyboardFocusManager.getCurrentKeyboardFocusManager().activeWindow
            ?: Window.getWindows().firstOrNull { it.isDisplayable && it.isVisible }

    private fun onEdt(action: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) action() else SwingUtilities.invokeLater(action)
    }

    private fun notifyChanged() {
        _changes.value += 1
    }
}

private object ToolkitInsets {
    fun get(configuration: GraphicsConfiguration): Insets =
        runCatching { Toolkit.getDefaultToolkit().getScreenInsets(configuration) }
            .getOrElse { Insets(0, 0, 0, 0) }
}
