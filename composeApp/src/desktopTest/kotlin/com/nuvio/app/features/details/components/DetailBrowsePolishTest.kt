package com.nuvio.app.features.details.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.deriveAdaptiveShowAccent
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaEpisodeCardStyle
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.watchprogress.WatchProgressEntry
import com.nuvio.app.features.watchprogress.buildPlaybackVideoId
import kotlinx.coroutines.runBlocking
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.episodes_cd_watched
import nuvio.composeapp.generated.resources.episodes_season
import org.jetbrains.compose.resources.getString
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DetailBrowsePolishTest {
    @get:Rule
    val compose = createComposeRule()

    private fun sampleSeriesMeta(): MetaDetails = MetaDetails(
        id = "tt1234567",
        type = "series",
        name = "Signal Drift",
        videos = listOf(
            MetaVideo(id = "ep-1-1", title = "Pilot Wave", season = 1, episode = 1, overview = "Opening episode."),
            MetaVideo(id = "ep-1-2", title = "Second Echo", season = 1, episode = 2, overview = "Follow up."),
            MetaVideo(id = "ep-2-1", title = "New Horizon", season = 2, episode = 1, overview = "Season two premiere."),
            MetaVideo(id = "ep-3-1", title = "Final Orbit", season = 3, episode = 1, overview = "Season three premiere."),
        ),
    )

    @Test
    fun slidingSeasonTabPillSwitchesSeasonsAndEpisodeHoverClicksWork() {
        val meta = sampleSeriesMeta()
        val watchedEpisodeId = buildPlaybackVideoId(meta.id, 1, 1, "ep-1-1")
        val partialEpisodeId = buildPlaybackVideoId(meta.id, 1, 2, "ep-1-2")
        val progress = mapOf(
            watchedEpisodeId to WatchProgressEntry(
                contentType = meta.type,
                parentMetaId = meta.id,
                parentMetaType = meta.type,
                videoId = watchedEpisodeId,
                title = meta.name,
                seasonNumber = 1,
                episodeNumber = 1,
                lastPositionMs = 2_600_000L,
                durationMs = 2_700_000L,
                lastUpdatedEpochMs = 1_700_000_000_000L,
                isCompleted = true,
            ),
            partialEpisodeId to WatchProgressEntry(
                contentType = meta.type,
                parentMetaId = meta.id,
                parentMetaType = meta.type,
                videoId = partialEpisodeId,
                title = meta.name,
                seasonNumber = 1,
                episodeNumber = 2,
                lastPositionMs = 1_350_000L,
                durationMs = 2_700_000L,
                lastUpdatedEpochMs = 1_700_000_000_000L,
                isCompleted = false,
            ),
        )
        var clickedEpisodeId: String? = null
        val accent = deriveAdaptiveShowAccent(Color(0xFF2E86DE), Color.White)

        compose.setContent {
            NuvioTheme {
                Box(Modifier.size(1100.dp, 640.dp)) {
                    DetailSeriesContent(
                        meta = meta,
                        episodeCardStyle = MetaEpisodeCardStyle.Horizontal,
                        progressByVideoId = progress,
                        accentColor = accent.accent,
                        onEpisodeClick = { clickedEpisodeId = it.id },
                    )
                }
            }
        }

        val watchedCd = runBlocking { getString(Res.string.episodes_cd_watched) }
        val season2Label = runBlocking { getString(Res.string.episodes_season, 2) }
        val season3Label = runBlocking { getString(Res.string.episodes_season, 3) }

        compose.onNodeWithText("Pilot Wave").assertIsDisplayed()
        compose.onNodeWithContentDescription(watchedCd).assertIsDisplayed()

        val secondEpisode = compose.onNodeWithText("Second Echo")
        secondEpisode.assertIsDisplayed()
        secondEpisode.performMouseInput { enter(center) }
        compose.mainClock.advanceTimeBy(300)
        secondEpisode.performMouseInput { click() }
        compose.runOnIdle { assertEquals("ep-1-2", clickedEpisodeId) }

        compose.onNodeWithText(season2Label).performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("New Horizon").assertIsDisplayed()

        compose.onNodeWithText(season3Label).performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Final Orbit").assertIsDisplayed()
    }

    @Test
    fun listEpisodeCardSupportsHoverPressAndClick() {
        val meta = sampleSeriesMeta()
        val partialEpisodeId = buildPlaybackVideoId(meta.id, 1, 2, "ep-1-2")
        val progress = mapOf(
            partialEpisodeId to WatchProgressEntry(
                contentType = meta.type,
                parentMetaId = meta.id,
                parentMetaType = meta.type,
                videoId = partialEpisodeId,
                title = meta.name,
                seasonNumber = 1,
                episodeNumber = 2,
                lastPositionMs = 900_000L,
                durationMs = 2_700_000L,
                lastUpdatedEpochMs = 1_700_000_000_000L,
                isCompleted = false,
            ),
        )
        var clicked: String? = null
        compose.setContent {
            NuvioTheme {
                Box(Modifier.size(1000.dp, 260.dp)) {
                    DetailSeriesListEpisode(
                        meta = meta,
                        episode = meta.videos[1],
                        progressByVideoId = progress,
                        watchedKeys = emptySet(),
                        episodeRatings = emptyMap(),
                        episodeRatingsVisibility = com.nuvio.app.features.details.EpisodeRatingsVisibility.SHOW_ALL,
                        blurUnwatchedEpisodes = false,
                        accentColor = Color(0xFFE07A5F),
                        onEpisodeClick = { clicked = it.id },
                        onEpisodeLongPress = null,
                    )
                }
            }
        }
        val card = compose.onNodeWithText("Second Echo")
        card.assertIsDisplayed()
        card.performMouseInput { enter(center) }
        compose.mainClock.advanceTimeBy(250)
        card.performMouseInput { click() }
        compose.runOnIdle { assertEquals("ep-1-2", clicked) }
    }

    @Test
    fun adaptivePlayButtonHighlightAndBackdropVignetteRenderCleanly() {
        var playClicks = 0
        val adaptive = deriveAdaptiveShowAccent(Color(0xFFD9381E), Color.White)
        compose.setContent {
            NuvioTheme {
                Box(Modifier.size(600.dp, 320.dp).testTag("adaptive-scene")) {
                    DesktopDetailBackdrop(
                        meta = MetaDetails("id", "movie", "Crimson"),
                        viewportHeight = 320.dp,
                        heroTrailerSourceUrl = null,
                        heroTrailerSourceAudioUrl = null,
                        heroTrailerReady = false,
                        heroTrailerPlayWhenReady = false,
                        heroTrailerMuted = true,
                        adaptiveVignetteTint = adaptive.vignetteTint,
                        adaptiveGlowColor = adaptive.glowColor,
                        cinematic = false,
                        heroHeightPx = 320,
                        listState = LazyListState(),
                        stretchPx = { 0f },
                        onBackdropLoaded = {},
                        onCinematicColor = {},
                        onHeroTrailerReady = {},
                        onHeroTrailerEnded = {},
                        onHeroTrailerError = {},
                    )
                    DetailActionButtons(
                        playLabel = "Play",
                        accentColor = adaptive.accent,
                        glowColor = adaptive.glowColor,
                        onPlayClick = { playClicks++ },
                    )
                }
            }
        }

        val playButton = compose.onNodeWithText("Play")
        playButton.assertIsDisplayed()
        playButton.performMouseInput { enter(center) }
        compose.mainClock.advanceTimeBy(250)
        playButton.performMouseInput { click() }
        compose.mainClock.advanceTimeBy(250)
        compose.runOnIdle { assertEquals(1, playClicks) }

        val pixels = compose.onNodeWithTag("adaptive-scene").captureToImage().toPixelMap()
        val bottomLeftSample = pixels[48, 280]
        assertTrue(bottomLeftSample.red >= bottomLeftSample.blue, "Expected warm adaptive vignette tint")
    }
}
