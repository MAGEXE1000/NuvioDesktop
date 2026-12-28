package com.nuvio.app.features.player.desktop

import androidx.compose.ui.unit.IntSize
import com.nuvio.app.features.player.PlayerResizeMode
import java.awt.Cursor
import java.awt.Rectangle
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

internal const val DESKTOP_PIP_MIN_WIDTH = 320
internal const val DESKTOP_PIP_MAX_WIDTH = 960
internal const val DESKTOP_PIP_DEFAULT_WIDTH = 480
internal const val DESKTOP_PIP_MIN_HEIGHT = 180
internal const val DESKTOP_PIP_RESIZE_EDGE_PX = 8
internal const val DESKTOP_PIP_RESIZE_CORNER_PX = 16
internal const val DESKTOP_PIP_OVERLAY_INSET_DP = 12
internal const val DESKTOP_PIP_CORNER_RADIUS_DP = 8
internal const val DESKTOP_PIP_ASPECT_EPSILON = 0.005f
internal const val DESKTOP_PIP_SCREEN_MARGIN_PX = 24
internal const val DESKTOP_PIP_MIN_VISIBLE_ON_SCREEN_PX = 64

internal enum class DesktopPipResizeEdge {
    NONE,
    N,
    S,
    E,
    W,
    NE,
    NW,
    SE,
    SW,
}

internal fun desktopMpvVideoSize(property: (String) -> String): IntSize {
    fun dimensions(prefix: String): IntSize? {
        val width = property("$prefix/dw").toIntOrNull() ?: return null
        val height = property("$prefix/dh").toIntOrNull() ?: return null
        return if (width > 0 && height > 0) IntSize(width, height) else null
    }
    return dimensions("video-out-params") ?: dimensions("video-params") ?: IntSize.Zero
}

internal fun desktopEffectiveResizeMode(mode: PlayerResizeMode, inPictureInPicture: Boolean): PlayerResizeMode =
    if (inPictureInPicture) PlayerResizeMode.Fit else mode

internal fun desktopPipCursorTypeForEdge(edge: DesktopPipResizeEdge): Int =
    when (edge) {
        DesktopPipResizeEdge.NONE -> Cursor.DEFAULT_CURSOR
        DesktopPipResizeEdge.N -> Cursor.N_RESIZE_CURSOR
        DesktopPipResizeEdge.S -> Cursor.S_RESIZE_CURSOR
        DesktopPipResizeEdge.E -> Cursor.E_RESIZE_CURSOR
        DesktopPipResizeEdge.W -> Cursor.W_RESIZE_CURSOR
        DesktopPipResizeEdge.NE -> Cursor.NE_RESIZE_CURSOR
        DesktopPipResizeEdge.NW -> Cursor.NW_RESIZE_CURSOR
        DesktopPipResizeEdge.SE -> Cursor.SE_RESIZE_CURSOR
        DesktopPipResizeEdge.SW -> Cursor.SW_RESIZE_CURSOR
    }

/**
 * Classifies a pointer coordinate inside a PiP surface into one of the 8 resize handles or NONE.
 *
 * Corner handles use an L-shaped rim extending [cornerPx] along each meeting edge while staying
 * strictly within [edgePx] of the outer boundary, so interior overlay controls inset by
 * [DESKTOP_PIP_OVERLAY_INSET_DP] never clash with corner resize grabs.
 */
internal fun desktopPipHitTestEdge(
    x: Int,
    y: Int,
    width: Int,
    height: Int,
    edgePx: Int = DESKTOP_PIP_RESIZE_EDGE_PX,
    cornerPx: Int = DESKTOP_PIP_RESIZE_CORNER_PX,
): DesktopPipResizeEdge {
    if (width <= 0 || height <= 0 || edgePx <= 0) return DesktopPipResizeEdge.NONE
    if (x < 0 || y < 0 || x >= width || y >= height) return DesktopPipResizeEdge.NONE

    val minDim = minOf(width, height)
    val effectiveEdge = edgePx.coerceAtMost((minDim / 4).coerceAtLeast(1))
    val effectiveCorner = cornerPx.coerceIn(effectiveEdge, (minDim / 3).coerceAtLeast(effectiveEdge))

    val onLeft = x < effectiveEdge
    val onRight = x >= width - effectiveEdge
    val onTop = y < effectiveEdge
    val onBottom = y >= height - effectiveEdge
    if (!onLeft && !onRight && !onTop && !onBottom) return DesktopPipResizeEdge.NONE

    val nearLeft = x < effectiveCorner
    val nearRight = x >= width - effectiveCorner
    val nearTop = y < effectiveCorner
    val nearBottom = y >= height - effectiveCorner

    return when {
        (onTop && nearLeft) || (onLeft && nearTop) -> DesktopPipResizeEdge.NW
        (onTop && nearRight) || (onRight && nearTop) -> DesktopPipResizeEdge.NE
        (onBottom && nearLeft) || (onLeft && nearBottom) -> DesktopPipResizeEdge.SW
        (onBottom && nearRight) || (onRight && nearBottom) -> DesktopPipResizeEdge.SE
        onTop -> DesktopPipResizeEdge.N
        onBottom -> DesktopPipResizeEdge.S
        onLeft -> DesktopPipResizeEdge.W
        onRight -> DesktopPipResizeEdge.E
        else -> DesktopPipResizeEdge.NONE
    }
}

internal fun desktopPipClampPersistedWidth(
    width: Int?,
    minWidth: Int = DESKTOP_PIP_MIN_WIDTH,
    maxWidth: Int = DESKTOP_PIP_MAX_WIDTH,
    defaultWidth: Int = DESKTOP_PIP_DEFAULT_WIDTH,
): Int {
    val safeMin = minWidth.coerceAtLeast(1)
    val safeMax = maxWidth.coerceAtLeast(safeMin)
    if (width == null || width <= 0) {
        return defaultWidth.coerceIn(safeMin, safeMax)
    }
    return width.coerceIn(safeMin, safeMax)
}

internal fun desktopPipEffectiveMinWidth(
    ratio: Float,
    minWidth: Int = DESKTOP_PIP_MIN_WIDTH,
    minHeight: Int = DESKTOP_PIP_MIN_HEIGHT,
): Int {
    require(ratio.isFinite() && ratio > 0f)
    // Subtract a tiny float-rounding epsilon before ceil so exact 16:9 (180 * (16f / 9f) = 320.000008...)
    // resolves cleanly to 320 instead of 321.
    val widthForMinHeight = ceil(minHeight.toDouble() * ratio.toDouble() - 1e-4).toInt()
    return maxOf(minWidth, widthForMinHeight)
}

internal fun desktopPipEffectiveMaxWidth(
    ratio: Float,
    maxWidth: Int = DESKTOP_PIP_MAX_WIDTH,
    minWidth: Int = DESKTOP_PIP_MIN_WIDTH,
    minHeight: Int = DESKTOP_PIP_MIN_HEIGHT,
    workArea: Rectangle? = null,
): Int {
    require(ratio.isFinite() && ratio > 0f)
    val effectiveMin = desktopPipEffectiveMinWidth(ratio, minWidth, minHeight)
    val baseMax = maxWidth.coerceAtLeast(effectiveMin)
    if (workArea == null || workArea.width <= 0 || workArea.height <= 0) {
        return baseMax
    }
    val maxByWorkWidth = (workArea.width * 0.90).roundToInt().coerceAtLeast(1)
    val maxByWorkHeight = ((workArea.height * 0.90) * ratio).roundToInt().coerceAtLeast(1)
    val capped = minOf(baseMax, maxByWorkWidth, maxByWorkHeight)
    if (capped >= effectiveMin) {
        return capped
    }
    val hardWorkCap = minOf(workArea.width, (workArea.height * ratio).roundToInt().coerceAtLeast(1))
    return hardWorkCap.coerceAtLeast(minOf(minWidth, workArea.width).coerceAtLeast(1))
}

internal fun desktopPipBoundsForAspectRatio(bounds: Rectangle, ratio: Float): Rectangle {
    require(ratio.isFinite() && ratio > 0f)
    val width = maxOf(bounds.width, DESKTOP_PIP_MIN_WIDTH, ceil(DESKTOP_PIP_MIN_HEIGHT.toDouble() * ratio).toInt())
    val height = (width / ratio).roundToInt().coerceAtLeast(DESKTOP_PIP_MIN_HEIGHT)
    return Rectangle(bounds.x + bounds.width - width, bounds.y, width, height)
}

internal fun desktopPipClampToWorkArea(bounds: Rectangle, workArea: Rectangle): Rectangle {
    if (workArea.width <= 0 || workArea.height <= 0) return Rectangle(bounds)
    val w = bounds.width.coerceIn(1, workArea.width)
    val h = bounds.height.coerceIn(1, workArea.height)
    val maxX = workArea.x + workArea.width - w
    val maxY = workArea.y + workArea.height - h
    val x = bounds.x.coerceIn(workArea.x, maxX)
    val y = bounds.y.coerceIn(workArea.y, maxY)
    return Rectangle(x, y, w, h)
}

internal fun desktopPipBoundsForAspectRatioClamped(
    bounds: Rectangle,
    ratio: Float,
    workArea: Rectangle? = null,
    minWidth: Int = DESKTOP_PIP_MIN_WIDTH,
    maxWidth: Int = DESKTOP_PIP_MAX_WIDTH,
    minHeight: Int = DESKTOP_PIP_MIN_HEIGHT,
): Rectangle {
    require(ratio.isFinite() && ratio > 0f)
    val effMax = desktopPipEffectiveMaxWidth(ratio, maxWidth, minWidth, minHeight, workArea)
    val effMin = desktopPipEffectiveMinWidth(ratio, minWidth, minHeight).coerceAtMost(effMax)
    val width = bounds.width.coerceIn(effMin, effMax)
    val height = (width / ratio).roundToInt().coerceAtLeast(minHeight)
    val anchored = Rectangle(bounds.x + bounds.width - width, bounds.y, width, height)
    return if (workArea != null) desktopPipClampToWorkArea(anchored, workArea) else anchored
}

internal fun desktopPipInitialBounds(
    workArea: Rectangle,
    preferredWidth: Int?,
    aspectRatio: Float,
    marginPx: Int = DESKTOP_PIP_SCREEN_MARGIN_PX,
): Rectangle {
    require(aspectRatio.isFinite() && aspectRatio > 0f)
    val desiredWidth = desktopPipClampPersistedWidth(preferredWidth)
    val effMax = desktopPipEffectiveMaxWidth(aspectRatio, workArea = workArea)
    val effMin = desktopPipEffectiveMinWidth(aspectRatio).coerceAtMost(effMax)
    val width = desiredWidth.coerceIn(effMin, effMax)
    val maxHeight = workArea.height.takeIf { it > 0 } ?: Int.MAX_VALUE
    var height = (width / aspectRatio).roundToInt().coerceAtLeast(DESKTOP_PIP_MIN_HEIGHT)
    var finalWidth = width
    if (height > maxHeight) {
        height = maxHeight
        finalWidth = (height * aspectRatio).roundToInt().coerceIn(1, workArea.width.coerceAtLeast(1))
    }
    val placed = Rectangle(
        workArea.x + workArea.width - finalWidth - marginPx,
        workArea.y + workArea.height - height - marginPx,
        finalWidth,
        height,
    )
    return desktopPipClampToWorkArea(placed, workArea)
}

internal fun desktopPipResizeBounds(
    startBounds: Rectangle,
    edge: DesktopPipResizeEdge,
    deltaX: Int,
    deltaY: Int,
    aspectRatio: Float,
    minWidth: Int = DESKTOP_PIP_MIN_WIDTH,
    maxWidth: Int = DESKTOP_PIP_MAX_WIDTH,
    minHeight: Int = DESKTOP_PIP_MIN_HEIGHT,
    workArea: Rectangle? = null,
): Rectangle {
    require(aspectRatio.isFinite() && aspectRatio > 0f)
    if (edge == DesktopPipResizeEdge.NONE) return Rectangle(startBounds)

    val effMaxW = desktopPipEffectiveMaxWidth(aspectRatio, maxWidth, minWidth, minHeight, workArea)
    val effMinW = desktopPipEffectiveMinWidth(aspectRatio, minWidth, minHeight).coerceAtMost(effMaxW)

    fun chooseCornerWidth(wFromX: Int, wFromY: Int): Int =
        if (abs(wFromX - startBounds.width) >= abs(wFromY - startBounds.width)) wFromX else wFromY

    val rawTargetWidth = when (edge) {
        DesktopPipResizeEdge.E -> startBounds.width + deltaX
        DesktopPipResizeEdge.W -> startBounds.width - deltaX
        DesktopPipResizeEdge.S -> ((startBounds.height + deltaY) * aspectRatio).roundToInt()
        DesktopPipResizeEdge.N -> ((startBounds.height - deltaY) * aspectRatio).roundToInt()
        DesktopPipResizeEdge.SE -> chooseCornerWidth(
            wFromX = startBounds.width + deltaX,
            wFromY = ((startBounds.height + deltaY) * aspectRatio).roundToInt(),
        )
        DesktopPipResizeEdge.SW -> chooseCornerWidth(
            wFromX = startBounds.width - deltaX,
            wFromY = ((startBounds.height + deltaY) * aspectRatio).roundToInt(),
        )
        DesktopPipResizeEdge.NE -> chooseCornerWidth(
            wFromX = startBounds.width + deltaX,
            wFromY = ((startBounds.height - deltaY) * aspectRatio).roundToInt(),
        )
        DesktopPipResizeEdge.NW -> chooseCornerWidth(
            wFromX = startBounds.width - deltaX,
            wFromY = ((startBounds.height - deltaY) * aspectRatio).roundToInt(),
        )
        DesktopPipResizeEdge.NONE -> startBounds.width
    }

    var width = rawTargetWidth.coerceIn(effMinW, effMaxW)
    var height = (width / aspectRatio).roundToInt().coerceAtLeast(minHeight)
    if (workArea != null && workArea.height > 0 && height > workArea.height) {
        height = workArea.height
        width = (height * aspectRatio).roundToInt().coerceIn(
            minOf(effMinW, workArea.width.coerceAtLeast(1)),
            workArea.width.coerceAtLeast(1),
        )
    }

    val anchorRight = startBounds.x + startBounds.width
    val anchorBottom = startBounds.y + startBounds.height
    val x = when (edge) {
        DesktopPipResizeEdge.W, DesktopPipResizeEdge.NW, DesktopPipResizeEdge.SW -> anchorRight - width
        else -> startBounds.x
    }
    val y = when (edge) {
        DesktopPipResizeEdge.N, DesktopPipResizeEdge.NW, DesktopPipResizeEdge.NE -> anchorBottom - height
        else -> startBounds.y
    }
    return Rectangle(x, y, width, height)
}

internal fun desktopPipMoveBounds(
    startBounds: Rectangle,
    deltaX: Int,
    deltaY: Int,
    visibleWorkAreas: List<Rectangle> = emptyList(),
    minVisiblePx: Int = DESKTOP_PIP_MIN_VISIBLE_ON_SCREEN_PX,
): Rectangle {
    val candidate = Rectangle(
        startBounds.x + deltaX,
        startBounds.y + deltaY,
        startBounds.width,
        startBounds.height,
    )
    if (visibleWorkAreas.isEmpty()) return candidate

    val minVisX = minVisiblePx.coerceIn(1, candidate.width.coerceAtLeast(1))
    val minVisY = minVisiblePx.coerceIn(1, candidate.height.coerceAtLeast(1))

    val hasSufficientOverlap = visibleWorkAreas.any { area ->
        val overlapW = minOf(candidate.x + candidate.width, area.x + area.width) - maxOf(candidate.x, area.x)
        val overlapH = minOf(candidate.y + candidate.height, area.y + area.height) - maxOf(candidate.y, area.y)
        overlapW >= minVisX && overlapH >= minVisY
    }
    if (hasSufficientOverlap) {
        // Keep the top edge reachable if dragging above the monitor containing the center.
        val centerX = candidate.x + candidate.width / 2
        val containing = visibleWorkAreas.firstOrNull { centerX in it.x until (it.x + it.width) }
        if (containing != null && candidate.y < containing.y) {
            return Rectangle(candidate.x, containing.y, candidate.width, candidate.height)
        }
        return candidate
    }

    val centerX = candidate.x + candidate.width / 2.0
    val centerY = candidate.y + candidate.height / 2.0
    val nearest = visibleWorkAreas.minByOrNull { area ->
        val areaCx = area.x + area.width / 2.0
        val areaCy = area.y + area.height / 2.0
        val dx = centerX - areaCx
        val dy = centerY - areaCy
        dx * dx + dy * dy
    } ?: return candidate

    val minX = nearest.x + minVisX - candidate.width
    val maxX = nearest.x + nearest.width - minVisX
    val minY = nearest.y
    val maxY = nearest.y + nearest.height - minVisY
    return Rectangle(
        candidate.x.coerceIn(minOf(minX, maxX), maxOf(minX, maxX)),
        candidate.y.coerceIn(minOf(minY, maxY), maxOf(minY, maxY)),
        candidate.width,
        candidate.height,
    )
}
