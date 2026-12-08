package com.nuvio.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import com.nuvio.app.features.player.desktop.DesktopHostOs
import java.awt.Component
import java.awt.Point
import java.awt.event.MouseWheelEvent
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

internal const val DEFAULT_SMOOTH_SCROLL_LAMBDA = 13.5
internal const val DEFAULT_PRECISE_SMOOTH_LAMBDA = 26.0
internal const val DEFAULT_SMOOTH_SNAP_THRESHOLD = 0.35
private const val FIRST_FRAME_DT_SECONDS = 1.0 / 60.0
private const val PRECISE_GESTURE_GRACE_NANOS = 220_000_000L
private const val PRECISE_RESIDUAL_TIMEOUT_NANOS = 250_000_000L
private const val MAX_ACCUMULATED_UNIT_ROTATIONS = 16.0
private const val MAX_ACCUMULATED_BLOCK_ROTATIONS = 4.0

// Compose Multiplatform 1.13.0 hardcodes isPreciseWheelRotation() == false on
// Windows, which causes WindowsWinUIConfig to re-animate every synthetic wheel
// tick, high-res mouse event, touchpad swipe, touch-drag scroll, and autoscroll
// step with a 100ms linear tween. Disabling Compose's built-in wheel tween
// before WindowsWinUIConfig initializes lets precise/high-res/touchpad/touch/
// autoscroll events apply 1:1 immediately while DesktopSmoothWheelScroll
// provides crisp exponential smoothing exclusively for discrete notched mice.
internal fun ensureComposeSmoothScrollingDisabled(hostOs: DesktopHostOs = DesktopHostOs.current) {
    if (hostOs != DesktopHostOs.WINDOWS && hostOs != DesktopHostOs.LINUX) return
    if (System.getProperty("compose.scrolling.smooth.enabled") == null) {
        System.setProperty("compose.scrolling.smooth.enabled", "false")
    }
}

internal fun computeSmoothScrollStep(
    remaining: Double,
    dtSeconds: Double,
    lambda: Double = DEFAULT_SMOOTH_SCROLL_LAMBDA,
    snapThreshold: Double = DEFAULT_SMOOTH_SNAP_THRESHOLD,
): Double {
    if (!remaining.isFinite() || remaining == 0.0) return 0.0
    val threshold = snapThreshold.coerceAtLeast(0.0)
    if (abs(remaining) <= threshold) return remaining
    val clampedDt = dtSeconds.coerceIn(0.001, 0.05)
    val clampedLambda = lambda.coerceAtLeast(1.0)
    val step = remaining * (1.0 - exp(-clampedLambda * clampedDt))
    return if (abs(remaining - step) <= threshold) remaining else step
}

internal enum class WheelInputKind {
    PASS_THROUGH,
    DISCRETE_NOTCHED,
    PRECISE_HARDWARE,
}

internal data class WheelInputSample(
    val wheelRotation: Int,
    val preciseWheelRotation: Double,
    val scrollType: Int = MouseWheelEvent.WHEEL_UNIT_SCROLL,
    val scrollAmount: Int = 3,
    val isShiftDown: Boolean = false,
    val isControlOrMetaDown: Boolean = false,
    val isSynthetic: Boolean = false,
) {
    val effectiveRotation: Double
        get() = when {
            !preciseWheelRotation.isFinite() -> 0.0
            preciseWheelRotation != 0.0 -> preciseWheelRotation
            wheelRotation != 0 -> wheelRotation.toDouble()
            else -> 0.0
        }

    val effectiveScrollType: Int
        get() = if (scrollType == MouseWheelEvent.WHEEL_BLOCK_SCROLL) {
            MouseWheelEvent.WHEEL_BLOCK_SCROLL
        } else {
            MouseWheelEvent.WHEEL_UNIT_SCROLL
        }

    val effectiveScrollAmount: Int
        get() = if (effectiveScrollType == MouseWheelEvent.WHEEL_BLOCK_SCROLL) {
            1
        } else {
            scrollAmount.coerceAtLeast(1)
        }
}

internal fun classifyWheelInput(
    sample: WheelInputSample,
    nowNanos: Long,
    lastPreciseHardwareNanos: Long,
): WheelInputKind {
    if (sample.isSynthetic || sample.isControlOrMetaDown) return WheelInputKind.PASS_THROUGH
    val rotation = sample.effectiveRotation
    if (rotation == 0.0) return WheelInputKind.PASS_THROUGH

    // High-resolution wheels and Windows Precision Touchpads emit fractional
    // preciseWheelRotation (e.g. 0.125, 0.25). OpenJDK's Windows peer also sets
    // wheelRotation == ±1 on every Nth fractional tick when its accumulator
    // crosses 1.0, so checking only wheelRotation == 0 misclassifies those ticks.
    val isFractional = sample.wheelRotation == 0 ||
        abs(rotation - sample.wheelRotation.toDouble()) >= 0.001
    if (isFractional) return WheelInputKind.PRECISE_HARDWARE

    if (lastPreciseHardwareNanos != 0L) {
        val elapsed = nowNanos - lastPreciseHardwareNanos
        if (elapsed in 0L..PRECISE_GESTURE_GRACE_NANOS) {
            return WheelInputKind.PRECISE_HARDWARE
        }
    }
    return WheelInputKind.DISCRETE_NOTCHED
}

internal fun computeMinEmitRotation(
    viewportExtentPx: Int,
    scrollType: Int,
    scrollAmount: Int,
    hostOs: DesktopHostOs = DesktopHostOs.current,
): Double {
    val safeViewport = viewportExtentPx.coerceAtLeast(200).toDouble()
    // Target nested scrollables down to ~1/3 of the root viewport so emitted
    // steps stay safely above Compose's 0.5px isLowScrollingDelta cutoff.
    val minTargetExtent = (safeViewport / 3.0).coerceIn(200.0, 500.0)
    if (scrollType == MouseWheelEvent.WHEEL_BLOCK_SCROLL) {
        return (0.65 / minTargetExtent).coerceIn(0.0013, 0.004)
    }
    val pixelsPerUnit = if (hostOs == DesktopHostOs.WINDOWS) {
        minTargetExtent / 20.0
    } else {
        sqrt(minTargetExtent)
    }
    val minUnits = (0.65 / pixelsPerUnit).coerceIn(0.025, 0.065)
    return minUnits / scrollAmount.coerceAtLeast(1)
}

internal fun computeMinDirectPreciseRotation(
    viewportExtentPx: Int,
    scrollType: Int,
    scrollAmount: Int,
    hostOs: DesktopHostOs = DesktopHostOs.current,
): Double {
    val safeViewport = viewportExtentPx.coerceAtLeast(200).toDouble()
    if (scrollType == MouseWheelEvent.WHEEL_BLOCK_SCROLL) {
        return (0.55 / safeViewport).coerceIn(0.0005, 0.003)
    }
    val pixelsPerUnit = if (hostOs == DesktopHostOs.WINDOWS) {
        safeViewport / 20.0
    } else {
        sqrt(safeViewport)
    }
    val minUnits = (0.55 / pixelsPerUnit).coerceIn(0.006, 0.055)
    return minUnits / scrollAmount.coerceAtLeast(1)
}

internal data class SmoothWheelEmission(
    val rotation: Double,
    val horizontal: Boolean,
    val scrollType: Int,
    val scrollAmount: Int,
)

internal sealed interface WheelDispatchAction {
    data object PassThrough : WheelDispatchAction
    data object ConsumeSilently : WheelDispatchAction
    data object ConsumeAndAnimate : WheelDispatchAction
    data class ConsumeAndEmitNow(val emission: SmoothWheelEmission) : WheelDispatchAction
}

internal class SmoothWheelScrollController(
    private val hostOs: DesktopHostOs = DesktopHostOs.current,
    private val lambda: Double = DEFAULT_SMOOTH_SCROLL_LAMBDA,
    private val preciseLambda: Double = DEFAULT_PRECISE_SMOOTH_LAMBDA,
    private val smoothPreciseHardware: Boolean = true,
) {
    private val smoothX = AxisSmoothState()
    private val smoothY = AxisSmoothState()
    private val residualX = PreciseResidualState()
    private val residualY = PreciseResidualState()
    private var lastPreciseHardwareNanos: Long = 0L

    fun hasActiveAnimation(): Boolean = smoothX.hasWork() || smoothY.hasWork()

    fun cancelAnimation() {
        smoothX.reset()
        smoothY.reset()
    }

    fun resetAll() {
        smoothX.reset()
        smoothY.reset()
        residualX.reset()
        residualY.reset()
    }

    fun onWheelInput(
        sample: WheelInputSample,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        nowNanos: Long,
    ): WheelDispatchAction {
        if (sample.isControlOrMetaDown) {
            resetAll()
            return WheelDispatchAction.PassThrough
        }

        val kind = classifyWheelInput(sample, nowNanos, lastPreciseHardwareNanos)
        return when (kind) {
            WheelInputKind.PASS_THROUGH -> WheelDispatchAction.PassThrough

            WheelInputKind.PRECISE_HARDWARE -> {
                val transitionFromNotched = lastPreciseHardwareNanos == 0L ||
                    (nowNanos - lastPreciseHardwareNanos) !in 0L..PRECISE_GESTURE_GRACE_NANOS
                lastPreciseHardwareNanos = nowNanos
                if (smoothPreciseHardware) {
                    residualX.reset()
                    residualY.reset()
                    if (transitionFromNotched) {
                        cancelAnimation()
                    }
                    handleSmoothedWheel(
                        sample = sample,
                        viewportWidthPx = viewportWidthPx,
                        viewportHeightPx = viewportHeightPx,
                        targetLambda = preciseLambda,
                    )
                } else {
                    cancelAnimation()
                    handlePreciseHardware(sample, viewportWidthPx, viewportHeightPx, nowNanos)
                }
            }

            WheelInputKind.DISCRETE_NOTCHED -> {
                residualX.reset()
                residualY.reset()
                handleDiscreteNotched(sample, viewportWidthPx, viewportHeightPx)
            }
        }
    }

    fun advanceFrame(dtSeconds: Double): List<SmoothWheelEmission> {
        val emitX = smoothX.advance(dtSeconds, horizontal = true, hostOs = hostOs, defaultLambda = lambda)
        val emitY = smoothY.advance(dtSeconds, horizontal = false, hostOs = hostOs, defaultLambda = lambda)
        return when {
            emitX != null && emitY != null -> listOf(emitX, emitY)
            emitX != null -> listOf(emitX)
            emitY != null -> listOf(emitY)
            else -> emptyList()
        }
    }

    private fun handleDiscreteNotched(
        sample: WheelInputSample,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
    ): WheelDispatchAction =
        handleSmoothedWheel(
            sample = sample,
            viewportWidthPx = viewportWidthPx,
            viewportHeightPx = viewportHeightPx,
            targetLambda = lambda,
        )

    private fun handleSmoothedWheel(
        sample: WheelInputSample,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        targetLambda: Double,
    ): WheelDispatchAction {
        val horizontal = sample.isShiftDown
        val delta = sample.effectiveRotation
        if (delta == 0.0) return WheelDispatchAction.PassThrough

        val axis = if (horizontal) smoothX else smoothY
        val otherAxis = if (horizontal) smoothY else smoothX
        // Switching axes immediately stops perpendicular coasting so vertical
        // wheel input is never stolen by a fading horizontal carousel session.
        otherAxis.reset()

        val scrollType = sample.effectiveScrollType
        val scrollAmount = sample.effectiveScrollAmount
        val viewportExtent = if (horizontal) viewportWidthPx else viewportHeightPx

        if (axis.remaining != 0.0 && (axis.remaining > 0.0) != (delta > 0.0)) {
            axis.reset()
        } else if (axis.hasWork() && axis.scrollType != scrollType) {
            axis.reset()
        } else if (axis.hasWork() && axis.scrollAmount != scrollAmount) {
            val ratio = axis.scrollAmount.toDouble() / scrollAmount.toDouble()
            axis.remaining *= ratio
            axis.pending *= ratio
            axis.velocity *= ratio
        }

        val maxAccum = if (scrollType == MouseWheelEvent.WHEEL_BLOCK_SCROLL) {
            MAX_ACCUMULATED_BLOCK_ROTATIONS
        } else {
            MAX_ACCUMULATED_UNIT_ROTATIONS
        }
        axis.scrollType = scrollType
        axis.scrollAmount = scrollAmount
        axis.viewportExtentPx = viewportExtent
        axis.activeLambda = targetLambda.coerceAtLeast(1.0)
        axis.remaining = (axis.remaining + delta).coerceIn(-maxAccum, maxAccum)
        return WheelDispatchAction.ConsumeAndAnimate
    }

    private fun handlePreciseHardware(
        sample: WheelInputSample,
        viewportWidthPx: Int,
        viewportHeightPx: Int,
        nowNanos: Long,
    ): WheelDispatchAction {
        val horizontal = sample.isShiftDown
        val rotation = sample.effectiveRotation
        val scrollType = sample.effectiveScrollType
        val scrollAmount = sample.effectiveScrollAmount
        val viewportExtent = if (horizontal) viewportWidthPx else viewportHeightPx

        val residual = if (horizontal) residualX else residualY
        val otherResidual = if (horizontal) residualY else residualX
        otherResidual.reset()

        val minDirect = computeMinDirectPreciseRotation(
            viewportExtentPx = viewportExtent,
            scrollType = scrollType,
            scrollAmount = scrollAmount,
            hostOs = hostOs,
        )

        val residualStale = residual.pending != 0.0 && (
            (nowNanos - residual.lastNanos) !in 0L..PRECISE_RESIDUAL_TIMEOUT_NANOS ||
                (residual.pending > 0.0) != (rotation > 0.0) ||
                residual.scrollType != scrollType ||
                residual.scrollAmount != scrollAmount
            )
        if (residualStale) {
            residual.reset()
        }

        if (residual.pending == 0.0 && abs(rotation) >= minDirect) {
            return WheelDispatchAction.PassThrough
        }

        residual.pending += rotation
        residual.scrollType = scrollType
        residual.scrollAmount = scrollAmount
        residual.lastNanos = nowNanos

        if (abs(residual.pending) >= minDirect) {
            val emit = SmoothWheelEmission(
                rotation = residual.pending,
                horizontal = horizontal,
                scrollType = scrollType,
                scrollAmount = scrollAmount,
            )
            residual.reset()
            return WheelDispatchAction.ConsumeAndEmitNow(emit)
        }
        return WheelDispatchAction.ConsumeSilently
    }

    private class AxisSmoothState {
        var remaining: Double = 0.0
        var velocity: Double = 0.0
        var pending: Double = 0.0
        var scrollType: Int = MouseWheelEvent.WHEEL_UNIT_SCROLL
        var scrollAmount: Int = 3
        var viewportExtentPx: Int = 1080
        var activeLambda: Double = DEFAULT_SMOOTH_SCROLL_LAMBDA

        fun hasWork(): Boolean = remaining != 0.0 || pending != 0.0

        fun reset() {
            remaining = 0.0
            velocity = 0.0
            pending = 0.0
        }

        fun advance(
            dtSeconds: Double,
            horizontal: Boolean,
            hostOs: DesktopHostOs,
            defaultLambda: Double,
        ): SmoothWheelEmission? {
            if (!hasWork()) return null
            val minEmit = computeMinEmitRotation(
                viewportExtentPx = viewportExtentPx,
                scrollType = scrollType,
                scrollAmount = scrollAmount,
                hostOs = hostOs,
            )
            val snapThreshold = minEmit * 0.75
            val effectiveLambda = activeLambda.coerceAtLeast(1.0).takeIf { activeLambda > 0.0 }
                ?: defaultLambda.coerceAtLeast(1.0)
            val clampedDt = dtSeconds.coerceIn(0.001, 0.05)

            // Critically-damped second-order filter (b = 4 * lambda): starts smoothly from v=0,
            // reaches peak velocity smoothly without frame-1 snap, and never overshoots.
            val targetVelocity = effectiveLambda * remaining
            val velAlpha = 1.0 - exp(-4.0 * effectiveLambda * clampedDt)
            velocity += (targetVelocity - velocity) * velAlpha
            val rawStep = velocity * clampedDt
            val sameSignStep = if (remaining > 0.0) {
                rawStep.coerceIn(0.0, remaining)
            } else {
                rawStep.coerceIn(remaining, 0.0)
            }
            val step = if (abs(remaining) <= snapThreshold) remaining else sameSignStep

            remaining -= step
            if (abs(remaining) <= snapThreshold) {
                pending += remaining
                remaining = 0.0
                velocity = 0.0
            }
            pending += step

            if (abs(pending) >= minEmit || (remaining == 0.0 && pending != 0.0)) {
                val emit = SmoothWheelEmission(
                    rotation = pending,
                    horizontal = horizontal,
                    scrollType = scrollType,
                    scrollAmount = scrollAmount,
                )
                pending = 0.0
                return emit
            }
            return null
        }
    }

    private class PreciseResidualState {
        var pending: Double = 0.0
        var scrollType: Int = MouseWheelEvent.WHEEL_UNIT_SCROLL
        var scrollAmount: Int = 3
        var lastNanos: Long = 0L

        fun reset() {
            pending = 0.0
            lastNanos = 0L
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.desktopSmoothWheelScroll(
    enabled: Boolean = true,
    hostOs: DesktopHostOs = DesktopHostOs.current,
    isComponentReady: (Component) -> Boolean = { it.isShowing },
    postWheel: (
        component: Component,
        localPoint: Point,
        screenPoint: Point?,
        rotation: Double,
        horizontal: Boolean,
        modifiers: Int,
        scrollType: Int,
        scrollAmount: Int,
    ) -> Boolean = { component, localPoint, screenPoint, rotation, horizontal, modifiers, scrollType, scrollAmount ->
        postPreciseWheelRotation(
            component = component,
            localPoint = localPoint,
            screenPoint = screenPoint,
            rotation = rotation,
            horizontal = horizontal,
            modifiers = modifiers,
            scrollType = scrollType,
            scrollAmount = scrollAmount,
        )
    },
): Modifier {
    val supportedOs = hostOs == DesktopHostOs.WINDOWS || hostOs == DesktopHostOs.LINUX
    if (!enabled || !supportedOs) return this
    ensureComposeSmoothScrollingDisabled(hostOs)

    return pointerInput(hostOs, isComponentReady, postWheel) {
        val controller = SmoothWheelScrollController(hostOs = hostOs)
        val wakeups = Channel<Unit>(Channel.CONFLATED)
        var lastComponent: Component? = null
        var lastLocalPoint: Point? = null
        var lastScreenPoint: Point? = null
        var lastModifiers = 0

        coroutineScope {
            val animationJob = launch {
                for (ignored in wakeups) {
                    var prevNanos = 0L
                    while (controller.hasActiveAnimation()) {
                        val frameNanos = withFrameNanos { it }
                        val dtSeconds = if (prevNanos == 0L) {
                            FIRST_FRAME_DT_SECONDS
                        } else {
                            ((frameNanos - prevNanos) / 1e9)
                                .takeIf { it.isFinite() && it > 0.0 }
                                ?: FIRST_FRAME_DT_SECONDS
                        }
                        prevNanos = frameNanos

                        val component = lastComponent
                        val localPoint = lastLocalPoint
                        if (
                            component == null ||
                            localPoint == null ||
                            !runCatching { isComponentReady(component) }.getOrDefault(false)
                        ) {
                            controller.cancelAnimation()
                            break
                        }

                        val emissions = controller.advanceFrame(dtSeconds)
                        for (emission in emissions) {
                            val posted = runCatching {
                                postWheel(
                                    component,
                                    localPoint,
                                    lastScreenPoint,
                                    emission.rotation,
                                    emission.horizontal,
                                    lastModifiers,
                                    emission.scrollType,
                                    emission.scrollAmount,
                                )
                            }.getOrDefault(false)
                            if (!posted) {
                                controller.cancelAnimation()
                                break
                            }
                        }
                    }
                }
            }

            try {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val nativeMouse = event.awtEventOrNull
                        if (nativeMouse != null && nativeMouse !is SyntheticWheelEvent) {
                            lastModifiers = nativeMouse.modifiersEx
                            val comp = nativeMouse.component
                            if (comp != null && event.type != PointerEventType.Exit) {
                                lastComponent = comp
                                lastLocalPoint = Point(nativeMouse.x, nativeMouse.y)
                                lastScreenPoint = if (event.type == PointerEventType.Scroll) {
                                    runCatching { nativeMouse.locationOnScreen }.getOrNull()
                                } else {
                                    null
                                }
                            }
                        }

                        when (event.type) {
                            PointerEventType.Press,
                            PointerEventType.Release,
                            PointerEventType.Exit,
                            -> {
                                controller.resetAll()
                            }

                            PointerEventType.Scroll -> {
                                if (event.changes.any { it.isConsumed }) continue
                                val native = nativeMouse as? MouseWheelEvent ?: continue
                                val component = native.component ?: continue
                                if (!runCatching { isComponentReady(component) }.getOrDefault(false)) {
                                    controller.resetAll()
                                    continue
                                }
                                val sample = WheelInputSample(
                                    wheelRotation = native.wheelRotation,
                                    preciseWheelRotation = native.preciseWheelRotation,
                                    scrollType = native.scrollType,
                                    scrollAmount = native.scrollAmount,
                                    isShiftDown = native.isShiftDown,
                                    isControlOrMetaDown = native.isControlDown || native.isMetaDown,
                                    isSynthetic = native is SyntheticWheelEvent,
                                )
                                val action = controller.onWheelInput(
                                    sample = sample,
                                    viewportWidthPx = size.width,
                                    viewportHeightPx = size.height,
                                    nowNanos = System.nanoTime(),
                                )
                                when (action) {
                                    WheelDispatchAction.PassThrough -> Unit
                                    WheelDispatchAction.ConsumeSilently -> {
                                        event.changes.forEach { it.consume() }
                                    }
                                    WheelDispatchAction.ConsumeAndAnimate -> {
                                        event.changes.forEach { it.consume() }
                                        wakeups.trySend(Unit)
                                    }
                                    is WheelDispatchAction.ConsumeAndEmitNow -> {
                                        event.changes.forEach { it.consume() }
                                        val localPoint = Point(native.x, native.y)
                                        val screenPoint = runCatching { native.locationOnScreen }.getOrNull()
                                        runCatching {
                                            postWheel(
                                                component,
                                                localPoint,
                                                screenPoint,
                                                action.emission.rotation,
                                                action.emission.horizontal,
                                                native.modifiersEx,
                                                action.emission.scrollType,
                                                action.emission.scrollAmount,
                                            )
                                        }
                                    }
                                }
                            }

                            else -> Unit
                        }
                    }
                }
            } finally {
                animationJob.cancel()
                wakeups.close()
            }
        }
    }
}

@Composable
internal fun DesktopSmoothWheelScroll(
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val supportedOs = DesktopHostOs.current == DesktopHostOs.WINDOWS || DesktopHostOs.current == DesktopHostOs.LINUX
    if (!enabled || !supportedOs) {
        content()
        return
    }
    ensureComposeSmoothScrollingDisabled()

    Box(
        propagateMinConstraints = true,
        modifier = Modifier
            .fillMaxSize()
            .desktopSmoothWheelScroll(enabled = true),
    ) {
        content()
    }
}
