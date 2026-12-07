package com.nuvio.app

import com.nuvio.app.features.player.desktop.DesktopHostOs
import java.awt.Component
import java.awt.Point
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.sqrt

// Compose can't be told to scroll "whatever is under the pointer", so scrolling
// the app drives itself goes back in as synthetic precise wheel events
// (wheelRotation == 0) that bypass DesktopSmoothWheelScroll and apply directly.

internal class SyntheticWheelEvent(
    source: Component,
    `when`: Long,
    modifiers: Int,
    x: Int,
    y: Int,
    xAbs: Int,
    yAbs: Int,
    scrollType: Int,
    scrollAmount: Int,
    preciseWheelRotation: Double,
) : MouseWheelEvent(
    source,
    MouseEvent.MOUSE_WHEEL,
    `when`,
    modifiers,
    x,
    y,
    xAbs,
    yAbs,
    0,
    false,
    scrollType,
    scrollAmount,
    // No whole rotation marks the event as precise for Compose/AWT consumers.
    0,
    preciseWheelRotation,
)

// The desktop's scale factor, which Chromium measures DIP against. Java on X11
// only scales by whole numbers, so under fractional scaling AWT works in device
// pixels and only sun.java2d.uiScale, which Skiko sets from the desktop, holds
// the real factor.
internal val Component.displayScale: Double
    get() = System.getProperty("sun.java2d.uiScale")?.toDoubleOrNull() ?: awtScale

// Device pixels per AWT coordinate.
internal val Component.awtScale: Double
    get() = graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0

// Posts the pixels as one wheel event at the pointer (screen coordinates) and
// returns what is left to scroll. Compose ignores deltas under half a pixel, so
// smaller amounts are held back until they add up.
internal fun postPreciseWheel(
    component: Component,
    pointer: Point,
    pixels: Double,
    horizontal: Boolean,
    modifiers: Int,
    localPoint: Point? = null,
    postEvent: (MouseWheelEvent) -> Unit = { Toolkit.getDefaultToolkit().systemEventQueue.postEvent(it) },
): Double {
    if (!pixels.isFinite()) return 0.0
    if (abs(pixels) < 1) return pixels
    val local = if (localPoint != null) {
        Point(localPoint)
    } else {
        if (!component.isShowing) return 0.0
        runCatching {
            Point(pointer).also { SwingUtilities.convertPointFromScreen(it, component) }
        }.getOrNull() ?: return 0.0
    }
    // Compose scales a wheel rotation by the size of the scrolled viewport
    // (DesktopScrollable.desktop.kt). That viewport isn't known here, so assume
    // it fills the window, as the app's scrolling screens roughly do.
    val extent = ((if (horizontal) component.width else component.height) * component.awtScale).coerceAtLeast(1.0)
    val pixelsPerRotation = if (DesktopHostOs.current == DesktopHostOs.WINDOWS) extent / 20 else sqrt(extent)
    // Post where the pointer is and with the buttons it holds. Anything else
    // disagrees with the real mouse events, and Compose fills that in with
    // made-up moves, presses and releases.
    // Compose reads a shifted wheel as horizontal.
    val shift = if (horizontal) InputEvent.SHIFT_DOWN_MASK else 0
    postEvent(
        SyntheticWheelEvent(
            source = component,
            `when` = System.currentTimeMillis(),
            modifiers = (modifiers and InputEvent.SHIFT_DOWN_MASK.inv()) or shift,
            x = local.x,
            y = local.y,
            xAbs = pointer.x,
            yAbs = pointer.y,
            scrollType = MouseWheelEvent.WHEEL_UNIT_SCROLL,
            scrollAmount = 1,
            preciseWheelRotation = pixels / pixelsPerRotation,
        ),
    )
    return 0.0
}

// Posts an exact wheel rotation (preserving scrollType & scrollAmount) directly
// in component-local coordinates so smooth wheel scrolling stays proportional
// to every scrollable's own viewport size, OS scroll-lines setting, and DPI
// without multi-monitor screen-to-local conversion drift.
internal fun postPreciseWheelRotation(
    component: Component,
    localPoint: Point,
    screenPoint: Point?,
    rotation: Double,
    horizontal: Boolean,
    modifiers: Int,
    scrollType: Int = MouseWheelEvent.WHEEL_UNIT_SCROLL,
    scrollAmount: Int = 1,
    postEvent: (MouseWheelEvent) -> Unit = { Toolkit.getDefaultToolkit().systemEventQueue.postEvent(it) },
): Boolean {
    if (!rotation.isFinite() || rotation == 0.0) return false
    val screen = screenPoint ?: runCatching {
        if (component.isShowing) {
            Point(localPoint).also { SwingUtilities.convertPointToScreen(it, component) }
        } else {
            Point(localPoint)
        }
    }.getOrElse { Point(localPoint) }
    val effectiveScrollType = if (scrollType == MouseWheelEvent.WHEEL_BLOCK_SCROLL) {
        MouseWheelEvent.WHEEL_BLOCK_SCROLL
    } else {
        MouseWheelEvent.WHEEL_UNIT_SCROLL
    }
    val effectiveScrollAmount = if (effectiveScrollType == MouseWheelEvent.WHEEL_BLOCK_SCROLL) {
        1
    } else {
        scrollAmount.coerceAtLeast(1)
    }
    val shift = if (horizontal) InputEvent.SHIFT_DOWN_MASK else 0
    postEvent(
        SyntheticWheelEvent(
            source = component,
            `when` = System.currentTimeMillis(),
            modifiers = (modifiers and InputEvent.SHIFT_DOWN_MASK.inv()) or shift,
            x = localPoint.x,
            y = localPoint.y,
            xAbs = screen.x,
            yAbs = screen.y,
            scrollType = effectiveScrollType,
            scrollAmount = effectiveScrollAmount,
            preciseWheelRotation = rotation,
        ),
    )
    return true
}
