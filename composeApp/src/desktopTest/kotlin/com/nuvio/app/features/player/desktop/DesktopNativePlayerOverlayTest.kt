package com.nuvio.app.features.player.desktop

import androidx.compose.ui.geometry.Offset
import com.nuvio.app.features.player.PlayerControlsState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopNativePlayerOverlayTest {

    @Test
    fun `hidden chrome zeroes ticking positions so overlay skips idle recompositions`() {
        val base = PlayerControlsState(title = "Movie", positionMs = 123_456L, bufferedPositionMs = 200_000L)
        val hiddenA = stabilizeOverlayStateForHiddenChrome(base, needsTimeUpdates = false)
        val hiddenB = stabilizeOverlayStateForHiddenChrome(
            base.copy(positionMs = 124_456L, bufferedPositionMs = 205_000L),
            needsTimeUpdates = false,
        )
        assertEquals(0L, hiddenA.positionMs)
        assertEquals(0L, hiddenA.bufferedPositionMs)
        assertEquals(hiddenA, hiddenB)

        val visible = stabilizeOverlayStateForHiddenChrome(base, needsTimeUpdates = true)
        assertEquals(123_456L, visible.positionMs)
        assertEquals(200_000L, visible.bufferedPositionMs)
    }

    @Test
    fun `initial synthetic move without previous position does not count as real movement`() {
        assertFalse(hasMeaningfulPointerMove(previous = null, current = Offset(640f, 360f)))
    }

    @Test
    fun `identical or sub-threshold pointer coordinates do not reset auto-hide`() {
        val origin = Offset(420f, 210f)
        assertFalse(hasMeaningfulPointerMove(previous = origin, current = origin))
        assertFalse(hasMeaningfulPointerMove(previous = origin, current = Offset(421.5f, 211.5f)))
        assertFalse(hasMeaningfulPointerMove(previous = origin, current = Offset(422.9f, 210f)))
    }

    @Test
    fun `real movement at or above threshold wakes controls and cursor`() {
        val origin = Offset(420f, 210f)
        assertTrue(hasMeaningfulPointerMove(previous = origin, current = Offset(423f, 210f)))
        assertTrue(hasMeaningfulPointerMove(previous = origin, current = Offset(420f, 214f)))
        assertTrue(hasMeaningfulPointerMove(previous = origin, current = Offset(422.5f, 212.5f)))
    }

    @Test
    fun `open non-time modals do not trigger 250ms overlay time updates when chrome is faded`() {
        assertFalse(
            shouldOverlayReceiveTimeUpdates(
                chromeTarget = false,
                chromeMounted = false,
                activeModal = DesktopPlayerModal.Subtitles,
                skipPromptVisible = false,
                skipPromptDismissed = false,
            ),
        )
        assertFalse(
            shouldOverlayReceiveTimeUpdates(
                chromeTarget = false,
                chromeMounted = false,
                activeModal = DesktopPlayerModal.Picture,
                skipPromptVisible = false,
                skipPromptDismissed = false,
            ),
        )
        assertTrue(
            shouldOverlayReceiveTimeUpdates(
                chromeTarget = false,
                chromeMounted = false,
                activeModal = DesktopPlayerModal.Chapters,
                skipPromptVisible = false,
                skipPromptDismissed = false,
            ),
        )
        assertTrue(
            shouldOverlayReceiveTimeUpdates(
                chromeTarget = false,
                chromeMounted = true,
                activeModal = DesktopPlayerModal.None,
                skipPromptVisible = false,
                skipPromptDismissed = false,
            ),
        )
    }
}
