package com.nuvio.app.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import coil3.decode.DataSource
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BrowsePolishUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun diagonalSkeletonSweepProgressEasesAndRestsAtCycleTail() {
        assertEquals(0f, skeletonShimmerSweepProgress(-0.2f), 0.001f)
        assertEquals(0f, skeletonShimmerSweepProgress(0f), 0.001f)
        val early = skeletonShimmerSweepProgress(0.20f)
        val mid = skeletonShimmerSweepProgress(0.45f)
        val late = skeletonShimmerSweepProgress(0.75f)
        assertTrue(early > 0f && early < mid)
        assertTrue(mid < late && late < 1f)
        assertEquals(1f, skeletonShimmerSweepProgress(0.82f), 0.001f)
        assertEquals(1f, skeletonShimmerSweepProgress(1.0f), 0.001f)
        assertEquals(1f, skeletonShimmerSweepProgress(1.4f), 0.001f)
    }

    @Test
    fun fadeInSkipsMemoryCacheAndAnimatesDiskAndNetwork() {
        assertFalse(shouldFadeInImageDataSource(DataSource.MEMORY_CACHE))
        assertFalse(shouldFadeInImageDataSource(DataSource.MEMORY))
        assertTrue(shouldFadeInImageDataSource(DataSource.DISK))
        assertTrue(shouldFadeInImageDataSource(DataSource.NETWORK))
    }

    @Test
    fun skeletonBlockRendersWithAndWithoutProvider() {
        compose.setContent {
            NuvioTheme {
                Column(modifier = Modifier.padding(12.dp)) {
                    SkeletonBlock(
                        modifier = Modifier.testTag("standalone-skeleton"),
                        width = 160.dp,
                        height = 24.dp,
                    )
                    Spacer(Modifier.height(8.dp))
                    SkeletonAnimationProvider {
                        SkeletonBlock(
                            modifier = Modifier.testTag("provided-skeleton"),
                            width = 160.dp,
                            height = 24.dp,
                        )
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithTag("standalone-skeleton").assertIsDisplayed()
        compose.onNodeWithTag("provided-skeleton").assertIsDisplayed()
    }

    @Test
    fun posterCardHoverSpecularHairlineAndClickWorkOnDesktop() {
        var clicks = 0
        compose.setContent {
            NuvioTheme {
                NuvioPosterCard(
                    title = "Blade Runner",
                    imageUrl = null,
                    modifier = Modifier.testTag("poster-card"),
                    onClick = { clicks++ },
                )
            }
        }
        val card = compose.onNodeWithTag("poster-card")
        card.assertIsDisplayed()
        card.performMouseInput { enter(center) }
        compose.mainClock.advanceTimeBy(250)
        card.performMouseInput { click() }
        compose.runOnIdle { assertEquals(1, clicks) }
        card.performMouseInput { exit() }
        compose.mainClock.advanceTimeBy(250)
    }
}
