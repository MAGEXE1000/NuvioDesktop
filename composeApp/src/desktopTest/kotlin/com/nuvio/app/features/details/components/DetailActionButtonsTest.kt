package com.nuvio.app.features.details.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import com.nuvio.app.controller.LocalIsControllerNavigationActive
import com.nuvio.app.core.ui.NuvioTheme
import org.junit.Rule
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DetailActionButtonsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun controllerNavigationDismissesVisibleTooltips() {
        var navigating by mutableStateOf(false)
        compose.setContent {
            NuvioTheme {
                CompositionLocalProvider(LocalIsControllerNavigationActive provides navigating) {
                    DetailActionButtons(
                        actionsMenuLabel = "More actions",
                        secondaryActions = listOf(DetailSecondaryAction("Watched", Icons.Default.CheckCircle, onClick = {})),
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("More actions").performMouseInput { enter(center) }
        compose.mainClock.advanceTimeBy(600)
        compose.onNodeWithText("More actions").assertIsDisplayed()
        compose.runOnIdle { navigating = true }
        compose.mainClock.advanceTimeBy(300)
        compose.onNodeWithText("More actions").assertDoesNotExist()
    }

    @Test
    fun hoverNamesActionsWithoutTriggeringThemAndClicksStillWork() {
        var clicks = 0
        compose.setContent {
            NuvioTheme {
                DetailActionButtons(
                    actionsMenuLabel = "More actions",
                    secondaryActions = listOf(
                        DetailSecondaryAction("Mark watched", Icons.Default.CheckCircle, onClick = { clicks++ }),
                    ),
                )
            }
        }
        for (label in listOf("More actions", "Mark watched")) {
            val button = compose.onNodeWithContentDescription(label)
            button.assertIsDisplayed()
            button.performMouseInput { enter(center) }
            compose.mainClock.advanceTimeBy(600)
            compose.onNodeWithText(label).assertIsDisplayed()
            assertEquals(0, clicks)
            button.performMouseInput { click() }
            compose.mainClock.advanceTimeBy(300)
            button.performMouseInput { exit() }
            compose.onNodeWithText(label).assertDoesNotExist()
        }
        assertEquals(1, clicks)
    }

    @Test
    fun adaptiveResumeBloomStaysSubtleAndNeverBleedsIntoMoreButtonGap() {
        var playClicks = 0
        compose.setContent {
            NuvioTheme {
                Box(
                    modifier = Modifier
                        .size(560.dp, 200.dp)
                        .background(Color.Black)
                        .testTag("action-row"),
                    contentAlignment = Alignment.Center,
                ) {
                    DetailActionButtons(
                        playLabel = "Resume",
                        isTablet = true,
                        accentColor = Color(0xFFD99A1E),
                        glowColor = Color(0xFFD99A1E).copy(alpha = 0.36f),
                        actionsMenuLabel = "More actions",
                        secondaryActions = listOf(
                            DetailSecondaryAction("Mark watched", Icons.Default.CheckCircle, onClick = {}),
                        ),
                        onPlayClick = { playClicks++ },
                    )
                }
            }
        }

        val rootBounds = compose.onNodeWithTag("action-row").fetchSemanticsNode().boundsInRoot
        val moreBounds = compose.onNodeWithContentDescription("More actions").fetchSemanticsNode().boundsInRoot
        val buttonHeightPx = moreBounds.height
        val gapX = ((moreBounds.left - rootBounds.left) - buttonHeightPx * 0.08f).roundToInt().coerceAtLeast(0)
        val centerY = (((moreBounds.top + moreBounds.bottom) * 0.5f) - rootBounds.top).roundToInt()
        val playCenterX = (((moreBounds.left - rootBounds.left) - buttonHeightPx * 0.22f) * 0.5f).roundToInt().coerceAtLeast(0)
        val abovePillY = ((moreBounds.top - rootBounds.top) - buttonHeightPx * 0.22f).roundToInt().coerceAtLeast(0)
        val farAbovePillY = ((moreBounds.top - rootBounds.top) * 0.15f).roundToInt().coerceAtLeast(0)

        val restingPixels = compose.onNodeWithTag("action-row").captureToImage().toPixelMap()
        val restingGap = restingPixels[gapX, centerY]
        assertTrue(restingGap.red < 0.02f && restingGap.green < 0.02f && restingGap.blue < 0.02f, "Bloom must not bleed into More button gap")
        val restingAbove = restingPixels[playCenterX, abovePillY]
        assertTrue(restingAbove.red <= 0.14f, "Bloom near pill edge must remain ultra-subtle, got red=${restingAbove.red}")
        val restingFarAbove = restingPixels[playCenterX, farAbovePillY]
        assertTrue(restingFarAbove.red < 0.02f, "Bloom must fade to transparent well before outer edge")

        val resumeButton = compose.onNodeWithText("Resume")
        resumeButton.performMouseInput { enter(center) }
        compose.mainClock.advanceTimeBy(300)
        val hoveredPixels = compose.onNodeWithTag("action-row").captureToImage().toPixelMap()
        val hoveredGap = hoveredPixels[gapX, centerY]
        assertTrue(hoveredGap.red < 0.02f && hoveredGap.green < 0.02f && hoveredGap.blue < 0.02f, "Hovered bloom must not bleed into More button gap")

        resumeButton.performMouseInput { click() }
        compose.mainClock.advanceTimeBy(300)
        compose.runOnIdle { assertEquals(1, playClicks) }
    }
}
