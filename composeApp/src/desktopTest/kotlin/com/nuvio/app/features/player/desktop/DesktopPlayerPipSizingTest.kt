package com.nuvio.app.features.player.desktop

import androidx.compose.ui.unit.IntSize
import com.nuvio.app.features.player.PlayerResizeMode
import java.awt.Cursor
import java.awt.Rectangle
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopPlayerPipSizingTest {
    @Test
    fun `uses display dimensions and falls back as a pair`() {
        val properties = mutableMapOf(
            "video-out-params/dw" to "1920",
            "video-out-params/dh" to "804",
            "video-params/dw" to "720",
            "video-params/dh" to "576",
        )
        fun size() = desktopMpvVideoSize { properties[it].orEmpty() }
        assertEquals(IntSize(1920, 804), size())
        properties["video-out-params/dh"] = "0"
        assertEquals(IntSize(720, 576), size())
        properties["video-params/dw"] = ""
        assertEquals(IntSize.Zero, size())
    }

    @Test
    fun `pip fits video without changing inline resize selection`() {
        for (mode in PlayerResizeMode.entries) {
            assertEquals(PlayerResizeMode.Fit, desktopEffectiveResizeMode(mode, true))
            assertEquals(mode, desktopEffectiveResizeMode(mode, false))
        }
    }

    @Test
    fun `window follows media ratio while retaining its right edge`() {
        val bounds = Rectangle(100, 50, 480, 270)
        val wide = desktopPipBoundsForAspectRatio(bounds, 1920f / 804f)
        assertEquals(Rectangle(100, 50, 480, 201), wide)
        val portrait = desktopPipBoundsForAspectRatio(bounds, 9f / 16f)
        assertEquals(Rectangle(100, 50, 480, 853), portrait)
        val veryWide = desktopPipBoundsForAspectRatio(bounds, 3f)
        assertEquals(Rectangle(40, 50, 540, 180), veryWide)
    }

    @Test
    fun `edge hit testing detects all four edges, all four corners, and interior clearance`() {
        val w = 480
        val h = 270

        // Corners (exact pixels + L-shaped corner arms along edges)
        assertEquals(DesktopPipResizeEdge.NW, desktopPipHitTestEdge(0, 0, w, h))
        assertEquals(DesktopPipResizeEdge.NW, desktopPipHitTestEdge(12, 3, w, h))
        assertEquals(DesktopPipResizeEdge.NW, desktopPipHitTestEdge(3, 12, w, h))
        assertEquals(DesktopPipResizeEdge.NE, desktopPipHitTestEdge(w - 1, 0, w, h))
        assertEquals(DesktopPipResizeEdge.NE, desktopPipHitTestEdge(w - 13, 2, w, h))
        assertEquals(DesktopPipResizeEdge.SW, desktopPipHitTestEdge(0, h - 1, w, h))
        assertEquals(DesktopPipResizeEdge.SW, desktopPipHitTestEdge(14, h - 4, w, h))
        assertEquals(DesktopPipResizeEdge.SE, desktopPipHitTestEdge(w - 1, h - 1, w, h))
        assertEquals(DesktopPipResizeEdge.SE, desktopPipHitTestEdge(w - 4, h - 14, w, h))

        // Mid-edges
        assertEquals(DesktopPipResizeEdge.N, desktopPipHitTestEdge(w / 2, 2, w, h))
        assertEquals(DesktopPipResizeEdge.S, desktopPipHitTestEdge(w / 2, h - 2, w, h))
        assertEquals(DesktopPipResizeEdge.W, desktopPipHitTestEdge(2, h / 2, w, h))
        assertEquals(DesktopPipResizeEdge.E, desktopPipHitTestEdge(w - 2, h / 2, w, h))

        // Interior + overlay inset zone (12px from top-right/bottom corners must NOT clash!)
        assertEquals(DesktopPipResizeEdge.NONE, desktopPipHitTestEdge(w / 2, h / 2, w, h))
        assertEquals(DesktopPipResizeEdge.NONE, desktopPipHitTestEdge(DESKTOP_PIP_OVERLAY_INSET_DP, DESKTOP_PIP_OVERLAY_INSET_DP, w, h))
        assertEquals(DesktopPipResizeEdge.NONE, desktopPipHitTestEdge(w - DESKTOP_PIP_OVERLAY_INSET_DP, DESKTOP_PIP_OVERLAY_INSET_DP, w, h))
        assertEquals(DesktopPipResizeEdge.NONE, desktopPipHitTestEdge(w - DESKTOP_PIP_OVERLAY_INSET_DP, h - DESKTOP_PIP_OVERLAY_INSET_DP, w, h))

        // Out-of-bounds and degenerate sizes
        assertEquals(DesktopPipResizeEdge.NONE, desktopPipHitTestEdge(-1, 5, w, h))
        assertEquals(DesktopPipResizeEdge.NONE, desktopPipHitTestEdge(w, 5, w, h))
        assertEquals(DesktopPipResizeEdge.NONE, desktopPipHitTestEdge(5, 5, 0, h))
    }

    @Test
    fun `every resize edge maps to its matching AWT resize cursor`() {
        assertEquals(Cursor.DEFAULT_CURSOR, desktopPipCursorTypeForEdge(DesktopPipResizeEdge.NONE))
        assertEquals(Cursor.N_RESIZE_CURSOR, desktopPipCursorTypeForEdge(DesktopPipResizeEdge.N))
        assertEquals(Cursor.S_RESIZE_CURSOR, desktopPipCursorTypeForEdge(DesktopPipResizeEdge.S))
        assertEquals(Cursor.E_RESIZE_CURSOR, desktopPipCursorTypeForEdge(DesktopPipResizeEdge.E))
        assertEquals(Cursor.W_RESIZE_CURSOR, desktopPipCursorTypeForEdge(DesktopPipResizeEdge.W))
        assertEquals(Cursor.NE_RESIZE_CURSOR, desktopPipCursorTypeForEdge(DesktopPipResizeEdge.NE))
        assertEquals(Cursor.NW_RESIZE_CURSOR, desktopPipCursorTypeForEdge(DesktopPipResizeEdge.NW))
        assertEquals(Cursor.SE_RESIZE_CURSOR, desktopPipCursorTypeForEdge(DesktopPipResizeEdge.SE))
        assertEquals(Cursor.SW_RESIZE_CURSOR, desktopPipCursorTypeForEdge(DesktopPipResizeEdge.SW))
    }

    @Test
    fun `aspect-locked resize preserves opposite anchor across all edges and corners`() {
        val ratio = 16f / 9f
        val start = Rectangle(400, 300, 480, 270)
        val screen = Rectangle(0, 0, 1920, 1040)

        // East edge: left/top anchored, grows right
        val east = desktopPipResizeBounds(start, DesktopPipResizeEdge.E, deltaX = 160, deltaY = 0, aspectRatio = ratio, workArea = screen)
        assertEquals(400, east.x)
        assertEquals(300, east.y)
        assertEquals(640, east.width)
        assertEquals(360, east.height)

        // West edge: right/top anchored, grows left
        val west = desktopPipResizeBounds(start, DesktopPipResizeEdge.W, deltaX = -160, deltaY = 0, aspectRatio = ratio, workArea = screen)
        assertEquals(start.x + start.width, west.x + west.width)
        assertEquals(start.y, west.y)
        assertEquals(640, west.width)
        assertEquals(360, west.height)

        // North edge: left/bottom anchored, grows upward
        val north = desktopPipResizeBounds(start, DesktopPipResizeEdge.N, deltaX = 0, deltaY = -90, aspectRatio = ratio, workArea = screen)
        assertEquals(start.x, north.x)
        assertEquals(start.y + start.height, north.y + north.height)
        assertEquals(640, north.width)
        assertEquals(360, north.height)

        // South edge: left/top anchored, grows downward
        val south = desktopPipResizeBounds(start, DesktopPipResizeEdge.S, deltaX = 0, deltaY = 90, aspectRatio = ratio, workArea = screen)
        assertEquals(start.x, south.x)
        assertEquals(start.y, south.y)
        assertEquals(640, south.width)
        assertEquals(360, south.height)

        // NW corner: bottom-right anchored
        val nw = desktopPipResizeBounds(start, DesktopPipResizeEdge.NW, deltaX = -160, deltaY = -90, aspectRatio = ratio, workArea = screen)
        assertEquals(start.x + start.width, nw.x + nw.width)
        assertEquals(start.y + start.height, nw.y + nw.height)
        assertEquals(640, nw.width)
        assertEquals(360, nw.height)

        // NE corner: bottom-left anchored
        val ne = desktopPipResizeBounds(start, DesktopPipResizeEdge.NE, deltaX = 160, deltaY = -90, aspectRatio = ratio, workArea = screen)
        assertEquals(start.x, ne.x)
        assertEquals(start.y + start.height, ne.y + ne.height)
        assertEquals(640, ne.width)
        assertEquals(360, ne.height)

        // SW corner: top-right anchored
        val sw = desktopPipResizeBounds(start, DesktopPipResizeEdge.SW, deltaX = -160, deltaY = 90, aspectRatio = ratio, workArea = screen)
        assertEquals(start.x + start.width, sw.x + sw.width)
        assertEquals(start.y, sw.y)
        assertEquals(640, sw.width)
        assertEquals(360, sw.height)

        // SE corner: top-left anchored
        val se = desktopPipResizeBounds(start, DesktopPipResizeEdge.SE, deltaX = 160, deltaY = 90, aspectRatio = ratio, workArea = screen)
        assertEquals(start.x, se.x)
        assertEquals(start.y, se.y)
        assertEquals(640, se.width)
        assertEquals(360, se.height)
    }

    @Test
    fun `resize clamps smoothly to min and max width without drifting anchor`() {
        val ratio = 16f / 9f
        val start = Rectangle(500, 400, 480, 270)
        val screen = Rectangle(0, 0, 1920, 1040)

        // Over-shrinking NW clamps to 320x180 and keeps bottom-right exact
        val shrunk = desktopPipResizeBounds(start, DesktopPipResizeEdge.NW, deltaX = 400, deltaY = 300, aspectRatio = ratio, workArea = screen)
        assertEquals(DESKTOP_PIP_MIN_WIDTH, shrunk.width)
        assertEquals(DESKTOP_PIP_MIN_HEIGHT, shrunk.height)
        assertEquals(start.x + start.width, shrunk.x + shrunk.width)
        assertEquals(start.y + start.height, shrunk.y + shrunk.height)

        // Over-growing SE clamps to 960x540 and keeps top-left exact
        val grown = desktopPipResizeBounds(start, DesktopPipResizeEdge.SE, deltaX = 1200, deltaY = 800, aspectRatio = ratio, workArea = screen)
        assertEquals(DESKTOP_PIP_MAX_WIDTH, grown.width)
        assertEquals(540, grown.height)
        assertEquals(start.x, grown.x)
        assertEquals(start.y, grown.y)

        // Portrait video on 1040px-tall screen is capped so height never exceeds workArea
        val portraitGrown = desktopPipResizeBounds(
            startBounds = Rectangle(500, 100, 320, 569),
            edge = DesktopPipResizeEdge.SE,
            deltaX = 800,
            deltaY = 800,
            aspectRatio = 9f / 16f,
            workArea = screen,
        )
        assertTrue(portraitGrown.height <= screen.height)
        assertTrue(abs((portraitGrown.width.toFloat() / portraitGrown.height.toFloat()) - (9f / 16f)) < 0.02f)
    }

    @Test
    fun `persisted width clamps to valid range and defaults safely`() {
        assertEquals(DESKTOP_PIP_DEFAULT_WIDTH, desktopPipClampPersistedWidth(null))
        assertEquals(DESKTOP_PIP_DEFAULT_WIDTH, desktopPipClampPersistedWidth(0))
        assertEquals(DESKTOP_PIP_DEFAULT_WIDTH, desktopPipClampPersistedWidth(-120))
        assertEquals(DESKTOP_PIP_MIN_WIDTH, desktopPipClampPersistedWidth(180))
        assertEquals(640, desktopPipClampPersistedWidth(640))
        assertEquals(DESKTOP_PIP_MAX_WIDTH, desktopPipClampPersistedWidth(1920))
    }

    @Test
    fun `initial bounds respect persisted width and stay inside multi-monitor work area`() {
        // Secondary monitor to the left of primary (negative X origin)
        val leftMonitor = Rectangle(-1920, 0, 1920, 1040)
        val initial = desktopPipInitialBounds(leftMonitor, preferredWidth = 640, aspectRatio = 16f / 9f)
        assertEquals(640, initial.width)
        assertEquals(360, initial.height)
        assertEquals(-1920 + 1920 - 640 - DESKTOP_PIP_SCREEN_MARGIN_PX, initial.x)
        assertEquals(1040 - 360 - DESKTOP_PIP_SCREEN_MARGIN_PX, initial.y)

        // Clamped aspect update near left monitor edge never pushes window off-screen
        val nearLeftEdge = Rectangle(-1910, 100, 480, 270)
        val clampedWide = desktopPipBoundsForAspectRatioClamped(nearLeftEdge, ratio = 3f, workArea = leftMonitor)
        assertTrue(clampedWide.x >= leftMonitor.x)
        assertTrue(clampedWide.x + clampedWide.width <= leftMonitor.x + leftMonitor.width)
        assertTrue(clampedWide.y >= leftMonitor.y)
        assertTrue(clampedWide.y + clampedWide.height <= leftMonitor.y + leftMonitor.height)
    }

    @Test
    fun `move bounds supports multi-monitor crossing and prevents losing window off-screen`() {
        val leftMonitor = Rectangle(-1920, 0, 1920, 1040)
        val rightMonitor = Rectangle(0, 0, 1920, 1040)
        val monitors = listOf(leftMonitor, rightMonitor)
        val start = Rectangle(100, 100, 480, 270)

        // Smooth drag across monitor seam into negative-X monitor
        val crossed = desktopPipMoveBounds(start, deltaX = -400, deltaY = 50, visibleWorkAreas = monitors)
        assertEquals(-300, crossed.x)
        assertEquals(150, crossed.y)

        // Dragging far off right edge clamps back so at least minVisiblePx remains reachable
        val farOff = desktopPipMoveBounds(start, deltaX = 5000, deltaY = 0, visibleWorkAreas = monitors)
        assertTrue(farOff.x <= rightMonitor.x + rightMonitor.width - DESKTOP_PIP_MIN_VISIBLE_ON_SCREEN_PX)
    }
}
