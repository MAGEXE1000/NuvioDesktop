package com.nuvio.app.features.player.desktop

import com.nuvio.app.core.nativeopt.WindowsRustCore
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.GraphicsConfiguration
import java.awt.GraphicsEnvironment
import java.awt.Insets
import java.awt.Panel
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import javax.swing.JDialog
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import kotlin.math.roundToInt

private const val PIP_WINDOWS_CAPTION_RGB = 0x000000
private const val PIP_WINDOWS_HAIRLINE_BORDER_RGB = 0x2A2D35
private const val PIP_WINDOWS_TEXT_RGB = 0xF5F7F8

/** Borderless, always-on-top, aspect-locked resizable video surface used by desktop PiP. */
internal class DesktopPlayerPipWindow(
    ownerWindow: Window?,
    private val onCloseRequested: () -> Unit,
    private val onResized: () -> Unit = {},
    private val onFocusGained: () -> Unit = {},
    private val onResizeCommitted: (Int) -> Unit = {},
    private val onNativeWidthObserved: (Int) -> Unit = {},
) : JDialog(ownerWindow) {
    /** Heavyweight host required by the native HWND/NSView reparenting bridge. */
    val videoHolderPanel = Panel(BorderLayout())

    var aspectRatio: Float = 16f / 9f

    @Volatile
    var isInteracting: Boolean = false
        private set

    private var activeResizeEdge: DesktopPipResizeEdge = DesktopPipResizeEdge.NONE
    private var activeMove: Boolean = false
    private var dragStartScreen: Point? = null
    private var dragStartBounds: Rectangle? = null
    private var dragWorkArea: Rectangle? = null
    private var dragAllWorkAreas: List<Rectangle> = emptyList()
    private var lastNotifiedWidth: Int = -1
    private var lastNotifiedHeight: Int = -1

    override fun getInsets(): Insets = Insets(0, 0, 0, 0)

    init {
        defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
        isUndecorated = true
        isResizable = true
        focusableWindowState = true
        background = Color.BLACK
        minimumSize = Dimension(DESKTOP_PIP_MIN_WIDTH, DESKTOP_PIP_MIN_HEIGHT)
        maximumSize = Dimension(DESKTOP_PIP_MAX_WIDTH, DESKTOP_PIP_MAX_WIDTH * 2)
        rootPane.border = null
        videoHolderPanel.background = Color.BLACK
        contentPane = videoHolderPanel
        title = ""

        addWindowListener(object : WindowAdapter() {
            override fun windowClosing(event: WindowEvent) {
                onCloseRequested()
            }
        })
        addWindowFocusListener(object : WindowAdapter() {
            override fun windowGainedFocus(event: WindowEvent) {
                if (!isInteracting) {
                    onFocusGained()
                }
            }
        })
        addComponentListener(object : ComponentAdapter() {
            override fun componentResized(event: ComponentEvent) {
                syncOwnedOverlayDialogs(bounds)
                notifyVideoResizedIfChanged()
                if (!isInteracting && width >= DESKTOP_PIP_MIN_WIDTH) {
                    onNativeWidthObserved(width)
                }
            }

            override fun componentMoved(event: ComponentEvent) {
                if (!isInteracting) {
                    syncOwnedOverlayDialogs(bounds)
                }
            }
        })
        videoHolderPanel.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(event: ComponentEvent) {
                notifyVideoResizedIfChanged()
            }
        })

        val pointerHandler = object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                if (isInteracting) return
                val edge = hitTestResizeEdge(e.x, e.y)
                applyEdgeCursor(edge)
            }

            override fun mouseExited(e: MouseEvent) {
                if (!isInteracting) {
                    applyEdgeCursor(DesktopPipResizeEdge.NONE)
                }
            }

            override fun mousePressed(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                val edge = hitTestResizeEdge(e.x, e.y)
                if (edge != DesktopPipResizeEdge.NONE) {
                    beginInteractiveResize(edge, e.xOnScreen, e.yOnScreen)
                } else {
                    beginInteractiveMove(e.xOnScreen, e.yOnScreen)
                }
            }

            override fun mouseDragged(e: MouseEvent) {
                if (activeResizeEdge != DesktopPipResizeEdge.NONE) {
                    updateInteractiveResize(e.xOnScreen, e.yOnScreen)
                } else if (activeMove) {
                    updateInteractiveMove(e.xOnScreen, e.yOnScreen)
                }
            }

            override fun mouseReleased(e: MouseEvent) {
                if (activeResizeEdge != DesktopPipResizeEdge.NONE) {
                    endInteractiveResize()
                } else if (activeMove) {
                    endInteractiveMove()
                }
                val edge = hitTestResizeEdge(e.x, e.y)
                applyEdgeCursor(edge)
            }
        }
        addMouseListener(pointerHandler)
        addMouseMotionListener(pointerHandler)
        videoHolderPanel.addMouseListener(pointerHandler)
        videoHolderPanel.addMouseMotionListener(pointerHandler)
    }

    fun updateWindowTitle(windowTitle: String) {
        title = windowTitle
    }

    /**
     * Applies native Windows 11 DWM rounded corners (8 DIP), dark mode, subtle 1px dark hairline
     * border, and BLACK_BRUSH background without disturbing the Win32 resize subclass or child
     * video HWND.
     */
    fun applySleekWindowsFrame(windowPointer: Long) {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS || windowPointer == 0L) return
        runCatching {
            if (!WindowsRustCore.applyWindowChrome(
                    windowHwnd = windowPointer,
                    darkMode = true,
                    captionColorRgb = PIP_WINDOWS_CAPTION_RGB,
                    borderColorRgb = PIP_WINDOWS_HAIRLINE_BORDER_RGB,
                    textColorRgb = PIP_WINDOWS_TEXT_RGB,
                )
            ) {
                NativePlayerBridge.applyWindowChrome(
                    windowHwnd = windowPointer,
                    darkMode = true,
                    captionColorRgb = PIP_WINDOWS_CAPTION_RGB,
                    borderColorRgb = PIP_WINDOWS_HAIRLINE_BORDER_RGB,
                    textColorRgb = PIP_WINDOWS_TEXT_RGB,
                )
            }
        }
    }

    fun hitTestResizeEdge(
        x: Int,
        y: Int,
        surfaceWidth: Int = width,
        surfaceHeight: Int = height,
        scale: Float = 1f,
    ): DesktopPipResizeEdge {
        val safeScale = scale.takeIf { it.isFinite() && it > 0.1f } ?: 1f
        val edgePx = (DESKTOP_PIP_RESIZE_EDGE_PX * safeScale).roundToInt().coerceAtLeast(1)
        val cornerPx = (DESKTOP_PIP_RESIZE_CORNER_PX * safeScale).roundToInt().coerceAtLeast(edgePx)
        return desktopPipHitTestEdge(
            x = x,
            y = y,
            width = surfaceWidth,
            height = surfaceHeight,
            edgePx = edgePx,
            cornerPx = cornerPx,
        )
    }

    fun cursorForEdge(edge: DesktopPipResizeEdge): Cursor =
        Cursor.getPredefinedCursor(desktopPipCursorTypeForEdge(edge))

    fun beginInteractiveResize(edge: DesktopPipResizeEdge, screenX: Int, screenY: Int) {
        if (edge == DesktopPipResizeEdge.NONE) return
        activeResizeEdge = edge
        activeMove = false
        isInteracting = true
        dragStartScreen = Point(screenX, screenY)
        dragStartBounds = Rectangle(bounds)
        dragWorkArea = currentWorkArea()
        applyEdgeCursor(edge)
    }

    fun updateInteractiveResize(screenX: Int, screenY: Int) {
        val edge = activeResizeEdge
        val startScreen = dragStartScreen ?: return
        val startBounds = dragStartBounds ?: return
        if (edge == DesktopPipResizeEdge.NONE) return

        val ratio = aspectRatio.takeIf { it.isFinite() && it > 0.05f } ?: (16f / 9f)
        val nextBounds = desktopPipResizeBounds(
            startBounds = startBounds,
            edge = edge,
            deltaX = screenX - startScreen.x,
            deltaY = screenY - startScreen.y,
            aspectRatio = ratio,
            workArea = dragWorkArea,
        )
        applyWindowBounds(nextBounds, notifyResized = true)
    }

    fun endInteractiveResize() {
        val wasResizing = activeResizeEdge != DesktopPipResizeEdge.NONE
        activeResizeEdge = DesktopPipResizeEdge.NONE
        activeMove = false
        isInteracting = false
        dragStartScreen = null
        dragStartBounds = null
        dragWorkArea = null
        applyEdgeCursor(DesktopPipResizeEdge.NONE)
        if (wasResizing) {
            syncOwnedOverlayDialogs(bounds)
            onResized()
            if (width >= DESKTOP_PIP_MIN_WIDTH) {
                onResizeCommitted(width)
            }
        }
    }

    fun beginInteractiveMove(screenX: Int, screenY: Int) {
        activeResizeEdge = DesktopPipResizeEdge.NONE
        activeMove = true
        isInteracting = true
        dragStartScreen = Point(screenX, screenY)
        dragStartBounds = Rectangle(bounds)
        dragAllWorkAreas = allWorkAreas()
    }

    fun updateInteractiveMove(screenX: Int, screenY: Int) {
        if (!activeMove) return
        val startScreen = dragStartScreen ?: return
        val startBounds = dragStartBounds ?: return
        val nextBounds = desktopPipMoveBounds(
            startBounds = startBounds,
            deltaX = screenX - startScreen.x,
            deltaY = screenY - startScreen.y,
            visibleWorkAreas = dragAllWorkAreas,
        )
        applyWindowBounds(nextBounds, notifyResized = false)
    }

    fun endInteractiveMove() {
        val wasMoving = activeMove
        activeMove = false
        activeResizeEdge = DesktopPipResizeEdge.NONE
        isInteracting = false
        dragStartScreen = null
        dragStartBounds = null
        dragAllWorkAreas = emptyList()
        if (wasMoving) {
            syncOwnedOverlayDialogs(bounds)
        }
    }

    fun applyWindowBounds(nextBounds: Rectangle, notifyResized: Boolean = true) {
        val current = bounds
        if (current == nextBounds) return
        val sizeChanged = current.width != nextBounds.width || current.height != nextBounds.height
        bounds = nextBounds
        if (sizeChanged) {
            validate()
        }
        syncOwnedOverlayDialogs(nextBounds)
        if (sizeChanged && notifyResized) {
            notifyVideoResizedIfChanged()
        }
    }

    fun currentWorkArea(): Rectangle {
        val config = graphicsConfiguration
            ?: GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
        return workAreaForConfiguration(config)
    }

    private fun applyEdgeCursor(edge: DesktopPipResizeEdge) {
        val nextCursor = cursorForEdge(edge)
        if (cursor != nextCursor) {
            cursor = nextCursor
        }
        if (videoHolderPanel.cursor != nextCursor) {
            videoHolderPanel.cursor = nextCursor
        }
    }

    private fun syncOwnedOverlayDialogs(targetBounds: Rectangle) {
        val owned = runCatching { ownedWindows }.getOrNull() ?: return
        for (child in owned) {
            if (child.isDisplayable && child.isVisible) {
                if (child.x != targetBounds.x ||
                    child.y != targetBounds.y ||
                    child.width != targetBounds.width ||
                    child.height != targetBounds.height
                ) {
                    child.setBounds(targetBounds.x, targetBounds.y, targetBounds.width, targetBounds.height)
                }
            }
        }
    }

    private fun notifyVideoResizedIfChanged() {
        val w = width
        val h = height
        if (w <= 1 || h <= 1) return
        if (w == lastNotifiedWidth && h == lastNotifiedHeight) return
        lastNotifiedWidth = w
        lastNotifiedHeight = h
        onResized()
    }

    private fun allWorkAreas(): List<Rectangle> =
        runCatching {
            GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { device ->
                workAreaForConfiguration(device.defaultConfiguration)
            }
        }.getOrElse { listOf(currentWorkArea()) }

    private fun workAreaForConfiguration(configuration: GraphicsConfiguration): Rectangle {
        val screen = configuration.bounds
        val insets = runCatching { Toolkit.getDefaultToolkit().getScreenInsets(configuration) }
            .getOrElse { Insets(0, 0, 0, 0) }
        return Rectangle(
            screen.x + insets.left,
            screen.y + insets.top,
            (screen.width - insets.left - insets.right).coerceAtLeast(1),
            (screen.height - insets.top - insets.bottom).coerceAtLeast(1),
        )
    }
}
