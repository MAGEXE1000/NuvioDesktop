package com.nuvio.app.features.player.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.PlayerControlsState
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.SwingUtilities
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DesktopNativePlayerOverlayUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `clicking directly on video pauses after loading-to-playing transition and resumes on next click`() {
        val controller = NativePlayerController(NativePlayerHost())
        val events = CopyOnWriteArrayList<Pair<String, Double>>()
        controller.setControlCallbacks(
            onAction = { false },
            onEvent = { type, value ->
                events += type to value
                true
            },
            onScrubChange = { false },
            onScrubFinished = { false },
        )

        var overlayState by mutableStateOf(
            PlayerControlsState(
                title = "Episode 1",
                isPlaying = false,
                isLoading = true,
                showOpeningOverlay = false,
                durationMs = 1_800_000L,
                positionMs = 120_000L,
                controlsVisible = true,
                playLabel = "Play",
                pauseLabel = "Pause",
                closeLabel = "Close player",
            ),
        )

        compose.setContent {
            NuvioTheme {
                Box(
                    modifier = Modifier
                        .size(960.dp, 540.dp)
                        .testTag("overlay_host"),
                ) {
                    DesktopInlinePlayerOverlay(
                        controller = controller,
                        state = overlayState,
                        videoFirstFrameReady = true,
                        onScrubChange = { false },
                        onScrubFinished = { false },
                    )
                }
            }
        }
        compose.waitForIdle()

        // Transition from initial loading/not-playing to active playback (the exact flow that used to capture stale state).
        compose.runOnIdle {
            overlayState = overlayState.copy(isPlaying = true, isLoading = false)
        }
        compose.waitForIdle()

        // Single-click directly in the middle of the video surface -> must dispatch pause (0.0).
        compose.onNodeWithTag("overlay_host").performMouseInput {
            click(Offset(480f, 220f))
        }
        // Advance past Compose's double-tap disambiguation timeout (~300ms) and flush Swing EDT queue.
        compose.mainClock.advanceTimeBy(450L)
        compose.waitForIdle()
        SwingUtilities.invokeAndWait { }

        val playbackEventsAfterPause = events.filter { it.first == "setPlaybackState" }
        assertEquals(
            listOf("setPlaybackState" to 0.0),
            playbackEventsAfterPause,
            "Expected single click on playing video to pause; got $events",
        )

        // Reflect paused snapshot back into state and click directly on video again -> must dispatch play (1.0).
        compose.runOnIdle {
            overlayState = overlayState.copy(isPlaying = false)
        }
        compose.waitForIdle()

        compose.onNodeWithTag("overlay_host").performMouseInput {
            click(Offset(480f, 220f))
        }
        compose.mainClock.advanceTimeBy(450L)
        compose.waitForIdle()
        SwingUtilities.invokeAndWait { }

        val playbackEventsAfterResume = events.filter { it.first == "setPlaybackState" }
        assertEquals(
            listOf("setPlaybackState" to 0.0, "setPlaybackState" to 1.0),
            playbackEventsAfterResume,
            "Expected second click on paused video to resume; got $events",
        )
    }

    @Test
    fun `hovering bottom bar icons shows clean Next Episode and Pause tooltips without edge clipping`() {
        val controller = NativePlayerController(NativePlayerHost())
        val state = PlayerControlsState(
            title = "Episode 1",
            isPlaying = true,
            isLoading = false,
            showOpeningOverlay = false,
            durationMs = 1_800_000L,
            positionMs = 120_000L,
            controlsVisible = true,
            playLabel = "Play",
            pauseLabel = "Pause",
            closeLabel = "Close player",
            nextEpisodePlayable = true,
            nextEpisodeHeaderLabel = "Next Episode",
            nextEpisodeActionLabel = "Unaired",
            subtitlesLabel = "Subs",
            audioLabel = "Audio",
            sourcesLabel = "Sources",
            episodesLabel = "Episodes",
            showSources = true,
            showEpisodes = true,
        )

        compose.setContent {
            NuvioTheme {
                Box(modifier = Modifier.size(960.dp, 540.dp)) {
                    DesktopInlinePlayerOverlay(
                        controller = controller,
                        state = state,
                        videoFirstFrameReady = true,
                        onScrubChange = { false },
                        onScrubFinished = { false },
                    )
                }
            }
        }
        compose.waitForIdle()

        // Hover Play/Pause button and confirm tooltip text + non-negative left edge (no clipping).
        compose.onNodeWithContentDescription("Pause").performMouseInput {
            enter(center)
        }
        compose.mainClock.advanceTimeBy(200L)
        compose.waitForIdle()
        val pauseTooltip = compose.onNodeWithText("Pause (Space)")
        pauseTooltip.assertIsDisplayed()
        assertTrue(
            pauseTooltip.getUnclippedBoundsInRoot().left >= 0.dp,
            "Pause tooltip must not clip past left edge",
        )
        compose.onNodeWithContentDescription("Pause").performMouseInput { exit() }

        // Hover Next Episode button and confirm it shows "Next Episode", never "Unaired".
        compose.onNodeWithContentDescription("Next Episode").performMouseInput {
            enter(center)
        }
        compose.mainClock.advanceTimeBy(200L)
        compose.waitForIdle()
        compose.onNodeWithText("Next Episode").assertIsDisplayed()
        compose.onNodeWithText("Unaired").assertDoesNotExist()
        compose.onNodeWithContentDescription("Next Episode").performMouseInput { exit() }

        // Hover More button and confirm short "More" tooltip.
        compose.onNodeWithContentDescription("More").performMouseInput {
            enter(center)
        }
        compose.mainClock.advanceTimeBy(200L)
        compose.waitForIdle()
        compose.onNodeWithText("More").assertIsDisplayed()
    }
}
