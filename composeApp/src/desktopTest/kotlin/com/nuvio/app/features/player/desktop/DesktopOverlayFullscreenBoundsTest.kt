package com.nuvio.app.features.player.desktop

import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopOverlayFullscreenBoundsTest {
    @Test
    fun shrinksOverlayByOneRowWhenExactMonitorMatchOnWindows() {
        val monitor = Rectangle(0, 0, 1920, 1080)
        val result = computeOverlayDialogBounds(
            hostX = 0,
            hostY = 0,
            hostWidth = 1920,
            hostHeight = 1080,
            monitorBounds = monitor,
            isFullscreen = true,
            avoidExactMonitorMatch = true,
        )
        assertEquals(Rectangle(0, 0, 1920, 1079), result)
    }

    @Test
    fun shrinksOverlayForScaledHidpiMonitorMatchOnWindows() {
        val monitor = Rectangle(0, 0, 1536, 864)
        val result = computeOverlayDialogBounds(
            hostX = 0,
            hostY = 0,
            hostWidth = 1536,
            hostHeight = 864,
            monitorBounds = monitor,
            isFullscreen = true,
            avoidExactMonitorMatch = true,
        )
        assertEquals(Rectangle(0, 0, 1536, 863), result)
    }

    @Test
    fun shrinksOverlayOnSecondaryMonitorFullscreenOnWindows() {
        val monitor = Rectangle(-1920, 0, 1920, 1080)
        val result = computeOverlayDialogBounds(
            hostX = -1920,
            hostY = 0,
            hostWidth = 1920,
            hostHeight = 1080,
            monitorBounds = monitor,
            isFullscreen = true,
            avoidExactMonitorMatch = true,
        )
        assertEquals(Rectangle(-1920, 0, 1920, 1079), result)
    }

    @Test
    fun preservesExactHostBoundsForWindowedAndMaximizedStates() {
        val monitor = Rectangle(0, 0, 1920, 1080)
        val windowed = computeOverlayDialogBounds(
            hostX = 120,
            hostY = 80,
            hostWidth = 1280,
            hostHeight = 720,
            monitorBounds = monitor,
            isFullscreen = false,
            avoidExactMonitorMatch = true,
        )
        assertEquals(Rectangle(120, 80, 1280, 720), windowed)

        val maximized = computeOverlayDialogBounds(
            hostX = 0,
            hostY = 31,
            hostWidth = 1920,
            hostHeight = 1001,
            monitorBounds = monitor,
            isFullscreen = false,
            avoidExactMonitorMatch = true,
        )
        assertEquals(Rectangle(0, 31, 1920, 1001), maximized)
    }

    @Test
    fun preservesExactFullscreenBoundsOnNonWindowsHosts() {
        val monitor = Rectangle(0, 0, 1920, 1080)
        val result = computeOverlayDialogBounds(
            hostX = 0,
            hostY = 0,
            hostWidth = 1920,
            hostHeight = 1080,
            monitorBounds = monitor,
            isFullscreen = true,
            avoidExactMonitorMatch = false,
        )
        assertEquals(Rectangle(0, 0, 1920, 1080), result)
    }
}
