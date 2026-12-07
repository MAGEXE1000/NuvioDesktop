package com.nuvio.app

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.InternalTestApi
import androidx.compose.ui.test.junit4.DesktopComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.player.desktop.DesktopHostOs
import java.awt.Canvas
import java.awt.Point
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import org.junit.Rule
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(InternalTestApi::class, InternalComposeUiApi::class, ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class DesktopSmoothWheelScrollTest {

    @get:Rule
    val compose = createComposeRule()

    private val scene get() = (compose as DesktopComposeTestRule).scene

    @Test
    fun `tiny remainder snaps cleanly to remainder`() {
        assertEquals(0.2, computeSmoothScrollStep(0.2, 1.0 / 120.0))
        assertEquals(-0.34, computeSmoothScrollStep(-0.34, 1.0 / 120.0))
        assertEquals(0.0, computeSmoothScrollStep(Double.NaN, 1.0 / 60.0))
        assertEquals(0.0, computeSmoothScrollStep(Double.POSITIVE_INFINITY, 1.0 / 60.0))
    }

    @Test
    fun `smooth step preserves direction and converges toward zero`() {
        var remaining = 100.0
        val dt = 1.0 / 120.0
        repeat(120) {
            val step = computeSmoothScrollStep(remaining, dt)
            assertTrue(step >= 0.0, "step should stay non-negative for positive remainder")
            assertTrue(step <= remaining, "step should not overshoot remaining")
            remaining -= step
        }
        assertTrue(abs(remaining) < 0.5, "expected smooth convergence near zero, got $remaining")
    }

    @Test
    fun `negative scroll direction converges toward zero without overshoot`() {
        var remaining = -90.0
        val dt = 1.0 / 120.0
        repeat(120) {
            val step = computeSmoothScrollStep(remaining, dt)
            assertTrue(step <= 0.0, "step should stay non-positive for negative remainder")
            assertTrue(step >= remaining, "step should not overshoot negative remaining")
            remaining -= step
        }
        assertTrue(abs(remaining) < 0.5, "expected smooth convergence near zero, got $remaining")
    }

    @Test
    fun `classifier distinguishes standard notched mice from high-res wheels and synthetic events`() {
        val now = 1_000_000_000L

        assertEquals(
            WheelInputKind.DISCRETE_NOTCHED,
            classifyWheelInput(
                WheelInputSample(wheelRotation = 1, preciseWheelRotation = 1.0),
                nowNanos = now,
                lastPreciseHardwareNanos = 0L,
            ),
        )
        assertEquals(
            WheelInputKind.DISCRETE_NOTCHED,
            classifyWheelInput(
                WheelInputSample(wheelRotation = -2, preciseWheelRotation = -2.0, isShiftDown = true),
                nowNanos = now,
                lastPreciseHardwareNanos = 0L,
            ),
        )
        // Virtual/RDP mouse that populates wheelRotation without preciseWheelRotation.
        assertEquals(
            WheelInputKind.DISCRETE_NOTCHED,
            classifyWheelInput(
                WheelInputSample(wheelRotation = 1, preciseWheelRotation = 0.0),
                nowNanos = now,
                lastPreciseHardwareNanos = 0L,
            ),
        )
        // High-res wheel / precision touchpad with wheelRotation == 0.
        assertEquals(
            WheelInputKind.PRECISE_HARDWARE,
            classifyWheelInput(
                WheelInputSample(wheelRotation = 0, preciseWheelRotation = 0.25),
                nowNanos = now,
                lastPreciseHardwareNanos = 0L,
            ),
        )
        // OpenJDK Windows AWT peer sets wheelRotation == 1 on every 4th 0.25 high-res tick.
        assertEquals(
            WheelInputKind.PRECISE_HARDWARE,
            classifyWheelInput(
                WheelInputSample(wheelRotation = 1, preciseWheelRotation = 0.25),
                nowNanos = now,
                lastPreciseHardwareNanos = 0L,
            ),
        )
        // Integer-aligned tick during an active high-res/trackpad gesture stays precise.
        assertEquals(
            WheelInputKind.PRECISE_HARDWARE,
            classifyWheelInput(
                WheelInputSample(wheelRotation = 1, preciseWheelRotation = 1.0),
                nowNanos = now + 40_000_000L,
                lastPreciseHardwareNanos = now,
            ),
        )
        // After the 220ms grace window expires, a notched mouse resumes smoothing.
        assertEquals(
            WheelInputKind.DISCRETE_NOTCHED,
            classifyWheelInput(
                WheelInputSample(wheelRotation = 1, preciseWheelRotation = 1.0),
                nowNanos = now + 300_000_000L,
                lastPreciseHardwareNanos = now,
            ),
        )
        // Synthetic events and Ctrl+Wheel zoom always pass straight through.
        assertEquals(
            WheelInputKind.PASS_THROUGH,
            classifyWheelInput(
                WheelInputSample(wheelRotation = 0, preciseWheelRotation = 0.5, isSynthetic = true),
                nowNanos = now,
                lastPreciseHardwareNanos = 0L,
            ),
        )
        assertEquals(
            WheelInputKind.PASS_THROUGH,
            classifyWheelInput(
                WheelInputSample(wheelRotation = 1, preciseWheelRotation = 1.0, isControlOrMetaDown = true),
                nowNanos = now,
                lastPreciseHardwareNanos = 0L,
            ),
        )
    }

    @Test
    fun `notched mouse wheel conserves exact rotation across 60Hz, 120Hz, and 240Hz without sub-pixel drops`() {
        for (hz in listOf(60, 120, 240)) {
            val controller = SmoothWheelScrollController(hostOs = DesktopHostOs.WINDOWS)
            val action = controller.onWheelInput(
                sample = WheelInputSample(wheelRotation = 1, preciseWheelRotation = 1.0, scrollAmount = 3),
                viewportWidthPx = 1920,
                viewportHeightPx = 1080,
                nowNanos = 1_000_000L,
            )
            assertEquals(WheelDispatchAction.ConsumeAndAnimate, action)

            val emitted = mutableListOf<SmoothWheelEmission>()
            val dt = 1.0 / hz
            var frames = 0
            while (controller.hasActiveAnimation() && frames < hz * 2) {
                emitted += controller.advanceFrame(dt)
                frames++
            }
            assertFalse(controller.hasActiveAnimation(), "Expected smooth scroll to settle at ${hz}Hz")
            assertTrue(emitted.size >= 4, "Expected multi-frame smooth glide at ${hz}Hz, got ${emitted.size}")
            val totalRotation = emitted.sumOf { it.rotation }
            assertEquals(1.0, totalRotation, 1e-9, "Total rotation must be conserved at ${hz}Hz")
            assertTrue(emitted.all { !it.horizontal && it.scrollAmount == 3 && it.rotation > 0.0 })

            // Verify every single emitted step exceeds Compose's 0.5px isLowScrollingDelta cutoff
            // even on a nested scrollable that is only 1/3 of the 1080px window (360px).
            val minPixelStepOnNestedPanel = emitted.minOf { it.rotation * it.scrollAmount * (360.0 / 20.0) }
            assertTrue(
                minPixelStepOnNestedPanel >= 0.5,
                "All steps must exceed 0.5px on nested panels at ${hz}Hz, min was $minPixelStepOnNestedPanel",
            )
        }
    }

    @Test
    fun `preserves Windows scrollAmount and WHEEL_BLOCK_SCROLL page mode`() {
        val controller = SmoothWheelScrollController(hostOs = DesktopHostOs.WINDOWS)
        // User configured 6 lines per notch in Windows Mouse Settings.
        controller.onWheelInput(
            sample = WheelInputSample(wheelRotation = 1, preciseWheelRotation = 1.0, scrollAmount = 6),
            viewportWidthPx = 1920,
            viewportHeightPx = 1080,
            nowNanos = 10_000L,
        )
        val unitEmissions = drainController(controller, dt = 1.0 / 60.0)
        assertEquals(1.0, unitEmissions.sumOf { it.rotation }, 1e-9)
        assertTrue(unitEmissions.all { it.scrollType == MouseWheelEvent.WHEEL_UNIT_SCROLL && it.scrollAmount == 6 })

        // User configured "One screen at a time" (WHEEL_BLOCK_SCROLL).
        controller.onWheelInput(
            sample = WheelInputSample(
                wheelRotation = 1,
                preciseWheelRotation = 1.0,
                scrollType = MouseWheelEvent.WHEEL_BLOCK_SCROLL,
                scrollAmount = 3,
            ),
            viewportWidthPx = 1920,
            viewportHeightPx = 1080,
            nowNanos = 500_000_000L,
        )
        val blockEmissions = drainController(controller, dt = 1.0 / 60.0)
        assertEquals(1.0, blockEmissions.sumOf { it.rotation }, 1e-9)
        assertTrue(blockEmissions.all { it.scrollType == MouseWheelEvent.WHEEL_BLOCK_SCROLL && it.scrollAmount == 1 })
    }

    @Test
    fun `rapid direction reversal immediately cancels previous momentum`() {
        val controller = SmoothWheelScrollController(hostOs = DesktopHostOs.WINDOWS)
        controller.onWheelInput(
            sample = WheelInputSample(wheelRotation = 3, preciseWheelRotation = 3.0, scrollAmount = 3),
            viewportWidthPx = 1920,
            viewportHeightPx = 1080,
            nowNanos = 1_000L,
        )
        val downStep = controller.advanceFrame(1.0 / 60.0)
        assertTrue(downStep.single().rotation > 0.0)
        assertTrue(controller.hasActiveAnimation())

        // Immediately flick upward while large positive momentum remains.
        controller.onWheelInput(
            sample = WheelInputSample(wheelRotation = -1, preciseWheelRotation = -1.0, scrollAmount = 3),
            viewportWidthPx = 1920,
            viewportHeightPx = 1080,
            nowNanos = 20_000_000L,
        )
        val upEmissions = drainController(controller, dt = 1.0 / 60.0)
        assertTrue(upEmissions.isNotEmpty())
        assertTrue(upEmissions.all { it.rotation < 0.0 }, "No stale downward steps after reversal")
        assertEquals(-1.0, upEmissions.sumOf { it.rotation }, 1e-9)
    }

    @Test
    fun `Shift+Wheel horizontal scrolling and instant axis switch to vertical without stealing`() {
        val controller = SmoothWheelScrollController(hostOs = DesktopHostOs.WINDOWS)
        controller.onWheelInput(
            sample = WheelInputSample(wheelRotation = 2, preciseWheelRotation = 2.0, isShiftDown = true),
            viewportWidthPx = 1920,
            viewportHeightPx = 1080,
            nowNanos = 1_000L,
        )
        val firstHorizontal = controller.advanceFrame(1.0 / 60.0)
        assertEquals(1, firstHorizontal.size)
        assertTrue(firstHorizontal[0].horizontal)
        assertTrue(firstHorizontal[0].rotation > 0.0)

        // User releases Shift and scrolls vertically — horizontal coasting must stop immediately.
        controller.onWheelInput(
            sample = WheelInputSample(wheelRotation = 1, preciseWheelRotation = 1.0, isShiftDown = false),
            viewportWidthPx = 1920,
            viewportHeightPx = 1080,
            nowNanos = 20_000_000L,
        )
        val verticalEmissions = drainController(controller, dt = 1.0 / 60.0)
        assertTrue(verticalEmissions.isNotEmpty())
        assertTrue(verticalEmissions.none { it.horizontal }, "Horizontal coasting must not bleed into vertical scroll")
        assertEquals(1.0, verticalEmissions.sumOf { it.rotation }, 1e-9)
    }

    @Test
    fun `smooth ramp-in eases gently on first frame without overshoot across 60Hz and 240Hz`() {
        for (hz in listOf(60, 120, 240)) {
            val controller = SmoothWheelScrollController(hostOs = DesktopHostOs.WINDOWS)
            controller.onWheelInput(
                sample = WheelInputSample(wheelRotation = 1, preciseWheelRotation = 1.0, scrollAmount = 3),
                viewportWidthPx = 1920,
                viewportHeightPx = 1080,
                nowNanos = 1_000L,
            )
            val emitted = drainController(controller, dt = 1.0 / hz)
            assertTrue(emitted.first().rotation < 0.16, "First frame at ${hz}Hz should ease in smoothly, got ${emitted.first().rotation}")
            assertEquals(1.0, emitted.sumOf { it.rotation }, 1e-9, "Total rotation must be conserved at ${hz}Hz")
            assertTrue(emitted.all { it.rotation > 0.0 }, "All steps must remain same-sign without overshoot")
        }
    }

    @Test
    fun `high-precision wheel smooths along vsync without drops and cancels leftover notched animation`() {
        val controller = SmoothWheelScrollController(hostOs = DesktopHostOs.WINDOWS)
        // Start a discrete notched scroll first.
        controller.onWheelInput(
            sample = WheelInputSample(wheelRotation = 2, preciseWheelRotation = 2.0),
            viewportWidthPx = 1920,
            viewportHeightPx = 1080,
            nowNanos = 1_000L,
        )
        assertTrue(controller.hasActiveAnimation())

        // Transitioning from notched mouse to a high-precision trackpad clears leftover notched inertia
        // cleanly and smoothly animates the exact trackpad delta across vsync frames.
        val ticks = listOf(
            WheelInputSample(wheelRotation = 0, preciseWheelRotation = 0.25),
            WheelInputSample(wheelRotation = 0, preciseWheelRotation = 0.25),
            WheelInputSample(wheelRotation = 0, preciseWheelRotation = 0.25),
            WheelInputSample(wheelRotation = 1, preciseWheelRotation = 0.25),
            WheelInputSample(wheelRotation = 1, preciseWheelRotation = 1.0),
        )
        var t = 50_000_000L
        for (tick in ticks) {
            val action = controller.onWheelInput(tick, 1920, 1080, t)
            assertEquals(WheelDispatchAction.ConsumeAndAnimate, action, "Expected vsync-smoothed animation for $tick")
            t += 16_000_000L
        }
        val emitted = drainController(controller, dt = 1.0 / 60.0)
        assertEquals(2.0, emitted.sumOf { it.rotation }, 1e-9, "Exact trackpad total rotation must be conserved")

        // Also verify optional direct pass-through mode when smoothPreciseHardware = false.
        val passThroughController = SmoothWheelScrollController(
            hostOs = DesktopHostOs.WINDOWS,
            smoothPreciseHardware = false,
        )
        assertEquals(
            WheelDispatchAction.PassThrough,
            passThroughController.onWheelInput(
                WheelInputSample(wheelRotation = 0, preciseWheelRotation = 0.5),
                1920,
                1080,
                t,
            ),
        )
    }

    @Test
    fun `precision touchpad micro-deltas accumulate instead of being dropped`() {
        val controller = SmoothWheelScrollController(hostOs = DesktopHostOs.WINDOWS)
        // On a 240px dialog with scrollAmount = 1, 0.01 rotation = 0.12px (< 0.5px Compose cutoff).
        val microTick = WheelInputSample(wheelRotation = 0, preciseWheelRotation = 0.01, scrollAmount = 1)
        var t = 1_000_000L
        repeat(10) {
            val action = controller.onWheelInput(microTick, 320, 240, t)
            assertEquals(WheelDispatchAction.ConsumeAndAnimate, action)
            t += 16_000_000L
        }
        val emitted = drainController(controller, dt = 1.0 / 60.0)
        assertTrue(emitted.isNotEmpty(), "Accumulated micro-deltas must flush instead of dropping")
        assertTrue(emitted.all { it.rotation * (240.0 / 20.0) >= 0.50 }, "Flushed steps must exceed Compose 0.5px cutoff")
        assertEquals(0.10, emitted.sumOf { it.rotation }, 1e-6)
    }

    @Test
    fun `postPreciseWheelRotation sets SyntheticWheelEvent markers and Shift flag cleanly`() {
        val canvas = Canvas().apply { setSize(1280, 720) }
        val events = mutableListOf<MouseWheelEvent>()

        assertTrue(
            postPreciseWheelRotation(
                component = canvas,
                localPoint = Point(240, 180),
                screenPoint = Point(340, 280),
                rotation = 0.4,
                horizontal = true,
                modifiers = InputEvent.BUTTON1_DOWN_MASK,
                scrollType = MouseWheelEvent.WHEEL_UNIT_SCROLL,
                scrollAmount = 3,
                postEvent = { events += it },
            ),
        )
        val horizontalEvent = assertIs<SyntheticWheelEvent>(events.single())
        assertEquals(0, horizontalEvent.wheelRotation)
        assertEquals(0.4, horizontalEvent.preciseWheelRotation, 1e-9)
        assertEquals(3, horizontalEvent.scrollAmount)
        assertEquals(240, horizontalEvent.x)
        assertEquals(180, horizontalEvent.y)
        assertTrue(horizontalEvent.isShiftDown)
        assertTrue((horizontalEvent.modifiersEx and InputEvent.BUTTON1_DOWN_MASK) != 0)

        events.clear()
        assertTrue(
            postPreciseWheelRotation(
                component = canvas,
                localPoint = Point(100, 120),
                screenPoint = Point(100, 120),
                rotation = -0.25,
                horizontal = false,
                modifiers = InputEvent.SHIFT_DOWN_MASK,
                scrollType = MouseWheelEvent.WHEEL_BLOCK_SCROLL,
                scrollAmount = 5,
                postEvent = { events += it },
            ),
        )
        val blockEvent = assertIs<SyntheticWheelEvent>(events.single())
        assertEquals(MouseWheelEvent.WHEEL_BLOCK_SCROLL, blockEvent.scrollType)
        assertEquals(1, blockEvent.scrollAmount)
        assertFalse(blockEvent.isShiftDown)

        // Non-finite or zero rotation returns false without posting.
        assertFalse(
            postPreciseWheelRotation(
                component = canvas,
                localPoint = Point(0, 0),
                screenPoint = Point(0, 0),
                rotation = Double.NaN,
                horizontal = false,
                modifiers = 0,
                postEvent = { events += it },
            ),
        )
        assertFalse(
            postPreciseWheelRotation(
                component = canvas,
                localPoint = Point(0, 0),
                screenPoint = Point(0, 0),
                rotation = 0.0,
                horizontal = false,
                modifiers = 0,
                postEvent = { events += it },
            ),
        )
    }

    @Test
    fun `compose integration scrolls vertical list smoothly across back-to-back mouse wheel bursts`() {
        val host = Canvas().apply { setSize(800, 600) }
        val vertical = ScrollState(0)
        val queued = ArrayDeque<MouseWheelEvent>()

        compose.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .desktopSmoothWheelScroll(
                        enabled = true,
                        hostOs = DesktopHostOs.WINDOWS,
                        isComponentReady = { true },
                        postWheel = { comp, local, screen, rot, horiz, mods, type, amount ->
                            postPreciseWheelRotation(comp, local, screen, rot, horiz, mods, type, amount) {
                                queued.addLast(it)
                            }
                        },
                    ),
            ) {
                Column(Modifier.size(400.dp, 300.dp).verticalScroll(vertical).testTag("list")) {
                    repeat(60) { Box(Modifier.fillMaxWidth().height(48.dp)) }
                }
            }
        }
        compose.waitForIdle()
        val center = compose.onNodeWithTag("list").fetchSemanticsNode().boundsInWindow.center

        // Burst 1: standard notched mouse click down.
        sendAwtWheel(host, center, wheelRotation = 1, preciseWheelRotation = 1.0, scrollAmount = 3)
        pumpQueuedSyntheticWheels(queued)
        val afterFirst = compose.runOnIdle { vertical.value }
        assertTrue(afterFirst > 0, "First notched click must scroll down")

        // Burst 2 immediately after Burst 1 finishes — verifies zero permanent dead-scroll lockup!
        sendAwtWheel(host, center, wheelRotation = 1, preciseWheelRotation = 1.0, scrollAmount = 3)
        pumpQueuedSyntheticWheels(queued)
        val afterSecond = compose.runOnIdle { vertical.value }
        assertTrue(afterSecond > afterFirst, "Back-to-back notched click must keep scrolling ($afterSecond vs $afterFirst)")

        // Burst 3: scroll back up.
        sendAwtWheel(host, center, wheelRotation = -2, preciseWheelRotation = -2.0, scrollAmount = 3)
        pumpQueuedSyntheticWheels(queued)
        val afterUp = compose.runOnIdle { vertical.value }
        assertTrue(afterUp < afterSecond, "Upward notched scroll must reverse cleanly ($afterUp vs $afterSecond)")
    }

    @Test
    fun `compose integration routes Shift+Wheel to horizontal carousel without stealing vertical wheel`() {
        val host = Canvas().apply { setSize(800, 600) }
        val vertical = ScrollState(0)
        val horizontal = ScrollState(0)
        val queued = ArrayDeque<MouseWheelEvent>()

        compose.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .desktopSmoothWheelScroll(
                        enabled = true,
                        hostOs = DesktopHostOs.WINDOWS,
                        isComponentReady = { true },
                        postWheel = { comp, local, screen, rot, horiz, mods, type, amount ->
                            postPreciseWheelRotation(comp, local, screen, rot, horiz, mods, type, amount) {
                                queued.addLast(it)
                            }
                        },
                    ),
            ) {
                Column(Modifier.size(400.dp, 300.dp).verticalScroll(vertical).testTag("outer")) {
                    Row(Modifier.size(400.dp, 140.dp).horizontalScroll(horizontal).testTag("carousel")) {
                        repeat(20) { Box(Modifier.size(120.dp)) }
                    }
                    repeat(40) { Box(Modifier.fillMaxWidth().height(48.dp)) }
                }
            }
        }
        compose.waitForIdle()
        val carouselCenter = compose.onNodeWithTag("carousel").fetchSemanticsNode().boundsInWindow.center

        // 1. Shift+Wheel over the carousel scrolls horizontally without moving the outer vertical column.
        sendAwtWheel(
            host = host,
            position = carouselCenter,
            wheelRotation = 1,
            preciseWheelRotation = 1.0,
            scrollAmount = 3,
            modifiers = InputEvent.SHIFT_DOWN_MASK,
        )
        pumpQueuedSyntheticWheels(queued)
        compose.runOnIdle {
            assertTrue(horizontal.value > 0, "Shift+Wheel must scroll horizontal carousel")
            assertEquals(0, vertical.value, "Shift+Wheel must not scroll outer vertical list")
        }

        val horizontalBeforeVertical = compose.runOnIdle { horizontal.value }

        // 2. Normal vertical wheel over the carousel scrolls the outer vertical column without stealing.
        sendAwtWheel(
            host = host,
            position = carouselCenter,
            wheelRotation = 1,
            preciseWheelRotation = 1.0,
            scrollAmount = 3,
            modifiers = 0,
        )
        pumpQueuedSyntheticWheels(queued)
        compose.runOnIdle {
            assertTrue(vertical.value > 0, "Vertical wheel over horizontal carousel must scroll vertical page")
            assertEquals(horizontalBeforeVertical, horizontal.value, "Vertical wheel must not move horizontal carousel")
        }
    }

    @Test
    fun `compose integration smooths high-precision wheel across vsync frames`() {
        val host = Canvas().apply { setSize(800, 600) }
        val vertical = ScrollState(0)
        val queued = ArrayDeque<MouseWheelEvent>()

        compose.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .desktopSmoothWheelScroll(
                        enabled = true,
                        hostOs = DesktopHostOs.WINDOWS,
                        isComponentReady = { true },
                        postWheel = { comp, local, screen, rot, horiz, mods, type, amount ->
                            postPreciseWheelRotation(comp, local, screen, rot, horiz, mods, type, amount) {
                                queued.addLast(it)
                            }
                        },
                    ),
            ) {
                Column(Modifier.size(400.dp, 300.dp).verticalScroll(vertical).testTag("list")) {
                    repeat(60) { Box(Modifier.fillMaxWidth().height(48.dp)) }
                }
            }
        }
        compose.waitForIdle()
        val center = compose.onNodeWithTag("list").fetchSemanticsNode().boundsInWindow.center

        sendAwtWheel(host, center, wheelRotation = 0, preciseWheelRotation = 0.5, scrollAmount = 3)
        sendAwtWheel(host, center, wheelRotation = 1, preciseWheelRotation = 0.5, scrollAmount = 3)
        pumpQueuedSyntheticWheels(queued)

        compose.runOnIdle {
            assertTrue(vertical.value > 0, "High-precision wheel must scroll smoothly to target")
        }
    }

    @Test
    fun `nested smooth wheel modifiers deduplicate via consumption`() {
        val host = Canvas().apply { setSize(800, 600) }
        val outerPosted = mutableListOf<MouseWheelEvent>()
        val innerPosted = mutableListOf<MouseWheelEvent>()

        compose.setContent {
            Box(
                Modifier
                    .fillMaxSize()
                    .desktopSmoothWheelScroll(
                        enabled = true,
                        hostOs = DesktopHostOs.WINDOWS,
                        isComponentReady = { true },
                        postWheel = { comp, local, screen, rot, horiz, mods, type, amount ->
                            postPreciseWheelRotation(comp, local, screen, rot, horiz, mods, type, amount) {
                                outerPosted += it
                            }
                        },
                    ),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .desktopSmoothWheelScroll(
                            enabled = true,
                            hostOs = DesktopHostOs.WINDOWS,
                            isComponentReady = { true },
                            postWheel = { comp, local, screen, rot, horiz, mods, type, amount ->
                                postPreciseWheelRotation(comp, local, screen, rot, horiz, mods, type, amount) {
                                    innerPosted += it
                                }
                            },
                        )
                        .testTag("root"),
                )
            }
        }
        compose.waitForIdle()
        val center = compose.onNodeWithTag("root").fetchSemanticsNode().boundsInWindow.center
        sendAwtWheel(host, center, wheelRotation = 1, preciseWheelRotation = 1.0, scrollAmount = 3)
        repeat(20) {
            compose.mainClock.advanceTimeBy(16L)
            compose.waitForIdle()
        }
        assertTrue(outerPosted.isNotEmpty(), "Outer root modifier must emit smooth steps")
        assertTrue(innerPosted.isEmpty(), "Inner duplicate modifier must skip already-consumed discrete wheel events")
    }

    private fun drainController(controller: SmoothWheelScrollController, dt: Double): List<SmoothWheelEmission> {
        val out = mutableListOf<SmoothWheelEmission>()
        var guard = 0
        while (controller.hasActiveAnimation() && guard < 300) {
            out += controller.advanceFrame(dt)
            guard++
        }
        assertFalse(controller.hasActiveAnimation(), "Controller failed to settle within 300 frames")
        return out
    }

    private fun pumpQueuedSyntheticWheels(queued: ArrayDeque<MouseWheelEvent>) {
        repeat(35) {
            compose.mainClock.advanceTimeBy(16L)
            compose.waitForIdle()
            while (queued.isNotEmpty()) {
                val synthetic = queued.removeFirst()
                dispatchEventToScene(synthetic)
            }
            compose.waitForIdle()
        }
    }

    private fun sendAwtWheel(
        host: Canvas,
        position: Offset,
        wheelRotation: Int,
        preciseWheelRotation: Double,
        scrollAmount: Int = 3,
        scrollType: Int = MouseWheelEvent.WHEEL_UNIT_SCROLL,
        modifiers: Int = 0,
    ) {
        val wheel = MouseWheelEvent(
            host,
            MouseEvent.MOUSE_WHEEL,
            System.currentTimeMillis(),
            modifiers,
            position.x.toInt(),
            position.y.toInt(),
            position.x.toInt(),
            position.y.toInt(),
            0,
            false,
            scrollType,
            scrollAmount,
            wheelRotation,
            preciseWheelRotation,
        )
        dispatchEventToScene(wheel)
    }

    private fun dispatchEventToScene(wheel: MouseWheelEvent) {
        compose.runOnUiThread {
            val delta = wheel.preciseWheelRotation.toFloat()
            val shift = wheel.isShiftDown
            scene.sendPointerEvent(
                eventType = PointerEventType.Scroll,
                position = Offset(wheel.x.toFloat(), wheel.y.toFloat()),
                scrollDelta = if (shift) Offset(delta, 0f) else Offset(0f, delta),
                timeMillis = wheel.`when`,
                buttons = PointerButtons(isPrimaryPressed = (wheel.modifiersEx and InputEvent.BUTTON1_DOWN_MASK) != 0),
                keyboardModifiers = PointerKeyboardModifiers(
                    isShiftPressed = shift,
                    isCtrlPressed = wheel.isControlDown,
                ),
                nativeEvent = wheel,
            )
        }
    }
}
