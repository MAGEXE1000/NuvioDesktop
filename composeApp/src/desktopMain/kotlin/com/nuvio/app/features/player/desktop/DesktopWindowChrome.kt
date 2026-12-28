package com.nuvio.app.features.player.desktop

import androidx.compose.ui.awt.ComposeWindow
import com.nuvio.app.core.nativeopt.WindowsRustCore
import com.nuvio.app.core.storage.DesktopJnaBootstrap
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.awt.Canvas
import java.awt.Component
import java.awt.Container
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowStateListener
import javax.swing.SwingUtilities

private const val NuvioWindowBackgroundRgb = 0x0D0D0D
private const val NuvioWindowTextRgb = 0xF5F7F8
private const val SWP_NOZORDER = 0x0004
private const val SWP_NOACTIVATE = 0x0010

@Structure.FieldOrder("left", "top", "right", "bottom")
internal class Win32Rect : Structure() {
    @JvmField var left: Int = 0
    @JvmField var top: Int = 0
    @JvmField var right: Int = 0
    @JvmField var bottom: Int = 0
}

@Structure.FieldOrder("x", "y")
internal class Win32Point : Structure() {
    @JvmField var x: Int = 0
    @JvmField var y: Int = 0
}

private interface WindowsUser32CanvasAlign : Library {
    fun GetClientRect(hWnd: Pointer, lpRect: Win32Rect): Boolean
    fun GetWindowRect(hWnd: Pointer, lpRect: Win32Rect): Boolean
    fun ScreenToClient(hWnd: Pointer, lpPoint: Win32Point): Boolean
    fun SetWindowPos(
        hWnd: Pointer,
        hWndInsertAfter: Pointer?,
        x: Int,
        y: Int,
        cx: Int,
        cy: Int,
        uFlags: Int,
    ): Boolean
}

private val user32CanvasAlign: WindowsUser32CanvasAlign? by lazy {
    if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return@lazy null
    runCatching {
        DesktopJnaBootstrap.configure()
        Native.load("user32", WindowsUser32CanvasAlign::class.java)
    }.getOrNull()
}

/**
 * Configures Apple's native full-window-content title bar before AWT creates the
 * NSWindow peer. The native traffic-light controls and standard window behavior
 * stay owned by macOS, while the Compose content can render under the title bar.
 */
internal fun configureMacosWindowBeforePeer(window: ComposeWindow) {
    if (DesktopHostOs.current != DesktopHostOs.MACOS) return

    check(!window.isDisplayable) {
        "macOS window chrome must be configured before the native peer is created"
    }
    window.rootPane.apply {
        putClientProperty("apple.awt.fullWindowContent", true)
        putClientProperty("apple.awt.transparentTitleBar", true)
        putClientProperty("apple.awt.windowTitleVisible", false)
    }
}

internal fun applyNativeDesktopWindowChrome(window: Window) {
    if (DesktopHostOs.current != DesktopHostOs.WINDOWS || !window.isDisplayable) return
    applyWindowsWindowChrome(window)
    alignWindowsSkiaCanvasToClientRect(window)
}

/**
 * At fractional Windows DPI scales (e.g., 125% on 1920x1080), AWT rounds the top-level
 * JFrame's top inset to logical pixels and scales it back down when placing the child
 * Skiko HardwareLayer canvas, shifting it 1 physical pixel upward (y = -1) and leaving
 * a 1-pixel white strip along the very bottom of the client area. Snap the Skiko canvas
 * HWND back to (0, 0, clientW, clientH) whenever it drifts from the exact client rect.
 */
internal fun alignWindowsSkiaCanvasToClientRect(window: Window) {
    if (DesktopHostOs.current != DesktopHostOs.WINDOWS || !window.isDisplayable) return
    val user32 = user32CanvasAlign ?: return
    val skiaCanvas = findSkiaHardwareCanvas(window) ?: return
    if (!skiaCanvas.isDisplayable) return
    runCatching {
        val frameHwnd = AwtNativeViewResolver.resolveNativeViewPointer(window)
        val canvasHwnd = AwtNativeViewResolver.resolveNativeViewPointer(skiaCanvas)
        if (frameHwnd == 0L || canvasHwnd == 0L) return
        val framePtr = Pointer.createConstant(frameHwnd)
        val canvasPtr = Pointer.createConstant(canvasHwnd)

        val clientRect = Win32Rect()
        if (!user32.GetClientRect(framePtr, clientRect)) return
        val clientW = clientRect.right - clientRect.left
        val clientH = clientRect.bottom - clientRect.top
        if (clientW <= 0 || clientH <= 0) return

        val canvasRect = Win32Rect()
        if (!user32.GetWindowRect(canvasPtr, canvasRect)) return
        val topLeft = Win32Point().apply {
            x = canvasRect.left
            y = canvasRect.top
        }
        if (!user32.ScreenToClient(framePtr, topLeft)) return

        val canvasW = canvasRect.right - canvasRect.left
        val canvasH = canvasRect.bottom - canvasRect.top
        if (topLeft.x != 0 || topLeft.y != 0 || canvasW != clientW || canvasH != clientH) {
            user32.SetWindowPos(
                canvasPtr,
                null,
                0,
                0,
                clientW,
                clientH,
                SWP_NOZORDER or SWP_NOACTIVATE,
            )
        }
    }
}

internal fun installWindowsSkiaCanvasAlignment(window: Window): () -> Unit {
    if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return {}
    val scheduleAlign = {
        SwingUtilities.invokeLater {
            alignWindowsSkiaCanvasToClientRect(window)
        }
    }
    val componentListener = object : ComponentAdapter() {
        override fun componentResized(e: ComponentEvent?) = scheduleAlign()
        override fun componentMoved(e: ComponentEvent?) = scheduleAlign()
        override fun componentShown(e: ComponentEvent?) = scheduleAlign()
    }
    val stateListener = WindowStateListener { scheduleAlign() }
    window.addComponentListener(componentListener)
    window.addWindowStateListener(stateListener)
    scheduleAlign()
    return {
        window.removeComponentListener(componentListener)
        window.removeWindowStateListener(stateListener)
    }
}

private fun findSkiaHardwareCanvas(component: Component): Canvas? {
    if (component is Canvas &&
        component !is NativePlayerHost &&
        component.javaClass.name.contains("skiko", ignoreCase = true)
    ) {
        return component
    }
    if (component is Container) {
        for (i in 0 until component.componentCount) {
            val found = findSkiaHardwareCanvas(component.getComponent(i))
            if (found != null) return found
        }
    }
    return null
}

private fun applyWindowsWindowChrome(window: Window) {
    runCatching {
        val hwnd = AwtNativeViewResolver.resolveNativeViewPointer(window)
        WindowsRustCore.applyWindowChrome(
            windowHwnd = hwnd,
            darkMode = true,
            captionColorRgb = NuvioWindowBackgroundRgb,
            borderColorRgb = NuvioWindowBackgroundRgb,
            textColorRgb = NuvioWindowTextRgb,
        )
    }
}
