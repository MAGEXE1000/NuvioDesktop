package com.nuvio.app.features.player.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeDialog
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorInfo
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.nuvio.app.core.format.formatEndsAtLabel
import com.nuvio.app.core.format.rememberCurrentEpochMs
import com.nuvio.app.core.nativeopt.WindowsRustCore
import com.nuvio.app.core.ui.AdaptiveShowAccent
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import com.nuvio.app.core.ui.NuvioDesktopImageScaling
import com.nuvio.app.core.ui.deriveAdaptiveShowAccentFromArgb
import com.nuvio.app.core.ui.resolveAdaptiveShowAccent
import com.nuvio.app.features.autosync.AutoSyncState
import com.nuvio.app.features.autosync.AutoSyncSyncedSubtitle
import com.nuvio.app.features.player.AudioTrack
import com.nuvio.app.features.player.NightMode
import com.nuvio.app.features.player.PlayerCommand
import com.nuvio.app.features.player.PlayerControlChapter
import com.nuvio.app.features.player.PlayerControlsAction
import com.nuvio.app.features.player.PlayerControlsState
import com.nuvio.app.features.player.PlayerResizeMode
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.SubtitleRepository
import com.nuvio.app.features.player.subtitleFontSizeRangeSp
import com.nuvio.app.features.settings.ThemeSettingsRepository
import kotlin.concurrent.Volatile
import kotlin.math.abs
import java.awt.Component
import java.awt.Cursor
import java.awt.Dialog
import java.awt.MouseInfo
import java.awt.Point
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.image.BufferedImage
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JComponent
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal val PlayerEaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
internal val PlayerEaseIn = CubicBezierEasing(0.4f, 0f, 1f, 1f)
internal val PlayerSpringMicro = spring<Float>(
    dampingRatio = 0.72f,
    stiffness = Spring.StiffnessMediumLow,
)

internal const val SEEK_COALESCE_WINDOW_MS = 90L
internal const val SEEK_HUD_ACCUMULATE_WINDOW_MS = 850L
internal const val OPTIMISTIC_SEEK_HOLD_MS = 1_400L
internal const val OPTIMISTIC_SEEK_LOADING_HOLD_MS = 8_000L
internal const val PAUSE_OVERLAY_REVEAL_DELAY_MS = 1_200L
internal const val PAUSE_VEIL_FADE_MS = 260

internal object DesktopPlayerOverlayCommandBridge {
    @Volatile
    var isModalOpen: Boolean = false

    @Volatile
    private var handler: ((PlayerCommand) -> Boolean)? = null

    fun register(handler: ((PlayerCommand) -> Boolean)?) {
        this.handler = handler
    }

    fun dispatch(command: PlayerCommand): Boolean =
        handler?.invoke(command) ?: false
}

internal data class SeekCoalesceState(
    val basePositionMs: Long = 0L,
    val accumulatedDeltaMs: Long = 0L,
    val targetPositionMs: Long = 0L,
    val lastEventAtMs: Long = 0L,
    val active: Boolean = false,
)

internal fun clampSeekTargetMs(targetMs: Long, durationMs: Long): Long =
    if (durationMs > 0L) targetMs.coerceIn(0L, durationMs) else targetMs.coerceAtLeast(0L)

internal fun accumulateSeekStep(
    current: SeekCoalesceState,
    currentPosMs: Long,
    durationMs: Long,
    deltaMs: Long,
    nowMs: Long,
    accumulateWindowMs: Long = SEEK_HUD_ACCUMULATE_WINDOW_MS,
): SeekCoalesceState {
    val withinWindow = current.active && (nowMs - current.lastEventAtMs) in 0L..accumulateWindowMs
    val sameDirection = withinWindow && ((current.accumulatedDeltaMs >= 0L) == (deltaMs >= 0L))
    val basePos = when {
        sameDirection -> current.basePositionMs
        withinWindow -> current.targetPositionMs
        else -> currentPosMs.coerceAtLeast(0L)
    }
    val nextDelta = if (sameDirection) current.accumulatedDeltaMs + deltaMs else deltaMs
    val targetPos = clampSeekTargetMs(basePos + nextDelta, durationMs)
    return SeekCoalesceState(
        basePositionMs = basePos,
        accumulatedDeltaMs = nextDelta,
        targetPositionMs = targetPos,
        lastEventAtMs = nowMs,
        active = true,
    )
}

internal fun formatDirectionalSeekHudLabel(accumulatedDeltaMs: Long): String {
    val seconds = (abs(accumulatedDeltaMs) / 1000L).coerceAtLeast(1L)
    return if (accumulatedDeltaMs < 0L) "« ${seconds}s" else "${seconds}s »"
}

internal fun shouldKeepOptimisticPosition(
    optimisticPosMs: Long?,
    committedAtMs: Long,
    nowMs: Long,
    reportedPosMs: Long,
    holdWindowMs: Long = OPTIMISTIC_SEEK_HOLD_MS,
    settleToleranceMs: Long = 2_000L,
    isSeekingOrLoading: Boolean = false,
): Boolean {
    if (optimisticPosMs == null) return false
    val elapsed = nowMs - committedAtMs
    val effectiveHoldMs = if (isSeekingOrLoading) {
        maxOf(holdWindowMs, OPTIMISTIC_SEEK_LOADING_HOLD_MS)
    } else {
        holdWindowMs
    }
    if (elapsed < 0L || elapsed > effectiveHoldMs) return false
    if (elapsed >= 250L && abs(reportedPosMs - optimisticPosMs) <= settleToleranceMs) {
        return false
    }
    return true
}

internal fun resolveOverlaySeekAnchorMs(
    seekCoalesceState: SeekCoalesceState,
    optimisticPositionMs: Long?,
    keepOptimisticPos: Boolean,
    displayedPositionMs: Long,
    controllerLatestPosMs: Long,
    nowMs: Long,
    accumulateWindowMs: Long = SEEK_HUD_ACCUMULATE_WINDOW_MS,
): Long {
    if (seekCoalesceState.active && (nowMs - seekCoalesceState.lastEventAtMs) in 0L..accumulateWindowMs) {
        return seekCoalesceState.targetPositionMs
    }
    if (keepOptimisticPos && optimisticPositionMs != null) {
        return optimisticPositionMs.coerceAtLeast(0L)
    }
    if (displayedPositionMs > 0L) {
        return displayedPositionMs
    }
    return controllerLatestPosMs.coerceAtLeast(0L)
}

internal data class VolumeHudSpec(
    val percent: Int,
    val isMuted: Boolean,
    val isBoosted: Boolean,
    val normalFillFraction: Float,
    val boostFillFraction: Float,
    val totalFillFraction: Float,
    val label: String,
)

internal fun resolveVolumeHudSpec(level: Float): VolumeHudSpec {
    val clamped = if (level.isFinite()) level.coerceIn(0f, 2.0f) else 0f
    val percent = (clamped * 100f).roundToInt()
    val isMuted = clamped <= 0.001f
    val isBoosted = clamped > 1.005f
    return VolumeHudSpec(
        percent = percent,
        isMuted = isMuted,
        isBoosted = isBoosted,
        normalFillFraction = clamped.coerceIn(0f, 1f),
        boostFillFraction = (clamped - 1f).coerceIn(0f, 1f),
        totalFillFraction = (clamped / 2.0f).coerceIn(0f, 1f),
        label = if (isMuted) "Muted" else "$percent%",
    )
}

internal val VolumeNormalWhite = Color(0xFFF5F5F7)
internal val VolumeBoostYellow = Color(0xFFFFD646)
internal val VolumeBoostOrange = Color(0xFFFF7A2F)
internal val VolumeBoostRed = Color(0xFFFF3B30)

internal fun resolveVolumeFillColor(level: Float): Color {
    val clamped = if (level.isFinite()) level.coerceIn(0f, 2.0f) else 0f
    return when {
        clamped <= 1.0f -> VolumeNormalWhite
        clamped <= 1.35f -> lerp(VolumeNormalWhite, VolumeBoostYellow, ((clamped - 1.0f) / 0.35f).coerceIn(0f, 1f))
        clamped <= 1.70f -> lerp(VolumeBoostYellow, VolumeBoostOrange, ((clamped - 1.35f) / 0.35f).coerceIn(0f, 1f))
        else -> lerp(VolumeBoostOrange, VolumeBoostRed, ((clamped - 1.70f) / 0.30f).coerceIn(0f, 1f))
    }
}

internal data class PauseOverlayStaggerSpec(
    val titleLogoAlpha: Float,
    val titleLogoOffsetYDp: Float,
    val metaRowAlpha: Float,
    val metaRowOffsetYDp: Float,
    val descriptionAlpha: Float,
    val descriptionOffsetYDp: Float,
)

internal fun evaluatePauseOverlayStagger(elapsedSinceRevealMs: Long): PauseOverlayStaggerSpec {
    fun stage(startMs: Long, durationMs: Long): Pair<Float, Float> {
        val raw = ((elapsedSinceRevealMs - startMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        val eased = PlayerEaseOut.transform(raw)
        return eased to (12f * (1f - eased))
    }
    val (titleA, titleY) = stage(0L, 320L)
    val (metaA, metaY) = stage(120L, 320L)
    val (descA, descY) = stage(240L, 340L)
    return PauseOverlayStaggerSpec(
        titleLogoAlpha = titleA,
        titleLogoOffsetYDp = titleY,
        metaRowAlpha = metaA,
        metaRowOffsetYDp = metaY,
        descriptionAlpha = descA,
        descriptionOffsetYDp = descY,
    )
}

internal data class PlayerActiveIndicators(
    val subtitlesActive: Boolean,
    val audioActive: Boolean,
    val moreActive: Boolean,
)

internal fun resolvePlayerActiveIndicators(
    subtitleDelayMs: Int,
    audioEnhancement: DesktopAudioEnhancementState,
    sleepTimer: DesktopSleepTimerState,
    playbackSpeed: Float,
    pictureState: DesktopVideoPictureState,
): PlayerActiveIndicators = PlayerActiveIndicators(
    subtitlesActive = subtitleDelayMs != 0,
    audioActive = audioEnhancement.nightMode != NightMode.OFF ||
        audioEnhancement.voiceBoost ||
        audioEnhancement.amplificationDb > 0,
    moreActive = sleepTimer.mode != SleepTimerMode.OFF ||
        abs(playbackSpeed - 1f) > 0.02f ||
        pictureState != DesktopVideoPictureState(),
)

private val EmptyHiddenAwtCursor: Cursor by lazy {
    val img = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
    Toolkit.getDefaultToolkit().createCustomCursor(img, Point(0, 0), "nuvio-overlay-hidden-cursor")
}

private val HiddenPointerIcon: PointerIcon by lazy { PointerIcon(EmptyHiddenAwtCursor) }

internal enum class PlayerTooltipAlign {
    Start,
    Center,
    End,
}

internal fun computePlayerTooltipOffsetPx(
    tooltipWidthPx: Int,
    tooltipHeightPx: Int,
    anchorHalfWidthPx: Int,
    anchorHalfHeightPx: Int,
    gapPx: Int,
    placeAbove: Boolean,
    horizontalAlign: PlayerTooltipAlign = PlayerTooltipAlign.Center,
): IntOffset {
    val x = when (horizontalAlign) {
        PlayerTooltipAlign.Start -> -anchorHalfWidthPx
        PlayerTooltipAlign.Center -> -tooltipWidthPx / 2
        PlayerTooltipAlign.End -> anchorHalfWidthPx - tooltipWidthPx
    }
    val y = if (placeAbove) {
        -(anchorHalfHeightPx + gapPx + tooltipHeightPx)
    } else {
        anchorHalfHeightPx + gapPx
    }
    return IntOffset(x, y)
}

internal fun resolveNextEpisodeButtonLabel(state: PlayerControlsState): String {
    val header = state.nextEpisodeHeaderLabel.trim()
    if (header.isNotEmpty() && state.nextEpisodeExitLabel.isBlank()) {
        return header
    }
    return "Next Episode"
}

internal fun resolveNextPlaybackToggleState(
    effectiveIsPlaying: Boolean,
    explicitPlay: Boolean? = null,
): Boolean = explicitPlay ?: !effectiveIsPlaying

internal fun hasMeaningfulPointerMove(
    previous: Offset?,
    current: Offset,
    thresholdPx: Float = 3f,
): Boolean {
    if (previous == null) return false
    return (current - previous).getDistanceSquared() >= thresholdPx * thresholdPx
}

internal fun stabilizeOverlayStateForHiddenChrome(
    state: PlayerControlsState,
    needsTimeUpdates: Boolean,
): PlayerControlsState =
    if (needsTimeUpdates) {
        state
    } else {
        state.copy(positionMs = 0L, bufferedPositionMs = 0L)
    }

internal fun shouldOverlayReceiveTimeUpdates(
    chromeTarget: Boolean,
    chromeMounted: Boolean,
    activeModal: DesktopPlayerModal,
    skipPromptVisible: Boolean,
    skipPromptDismissed: Boolean,
): Boolean =
    chromeTarget ||
        chromeMounted ||
        activeModal == DesktopPlayerModal.Chapters ||
        activeModal == DesktopPlayerModal.SubmitIntro ||
        (activeModal == DesktopPlayerModal.None && skipPromptVisible && !skipPromptDismissed)

internal fun computeOverlayDialogBounds(
    hostX: Int,
    hostY: Int,
    hostWidth: Int,
    hostHeight: Int,
    monitorBounds: java.awt.Rectangle?,
    isFullscreen: Boolean,
    avoidExactMonitorMatch: Boolean = DesktopHostOs.current == DesktopHostOs.WINDOWS,
    extraBottomOverlapPx: Int = 0,
): java.awt.Rectangle {
    val safeW = hostWidth.coerceAtLeast(1)
    val safeH = (hostHeight + extraBottomOverlapPx.coerceAtLeast(0)).coerceAtLeast(1)
    if (!avoidExactMonitorMatch || monitorBounds == null) {
        return java.awt.Rectangle(hostX, hostY, safeW, safeH)
    }
    val monitorBottom = monitorBounds.y + monitorBounds.height
    val coversFullMonitor =
        hostX <= monitorBounds.x &&
            hostY <= monitorBounds.y &&
            hostX + safeW >= monitorBounds.x + monitorBounds.width &&
            hostY + safeH >= monitorBottom
    val matchesFullscreenSize =
        isFullscreen && safeW >= monitorBounds.width && safeH >= monitorBounds.height
    return if (coversFullMonitor || matchesFullscreenSize) {
        // Keep the transparent GPU-backed ComposeDialog 1 logical pixel shorter than the
        // full monitor rect on Windows so DWM does not promote it to opaque fullscreen flip.
        val maxSafeHeight = (monitorBottom - hostY - 1).coerceAtLeast(1)
        java.awt.Rectangle(hostX, hostY, safeW, minOf(safeH - 1, maxSafeHeight).coerceAtLeast(1))
    } else {
        java.awt.Rectangle(hostX, hostY, safeW, safeH)
    }
}

@Composable
internal fun DesktopNativePlayerOverlay(
    host: NativePlayerHost,
    controller: NativePlayerController,
    state: PlayerControlsState,
    isInPip: Boolean,
    videoFirstFrameReady: Boolean = true,
    onScrubChange: (Long) -> Boolean,
    onScrubFinished: (Long) -> Boolean,
    onRetryPlayback: () -> Unit = { controller.retry() },
) {
    val compositionLocalContext = currentCompositionLocalContext
    var overlayNeedsTimeUpdates by remember { mutableStateOf(true) }
    val effectiveState = remember(state, overlayNeedsTimeUpdates) {
        stabilizeOverlayStateForHiddenChrome(state, overlayNeedsTimeUpdates)
    }
    val latestState by rememberUpdatedState(effectiveState)
    val latestIsInPip by rememberUpdatedState(isInPip)
    val latestVideoFirstFrameReady by rememberUpdatedState(videoFirstFrameReady)
    val latestOnScrubChange by rememberUpdatedState(onScrubChange)
    val latestOnScrubFinished by rememberUpdatedState(onScrubFinished)
    val latestOnRetryPlayback by rememberUpdatedState(onRetryPlayback)

    val activeHost: Component = if (isInPip) {
        DesktopPlayerPictureInPicture.pipWindow?.videoHolderPanel ?: host
    } else {
        host
    }
    val ownerWindow: Window? = remember(activeHost, isInPip) {
        if (isInPip) {
            DesktopPlayerPictureInPicture.pipWindow
        } else {
            SwingUtilities.getWindowAncestor(activeHost)
        }
    }

    var dialogInstance by remember { mutableStateOf<ComposeDialog?>(null) }

    DisposableEffect(ownerWindow, activeHost, controller, isInPip) {
        val owner = ownerWindow
        if (owner == null || !activeHost.isDisplayable) {
            onDispose { }
        } else {
            val dialog = ComposeDialog(
                owner,
                Dialog.ModalityType.MODELESS,
                owner.graphicsConfiguration,
            ).apply {
                defaultCloseOperation = WindowConstants.DO_NOTHING_ON_CLOSE
                title = ""
                isUndecorated = true
                isTransparent = true
                isResizable = false
                focusableWindowState = true
                if (isInPip) {
                    isAlwaysOnTop = true
                }
                this.compositionLocalContext = compositionLocalContext
            }

            var toolWindowApplied = false

            fun ensureToolWindowStyle() {
                if (toolWindowApplied || DesktopHostOs.current != DesktopHostOs.WINDOWS || !dialog.isDisplayable) {
                    return
                }
                val applied = runCatching {
                    val hwnd = AwtNativeViewResolver.resolveNativeViewPointer(dialog)
                    WindowsRustCore.setToolWindow(hwnd)
                }.getOrDefault(false)
                if (applied) {
                    toolWindowApplied = true
                }
            }

            fun syncBounds() {
                if (!activeHost.isShowing || !owner.isVisible) {
                    if (dialog.isVisible) dialog.isVisible = false
                    return
                }
                val isIconified = (owner as? java.awt.Frame)?.let {
                    (it.extendedState and java.awt.Frame.ICONIFIED) != 0
                } ?: false
                if (isIconified) {
                    if (dialog.isVisible) dialog.isVisible = false
                    return
                }
                val w = activeHost.width
                val h = activeHost.height
                if (w <= 1 || h <= 1) return
                val loc = runCatching { activeHost.locationOnScreen }.getOrNull() ?: return
                val targetBounds = computeOverlayDialogBounds(
                    hostX = loc.x,
                    hostY = loc.y,
                    hostWidth = w,
                    hostHeight = h,
                    monitorBounds = (activeHost.graphicsConfiguration ?: owner.graphicsConfiguration)?.bounds,
                    isFullscreen = isDesktopAppFullscreen(owner),
                    extraBottomOverlapPx = if (!isInPip && DesktopHostOs.current == DesktopHostOs.WINDOWS) 1 else 0,
                )
                if (dialog.x != targetBounds.x ||
                    dialog.y != targetBounds.y ||
                    dialog.width != targetBounds.width ||
                    dialog.height != targetBounds.height
                ) {
                    dialog.setBounds(
                        targetBounds.x,
                        targetBounds.y,
                        targetBounds.width,
                        targetBounds.height,
                    )
                }
                ensureToolWindowStyle()
                if (!dialog.isVisible) {
                    dialog.isVisible = true
                    ensureToolWindowStyle()
                }
            }

            controller.onRequestOverlayFocus = {
                SwingUtilities.invokeLater {
                    if (dialog.isDisplayable && dialog.isVisible) {
                        dialog.requestFocus()
                    }
                }
            }

            dialog.setContent {
                DesktopNativePlayerOverlayContent(
                    dialog = dialog,
                    controller = controller,
                    state = latestState,
                    isInPip = latestIsInPip,
                    videoFirstFrameReady = latestVideoFirstFrameReady,
                    onNeedsTimeUpdatesChanged = { overlayNeedsTimeUpdates = it },
                    onScrubChange = { pos -> latestOnScrubChange(pos) },
                    onScrubFinished = { pos -> latestOnScrubFinished(pos) },
                    onRetryPlayback = { latestOnRetryPlayback() },
                )
            }

            val compListener = object : ComponentAdapter() {
                override fun componentResized(e: ComponentEvent?) = syncBounds()
                override fun componentMoved(e: ComponentEvent?) = syncBounds()
                override fun componentShown(e: ComponentEvent?) = syncBounds()
                override fun componentHidden(e: ComponentEvent?) {
                    if (dialog.isVisible) dialog.isVisible = false
                }
            }
            val winListener = object : WindowAdapter() {
                override fun windowIconified(e: WindowEvent?) {
                    if (dialog.isVisible) dialog.isVisible = false
                }

                override fun windowDeiconified(e: WindowEvent?) = syncBounds()
                override fun windowActivated(e: WindowEvent?) = syncBounds()
                override fun windowClosing(e: WindowEvent?) {
                    if (dialog.isVisible) dialog.isVisible = false
                }

                override fun windowClosed(e: WindowEvent?) {
                    if (dialog.isVisible) dialog.isVisible = false
                }
            }
            val dialogWinListener = object : WindowAdapter() {
                override fun windowClosing(e: WindowEvent?) {
                    owner.dispatchEvent(WindowEvent(owner, WindowEvent.WINDOW_CLOSING))
                }
            }

            activeHost.addComponentListener(compListener)
            owner.addComponentListener(compListener)
            owner.addWindowListener(winListener)
            dialog.addWindowListener(dialogWinListener)
            syncBounds()
            dialogInstance = dialog

            onDispose {
                if (controller.onRequestOverlayFocus != null) {
                    controller.onRequestOverlayFocus = null
                }
                activeHost.removeComponentListener(compListener)
                owner.removeComponentListener(compListener)
                owner.removeWindowListener(winListener)
                dialog.removeWindowListener(dialogWinListener)
                dialogInstance = null
                dialog.isVisible = false
                dialog.dispose()
            }
        }
    }

    LaunchedEffect(dialogInstance, activeHost.width, activeHost.height) {
        val dialog = dialogInstance ?: return@LaunchedEffect
        val owner = ownerWindow ?: return@LaunchedEffect
        if (activeHost.isShowing && owner.isVisible && activeHost.width > 1 && activeHost.height > 1) {
            val loc = runCatching { activeHost.locationOnScreen }.getOrNull()
            if (loc != null) {
                val targetBounds = computeOverlayDialogBounds(
                    hostX = loc.x,
                    hostY = loc.y,
                    hostWidth = activeHost.width,
                    hostHeight = activeHost.height,
                    monitorBounds = (activeHost.graphicsConfiguration ?: owner.graphicsConfiguration)?.bounds,
                    isFullscreen = isDesktopAppFullscreen(owner),
                    extraBottomOverlapPx = if (!isInPip && DesktopHostOs.current == DesktopHostOs.WINDOWS) 1 else 0,
                )
                dialog.setBounds(
                    targetBounds.x,
                    targetBounds.y,
                    targetBounds.width,
                    targetBounds.height,
                )
                if (!dialog.isVisible) dialog.isVisible = true
            }
        }
    }

    LaunchedEffect(dialogInstance, activeHost, ownerWindow) {
        val dialog = dialogInstance ?: return@LaunchedEffect
        val owner = ownerWindow ?: return@LaunchedEffect
        desktopFullscreenChanges.drop(1).collect {
            fun syncNow() {
                if (!activeHost.isShowing || !owner.isVisible || !dialog.isDisplayable) return
                val w = activeHost.width
                val h = activeHost.height
                if (w <= 1 || h <= 1) return
                val loc = runCatching { activeHost.locationOnScreen }.getOrNull() ?: return
                val targetBounds = computeOverlayDialogBounds(
                    hostX = loc.x,
                    hostY = loc.y,
                    hostWidth = w,
                    hostHeight = h,
                    monitorBounds = (activeHost.graphicsConfiguration ?: owner.graphicsConfiguration)?.bounds,
                    isFullscreen = isDesktopAppFullscreen(owner),
                    extraBottomOverlapPx = if (!isInPip && DesktopHostOs.current == DesktopHostOs.WINDOWS) 1 else 0,
                )
                dialog.setBounds(
                    targetBounds.x,
                    targetBounds.y,
                    targetBounds.width,
                    targetBounds.height,
                )
                dialog.repaint()
            }
            SwingUtilities.invokeLater { syncNow() }
            delay(60L)
            SwingUtilities.invokeLater { syncNow() }
        }
    }
}

@Composable
internal fun DesktopInlinePlayerOverlay(
    controller: NativePlayerController,
    state: PlayerControlsState,
    videoFirstFrameReady: Boolean = true,
    onScrubChange: (Long) -> Boolean,
    onScrubFinished: (Long) -> Boolean,
    onRetryPlayback: () -> Unit = { controller.retry() },
) {
    var overlayNeedsTimeUpdates by remember { mutableStateOf(true) }
    val effectiveState = remember(state, overlayNeedsTimeUpdates) {
        stabilizeOverlayStateForHiddenChrome(state, overlayNeedsTimeUpdates)
    }
    val focusRequester = remember { FocusRequester() }

    DisposableEffect(controller, focusRequester) {
        controller.onRequestOverlayFocus = {
            runCatching { focusRequester.requestFocus() }
        }
        onDispose {
            if (controller.onRequestOverlayFocus != null) {
                controller.onRequestOverlayFocus = null
            }
        }
    }

    DesktopNativePlayerOverlayContent(
        dialog = null,
        controller = controller,
        state = effectiveState,
        isInPip = false,
        videoFirstFrameReady = videoFirstFrameReady,
        externalFocusRequester = focusRequester,
        onNeedsTimeUpdatesChanged = { overlayNeedsTimeUpdates = it },
        onScrubChange = onScrubChange,
        onScrubFinished = onScrubFinished,
        onRetryPlayback = onRetryPlayback,
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DesktopNativePlayerOverlayContent(
    dialog: ComposeDialog?,
    controller: NativePlayerController,
    state: PlayerControlsState,
    isInPip: Boolean,
    videoFirstFrameReady: Boolean = true,
    externalFocusRequester: FocusRequester? = null,
    onNeedsTimeUpdatesChanged: (Boolean) -> Unit,
    onScrubChange: (Long) -> Boolean,
    onScrubFinished: (Long) -> Boolean,
    onRetryPlayback: () -> Unit = { controller.retry() },
) {
    val baseTheme = rememberDesktopPlayerThemeColors(state)
    LaunchedEffect(Unit) {
        ThemeSettingsRepository.ensureLoaded()
    }
    val adaptiveShowAccentEnabled by ThemeSettingsRepository.adaptiveShowAccentEnabled.collectAsState()
    val titleLogoUrlForPalette = remember(state.openingLogo, state.pauseOverlayLogo) {
        resolvePlayerTitleLogoUrl(state)
    }
    var showArtworkSamples by remember(state.openingArtwork) { mutableStateOf<IntArray?>(null) }
    var showLogoSamples by remember(titleLogoUrlForPalette) { mutableStateOf<IntArray?>(null) }
    val adaptiveShowAccent: AdaptiveShowAccent = remember(
        showArtworkSamples,
        showLogoSamples,
        baseTheme.accent,
        adaptiveShowAccentEnabled,
    ) {
        val derived = deriveAdaptiveShowAccentFromArgb(
            artworkArgb = showArtworkSamples,
            logoArgb = showLogoSamples,
            fallbackAccent = baseTheme.accent,
        )
        resolveAdaptiveShowAccent(
            enabled = adaptiveShowAccentEnabled,
            derived = derived,
            fallbackAccent = baseTheme.accent,
        )
    }
    val animatedAdaptiveAccent by animateColorAsState(
        targetValue = adaptiveShowAccent.accent,
        animationSpec = tween(420, easing = PlayerEaseOut),
        label = "adaptiveShowAccent",
    )
    val animatedAdaptiveGlow by animateColorAsState(
        targetValue = adaptiveShowAccent.glowColor,
        animationSpec = tween(420, easing = PlayerEaseOut),
        label = "adaptiveShowGlow",
    )
    val hasAdaptiveSamples = adaptiveShowAccentEnabled && (showArtworkSamples != null || showLogoSamples != null)
    val theme = remember(baseTheme, animatedAdaptiveAccent, hasAdaptiveSamples) {
        if (hasAdaptiveSamples) {
            baseTheme.copy(
                accent = animatedAdaptiveAccent,
                focus = lerp(animatedAdaptiveAccent, Color.White, 0.36f),
            )
        } else {
            baseTheme
        }
    }
    val focusRequester = externalFocusRequester ?: remember { FocusRequester() }

    var activeModal by remember { mutableStateOf(DesktopPlayerModal.None) }
    var modalBackTarget by remember { mutableStateOf(DesktopPlayerModal.None) }
    fun dismissAllModals() {
        activeModal = DesktopPlayerModal.None
        modalBackTarget = DesktopPlayerModal.None
    }
    fun navigateModalBack() {
        if (modalBackTarget != DesktopPlayerModal.None) {
            activeModal = modalBackTarget
            modalBackTarget = DesktopPlayerModal.None
        } else {
            dismissAllModals()
        }
    }
    var audioTracks by remember { mutableStateOf<List<AudioTrack>>(emptyList()) }
    var chromeVisible by remember { mutableStateOf(true) }
    val lastActivityAtMs = remember { AtomicLong(System.currentTimeMillis()) }
    val lastCursorEventAtMs = remember { AtomicLong(0L) }
    var showRemainingTime by remember { mutableStateOf(false) }
    var pipLocked by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPositionMs by remember { mutableLongStateOf(0L) }
    var preMuteVolume by remember { mutableFloatStateOf(1f) }
    var localVolume by remember { mutableFloatStateOf(controller.volumeLevel) }
    var toastMessage by remember { mutableStateOf<String?>(null) }
    var toastIcon by remember { mutableStateOf<ImageVector?>(null) }
    var toastToken by remember { mutableLongStateOf(0L) }
    var isFullscreen by remember { mutableStateOf(controller.isFullscreen()) }
    val lastPointerPos = remember { AtomicReference<Offset?>(null) }
    var showStatsHud by remember { mutableStateOf(false) }
    var liveStats by remember { mutableStateOf(DesktopPlayerLiveStats()) }
    val pictureState by DesktopPlayerPictureSettings.uiState.collectAsState()
    val overlayScope = rememberCoroutineScope()
    val playerSettings by PlayerSettingsRepository.uiState.collectAsState()
    var audioEnhancement by remember(controller) { mutableStateOf(controller.audioEnhancementState) }
    var whatDidTheySay by remember { mutableStateOf(WhatDidTheySaySession()) }
    var sleepTimer by remember { mutableStateOf(DesktopSleepTimerState()) }
    var sleepTimerNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastNotifiedDelaySessionKey by remember { mutableLongStateOf(-1L) }
    var openingRevealActive by remember { mutableStateOf(state.showOpeningOverlay && !isInPip) }

    // Optimistic playback & seek state for 0ms UI response (zero EDT stalls)
    var optimisticIsPlaying by remember { mutableStateOf<Boolean?>(null) }
    var optimisticPlayToken by remember { mutableLongStateOf(0L) }
    val effectiveIsPlaying = optimisticIsPlaying ?: state.isPlaying

    var optimisticPositionMs by remember { mutableStateOf<Long?>(null) }
    var optimisticPositionCommittedAtMs by remember { mutableLongStateOf(0L) }
    var seekCoalesceState by remember { mutableStateOf(SeekCoalesceState()) }
    var seekCommitJob by remember { mutableStateOf<Job?>(null) }
    var seekHudToken by remember { mutableLongStateOf(0L) }
    var seekHudVisible by remember { mutableStateOf(false) }

    var centerPlayHudToken by remember { mutableLongStateOf(0L) }
    var centerPlayHudIsPlaying by remember { mutableStateOf(true) }
    var centerPlayHudVisible by remember { mutableStateOf(false) }

    var volumeHudToken by remember { mutableLongStateOf(0L) }
    var volumeHudVisible by remember { mutableStateOf(false) }

    LaunchedEffect(optimisticPlayToken) {
        if (optimisticPlayToken > 0L) {
            delay(650L)
            optimisticIsPlaying = null
        }
    }
    LaunchedEffect(state.isPlaying) {
        if (optimisticIsPlaying != null && state.isPlaying == optimisticIsPlaying) {
            optimisticIsPlaying = null
        }
    }
    LaunchedEffect(centerPlayHudToken) {
        if (centerPlayHudToken > 0L) {
            centerPlayHudVisible = true
            delay(460L)
            centerPlayHudVisible = false
        }
    }
    LaunchedEffect(seekHudToken) {
        if (seekHudToken > 0L) {
            seekHudVisible = true
            delay(780L)
            seekHudVisible = false
            seekCoalesceState = seekCoalesceState.copy(active = false)
        }
    }
    LaunchedEffect(volumeHudToken) {
        if (volumeHudToken > 0L) {
            volumeHudVisible = true
            delay(1_250L)
            volumeHudVisible = false
        }
    }
    DisposableEffect(Unit) {
        onDispose { seekCommitJob?.cancel() }
    }

    LaunchedEffect(controller) {
        desktopFullscreenChanges.collect {
            isFullscreen = controller.isFullscreen()
        }
    }

    LaunchedEffect(showStatsHud) {
        if (!showStatsHud) return@LaunchedEffect
        while (true) {
            liveStats = withContext(Dispatchers.IO) { controller.collectLiveStats() }
            delay(1_000L)
        }
    }

    LaunchedEffect(state.volumeLevel) {
        state.volumeLevel?.let { localVolume = it }
    }
    LaunchedEffect(state.closeModalsToken) {
        if (state.closeModalsToken > 0L) {
            dismissAllModals()
        }
    }
    LaunchedEffect(state.submitIntroSuccessToken) {
        if (state.submitIntroSuccessToken > 0L && activeModal == DesktopPlayerModal.SubmitIntro) {
            dismissAllModals()
        }
    }
    LaunchedEffect(state.notificationToken) {
        if (state.notificationToken > 0L && state.notificationMessage.isNotBlank()) {
            toastMessage = state.notificationMessage
            toastIcon = DesktopPlayerIcons.Info
            toastToken++
        }
    }
    LaunchedEffect(isInPip) {
        if (!isInPip) pipLocked = false
        if (isInPip) dismissAllModals()
    }

    fun showToast(text: String, icon: ImageVector? = null) {
        if (text.isBlank()) return
        toastMessage = text
        toastIcon = icon
        toastToken++
    }

    val autoSyncStatus by AutoSyncSyncedSubtitle.status.collectAsState()
    var lastAutoSyncToastStatus by remember { mutableStateOf<AutoSyncSyncedSubtitle.Status?>(null) }
    LaunchedEffect(autoSyncStatus) {
        val current = autoSyncStatus ?: return@LaunchedEffect
        if (lastAutoSyncToastStatus === current) return@LaunchedEffect
        lastAutoSyncToastStatus = current
        when (current.state) {
            AutoSyncState.SYNCED -> showToast("Subtitles synced", DesktopPlayerIcons.Subtitles)
            AutoSyncState.NOT_NEEDED -> showToast("Subtitles already in sync", DesktopPlayerIcons.Subtitles)
            AutoSyncState.FAILED -> showToast("Could not auto-sync — adjust delay manually", DesktopPlayerIcons.Subtitles)
            else -> Unit
        }
    }

    val translationState by DesktopLatAmSubtitleTranslator.state.collectAsState()
    var lastNotifiedTranslationPhase by remember { mutableStateOf(DesktopSubtitleTranslationPhase.IDLE) }
    LaunchedEffect(translationState.phase) {
        val phase = translationState.phase
        if (phase == lastNotifiedTranslationPhase) return@LaunchedEffect
        lastNotifiedTranslationPhase = phase
        when (phase) {
            DesktopSubtitleTranslationPhase.PRIORITY_READY ->
                showToast("Español (MX) listo — traduciendo resto...", DesktopPlayerIcons.Subtitles)
            DesktopSubtitleTranslationPhase.COMPLETED ->
                showToast("Subtítulos en Español (MX) listos", DesktopPlayerIcons.Subtitles)
            DesktopSubtitleTranslationPhase.FAILED ->
                showToast(
                    translationState.message.ifBlank { "Error al traducir subtítulos" },
                    DesktopPlayerIcons.Subtitles,
                )
            else -> Unit
        }
    }

    val autoTranslateNoSpanish by DesktopSubtitleAiKeyStore.autoTranslateWhenNoSpanish.collectAsState()
    var autoTranslateAttemptedSessionKey by remember(controller) { mutableLongStateOf(-1L) }
    val seriesKey = remember(
        state.title,
        state.showEpisodes,
        state.episodeText,
        state.pauseOverlayEpisodeTitle,
        state.nextEpisodeTitle,
    ) {
        deriveSeriesMemoryKey(
            title = state.title,
            isSeries = state.showEpisodes ||
                state.episodeText.isNotBlank() ||
                state.pauseOverlayEpisodeTitle.isNotBlank() ||
                state.nextEpisodeTitle.isNotBlank(),
        )
    }
    var restoredSeriesSessionKey by remember(controller) { mutableLongStateOf(-1L) }
    var pendingSeriesResizeSave by remember { mutableStateOf(false) }

    val isDragHoveringSubtitle by DesktopSubtitleDropBus.isDragHovering.collectAsState()
    val lastDroppedSubtitle by DesktopSubtitleDropBus.lastDroppedFile.collectAsState()
    var lastNotifiedDropToken by remember(controller) { mutableLongStateOf(0L) }
    LaunchedEffect(lastDroppedSubtitle) {
        val (token, fileName) = lastDroppedSubtitle ?: return@LaunchedEffect
        if (token > lastNotifiedDropToken) {
            lastNotifiedDropToken = token
            showToast("Subtítulo cargado: $fileName", DesktopPlayerIcons.Subtitles)
        }
    }

    LaunchedEffect(
        autoTranslateNoSpanish,
        state.isLoadingAddonSubtitles,
        state.showOpeningOverlay,
        state.subtitleLanguageItems,
        controller.seekThumbnailSessionKey,
    ) {
        val sessionKey = controller.seekThumbnailSessionKey
        if (sessionKey <= 0L) return@LaunchedEffect
        val addonSubs = SubtitleRepository.addonSubtitles.value
        val hasTranslatable = pickTranslationSourceSubtitle(controller.lastExternalSubtitleUrl, addonSubs) != null
        val shouldAuto = shouldAutoTranslateToLatAmSpanish(
            enabled = autoTranslateNoSpanish,
            isLoadingAddonSubtitles = state.isLoadingAddonSubtitles,
            isOpeningOverlayVisible = state.showOpeningOverlay,
            alreadyAttemptedForSession = (autoTranslateAttemptedSessionKey == sessionKey),
            subtitleLanguageKeys = state.subtitleLanguageItems.map { it.key },
            hasTranslatableAddon = hasTranslatable,
        )
        if (shouldAuto) {
            autoTranslateAttemptedSessionKey = sessionKey
            DesktopLatAmSubtitleTranslator.startTranslation(
                controller = controller,
                currentPositionMs = state.positionMs,
            )
            showToast("Sin español — traduciendo a Español (MX)...", DesktopPlayerIcons.Subtitles)
        }
    }

    LaunchedEffect(controller, seriesKey, state.showOpeningOverlay, controller.seekThumbnailSessionKey) {
        val sessionKey = controller.seekThumbnailSessionKey
        if (seriesKey == null || state.showOpeningOverlay || sessionKey <= 0L || restoredSeriesSessionKey == sessionKey) {
            return@LaunchedEffect
        }
        restoredSeriesSessionKey = sessionKey
        val saved = DesktopSeriesPlaybackMemory.load(seriesKey) ?: return@LaunchedEffect
        if (saved.speed != null && abs(saved.speed - controller.cachedPlaybackSpeed) >= 0.02f) {
            controller.dispatchOverlayEvent("setPlaybackSpeed", saved.speed.toDouble())
            showToast("Serie: velocidad ${saved.speed}x")
        }
        saved.resizeModeName?.let { modeName ->
            PlayerResizeMode.entries.firstOrNull { it.name == modeName }?.let { mode ->
                if (playerSettings.resizeMode != mode) {
                    PlayerSettingsRepository.setResizeMode(mode)
                    controller.setResizeMode(mode)
                }
            }
        }
    }

    LaunchedEffect(seriesKey, playerSettings.resizeMode, pendingSeriesResizeSave) {
        if (pendingSeriesResizeSave && seriesKey != null) {
            pendingSeriesResizeSave = false
            DesktopSeriesPlaybackMemory.saveResizeModeName(seriesKey, playerSettings.resizeMode.name)
        }
    }

    DisposableEffect(controller) {
        onDispose { DesktopLatAmSubtitleTranslator.cancelActive() }
    }

    LaunchedEffect(controller, playerSettings.nightMode, playerSettings.audioAmplificationDb) {
        controller.setNightMode(playerSettings.nightMode)
        controller.setAudioAmplificationDb(playerSettings.audioAmplificationDb)
        audioEnhancement = controller.audioEnhancementState
    }

    LaunchedEffect(controller.seekThumbnailSessionKey, state.subtitleDelayMs) {
        val key = controller.seekThumbnailSessionKey
        if (state.subtitleDelayMs != 0 && key > 0L && lastNotifiedDelaySessionKey != key) {
            lastNotifiedDelaySessionKey = key
            showToast(
                "Restored subtitle sync: ${formatSubtitleDelayLabel(state.subtitleDelayMs)}",
                DesktopPlayerIcons.Subtitles,
            )
        }
    }

    LaunchedEffect(sleepTimer.mode, sleepTimer.expiresAtEpochMs) {
        if (sleepTimer.mode != SleepTimerMode.DURATION) return@LaunchedEffect
        while (sleepTimer.mode == SleepTimerMode.DURATION) {
            val now = System.currentTimeMillis()
            sleepTimerNowMs = now
            val remaining = sleepTimer.remainingMs(now)
            if (sleepTimer.isExpired(now)) {
                if (state.isPlaying) {
                    controller.dispatchOverlayAction(PlayerControlsAction.TogglePlayback)
                }
                sleepTimer = DesktopSleepTimerState()
                showToast("Sleep timer finished — paused", DesktopPlayerIcons.SleepTimer)
                break
            }
            if (remaining in 1L..30_000L && !sleepTimer.warned30s) {
                sleepTimer = sleepTimer.copy(warned30s = true)
                showToast("Sleep timer: pausing in 30s", DesktopPlayerIcons.SleepTimer)
            }
            delay(1_000L)
        }
    }

    LaunchedEffect(toastToken) {
        if (toastToken > 0L && toastMessage != null) {
            delay(1800L)
            toastMessage = null
        }
    }

    fun noteActivity() {
        val now = System.currentTimeMillis()
        lastActivityAtMs.set(now)
        if (!chromeVisible) chromeVisible = true
        if (activeModal == DesktopPlayerModal.None) {
            val prevDispatch = lastCursorEventAtMs.get()
            if (now - prevDispatch >= 400L && lastCursorEventAtMs.compareAndSet(prevDispatch, now)) {
                controller.dispatchOverlayEvent("cursorActivity", 0.0)
            }
        }
    }

    // Auto-hide chrome & mouse cursor when playing uninterrupted, polling a plain AtomicLong so
    // mouse movement over the video never triggers full-overlay recomposition.
    LaunchedEffect(chromeVisible, effectiveIsPlaying, activeModal, isScrubbing, state.showOpeningOverlay, state.playbackErrorMessage) {
        if (!chromeVisible ||
            !effectiveIsPlaying ||
            activeModal != DesktopPlayerModal.None ||
            isScrubbing ||
            state.showOpeningOverlay ||
            state.playbackErrorMessage.isNotBlank()
        ) {
            return@LaunchedEffect
        }
        while (true) {
            val remaining = 3000L - (System.currentTimeMillis() - lastActivityAtMs.get())
            if (remaining <= 0L) {
                chromeVisible = false
                break
            }
            delay(remaining.coerceIn(100L, 500L))
        }
    }

    var pipSurfaceSize by remember { mutableStateOf(IntSize.Zero) }
    var pipHoverEdge by remember { mutableStateOf(DesktopPipResizeEdge.NONE) }
    val overlayDensity = LocalDensity.current

    val hideCursor = !chromeVisible &&
        activeModal == DesktopPlayerModal.None &&
        effectiveIsPlaying &&
        !state.showOpeningOverlay &&
        state.playbackErrorMessage.isBlank() &&
        !(isInPip && pipLocked) &&
        !(isInPip && (pipHoverEdge != DesktopPipResizeEdge.NONE || DesktopPlayerPictureInPicture.pipWindow?.isInteracting == true))

    if (dialog != null) {
        LaunchedEffect(hideCursor, isInPip, pipHoverEdge) {
            SwingUtilities.invokeLater {
                val cursor = when {
                    isInPip && pipHoverEdge != DesktopPipResizeEdge.NONE ->
                        Cursor.getPredefinedCursor(desktopPipCursorTypeForEdge(pipHoverEdge))
                    hideCursor -> EmptyHiddenAwtCursor
                    else -> Cursor.getDefaultCursor()
                }
                dialog.cursor = cursor
                dialog.contentPane?.cursor = cursor
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    fun triggerTogglePlayback(
        revealControls: Boolean = true,
        explicitPlay: Boolean? = null,
    ) {
        val nextPlaying = resolveNextPlaybackToggleState(
            effectiveIsPlaying = effectiveIsPlaying,
            explicitPlay = explicitPlay,
        )
        optimisticIsPlaying = nextPlaying
        optimisticPlayToken++
        centerPlayHudIsPlaying = nextPlaying
        centerPlayHudToken++
        if (state.party.active) {
            controller.dispatchOverlayAction(
                if (revealControls) PlayerControlsAction.TogglePlayback else PlayerControlsAction.KeyboardTogglePlayback,
            )
        } else {
            controller.dispatchOverlayEvent(
                if (revealControls) "setPlaybackState" else "setPlaybackStateQuiet",
                if (nextPlaying) 1.0 else 0.0,
            )
            if (nextPlaying) {
                controller.play()
            } else {
                controller.pause()
            }
        }
    }

    val effectiveDurationMs = state.durationMs.coerceAtLeast(0L)
    val nowForOptimisticPos = System.currentTimeMillis()
    val keepOptimisticPos = shouldKeepOptimisticPosition(
        optimisticPosMs = optimisticPositionMs,
        committedAtMs = optimisticPositionCommittedAtMs,
        nowMs = nowForOptimisticPos,
        reportedPosMs = state.positionMs,
        isSeekingOrLoading = state.isLoading,
    )
    if (!keepOptimisticPos && optimisticPositionMs != null) {
        optimisticPositionMs = null
    }
    val displayedPositionMs = when {
        isScrubbing -> scrubPositionMs
        keepOptimisticPos && optimisticPositionMs != null -> optimisticPositionMs!!
        else -> state.positionMs
    }
    val latestDisplayedPositionMs = rememberUpdatedState(displayedPositionMs)

    fun triggerCoalescedSeek(deltaMs: Long) {
        val now = System.currentTimeMillis()
        val keepFreshOptimistic = shouldKeepOptimisticPosition(
            optimisticPosMs = optimisticPositionMs,
            committedAtMs = optimisticPositionCommittedAtMs,
            nowMs = now,
            reportedPosMs = state.positionMs,
            isSeekingOrLoading = state.isLoading,
        )
        val anchorPos = resolveOverlaySeekAnchorMs(
            seekCoalesceState = seekCoalesceState,
            optimisticPositionMs = optimisticPositionMs,
            keepOptimisticPos = keepFreshOptimistic,
            displayedPositionMs = displayedPositionMs,
            controllerLatestPosMs = controller.latestKnownPositionMs,
            nowMs = now,
        )
        val next = accumulateSeekStep(
            current = seekCoalesceState,
            currentPosMs = anchorPos,
            durationMs = effectiveDurationMs,
            deltaMs = deltaMs,
            nowMs = now,
        )
        seekCoalesceState = next
        optimisticPositionMs = next.targetPositionMs
        optimisticPositionCommittedAtMs = now
        seekHudToken++
        seekCommitJob?.cancel()
        seekCommitJob = overlayScope.launch {
            delay(SEEK_COALESCE_WINDOW_MS)
            val targetMs = seekCoalesceState.targetPositionMs
            optimisticPositionCommittedAtMs = System.currentTimeMillis()
            if (!onScrubFinished(targetMs)) {
                withContext(Dispatchers.IO) {
                    controller.seekTo(targetMs)
                }
            }
        }
    }

    fun adjustVolumeFraction(delta: Float) {
        val next = (localVolume + delta).coerceIn(0f, 2.0f)
        localVolume = next
        if (next > 0.01f) preMuteVolume = next
        controller.dispatchOverlayEvent("volumeChange", next.toDouble())
        volumeHudToken++
    }

    fun toggleMute() {
        val next = if (localVolume > 0.001f) {
            preMuteVolume = localVolume
            0f
        } else {
            preMuteVolume.coerceAtLeast(0.5f)
        }
        localVolume = next
        controller.dispatchOverlayEvent("volumeChange", next.toDouble())
        volumeHudToken++
    }

    val latestOverlaySeek = rememberUpdatedState { deltaMs: Long ->
        if (state.showOpeningOverlay || state.playbackErrorMessage.isNotBlank() || (isInPip && pipLocked) || activeModal != DesktopPlayerModal.None) {
            false
        } else {
            triggerCoalescedSeek(deltaMs)
            true
        }
    }
    val latestOverlayVolumeDelta = rememberUpdatedState { delta: Float ->
        if (state.showOpeningOverlay || state.playbackErrorMessage.isNotBlank() || (isInPip && pipLocked) || activeModal != DesktopPlayerModal.None) {
            false
        } else {
            adjustVolumeFraction(delta)
            true
        }
    }
    val latestOverlayToggle = rememberUpdatedState {
        if (state.showOpeningOverlay || state.playbackErrorMessage.isNotBlank() || (isInPip && pipLocked) || activeModal != DesktopPlayerModal.None) {
            false
        } else {
            triggerTogglePlayback(revealControls = false)
            true
        }
    }
    LaunchedEffect(activeModal) {
        DesktopPlayerOverlayCommandBridge.isModalOpen = (activeModal != DesktopPlayerModal.None)
    }
    DisposableEffect(controller) {
        val commandHandler: (PlayerCommand) -> Boolean = { command ->
            when (command) {
                PlayerCommand.SeekBack -> latestOverlaySeek.value(-10_000L)
                PlayerCommand.SeekForward -> latestOverlaySeek.value(10_000L)
                PlayerCommand.VolumeUp -> latestOverlayVolumeDelta.value(0.05f)
                PlayerCommand.VolumeDown -> latestOverlayVolumeDelta.value(-0.05f)
                PlayerCommand.TogglePlayback -> latestOverlayToggle.value()
                else -> false
            }
        }
        DesktopPlayerOverlayCommandBridge.register(commandHandler)
        controller.onOverlaySeekBy = { deltaMs -> latestOverlaySeek.value(deltaMs) }
        controller.onOverlayVolumeDelta = { delta -> latestOverlayVolumeDelta.value(delta) }
        controller.onOverlayTogglePlayback = { latestOverlayToggle.value() }
        onDispose {
            DesktopPlayerOverlayCommandBridge.register(null)
            DesktopPlayerOverlayCommandBridge.isModalOpen = false
            controller.onOverlaySeekBy = null
            controller.onOverlayVolumeDelta = null
            controller.onOverlayTogglePlayback = null
        }
    }

    fun openModal(
        target: DesktopPlayerModal,
        returnTo: DesktopPlayerModal = DesktopPlayerModal.None,
    ) {
        noteActivity()
        modalBackTarget = returnTo
        if (target == DesktopPlayerModal.Subtitles && whatDidTheySay.active) {
            whatDidTheySay = WhatDidTheySaySession()
        }
        when (target) {
            DesktopPlayerModal.Audio -> {
                activeModal = DesktopPlayerModal.Audio
                overlayScope.launch {
                    audioTracks = withContext(Dispatchers.IO) { controller.getAudioTracks() }
                }
            }
            DesktopPlayerModal.Sources -> {
                controller.dispatchOverlayAction(PlayerControlsAction.Sources)
                activeModal = DesktopPlayerModal.Sources
            }
            DesktopPlayerModal.Episodes -> {
                controller.dispatchOverlayAction(PlayerControlsAction.Episodes)
                activeModal = DesktopPlayerModal.Episodes
            }
            DesktopPlayerModal.StreamInfo -> {
                controller.dispatchOverlayEvent("streamInfo", 0.0)
                activeModal = DesktopPlayerModal.StreamInfo
            }
            DesktopPlayerModal.SubmitIntro -> {
                controller.dispatchOverlayAction(PlayerControlsAction.SubmitIntro)
                activeModal = DesktopPlayerModal.SubmitIntro
            }
            else -> activeModal = target
        }
    }

    fun triggerWhatDidTheySay(currentPosMs: Long) {
        val anchorPos = currentPosMs.takeIf { it > 0L } ?: controller.latestKnownPositionMs
        val targetMs = computeRewindTargetMs(anchorPos, 8_000L)
        val now = System.currentTimeMillis()
        optimisticPositionMs = targetMs
        optimisticPositionCommittedAtMs = now
        seekCoalesceState = SeekCoalesceState(
            basePositionMs = anchorPos,
            accumulatedDeltaMs = -8_000L,
            targetPositionMs = targetMs,
            lastEventAtMs = now,
            active = true,
        )
        seekHudToken++
        val hasSubActive = state.subtitleLanguageItems.any { it.isSelected && it.key != "__off__" } ||
            state.subtitleOptionItems.any { it.isSelected && it.languageKey != "__off__" }
        if (!hasSubActive) {
            val tempOpt = pickBestTemporarySubtitleOption(
                options = state.subtitleOptionItems,
                preferredLanguage = playerSettings.preferredSubtitleLanguage,
            )
            if (tempOpt != null) {
                controller.dispatchOverlayEvent("subtitleVisibility", 1.0)
                if (tempOpt.kind == "builtIn") {
                    controller.dispatchOverlayEvent("selectBuiltInSubtitleTrack", tempOpt.index.toDouble())
                } else {
                    controller.dispatchOverlayEvent("selectAddonSubtitle", tempOpt.index.toDouble())
                }
                whatDidTheySay = WhatDidTheySaySession(
                    active = true,
                    restoreHideAtMs = anchorPos + 500L,
                    hadSubtitlesVisibleBefore = false,
                    temporaryTrackApplied = true,
                )
                showToast("Rewound 8s + temp subtitles", DesktopPlayerIcons.Replay)
            } else {
                showToast("Rewound 8s (no subtitles)", DesktopPlayerIcons.Replay)
            }
        } else {
            whatDidTheySay = WhatDidTheySaySession()
            showToast("Rewound 8s", DesktopPlayerIcons.Replay)
        }
        overlayScope.launch(Dispatchers.IO) {
            controller.seekTo(targetMs)
        }
    }

    fun triggerScreenshot(includeSubs: Boolean) {
        val safeTitle = state.title.ifBlank { "Nuvio" }
        overlayScope.launch {
            val savedFile = withContext(Dispatchers.IO) {
                val file = resolveScreenshotFile(safeTitle)
                val ok = controller.takeScreenshot(file.absolutePath, includeSubs)
                if (ok && file.exists() && file.length() > 0L) file else null
            }
            if (savedFile != null) {
                showToast("Screenshot saved to Pictures\\Nuvio", DesktopPlayerIcons.Camera)
            } else {
                showToast("Screenshot failed", DesktopPlayerIcons.Camera)
            }
        }
    }

    fun handleKeyEvent(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        noteActivity()
        if (pipLocked && isInPip) return false

        when (event.key) {
            Key.Escape -> {
                when {
                    activeModal != DesktopPlayerModal.None -> navigateModalBack()
                    controller.isFullscreen() -> {
                        controller.dispatchOverlayEvent("toggleFullscreen", 1.0)
                        isFullscreen = !isFullscreen
                    }
                    else -> controller.dispatchOverlayAction(PlayerControlsAction.Back)
                }
                return true
            }
            Key.Spacebar, Key.K -> {
                triggerTogglePlayback(revealControls = false)
                return true
            }
            Key.DirectionLeft, Key.J -> {
                val delta = if (event.isShiftPressed) -5_000L else -10_000L
                triggerCoalescedSeek(delta)
                return true
            }
            Key.DirectionRight, Key.L -> {
                val delta = if (event.isShiftPressed) 5_000L else 10_000L
                triggerCoalescedSeek(delta)
                return true
            }
            Key.DirectionUp -> {
                if (event.isAltPressed) {
                    val nextOffset = (playerSettings.subtitleStyle.bottomOffset + 10).coerceIn(0, 200)
                    controller.dispatchOverlayEvent("subtitleBottomOffsetDelta", 10.0)
                    showToast("Posición subs: ${nextOffset}px", DesktopPlayerIcons.Subtitles)
                } else {
                    adjustVolumeFraction(0.05f)
                }
                return true
            }
            Key.DirectionDown -> {
                if (event.isAltPressed) {
                    val nextOffset = (playerSettings.subtitleStyle.bottomOffset - 10).coerceIn(0, 200)
                    controller.dispatchOverlayEvent("subtitleBottomOffsetDelta", -10.0)
                    showToast("Posición subs: ${nextOffset}px", DesktopPlayerIcons.Subtitles)
                } else {
                    adjustVolumeFraction(-0.05f)
                }
                return true
            }
            Key.Equals, Key.NumPadAdd -> {
                if (!event.isAltPressed) return false
                val nextSize = (playerSettings.subtitleStyle.fontSizeSp + 2).coerceIn(subtitleFontSizeRangeSp)
                controller.dispatchOverlayEvent("subtitleFontSizeDelta", 2.0)
                showToast("Tamaño subs: ${nextSize}sp", DesktopPlayerIcons.Subtitles)
                return true
            }
            Key.Minus, Key.NumPadSubtract -> {
                if (!event.isAltPressed) return false
                val nextSize = (playerSettings.subtitleStyle.fontSizeSp - 2).coerceIn(subtitleFontSizeRangeSp)
                controller.dispatchOverlayEvent("subtitleFontSizeDelta", -2.0)
                showToast("Tamaño subs: ${nextSize}sp", DesktopPlayerIcons.Subtitles)
                return true
            }
            Key.M -> {
                toggleMute()
                return true
            }
            Key.F, Key.F11 -> {
                controller.dispatchOverlayEvent("toggleFullscreen", 0.0)
                isFullscreen = !isFullscreen
                return true
            }
            Key.C -> {
                if (activeModal == DesktopPlayerModal.Subtitles) activeModal = DesktopPlayerModal.None else openModal(DesktopPlayerModal.Subtitles)
                return true
            }
            Key.A -> {
                if (activeModal == DesktopPlayerModal.Audio) activeModal = DesktopPlayerModal.None else openModal(DesktopPlayerModal.Audio)
                return true
            }
            Key.I -> {
                if (event.isShiftPressed) {
                    showStatsHud = !showStatsHud
                    showToast(if (showStatsHud) "Stats HUD: On" else "Stats HUD: Off", DesktopPlayerIcons.Info)
                } else {
                    if (activeModal == DesktopPlayerModal.StreamInfo) activeModal = DesktopPlayerModal.None else openModal(DesktopPlayerModal.StreamInfo)
                }
                return true
            }
            Key.V -> {
                if (activeModal == DesktopPlayerModal.Picture) activeModal = DesktopPlayerModal.None else openModal(DesktopPlayerModal.Picture)
                return true
            }
            Key.H -> {
                if (activeModal == DesktopPlayerModal.Shortcuts) activeModal = DesktopPlayerModal.None else openModal(DesktopPlayerModal.Shortcuts)
                return true
            }
            Key.Z, Key.LeftBracket -> {
                val step = if (event.isShiftPressed) -500 else -100
                controller.dispatchOverlayEvent("subtitleDelayDelta", step.toDouble())
                showToast(
                    formatSubtitleDelayToast((state.subtitleDelayMs + step).coerceIn(-60_000, 60_000)),
                    DesktopPlayerIcons.Subtitles,
                )
                return true
            }
            Key.X, Key.RightBracket -> {
                val step = if (event.isShiftPressed) 500 else 100
                controller.dispatchOverlayEvent("subtitleDelayDelta", step.toDouble())
                showToast(
                    formatSubtitleDelayToast((state.subtitleDelayMs + step).coerceIn(-60_000, 60_000)),
                    DesktopPlayerIcons.Subtitles,
                )
                return true
            }
            Key.Backslash -> {
                controller.dispatchOverlayEvent("subtitleDelayReset", 0.0)
                showToast(formatSubtitleDelayToast(0), DesktopPlayerIcons.Subtitles)
                return true
            }
            Key.W -> {
                triggerWhatDidTheySay(displayedPositionMs)
                return true
            }
            Key.T -> {
                if (activeModal == DesktopPlayerModal.SleepTimer) {
                    activeModal = DesktopPlayerModal.None
                } else {
                    openModal(DesktopPlayerModal.SleepTimer)
                }
                return true
            }
            Key.Period -> {
                overlayScope.launch {
                    val ok = withContext(Dispatchers.IO) { controller.frameStep(true) }
                    if (ok) showToast("Frame +1")
                }
                return true
            }
            Key.Comma -> {
                overlayScope.launch {
                    val ok = withContext(Dispatchers.IO) { controller.frameStep(false) }
                    if (ok) showToast("Frame -1")
                }
                return true
            }
            Key.S -> {
                triggerScreenshot(includeSubs = event.isShiftPressed)
                return true
            }
            Key.MediaPlayPause -> {
                triggerTogglePlayback(revealControls = false)
                return true
            }
            Key.MediaPlay -> {
                triggerTogglePlayback(revealControls = false, explicitPlay = true)
                return true
            }
            Key.MediaPause, Key.MediaStop -> {
                triggerTogglePlayback(revealControls = false, explicitPlay = false)
                return true
            }
            Key.MediaNext -> {
                if (state.nextEpisodePlayable) {
                    controller.dispatchOverlayEvent("playNextEpisode", 0.0)
                } else {
                    triggerCoalescedSeek(10_000L)
                }
                return true
            }
            Key.MediaPrevious -> {
                triggerCoalescedSeek(-10_000L)
                return true
            }
            Key.VolumeMute -> {
                toggleMute()
                return true
            }
            Key.VolumeUp -> {
                adjustVolumeFraction(0.05f)
                return true
            }
            Key.VolumeDown -> {
                adjustVolumeFraction(-0.05f)
                return true
            }
            else -> return false
        }
    }

    LaunchedEffect(displayedPositionMs, whatDidTheySay.active, whatDidTheySay.restoreHideAtMs) {
        if (shouldRestoreSubtitlesOff(whatDidTheySay, displayedPositionMs)) {
            controller.dispatchOverlayEvent("subtitleVisibility", 0.0)
            controller.dispatchOverlayEvent("selectBuiltInSubtitleTrack", -1.0)
            whatDidTheySay = WhatDidTheySaySession()
            showToast("Subtitles restored off", DesktopPlayerIcons.Subtitles)
        }
    }

    if (sleepTimer.mode == SleepTimerMode.END_OF_CONTENT) {
        LaunchedEffect(
            state.nextEpisodeVisible,
            displayedPositionMs,
            effectiveDurationMs,
        ) {
            val nearEnd = effectiveDurationMs > 10_000L && displayedPositionMs >= effectiveDurationMs - 800L
            if (state.nextEpisodeVisible || nearEnd) {
                if (state.nextEpisodeVisible) {
                    controller.dispatchOverlayEvent("dismissNextEpisode", 0.0)
                }
                if (state.isPlaying) {
                    controller.dispatchOverlayAction(PlayerControlsAction.TogglePlayback)
                }
                sleepTimer = DesktopSleepTimerState()
                showToast("Sleep timer: paused at end", DesktopPlayerIcons.SleepTimer)
            }
        }
    }
    val isError = state.playbackErrorMessage.isNotBlank()
    val chromeTarget = chromeVisible &&
        !state.showOpeningOverlay &&
        !openingRevealActive &&
        !isError &&
        !(isInPip && pipLocked) &&
        activeModal == DesktopPlayerModal.None
    val chromeProgressState = animateFloatAsState(
        targetValue = if (chromeTarget) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (chromeTarget) 260 else 360,
            easing = PlayerEaseOut,
        ),
    )
    val chromeMounted by remember {
        derivedStateOf { chromeProgressState.value > 0.005f }
    }
    val needsTimeUpdates = shouldOverlayReceiveTimeUpdates(
        chromeTarget = chromeTarget,
        chromeMounted = chromeMounted,
        activeModal = activeModal,
        skipPromptVisible = state.skipPromptVisible,
        skipPromptDismissed = state.skipPromptDismissed,
    )
    LaunchedEffect(needsTimeUpdates) {
        onNeedsTimeUpdatesChanged(needsTimeUpdates)
    }

    val latestOnVideoSurfaceTap = rememberUpdatedState {
        noteActivity()
        if (isInPip && pipLocked) {
            // Keep locked PiP video clean; hover/tap wakes the center unlock button
        } else if (activeModal != DesktopPlayerModal.None) {
            dismissAllModals()
        } else if (!state.showOpeningOverlay && !openingRevealActive && state.playbackErrorMessage.isBlank()) {
            triggerTogglePlayback(revealControls = true)
        }
    }
    val latestOnVideoSurfaceDoubleTap = rememberUpdatedState {
        if (!isInPip &&
            activeModal == DesktopPlayerModal.None &&
            !state.showOpeningOverlay &&
            !openingRevealActive &&
            state.playbackErrorMessage.isBlank()
        ) {
            controller.dispatchOverlayEvent("toggleFullscreen", 0.0)
            isFullscreen = !isFullscreen
        }
    }
    val latestOnVideoScroll = rememberUpdatedState { dy: Float ->
        noteActivity()
        if (!(isInPip && pipLocked) && activeModal == DesktopPlayerModal.None && dy != 0f) {
            adjustVolumeFraction((-dy * 0.05f).coerceIn(-0.15f, 0.15f))
        }
    }

    val rootHoverIcon = when {
        isInPip && pipHoverEdge != DesktopPipResizeEdge.NONE ->
            PointerIcon(Cursor.getPredefinedCursor(desktopPipCursorTypeForEdge(pipHoverEdge)))
        hideCursor -> HiddenPointerIcon
        else -> PointerIcon.Default
    }

    // When hosted inside a transparent ComposeDialog (PiP / non-streaming mode), a tiny
    // non-zero alpha keeps DirectComposition routing pointer & keyboard events cleanly.
    // Inside DesktopInlinePlayerOverlay (dialog == null), Transparent keeps crisp frames
    // inside the single Skia window with zero extra tint.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (isInPip) {
                    Modifier.clip(RoundedCornerShape(DESKTOP_PIP_CORNER_RADIUS_DP.dp))
                } else {
                    Modifier
                },
            )
            .onSizeChanged { pipSurfaceSize = it }
            .background(if (dialog != null) Color.Black.copy(alpha = 1f / 255f) else Color.Transparent)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent(::handleKeyEvent)
            .pointerHoverIcon(
                icon = rootHoverIcon,
                overrideDescendants = hideCursor || (isInPip && pipHoverEdge != DesktopPipResizeEdge.NONE),
            )
            .onPointerEvent(PointerEventType.Move) { event ->
                val pos = event.changes.firstOrNull()?.position ?: return@onPointerEvent
                if (isInPip) {
                    val pipWin = DesktopPlayerPictureInPicture.pipWindow
                    pipHoverEdge = if (pipWin != null && !pipWin.isInteracting && pipSurfaceSize.width > 0 && pipSurfaceSize.height > 0) {
                        pipWin.hitTestResizeEdge(
                            x = pos.x.roundToInt(),
                            y = pos.y.roundToInt(),
                            surfaceWidth = pipSurfaceSize.width,
                            surfaceHeight = pipSurfaceSize.height,
                            scale = overlayDensity.density,
                        )
                    } else if (pipWin?.isInteracting == true) {
                        pipHoverEdge
                    } else {
                        DesktopPipResizeEdge.NONE
                    }
                } else if (pipHoverEdge != DesktopPipResizeEdge.NONE) {
                    pipHoverEdge = DesktopPipResizeEdge.NONE
                }
                val prev = lastPointerPos.get()
                if (prev == null) {
                    lastPointerPos.set(pos)
                } else if (hasMeaningfulPointerMove(prev, pos)) {
                    lastPointerPos.set(pos)
                    noteActivity()
                }
            }
            .onPointerEvent(PointerEventType.Exit) {
                if (isInPip && DesktopPlayerPictureInPicture.pipWindow?.isInteracting != true) {
                    pipHoverEdge = DesktopPipResizeEdge.NONE
                }
            }
            .onPointerEvent(PointerEventType.Scroll) { event ->
                val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                latestOnVideoScroll.value(dy)
            }
            .pointerInput(isInPip, pipLocked, activeModal, overlayDensity.density) {
                if (isInPip) {
                    var dragModeResize = false
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val pipWin = DesktopPlayerPictureInPicture.pipWindow ?: return@detectDragGestures
                            val screenPt = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
                                ?: return@detectDragGestures
                            val edge = pipWin.hitTestResizeEdge(
                                x = startOffset.x.roundToInt(),
                                y = startOffset.y.roundToInt(),
                                surfaceWidth = size.width,
                                surfaceHeight = size.height,
                                scale = overlayDensity.density,
                            )
                            if (edge != DesktopPipResizeEdge.NONE) {
                                dragModeResize = true
                                pipHoverEdge = edge
                                pipWin.beginInteractiveResize(edge, screenPt.x, screenPt.y)
                            } else {
                                dragModeResize = false
                                pipWin.beginInteractiveMove(screenPt.x, screenPt.y)
                            }
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val pipWin = DesktopPlayerPictureInPicture.pipWindow ?: return@detectDragGestures
                            val screenPt = runCatching { MouseInfo.getPointerInfo()?.location }.getOrNull()
                                ?: return@detectDragGestures
                            if (dragModeResize) {
                                pipWin.updateInteractiveResize(screenPt.x, screenPt.y)
                            } else {
                                pipWin.updateInteractiveMove(screenPt.x, screenPt.y)
                            }
                        },
                        onDragEnd = {
                            val pipWin = DesktopPlayerPictureInPicture.pipWindow
                            if (dragModeResize) {
                                pipWin?.endInteractiveResize()
                            } else {
                                pipWin?.endInteractiveMove()
                            }
                            dragModeResize = false
                            pipHoverEdge = DesktopPipResizeEdge.NONE
                        },
                        onDragCancel = {
                            val pipWin = DesktopPlayerPictureInPicture.pipWindow
                            if (dragModeResize) {
                                pipWin?.endInteractiveResize()
                            } else {
                                pipWin?.endInteractiveMove()
                            }
                            dragModeResize = false
                            pipHoverEdge = DesktopPipResizeEdge.NONE
                        },
                    )
                }
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { latestOnVideoSurfaceTap.value() },
                    onDoubleTap = { latestOnVideoSurfaceDoubleTap.value() },
                )
            },
    ) {
        // Gentle Pause Darkening Veil Crossfade (260ms PlayerEaseOut, synchronized with native audio fade)
        val isPausedVisually = !effectiveIsPlaying &&
            !state.isLoading &&
            !state.showOpeningOverlay &&
            !isError &&
            !(isInPip && pipLocked)
        val pauseVeilAlpha by animateFloatAsState(
            targetValue = if (isPausedVisually) 0.24f else 0f,
            animationSpec = tween(durationMillis = PAUSE_VEIL_FADE_MS, easing = PlayerEaseOut),
            label = "pauseDarkeningVeil",
        )
        if (pauseVeilAlpha > 0.004f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = pauseVeilAlpha }
                    .background(
                        Brush.radialGradient(
                            0.0f to Color.Black.copy(alpha = 0.72f),
                            1.0f to Color.Black,
                        ),
                    ),
            )
        }

        // Scrim Gradients
        if (chromeMounted) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isInPip) 52.dp else 148.dp)
                    .align(Alignment.TopCenter)
                    .graphicsLayer { alpha = chromeProgressState.value }
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = if (isInPip) 0.56f else 0.68f), Color.Transparent),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isInPip) 78.dp else 250.dp)
                    .align(Alignment.BottomCenter)
                    .graphicsLayer { alpha = chromeProgressState.value }
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = if (isInPip) 0.78f else 0.85f)),
                        ),
                    ),
            )
        }

        // Continuous paused dwell (~1.2s) before staggering in cinema PauseMetadataView so quick pause/play never flashes
        var continuousPausedReady by remember { mutableStateOf(false) }
        val pauseMetaEligible = !isError &&
            !isInPip &&
            !state.showOpeningOverlay &&
            !openingRevealActive &&
            state.pauseOverlayEnabled &&
            !effectiveIsPlaying &&
            !state.isLoading &&
            !isScrubbing &&
            activeModal == DesktopPlayerModal.None
        LaunchedEffect(pauseMetaEligible) {
            if (!pauseMetaEligible) {
                continuousPausedReady = false
                return@LaunchedEffect
            }
            delay(PAUSE_OVERLAY_REVEAL_DELAY_MS)
            continuousPausedReady = true
        }
        val showPauseMeta = pauseMetaEligible && continuousPausedReady
        AnimatedVisibility(
            visible = showPauseMeta,
            enter = fadeIn(tween(280, easing = PlayerEaseOut)),
            exit = fadeOut(tween(180, easing = PlayerEaseIn)),
        ) {
            PauseMetadataView(
                state = state,
                theme = theme,
                positionMs = displayedPositionMs,
                durationMs = effectiveDurationMs,
                playbackSpeed = controller.cachedPlaybackSpeed,
                chromeVisible = chromeMounted,
                isInPip = isInPip,
                onLogoSamplesReady = { samples ->
                    if (showLogoSamples == null && samples != null) {
                        showLogoSamples = samples
                    }
                },
            )
        }

        // Center-Screen Play / Pause Morph Pulse HUD
        CenterPlaybackPulseHud(
            visible = centerPlayHudVisible && !state.showOpeningOverlay && !isError && !(isInPip && pipLocked),
            token = centerPlayHudToken,
            isPlaying = centerPlayHudIsPlaying,
            accentColor = theme.accent,
            glowColor = animatedAdaptiveGlow,
            modifier = Modifier.align(Alignment.Center),
        )

        // Directional Seek Chevron Ripple HUD (« 10s / 10s » accumulating smoothly)
        DirectionalSeekChevronHud(
            visible = seekHudVisible && !state.showOpeningOverlay && !isError && !(isInPip && pipLocked),
            token = seekHudToken,
            accumulatedDeltaMs = seekCoalesceState.accumulatedDeltaMs,
            accentColor = theme.accent,
            modifier = Modifier.fillMaxSize(),
        )

        // Center Buffering / Seeking Indicator (sleek borderless dark translucent pill)
        AnimatedVisibility(
            visible = state.isLoading && !state.showOpeningOverlay && !isError && !(isInPip && pipLocked),
            enter = fadeIn(tween(180)) + scaleIn(tween(200, easing = PlayerEaseOut), initialScale = 0.90f),
            exit = fadeOut(tween(160)) + scaleOut(tween(160), targetScale = 0.90f),
            modifier = Modifier.align(Alignment.Center),
        ) {
            val rebufferMsg = state.rebufferMessage
                ?.replace("Seeking...", "Seeking…")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            if (rebufferMsg != null) {
                val isSeekingMsg = rebufferMsg.startsWith("Seeking", ignoreCase = true)
                val meaningfulProgress = state.rebufferProgress
                    ?.takeIf { !isSeekingMsg && it > 0.02f }
                    ?.coerceIn(0f, 1f)
                val pillShape = RoundedCornerShape(if (meaningfulProgress != null) 14.dp else 999.dp)
                Column(
                    modifier = Modifier
                        .widthIn(max = if (isInPip) 260.dp else 360.dp)
                        .clip(pillShape)
                        .background(Color.Black.copy(alpha = 0.58f))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            color = Color.White.copy(alpha = 0.90f),
                            trackColor = Color.White.copy(alpha = 0.20f),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = rebufferMsg,
                            color = Color.White.copy(alpha = 0.90f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (meaningfulProgress != null) {
                        val animBuf by animateFloatAsState(
                            targetValue = meaningfulProgress,
                            animationSpec = tween(180, easing = PlayerEaseOut),
                            label = "rebufferBar",
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.16f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(animBuf)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color.White.copy(alpha = 0.86f)),
                            )
                        }
                    }
                }
            } else {
                CircularProgressIndicator(
                    color = Color.White.copy(alpha = 0.92f),
                    trackColor = Color.White.copy(alpha = 0.20f),
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(if (isInPip) 28.dp else 36.dp),
                )
            }
        }

        // Top-Left Active Sleep Timer Badge
        val sleepBadgeText = if (!isInPip) sleepTimer.formatBadgeText(sleepTimerNowMs) else null
        if (sleepBadgeText != null) {
            val sleepShape = RoundedCornerShape(999.dp)
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 24.dp, top = 20.dp)
                    .clip(sleepShape)
                    .background(Color(0xD60C0E12))
                    .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)), sleepShape)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { openModal(DesktopPlayerModal.SleepTimer) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = DesktopPlayerIcons.SleepTimer,
                    contentDescription = "Sleep Timer",
                    tint = theme.accent,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = sleepBadgeText,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }

        // Top-Right Header Buttons
        if (chromeMounted) {
            if (isInPip) {
                val pipInset = DESKTOP_PIP_OVERLAY_INSET_DP.dp
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = pipInset, end = pipInset)
                        .graphicsLayer {
                            val p = chromeProgressState.value
                            alpha = p
                            translationY = (1f - p) * (-8.dp.toPx())
                        },
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PipMinimalCircleButton(
                        icon = DesktopPlayerIcons.Lock,
                        contentDescription = state.lockLabel,
                        onClick = { pipLocked = true },
                    )
                    if (state.pipLabel.isNotBlank()) {
                        PipMinimalCircleButton(
                            icon = DesktopPlayerIcons.Pip,
                            contentDescription = state.pipRestoreLabel.ifBlank { state.pipLabel },
                            onClick = { controller.dispatchOverlayAction(PlayerControlsAction.PictureInPicture) },
                        )
                    }
                    PipMinimalCircleButton(
                        icon = DesktopPlayerIcons.Close,
                        contentDescription = state.closeLabel,
                        onClick = { controller.dispatchOverlayAction(PlayerControlsAction.Back) },
                    )
                }

                // Clean Center Tactile Play/Pause Circle Button for PiP on hover
                if (!state.isLoading) {
                    val pipPlayInteraction = remember { MutableInteractionSource() }
                    val pipPlayHovered by pipPlayInteraction.collectIsHoveredAsState()
                    val pipPlayPressed by pipPlayInteraction.collectIsPressedAsState()
                    val pipPlayScale by animateFloatAsState(
                        targetValue = when {
                            pipPlayPressed -> 0.89f
                            pipPlayHovered -> 1.07f
                            else -> 1f
                        },
                        animationSpec = PlayerSpringMicro,
                        label = "pipCenterPlayScale",
                    )
                    val pipPlayBg by animateColorAsState(
                        targetValue = if (pipPlayHovered) Color.Black.copy(alpha = 0.78f) else Color.Black.copy(alpha = 0.56f),
                        animationSpec = tween(150, easing = PlayerEaseOut),
                        label = "pipCenterPlayBg",
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .graphicsLayer {
                                val p = chromeProgressState.value
                                alpha = p
                                val s = (0.90f + 0.10f * p) * pipPlayScale
                                scaleX = s
                                scaleY = s
                            }
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(pipPlayBg)
                            .hoverable(pipPlayInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(interactionSource = pipPlayInteraction, indication = null) {
                                noteActivity()
                                triggerTogglePlayback(revealControls = true)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Crossfade(
                            targetState = effectiveIsPlaying,
                            animationSpec = tween(160, easing = PlayerEaseOut),
                            label = "pipCenterPlayMorph",
                        ) { playing ->
                            Icon(
                                imageVector = if (playing) DesktopPlayerIcons.Pause else DesktopPlayerIcons.Play,
                                contentDescription = if (playing) state.pauseLabel else state.playLabel,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(horizontal = 24.dp, vertical = 20.dp)
                        .graphicsLayer {
                            val p = chromeProgressState.value
                            alpha = p
                            translationY = (1f - p) * (-14.dp.toPx())
                            val scale = 0.96f + 0.04f * p
                            scaleX = scale
                            scaleY = scale
                        },
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.showSubmitIntro) {
                        OverlayCircleIconButton(
                            icon = DesktopPlayerIcons.Flag,
                            contentDescription = state.submitIntroLabel,
                            tooltipText = state.submitIntroLabel,
                            hoverColor = theme.selectedSurface,
                            onClick = { openModal(DesktopPlayerModal.SubmitIntro) },
                        )
                    }
                    if (state.party.available) {
                        OverlayCircleIconButton(
                            icon = DesktopPlayerIcons.Party,
                            contentDescription = "Watch party",
                            tooltipText = "Watch Party",
                            hoverColor = theme.selectedSurface,
                            onClick = { openModal(DesktopPlayerModal.Party) },
                        )
                    }
                    if (state.showVideoSettings) {
                        OverlayCircleIconButton(
                            icon = DesktopPlayerIcons.Build,
                            contentDescription = state.videoSettingsLabel,
                            tooltipText = state.videoSettingsLabel,
                            hoverColor = theme.selectedSurface,
                            onClick = { controller.dispatchOverlayAction(PlayerControlsAction.VideoSettings) },
                        )
                    }
                    if (state.showExternalPlayer) {
                        OverlayCircleIconButton(
                            icon = DesktopPlayerIcons.ExternalPlayer,
                            contentDescription = state.externalPlayerLabel,
                            tooltipText = state.externalPlayerLabel,
                            hoverColor = theme.selectedSurface,
                            onClick = { controller.dispatchOverlayAction(PlayerControlsAction.OpenExternalPlayer) },
                        )
                    }
                    if (state.pipLabel.isNotBlank()) {
                        OverlayCircleIconButton(
                            icon = DesktopPlayerIcons.Pip,
                            contentDescription = state.pipLabel,
                            tooltipText = state.pipLabel,
                            hoverColor = theme.selectedSurface,
                            onClick = { controller.dispatchOverlayAction(PlayerControlsAction.PictureInPicture) },
                        )
                    }
                    OverlayCircleIconButton(
                        icon = if (isFullscreen) DesktopPlayerIcons.FullscreenExit else DesktopPlayerIcons.Fullscreen,
                        contentDescription = "Fullscreen",
                        tooltipText = if (isFullscreen) "Exit Fullscreen (F)" else "Fullscreen (F)",
                        hoverColor = theme.selectedSurface,
                        onClick = {
                            controller.dispatchOverlayEvent("toggleFullscreen", 0.0)
                            isFullscreen = !isFullscreen
                        },
                    )
                    OverlayCircleIconButton(
                        icon = DesktopPlayerIcons.Close,
                        contentDescription = state.closeLabel,
                        tooltipText = state.closeLabel,
                        tooltipAlign = PlayerTooltipAlign.End,
                        hoverColor = theme.selectedSurface,
                        onClick = { controller.dispatchOverlayAction(PlayerControlsAction.Back) },
                    )
                }
            }
        }

        // Skip Prompt Pill (Bottom Left)
        val floatingBottomOffset by animateDpAsState(
            targetValue = if (chromeTarget) {
                if (isInPip) 96.dp else 156.dp
            } else {
                28.dp
            },
            animationSpec = tween(300, easing = PlayerEaseOut),
        )
        AnimatedVisibility(
            visible = state.skipPromptVisible &&
                !state.skipPromptDismissed &&
                !state.showOpeningOverlay &&
                !isError &&
                !(isInPip && pipLocked) &&
                activeModal == DesktopPlayerModal.None,
            enter = fadeIn(tween(260, easing = PlayerEaseOut)) +
                slideInVertically(tween(280, easing = PlayerEaseOut)) { it / 3 } +
                scaleIn(tween(260, easing = PlayerEaseOut), initialScale = 0.95f),
            exit = fadeOut(tween(200, easing = PlayerEaseOut)) +
                slideOutVertically(tween(220, easing = PlayerEaseOut)) { it / 3 },
            modifier = Modifier
                .align(if (isInPip) Alignment.TopStart else Alignment.BottomStart)
                .padding(
                    start = if (isInPip) 10.dp else 24.dp,
                    top = if (isInPip) 10.dp else 0.dp,
                    bottom = if (isInPip) 0.dp else floatingBottomOffset,
                ),
        ) {
            SkipPromptPill(
                state = state,
                theme = theme,
                positionMs = displayedPositionMs,
                isInPip = isInPip,
                onClick = {
                    val targetMs = clampSeekTargetMs(state.skipPromptEndMs, effectiveDurationMs)
                    if (targetMs > 0L) {
                        optimisticPositionMs = targetMs
                        optimisticPositionCommittedAtMs = System.currentTimeMillis()
                    }
                    controller.dispatchOverlayEvent("skipInterval", 0.0)
                },
            )
        }

        // Next Episode Card (Bottom Right)
        AnimatedVisibility(
            visible = state.nextEpisodeVisible &&
                !isInPip &&
                !state.showOpeningOverlay &&
                !isError &&
                activeModal == DesktopPlayerModal.None,
            enter = fadeIn(tween(280, easing = PlayerEaseOut)) +
                slideInVertically(tween(300, easing = PlayerEaseOut)) { it / 3 } +
                scaleIn(tween(280, easing = PlayerEaseOut), initialScale = 0.96f),
            exit = fadeOut(tween(200, easing = PlayerEaseOut)) +
                slideOutVertically(tween(220, easing = PlayerEaseOut)) { it / 3 },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 24.dp, bottom = floatingBottomOffset),
        ) {
            NextEpisodeFloatingCard(
                state = state,
                theme = theme,
                onPlay = { controller.dispatchOverlayEvent("playNextEpisode", 0.0) },
                onDismiss = { controller.dispatchOverlayEvent("dismissNextEpisode", 0.0) },
            )
        }

        // Bottom Metadata + Progress Bar + Controls Bar
        if (chromeMounted && isInPip) {
            val pipInset = DESKTOP_PIP_OVERLAY_INSET_DP.dp
            val seekbarAdaptiveColors = remember(hasAdaptiveSamples, animatedAdaptiveAccent) {
                if (hasAdaptiveSamples) {
                    listOf(animatedAdaptiveAccent, lerp(animatedAdaptiveAccent, Color.White, 0.24f))
                } else {
                    null
                }
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = pipInset, end = pipInset, bottom = pipInset)
                    .graphicsLayer {
                        val p = chromeProgressState.value
                        alpha = p
                        translationY = (1f - p) * 10.dp.toPx()
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { noteActivity() }
                    },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                // Single continuous thin progress scrubber (ZERO segmented chapter gaps in PiP)
                SegmentedChapterSeekBar(
                    positionMs = displayedPositionMs,
                    bufferedMs = state.bufferedPositionMs,
                    durationMs = effectiveDurationMs,
                    chapters = emptyList(),
                    accentColors = state.themeAccentGradientColors,
                    adaptiveFillColors = seekbarAdaptiveColors,
                    thumbGlowColor = animatedAdaptiveGlow,
                    fillFallback = if (hasAdaptiveSamples) animatedAdaptiveAccent else Color.White,
                    trackColor = Color.White.copy(alpha = 0.24f),
                    bufferColor = Color.White.copy(alpha = 0.36f),
                    sourceKey = "${controller.seekThumbnailSessionKey}|${state.durationMs}",
                    requestThumbnail = null,
                    compactPip = true,
                    onScrubStartOrMove = { targetMs ->
                        noteActivity()
                        isScrubbing = true
                        scrubPositionMs = targetMs
                        if (!onScrubChange(targetMs)) {
                            controller.dispatchOverlayEvent("scrubChange", targetMs.toDouble())
                        }
                    },
                    onScrubCommit = { targetMs ->
                        noteActivity()
                        isScrubbing = false
                        scrubPositionMs = targetMs
                        optimisticPositionMs = targetMs
                        optimisticPositionCommittedAtMs = System.currentTimeMillis()
                        if (!onScrubFinished(targetMs)) {
                            controller.dispatchOverlayEvent("scrubFinish", targetMs.toDouble())
                        }
                    },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val pipTimeText = if (showRemainingTime && effectiveDurationMs > 0L) {
                        val remaining = (effectiveDurationMs - displayedPositionMs).coerceAtLeast(0L)
                        "-${formatClockDuration(remaining)} / ${formatClockDuration(effectiveDurationMs)}"
                    } else {
                        "${formatClockDuration(displayedPositionMs)} / ${formatClockDuration(effectiveDurationMs)}"
                    }
                    Text(
                        text = pipTimeText,
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(
                            fontFeatureSettings = "tnum",
                            shadow = Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 1f), 6f),
                        ),
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable {
                                noteActivity()
                                showRemainingTime = !showRemainingTime
                            }
                            .padding(horizontal = 2.dp, vertical = 1.dp),
                    )
                    PipMinimalCircleButton(
                        icon = if (localVolume <= 0.001f) DesktopPlayerIcons.VolumeMuted else DesktopPlayerIcons.Volume,
                        contentDescription = if (localVolume <= 0.001f) state.unmuteLabel else state.muteLabel,
                        size = 26.dp,
                        iconSize = 15.dp,
                        bgAlpha = 0f,
                        onClick = {
                            noteActivity()
                            toggleMute()
                        },
                    )
                }
            }
        } else if (chromeMounted) {
            val hPad = 24.dp
            val bPad = 16.dp
            val activeIndicators = remember(
                state.subtitleDelayMs,
                audioEnhancement,
                sleepTimer,
                controller.cachedPlaybackSpeed,
                pictureState,
            ) {
                resolvePlayerActiveIndicators(
                    subtitleDelayMs = state.subtitleDelayMs,
                    audioEnhancement = audioEnhancement,
                    sleepTimer = sleepTimer,
                    playbackSpeed = controller.cachedPlaybackSpeed,
                    pictureState = pictureState,
                )
            }
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = hPad, end = hPad, bottom = bPad)
                    .graphicsLayer {
                        val p = chromeProgressState.value
                        alpha = p
                        translationY = (1f - p) * 20.dp.toPx()
                    }
                    // Consume clicks on bottom controls bar so they don't bubble to video play/pause
                    .pointerInput(Unit) {
                        detectTapGestures { noteActivity() }
                    },
            ) {
                var seekHoverOverlapsMetadata by remember { mutableStateOf(false) }
                val metadataAlpha by animateFloatAsState(
                    targetValue = if (seekHoverOverlapsMetadata || showPauseMeta) 0f else 1f,
                    animationSpec = tween(160, easing = PlayerEaseOut),
                )
                if (!isInPip) {
                    Box(modifier = Modifier.graphicsLayer { alpha = metadataAlpha }) {
                        BottomMetadataBlock(
                            state = state,
                            positionMs = displayedPositionMs,
                            onLogoSamplesReady = { samples ->
                                if (showLogoSamples == null && samples != null) {
                                    showLogoSamples = samples
                                }
                            },
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                }

                val canRequestSeekThumb = !isInPip && DesktopHostOs.current == DesktopHostOs.WINDOWS && effectiveDurationMs > 0L
                val seekThumbnailRequester: (suspend (Long) -> SeekThumbnailFrame?)? = remember(controller, canRequestSeekThumb) {
                    if (canRequestSeekThumb) {
                        { targetMs -> fetchSeekPreviewThumbnailFrame(controller, targetMs) }
                    } else {
                        null
                    }
                }

                val seekbarAdaptiveColors = remember(hasAdaptiveSamples, animatedAdaptiveAccent) {
                    if (hasAdaptiveSamples) {
                        listOf(animatedAdaptiveAccent, lerp(animatedAdaptiveAccent, Color.White, 0.24f))
                    } else {
                        null
                    }
                }

                SegmentedChapterSeekBar(
                    positionMs = displayedPositionMs,
                    bufferedMs = state.bufferedPositionMs,
                    durationMs = effectiveDurationMs,
                    chapters = state.chapters,
                    accentColors = state.themeAccentGradientColors,
                    adaptiveFillColors = seekbarAdaptiveColors,
                    thumbGlowColor = animatedAdaptiveGlow,
                    fillFallback = if (hasAdaptiveSamples) animatedAdaptiveAccent else parsePlayerCssColor(state.themeTimelineFillColor, Color.White),
                    trackColor = parsePlayerCssColor(state.themeTimelineTrackColor, Color.White.copy(alpha = 0.24f)),
                    bufferColor = Color(0xFFD8DCE4).copy(alpha = 0.46f),
                    sourceKey = "${controller.seekThumbnailSessionKey}|${state.durationMs}",
                    requestThumbnail = seekThumbnailRequester,
                    onHoverOverlapsMetadataChange = { seekHoverOverlapsMetadata = it },
                    onScrubStartOrMove = { targetMs ->
                        noteActivity()
                        isScrubbing = true
                        scrubPositionMs = targetMs
                        if (!onScrubChange(targetMs)) {
                            controller.dispatchOverlayEvent("scrubChange", targetMs.toDouble())
                        }
                    },
                    onScrubCommit = { targetMs ->
                        noteActivity()
                        isScrubbing = false
                        scrubPositionMs = targetMs
                        optimisticPositionMs = targetMs
                        optimisticPositionCommittedAtMs = System.currentTimeMillis()
                        if (!onScrubFinished(targetMs)) {
                            controller.dispatchOverlayEvent("scrubFinish", targetMs.toDouble())
                        }
                    },
                )

                Spacer(Modifier.height(if (isInPip) 10.dp else 24.dp))

                // Action Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    // Left action buttons
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (isInPip) 6.dp else 8.dp),
                    ) {
                        // Signature Solid White Circular Play/Pause Button with smooth icon morph + hover tooltip
                        val playInteraction = remember { MutableInteractionSource() }
                        val playHovered by playInteraction.collectIsHoveredAsState()
                        val playPressed by playInteraction.collectIsPressedAsState()
                        val playScale by animateFloatAsState(
                            targetValue = when {
                                playPressed -> 0.91f
                                playHovered -> 1.07f
                                else -> 1f
                            },
                            animationSpec = PlayerSpringMicro,
                        )
                        val playButtonSize = if (isInPip) 36.dp else 44.dp
                        Box(
                            modifier = Modifier.zIndex(if (playHovered) 10f else 0f),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(playButtonSize)
                                    .graphicsLayer {
                                        scaleX = playScale
                                        scaleY = playScale
                                    }
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .hoverable(playInteraction)
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable(interactionSource = playInteraction, indication = null) {
                                        noteActivity()
                                        triggerTogglePlayback(revealControls = true)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Crossfade(
                                    targetState = effectiveIsPlaying,
                                    animationSpec = tween(180, easing = PlayerEaseOut),
                                    label = "bottomPlayPauseMorph",
                                ) { playing ->
                                    Icon(
                                        imageVector = if (playing) DesktopPlayerIcons.Pause else DesktopPlayerIcons.Play,
                                        contentDescription = if (playing) state.pauseLabel else state.playLabel,
                                        tint = Color(0xFF101116),
                                        modifier = Modifier.size(if (isInPip) 18.dp else 21.dp),
                                    )
                                }
                            }
                            PlayerHoverTooltip(
                                visible = playHovered && !isInPip,
                                text = if (effectiveIsPlaying) "${state.pauseLabel} (Space)" else "${state.playLabel} (Space)",
                                placeAbove = true,
                                anchorHalfWidth = playButtonSize / 2,
                                anchorHalfHeight = playButtonSize / 2,
                                gap = 6.dp,
                                horizontalAlign = PlayerTooltipAlign.Start,
                            )
                        }

                        if (!isInPip && state.nextEpisodePlayable) {
                            val nextEpisodeLabel = resolveNextEpisodeButtonLabel(state)
                            BottomBarActionIcon(
                                icon = DesktopPlayerIcons.SkipNext,
                                label = nextEpisodeLabel,
                                tooltipText = nextEpisodeLabel,
                                hoverColor = theme.selectedSurface,
                            ) {
                                noteActivity()
                                controller.dispatchOverlayEvent("playNextEpisode", 0.0)
                            }
                        }

                        BottomBarActionIcon(
                            icon = DesktopPlayerIcons.Subtitles,
                            label = state.subtitlesLabel,
                            tooltipText = "${state.subtitlesLabel} (C)",
                            hoverColor = theme.selectedSurface,
                            showActiveDot = activeIndicators.subtitlesActive,
                            activeDotColor = theme.accent,
                            showTooltip = !isInPip,
                        ) {
                            openModal(DesktopPlayerModal.Subtitles)
                        }

                        BottomBarActionIcon(
                            icon = DesktopPlayerIcons.Audio,
                            label = state.audioLabel,
                            tooltipText = "${state.audioLabel} (A)",
                            hoverColor = theme.selectedSurface,
                            showActiveDot = activeIndicators.audioActive,
                            activeDotColor = theme.accent,
                            showTooltip = !isInPip,
                        ) {
                            openModal(DesktopPlayerModal.Audio)
                        }

                        if (!isInPip) {
                            if (state.showSources) {
                                BottomBarActionIcon(
                                    icon = DesktopPlayerIcons.Sources,
                                    label = state.sourcesLabel,
                                    tooltipText = state.sourcesLabel,
                                    hoverColor = theme.selectedSurface,
                                ) {
                                    openModal(DesktopPlayerModal.Sources)
                                }
                            }
                            if (state.showEpisodes) {
                                BottomBarActionIcon(
                                    icon = DesktopPlayerIcons.Episodes,
                                    label = state.episodesLabel,
                                    tooltipText = state.episodesLabel,
                                    hoverColor = theme.selectedSurface,
                                ) {
                                    openModal(DesktopPlayerModal.Episodes)
                                }
                            }
                            BottomBarActionIcon(
                                icon = DesktopPlayerIcons.More,
                                label = "More",
                                tooltipText = "More",
                                hoverColor = theme.selectedSurface,
                                iconTint = if (activeIndicators.moreActive) theme.accent else Color.White,
                                showActiveDot = activeIndicators.moreActive,
                                activeDotColor = theme.accent,
                            ) {
                                openModal(DesktopPlayerModal.More)
                            }
                        }
                    }

                    // Right Volume + Tabular Time
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(if (isInPip) 8.dp else 14.dp),
                    ) {
                        BottomBarActionIcon(
                            icon = if (localVolume <= 0.001f) DesktopPlayerIcons.VolumeMuted else DesktopPlayerIcons.Volume,
                            label = if (localVolume <= 0.001f) state.unmuteLabel else state.muteLabel,
                            tooltipText = if (localVolume <= 0.001f) "${state.unmuteLabel} (M)" else "${state.muteLabel} (M)",
                            hoverColor = theme.selectedSurface,
                            size = 34.dp,
                            iconSize = 20.dp,
                            showTooltip = !isInPip,
                            onClick = {
                                noteActivity()
                                toggleMute()
                            },
                        )

                        BoostVolumeSlider(
                            level = localVolume,
                            accentColor = theme.accent,
                            width = if (isInPip) 72.dp else 116.dp,
                            showTooltip = !isInPip,
                            onChanging = { next ->
                                noteActivity()
                                localVolume = next
                                controller.dispatchOverlayEvent("volumeChangeTemporary", next.toDouble())
                            },
                            onCommitted = { next ->
                                noteActivity()
                                localVolume = next
                                if (next > 0.01f) preMuteVolume = next
                                controller.dispatchOverlayEvent("volumeChange", next.toDouble())
                            },
                        )

                        val timeText = if (showRemainingTime && effectiveDurationMs > 0L) {
                            val remaining = (effectiveDurationMs - displayedPositionMs).coerceAtLeast(0L)
                            "-${formatClockDuration(remaining)} / ${formatClockDuration(effectiveDurationMs)}"
                        } else {
                            "${formatClockDuration(displayedPositionMs)} / ${formatClockDuration(effectiveDurationMs)}"
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = timeText,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(
                                    fontFeatureSettings = "tnum",
                                    shadow = Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 2f), 8f),
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .clickable {
                                        noteActivity()
                                        showRemainingTime = !showRemainingTime
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp),
                            )
                            if (!isInPip && effectiveDurationMs > 0L) {
                                val nowEpochMs = rememberCurrentEpochMs(refreshIntervalMs = 15_000L)
                                val remainingMs = (effectiveDurationMs - displayedPositionMs).coerceAtLeast(0L)
                                formatEndsAtLabel(
                                    nowEpochMs = nowEpochMs,
                                    remainingMs = remainingMs,
                                    playbackSpeed = controller.cachedPlaybackSpeed,
                                )?.let { endsAtText ->
                                    Text(
                                        text = "· $endsAtText",
                                        color = Color.White.copy(alpha = 0.72f),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        style = TextStyle(
                                            fontFeatureSettings = "tnum",
                                            shadow = Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 2f), 8f),
                                        ),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // PiP Lock Hover Unlock Button
        val unlockInteraction = remember { MutableInteractionSource() }
        val unlockHovered by unlockInteraction.collectIsHoveredAsState()
        AnimatedVisibility(
            visible = isInPip && pipLocked && (unlockHovered || chromeVisible),
            enter = fadeIn(tween(180)) + scaleIn(tween(200, easing = PlayerEaseOut), initialScale = 0.88f),
            exit = fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 0.88f),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(Color(0xD80C0E12))
                    .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)), CircleShape)
                    .hoverable(unlockInteraction)
                    .pointerHoverIcon(PointerIcon.Hand)
                    .clickable { pipLocked = false },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = DesktopPlayerIcons.LockOpen,
                    contentDescription = state.unlockLabel,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        // Opening Loading Overlay with GPU-accelerated 120Hz Logo Zoom-In Reveal
        OpeningOverlayRevealHost(
            visible = state.showOpeningOverlay && !isInPip,
            videoFirstFrameReady = videoFirstFrameReady,
            state = state,
            theme = theme,
            isFullscreen = isFullscreen,
            onRevealActiveChanged = { openingRevealActive = it },
            onRevealFinished = { chromeVisible = false },
            onToggleFullscreen = {
                controller.dispatchOverlayEvent("toggleFullscreen", 0.0)
                isFullscreen = !isFullscreen
            },
            onBack = { controller.dispatchOverlayAction(PlayerControlsAction.Back) },
            onArtworkSamplesReady = { samples ->
                if (samples != null) showArtworkSamples = samples
            },
            onLogoSamplesReady = { samples ->
                if (samples != null) showLogoSamples = samples
            },
        )

        // Error Overlay
        AnimatedVisibility(
            visible = isError,
            enter = fadeIn(tween(220, easing = PlayerEaseOut)),
            exit = fadeOut(tween(180)),
        ) {
            PlaybackErrorOverlayView(
                state = state,
                theme = theme,
                onRetry = {
                    noteActivity()
                    onRetryPlayback()
                },
                onSwitchSource = if (state.showSources) {
                    { openModal(DesktopPlayerModal.Sources) }
                } else {
                    null
                },
                onBack = { controller.dispatchOverlayAction(PlayerControlsAction.Back) },
            )
        }

        // Modals
        val modalPositionMs = if (activeModal == DesktopPlayerModal.Chapters || activeModal == DesktopPlayerModal.SubmitIntro) {
            displayedPositionMs
        } else {
            0L
        }
        DesktopPlayerModalHost(
            modal = activeModal,
            state = state,
            positionMs = modalPositionMs,
            durationMs = effectiveDurationMs,
            currentSpeed = controller.cachedPlaybackSpeed,
            audioTracks = audioTracks,
            showStatsHud = showStatsHud,
            pictureState = pictureState,
            theme = theme,
            getPositionMs = { latestDisplayedPositionMs.value },
            audioEnhancement = audioEnhancement,
            onNightModeChange = { mode ->
                noteActivity()
                PlayerSettingsRepository.setNightMode(mode)
                controller.setNightMode(mode)
                audioEnhancement = controller.audioEnhancementState
                val label = mode.name.lowercase().replaceFirstChar { it.uppercase() }
                showToast("Night Mode: $label", DesktopPlayerIcons.Audio)
            },
            onVoiceBoostChange = { enabled ->
                noteActivity()
                controller.setVoiceBoost(enabled)
                audioEnhancement = controller.audioEnhancementState
                showToast(if (enabled) "Voice Boost: On" else "Voice Boost: Off", DesktopPlayerIcons.Audio)
            },
            onAudioAmplificationChange = { db ->
                noteActivity()
                val clamped = db.coerceIn(0, 12)
                PlayerSettingsRepository.setAudioAmplificationDb(clamped.coerceIn(0, 10))
                controller.setAudioAmplificationDb(clamped)
                audioEnhancement = controller.audioEnhancementState
            },
            sleepTimer = sleepTimer,
            onSelectSleepTimer = { nextTimer ->
                noteActivity()
                sleepTimer = nextTimer
                sleepTimerNowMs = System.currentTimeMillis()
                val msg = when (nextTimer.mode) {
                    SleepTimerMode.OFF -> "Sleep timer cancelled"
                    SleepTimerMode.END_OF_CONTENT -> "Sleep timer: stop at end"
                    SleepTimerMode.DURATION -> "Sleep timer set (${DesktopSleepTimerState.formatCountdown(nextTimer.remainingMs(sleepTimerNowMs))})"
                }
                showToast(msg, DesktopPlayerIcons.SleepTimer)
            },
            useLocalSmoothWheel = (dialog != null),
            onOpenModal = { target ->
                openModal(
                    target = target,
                    returnTo = if (activeModal == DesktopPlayerModal.More) DesktopPlayerModal.More else DesktopPlayerModal.None,
                )
            },
            onBack = if (modalBackTarget != DesktopPlayerModal.None) ::navigateModalBack else null,
            onCycleResizeMode = {
                noteActivity()
                pendingSeriesResizeSave = (seriesKey != null)
                controller.dispatchOverlayAction(PlayerControlsAction.ResizeMode)
            },
            onWhatDidTheySay = {
                noteActivity()
                triggerWhatDidTheySay(latestDisplayedPositionMs.value)
            },
            onScreenshot = {
                noteActivity()
                triggerScreenshot(includeSubs = false)
            },
            onDismiss = ::dismissAllModals,
            onSendEvent = { type, value ->
                noteActivity()
                when (type) {
                    "subtitleTranslateLatAm" -> {
                        DesktopLatAmSubtitleTranslator.startTranslation(
                            controller = controller,
                            currentPositionMs = value.toLong().coerceAtLeast(0L),
                        )
                    }
                    "selectBuiltInSubtitleTrack", "selectAddonSubtitle" -> {
                        DesktopLatAmSubtitleTranslator.cancelActive()
                        controller.dispatchOverlayEvent(type, value)
                    }
                    else -> controller.dispatchOverlayEvent(type, value)
                }
            },
            onSelectSpeed = { speed ->
                noteActivity()
                if (seriesKey != null) {
                    DesktopSeriesPlaybackMemory.saveSpeed(seriesKey, speed)
                }
                controller.dispatchOverlayEvent("setPlaybackSpeed", speed.toDouble())
                dismissAllModals()
            },
            onSelectAudioTrack = { index ->
                noteActivity()
                dismissAllModals()
                overlayScope.launch {
                    withContext(Dispatchers.IO) { controller.selectAudioTrack(index) }
                    audioTracks = withContext(Dispatchers.IO) { controller.getAudioTracks() }
                }
            },
            onToggleStatsHud = {
                noteActivity()
                showStatsHud = !showStatsHud
            },
            onPictureStateChange = { nextState ->
                noteActivity()
                DesktopPlayerPictureSettings.setToneMapping(nextState.toneMapping)
                DesktopPlayerPictureSettings.setBrightness(nextState.brightness)
                DesktopPlayerPictureSettings.setContrast(nextState.contrast)
                DesktopPlayerPictureSettings.setSaturation(nextState.saturation)
                DesktopPlayerPictureSettings.setGamma(nextState.gamma)
                DesktopPlayerPictureSettings.setSharpen(nextState.sharpen)
                controller.applyVideoPicture(nextState)
            },
            onResetPictureState = {
                noteActivity()
                DesktopPlayerPictureSettings.reset()
                controller.applyVideoPicture(DesktopVideoPictureState())
            },
        )

        if (showStatsHud && !isInPip && !state.showOpeningOverlay) {
            LiveStatsHudCard(
                stats = liveStats,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 24.dp, top = if (chromeVisible) 86.dp else 24.dp),
            )
        }

        if (isDragHoveringSubtitle && !isInPip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp)
                    .border(2.dp, theme.accent.copy(alpha = 0.85f), RoundedCornerShape(18.dp))
                    .background(Color.Black.copy(alpha = 0.45f), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF141821).copy(alpha = 0.94f))
                        .border(1.dp, theme.accent.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = DesktopPlayerIcons.Subtitles,
                        contentDescription = null,
                        tint = theme.accent,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "Suelta el subtítulo (.srt / .vtt / .ass) para cargarlo",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        // Apple-Style Right-Side Vertical Volume Bar Pill
        AnimatedVolumeHudPill(
            visible = volumeHudVisible && !state.showOpeningOverlay && !isError && !(isInPip && pipLocked),
            volumeLevel = localVolume,
            isInPip = isInPip,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = if (isInPip) 14.dp else 24.dp),
        )

        // Toast Notification (Top-Center, clean matte dark pill)
        AnimatedVisibility(
            visible = toastMessage != null,
            enter = fadeIn(tween(180, easing = PlayerEaseOut)) +
                slideInVertically(tween(200, easing = PlayerEaseOut)) { -it / 2 } +
                scaleIn(tween(180, easing = PlayerEaseOut), initialScale = 0.92f),
            exit = fadeOut(tween(200, easing = PlayerEaseOut)) +
                slideOutVertically(tween(200, easing = PlayerEaseOut)) { -it / 2 } +
                scaleOut(tween(180, easing = PlayerEaseOut), targetScale = 0.94f),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 20.dp),
        ) {
            toastMessage?.let { text ->
                val toastShape = RoundedCornerShape(999.dp)
                Row(
                    modifier = Modifier
                        .clip(toastShape)
                        .background(Color(0xDE0C0E12))
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    toastIcon?.let { icon ->
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = text,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

internal fun resolvePlayerTitleLogoUrl(state: PlayerControlsState): String? =
    state.openingLogo?.trim()?.takeIf { it.isNotEmpty() }
        ?: state.pauseOverlayLogo?.trim()?.takeIf { it.isNotEmpty() }

internal fun resolvePlayerMetadataSubtitle(
    streamTitle: String,
    providerName: String,
): Pair<String, String> {
    val cleanStream = streamTitle.trim()
    val cleanProvider = providerName.trim()
    if (cleanStream.isEmpty()) return "" to cleanProvider
    if (cleanStream.equals(cleanProvider, ignoreCase = true)) return cleanProvider to ""
    if (cleanProvider.isEmpty() || cleanStream.contains(cleanProvider, ignoreCase = true)) {
        return cleanStream to ""
    }
    return cleanStream to cleanProvider
}

@Composable
private fun BottomMetadataBlock(
    state: PlayerControlsState,
    positionMs: Long,
    onLogoSamplesReady: (IntArray?) -> Unit = {},
) {
    val activeChapterTitle = remember(state.chapters, state.chapterTitleEnabled, positionMs) {
        if (!state.chapterTitleEnabled || state.chapters.isEmpty()) {
            ""
        } else {
            state.chapters.lastOrNull { it.startMs <= positionMs }?.title.orEmpty()
        }
    }
    val titleLogoUrl = resolvePlayerTitleLogoUrl(state)
    var logoLoadError by remember(titleLogoUrl) { mutableStateOf(false) }
    val (primarySource, secondaryProvider) = remember(state.streamTitle, state.providerName) {
        resolvePlayerMetadataSubtitle(state.streamTitle, state.providerName)
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (titleLogoUrl != null && !logoLoadError) {
            AsyncImage(
                model = titleLogoUrl,
                contentDescription = state.title,
                desktopImageScaling = NuvioDesktopImageScaling.Auto,
                filterQuality = FilterQuality.Low,
                alignment = Alignment.CenterStart,
                contentScale = ContentScale.Fit,
                onSuccess = { success ->
                    onLogoSamplesReady(sampleArgbGridFromCoilImage(success.result.image, cols = 16, rows = 8))
                },
                onError = { logoLoadError = true },
                modifier = Modifier
                    .widthIn(max = 260.dp)
                    .heightIn(max = 54.dp),
            )
        } else if (state.title.isNotBlank()) {
            Text(
                text = state.title,
                color = Color.White,
                fontSize = 23.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 2f), 10f)),
            )
        }
        if (state.episodeText.isNotBlank()) {
            Text(
                text = state.episodeText,
                color = Color.White.copy(alpha = 0.88f),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (primarySource.isNotBlank() || secondaryProvider.isNotBlank()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (primarySource.isNotBlank()) {
                    Text(
                        text = primarySource,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (secondaryProvider.isNotBlank()) {
                    Text(
                        text = secondaryProvider,
                        color = Color.White.copy(alpha = 0.58f),
                        fontSize = 13.sp,
                        fontStyle = FontStyle.Italic,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (activeChapterTitle.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = activeChapterTitle,
                color = Color.White.copy(alpha = 0.90f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val SeekThumbWidthPx = 240
private const val SeekThumbHeightPx = 135
internal const val SeekThumbBucketMs = 5_000L
internal const val SeekThumbCacheMaxEntries = 24

internal class SeekThumbnailFrame(
    val bitmap: Bitmap,
    val image: ImageBitmap,
) {
    fun close() {
        runCatching {
            if (!bitmap.isClosed) bitmap.close()
        }
    }
}

internal class SeekThumbnailCache<T>(
    private val maxEntries: Int = SeekThumbCacheMaxEntries,
    val bucketMs: Long = SeekThumbBucketMs,
    private val onEvict: (T) -> Unit = {},
) {
    private val map = LinkedHashMap<Long, T>(maxEntries + 8, 0.75f, true)

    fun quantize(positionMs: Long): Long =
        (positionMs.coerceAtLeast(0L) / bucketMs) * bucketMs

    @Synchronized
    fun get(bucketKeyMs: Long): T? = map[bucketKeyMs]

    @Synchronized
    fun put(bucketKeyMs: Long, value: T) {
        val previous = map.put(bucketKeyMs, value)
        if (previous != null && previous !== value) {
            onEvict(previous)
        }
        while (map.size > maxEntries) {
            val eldestKey = map.entries.firstOrNull()?.key ?: break
            val removed = map.remove(eldestKey)
            if (removed != null) {
                onEvict(removed)
            }
        }
    }

    @Synchronized
    fun clear() {
        val values = map.values.toList()
        map.clear()
        values.forEach(onEvict)
    }

    @Synchronized
    fun size(): Int = map.size
}

private suspend fun fetchSeekPreviewThumbnailFrame(
    controller: NativePlayerController,
    positionMs: Long,
): SeekThumbnailFrame? = withContext(Dispatchers.IO) {
    if (controller.isReleasing || positionMs < 0L) return@withContext null
    val bitmap = Bitmap()
    val info = ImageInfo(
        ColorInfo(ColorType.BGRA_8888, ColorAlphaType.OPAQUE, ColorSpace.sRGB),
        SeekThumbWidthPx,
        SeekThumbHeightPx,
    )
    if (!bitmap.allocPixels(info)) {
        bitmap.close()
        return@withContext null
    }
    val addr = bitmap.peekPixels()?.addr ?: 0L
    if (addr == 0L) {
        bitmap.close()
        return@withContext null
    }
    val ok = controller.renderSeekThumbnail(
        positionMs = positionMs,
        width = SeekThumbWidthPx,
        height = SeekThumbHeightPx,
        dstAddress = addr,
    )
    if (!ok || bitmap.isClosed) {
        bitmap.close()
        return@withContext null
    }
    bitmap.notifyPixelsChanged()
    SeekThumbnailFrame(bitmap = bitmap, image = bitmap.asComposeImageBitmap())
}

@Composable
private fun SegmentedChapterSeekBar(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    chapters: List<PlayerControlChapter>,
    accentColors: List<String>,
    adaptiveFillColors: List<Color>? = null,
    thumbGlowColor: Color = Color.White.copy(alpha = 0.36f),
    fillFallback: Color,
    trackColor: Color,
    bufferColor: Color,
    sourceKey: String = "",
    requestThumbnail: (suspend (Long) -> SeekThumbnailFrame?)? = null,
    compactPip: Boolean = false,
    onHoverOverlapsMetadataChange: (Boolean) -> Unit = {},
    onScrubStartOrMove: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val playedFraction = (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    val bufferedFraction = (bufferedMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    val resolvedAccentHead = remember(adaptiveFillColors, accentColors, fillFallback) {
        adaptiveFillColors?.firstOrNull()
            ?: accentColors.lastOrNull()?.let { parsePlayerCssColor(it, fillFallback) }
            ?: fillFallback
    }
    val progressBrush = remember(adaptiveFillColors, accentColors, fillFallback) {
        if (!adaptiveFillColors.isNullOrEmpty()) {
            if (adaptiveFillColors.size >= 2) {
                Brush.horizontalGradient(adaptiveFillColors)
            } else {
                Brush.horizontalGradient(listOf(adaptiveFillColors.first(), adaptiveFillColors.first()))
            }
        } else {
            val parsed = accentColors.map { parsePlayerCssColor(it, fillFallback) }
            if (parsed.size >= 2) {
                Brush.horizontalGradient(parsed)
            } else {
                Brush.horizontalGradient(listOf(fillFallback, fillFallback))
            }
        }
    }

    var widthPx by remember { mutableFloatStateOf(1f) }
    var hoverX by remember { mutableFloatStateOf(-1f) }
    var isDragging by remember { mutableStateOf(false) }
    var lastTooltipHoverX by remember { mutableFloatStateOf(0f) }
    var tooltipWidthPx by remember { mutableFloatStateOf(0f) }
    if (hoverX >= 0f) lastTooltipHoverX = hoverX

    val isExpanded = hoverX >= 0f || isDragging
    val barHeight by animateDpAsState(
        targetValue = when {
            compactPip && isExpanded -> 5.dp
            compactPip -> 3.dp
            isExpanded -> 7.dp
            else -> 4.dp
        },
        animationSpec = spring(
            dampingRatio = 0.78f,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "seekbarHeight",
    )
    val thumbProgress by animateFloatAsState(
        targetValue = when {
            isDragging -> 1.18f
            hoverX >= 0f -> 1f
            else -> 0f
        },
        animationSpec = spring(
            dampingRatio = 0.72f,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "seekbarThumbScale",
    )

    val currentRequestThumbnail by rememberUpdatedState(requestThumbnail)
    val hasThumbRequester = requestThumbnail != null

    val thumbCache = remember(sourceKey) {
        SeekThumbnailCache<SeekThumbnailFrame>(onEvict = { it.close() })
    }
    var hoveredThumb by remember(sourceKey) { mutableStateOf<SeekThumbnailFrame?>(null) }
    DisposableEffect(sourceKey, thumbCache) {
        onDispose {
            hoveredThumb = null
            thumbCache.clear()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            onHoverOverlapsMetadataChange(false)
        }
    }

    fun xToMs(x: Float): Long =
        ((x / widthPx.coerceAtLeast(1f)).coerceIn(0f, 1f) * safeDuration).roundToLong()

    val showTooltip = (hoverX >= 0f || isDragging) && durationMs > 0L
    val activeCursorX = if (isDragging) (playedFraction * widthPx) else lastTooltipHoverX
    val hoverMs = if (isDragging) positionMs else xToMs(lastTooltipHoverX)
    val bucketMs = thumbCache.quantize(hoverMs)

    val targetTooltipTranslationX = (activeCursorX - tooltipWidthPx * 0.5f)
        .coerceIn(0f, (widthPx - tooltipWidthPx).coerceAtLeast(0f))
    val smoothTooltipX by animateFloatAsState(
        targetValue = targetTooltipTranslationX,
        animationSpec = spring(
            dampingRatio = 0.88f,
            stiffness = Spring.StiffnessMedium,
        ),
        label = "seekTooltipX",
    )

    LaunchedEffect(sourceKey, showTooltip, bucketMs, hasThumbRequester) {
        if (!showTooltip || !hasThumbRequester) {
            if (!showTooltip) hoveredThumb = null
            return@LaunchedEffect
        }
        val cached = thumbCache.get(bucketMs)
        if (cached != null && !cached.bitmap.isClosed) {
            hoveredThumb = cached
            return@LaunchedEffect
        }
        delay(140L)
        val fetched = currentRequestThumbnail?.invoke(bucketMs)
        if (fetched != null && !fetched.bitmap.isClosed) {
            thumbCache.put(bucketMs, fetched)
            hoveredThumb = fetched
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compactPip) 16.dp else 24.dp),
    ) {
        // Zero-footprint floating hover thumbnail + chapter preview card tracking cursor purely via graphicsLayer
        val tooltipDensity = LocalDensity.current
        val activeThumb = hoveredThumb?.takeIf { !it.bitmap.isClosed }
        val overlapsMetadata = showTooltip && activeCursorX < with(tooltipDensity) { 440.dp.toPx() }
        LaunchedEffect(overlapsMetadata) {
            onHoverOverlapsMetadataChange(overlapsMetadata)
        }
        AnimatedVisibility(
            visible = showTooltip,
            enter = fadeIn(tween(140, easing = PlayerEaseOut)) +
                scaleIn(
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium),
                    initialScale = 0.94f,
                ),
            exit = fadeOut(tween(110, easing = PlayerEaseIn)) +
                scaleOut(tween(110, easing = PlayerEaseIn), targetScale = 0.96f),
            modifier = Modifier
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(
                        constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity),
                    )
                    layout(0, 0) {
                        val y = -placeable.height - 12.dp.roundToPx()
                        placeable.place(0, y)
                    }
                }
                .onSizeChanged { tooltipWidthPx = it.width.toFloat() }
                .graphicsLayer {
                    translationX = smoothTooltipX
                },
        ) {
            val hoverChapter = chapters.lastOrNull { it.startMs <= hoverMs }?.title.orEmpty()
            val timeLabel = formatClockDuration(hoverMs)
            val cardShape = RoundedCornerShape(10.dp)
            if (activeThumb != null) {
                Column(
                    modifier = Modifier
                        .width(212.dp)
                        .clip(cardShape)
                        .background(Color(0xEA0C0E12))
                        .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)), cardShape)
                        .padding(5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        bitmap = activeThumb.image,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(202.dp)
                            .height(114.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color.Black),
                    )
                    Spacer(Modifier.height(5.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = timeLabel,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                        )
                        if (hoverChapter.isNotBlank()) {
                            Text(
                                text = " · $hoverChapter",
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            } else {
                val pillShape = RoundedCornerShape(6.dp)
                Row(
                    modifier = Modifier
                        .clip(pillShape)
                        .background(Color(0xDE0C0E12))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = timeLabel,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                    if (hoverChapter.isNotBlank()) {
                        Text(
                            text = " · $hoverChapter",
                            color = Color.White.copy(alpha = 0.78f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compactPip) 16.dp else 24.dp)
                .pointerHoverIcon(PointerIcon.Hand)
                .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(safeDuration) {
                    detectTapGestures { offset ->
                        val target = xToMs(offset.x)
                        onScrubStartOrMove(target)
                        onScrubCommit(target)
                    }
                }
                .pointerInput(safeDuration) {
                    var lastDragMs = 0L
                    detectDragGestures(
                        onDragStart = { start ->
                            isDragging = true
                            lastDragMs = xToMs(start.x)
                            onScrubStartOrMove(lastDragMs)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            lastDragMs = xToMs(change.position.x)
                            onScrubStartOrMove(lastDragMs)
                        },
                        onDragEnd = {
                            isDragging = false
                            onScrubCommit(lastDragMs)
                        },
                        onDragCancel = {
                            isDragging = false
                            onScrubCommit(lastDragMs)
                        },
                    )
                }
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val ev = awaitPointerEvent()
                            when (ev.type) {
                                PointerEventType.Move, PointerEventType.Enter -> {
                                    hoverX = ev.changes.firstOrNull()?.position?.x ?: -1f
                                }
                                PointerEventType.Exit -> hoverX = -1f
                                else -> Unit
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(),
            ) {
                val trackH = barHeight.toPx()
                val cy = size.height * 0.5f
                val top = cy - trackH * 0.5f
                val radius = CornerRadius(trackH * 0.5f, trackH * 0.5f)

                // Base track
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(0f, top),
                    size = Size(size.width, trackH),
                    cornerRadius = radius,
                )

                // Buffered segment
                if (bufferedFraction > 0f) {
                    drawRoundRect(
                        color = bufferColor,
                        topLeft = Offset(0f, top),
                        size = Size((size.width * bufferedFraction).coerceAtLeast(trackH), trackH),
                        cornerRadius = radius,
                    )
                }

                // Subtle hover preview ghost fill
                if (hoverX >= 0f && !isDragging) {
                    val hoverFrac = (hoverX / size.width.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    if (hoverFrac > playedFraction) {
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.22f),
                            topLeft = Offset(0f, top),
                            size = Size(size.width * hoverFrac, trackH),
                            cornerRadius = radius,
                        )
                    }
                }

                // Played progress fill
                val playedW = size.width * playedFraction
                if (playedFraction > 0.0005f) {
                    drawRoundRect(
                        brush = progressBrush,
                        topLeft = Offset(0f, top),
                        size = Size(playedW.coerceAtLeast(trackH * 0.5f), trackH),
                        cornerRadius = radius,
                    )
                }

                // Subtle chapter tick notches
                if (durationMs > 0L && chapters.size > 1) {
                    val notchW = 1.5.dp.toPx()
                    chapters.forEach { chapter ->
                        if (chapter.startMs > 0L && chapter.startMs < safeDuration) {
                            val cx = (chapter.startMs.toFloat() / safeDuration) * size.width
                            drawRect(
                                color = Color.Black.copy(alpha = 0.68f),
                                topLeft = Offset((cx - notchW * 0.5f).coerceIn(0f, size.width - notchW), top),
                                size = Size(notchW, trackH),
                            )
                            if (isExpanded) {
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.52f),
                                    radius = 1.25.dp.toPx(),
                                    center = Offset(cx.coerceIn(2f, size.width - 2f), top - 2.dp.toPx()),
                                )
                            }
                        }
                    }
                }

                // Glowing accent scrubber thumb on hover / scrub
                if (thumbProgress > 0.01f && durationMs > 0L) {
                    val thumbCenterX = playedW.coerceIn(6.dp.toPx(), (size.width - 6.dp.toPx()).coerceAtLeast(6.dp.toPx()))
                    val outerHaloR = 12.dp.toPx() * thumbProgress
                    val innerR = 6.dp.toPx() * thumbProgress.coerceAtMost(1.12f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.0f to thumbGlowColor.copy(alpha = (0.58f * thumbProgress).coerceIn(0f, 0.72f)),
                            0.55f to resolvedAccentHead.copy(alpha = (0.28f * thumbProgress).coerceIn(0f, 0.36f)),
                            1.0f to Color.Transparent,
                            center = Offset(thumbCenterX, cy),
                            radius = outerHaloR.coerceAtLeast(1f),
                        ),
                        radius = outerHaloR,
                        center = Offset(thumbCenterX, cy),
                    )
                    drawCircle(
                        color = resolvedAccentHead.copy(alpha = 0.90f),
                        radius = innerR + 1.25.dp.toPx(),
                        center = Offset(thumbCenterX, cy),
                    )
                    drawCircle(
                        color = Color.White,
                        radius = innerR,
                        center = Offset(thumbCenterX, cy),
                    )
                }
            }
        }
    }
}

@Composable
private fun BoostVolumeSlider(
    level: Float,
    accentColor: Color,
    width: Dp,
    showTooltip: Boolean = true,
    onChanging: (Float) -> Unit,
    onCommitted: (Float) -> Unit,
) {
    val spec = resolveVolumeHudSpec(level)
    var widthPx by remember { mutableFloatStateOf(1f) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val latestOnChanging = rememberUpdatedState(onChanging)
    val latestOnCommitted = rememberUpdatedState(onCommitted)
    val latestLevel = rememberUpdatedState(level)

    val trackHeight by animateDpAsState(
        targetValue = if (hovered || dragging) 7.dp else 5.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "volumeTrackHeight",
    )
    val animatedFraction by animateFloatAsState(
        targetValue = spec.totalFillFraction,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMedium),
        label = "volumeSliderFill",
    )
    val displayedFraction = if (dragging) spec.totalFillFraction else animatedFraction

    fun xToLevel(x: Float): Float =
        ((x / widthPx.coerceAtLeast(1f)).coerceIn(0f, 1f) * 2f)

    Box(
        modifier = Modifier.zIndex(if (hovered || dragging) 10f else 0f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(width)
                .height(26.dp)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val next = xToLevel(offset.x)
                        latestOnChanging.value(next)
                        latestOnCommitted.value(next)
                    }
                }
                .pointerInput(Unit) {
                    var lastLevel = latestLevel.value
                    detectDragGestures(
                        onDragStart = { start ->
                            dragging = true
                            lastLevel = xToLevel(start.x)
                            latestOnChanging.value(lastLevel)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            lastLevel = xToLevel(change.position.x)
                            latestOnChanging.value(lastLevel)
                        },
                        onDragEnd = {
                            dragging = false
                            latestOnCommitted.value(lastLevel)
                        },
                        onDragCancel = {
                            dragging = false
                            latestOnCommitted.value(lastLevel)
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.36f))
                    .background(Color.White.copy(alpha = 0.20f)),
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val fillW = (size.width * displayedFraction).coerceIn(0f, size.width)
                    if (fillW > 0.5f) {
                        val corner = CornerRadius(size.height * 0.5f, size.height * 0.5f)
                        if (displayedFraction <= 0.502f) {
                            drawRoundRect(
                                color = VolumeNormalWhite,
                                topLeft = Offset.Zero,
                                size = Size(fillW, size.height),
                                cornerRadius = corner,
                            )
                        } else {
                            drawRoundRect(
                                brush = Brush.horizontalGradient(
                                    colorStops = arrayOf(
                                        0.00f to VolumeNormalWhite,
                                        0.50f to VolumeNormalWhite,
                                        0.66f to VolumeBoostYellow,
                                        0.84f to VolumeBoostOrange,
                                        1.00f to VolumeBoostRed,
                                    ),
                                    startX = 0f,
                                    endX = size.width,
                                ),
                                topLeft = Offset.Zero,
                                size = Size(fillW, size.height),
                                cornerRadius = corner,
                            )
                        }
                    }

                    // Subtle 100% unity mark at midpoint so normal vs boost range is effortless to feel
                    val midX = size.width * 0.5f
                    val tickColor = if (displayedFraction > 0.505f) {
                        Color.Black.copy(alpha = 0.24f)
                    } else {
                        Color.White.copy(alpha = 0.30f)
                    }
                    drawLine(
                        color = tickColor,
                        start = Offset(midX, size.height * 0.16f),
                        end = Offset(midX, size.height * 0.84f),
                        strokeWidth = 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
        PlayerHoverTooltip(
            visible = showTooltip && (hovered || dragging),
            text = spec.label,
            placeAbove = true,
            anchorHalfWidth = width / 2,
            anchorHalfHeight = 13.dp,
            gap = 6.dp,
            horizontalAlign = PlayerTooltipAlign.Center,
        )
    }
}

@Composable
private fun PlayerHoverTooltip(
    visible: Boolean,
    text: String,
    placeAbove: Boolean = true,
    anchorHalfWidth: Dp = 19.dp,
    anchorHalfHeight: Dp = 19.dp,
    gap: Dp = 5.dp,
    horizontalAlign: PlayerTooltipAlign = PlayerTooltipAlign.Center,
) {
    if (text.isBlank()) return
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(110, easing = PlayerEaseOut)) +
            scaleIn(tween(110, easing = PlayerEaseOut), initialScale = 0.96f),
        exit = fadeOut(tween(80, easing = PlayerEaseIn)),
        modifier = Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(
                constraints.copy(minWidth = 0, minHeight = 0, maxWidth = Constraints.Infinity, maxHeight = Constraints.Infinity),
            )
            layout(0, 0) {
                val offset = computePlayerTooltipOffsetPx(
                    tooltipWidthPx = placeable.width,
                    tooltipHeightPx = placeable.height,
                    anchorHalfWidthPx = anchorHalfWidth.roundToPx(),
                    anchorHalfHeightPx = anchorHalfHeight.roundToPx(),
                    gapPx = gap.roundToPx(),
                    placeAbove = placeAbove,
                    horizontalAlign = horizontalAlign,
                )
                placeable.place(offset.x, offset.y)
            }
        },
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xD90B0C10))
                .padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text(
                text = text,
                color = Color.White.copy(alpha = 0.94f),
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CenterPlaybackPulseHud(
    visible: Boolean,
    token: Long,
    isPlaying: Boolean,
    accentColor: Color,
    glowColor: Color,
    modifier: Modifier = Modifier,
) {
    val pulse = remember { Animatable(0f) }
    LaunchedEffect(token) {
        if (token > 0L) {
            pulse.snapTo(0f)
            pulse.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = PlayerEaseOut),
            )
        }
    }
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(95, easing = PlayerEaseOut)) +
            scaleIn(
                animationSpec = spring(dampingRatio = 0.74f, stiffness = Spring.StiffnessMedium),
                initialScale = 0.78f,
            ),
        exit = fadeOut(tween(180, easing = PlayerEaseIn)) +
            scaleOut(tween(180, easing = PlayerEaseIn), targetScale = 1.12f),
        modifier = modifier,
    ) {
        val p = pulse.value
        val iconPop = 0.90f + 0.10f * (1f - abs(p - 0.25f).coerceAtMost(0.25f) / 0.25f)
        val icon = if (isPlaying) DesktopPlayerIcons.Play else DesktopPlayerIcons.Pause
        Box(
            modifier = Modifier
                .size(56.dp)
                .graphicsLayer {
                    scaleX = iconPop
                    scaleY = iconPop
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.Black.copy(alpha = 0.42f),
                modifier = Modifier
                    .size(46.dp)
                    .graphicsLayer { translationY = 2.dp.toPx() },
            )
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.96f),
                modifier = Modifier.size(46.dp),
            )
        }
    }
}

@Composable
private fun DirectionalSeekChevronHud(
    visible: Boolean,
    token: Long,
    accumulatedDeltaMs: Long,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val isBackward = accumulatedDeltaMs < 0L
    val seconds = (abs(accumulatedDeltaMs) / 1000L).coerceAtLeast(1L)
    val signedLabel = if (isBackward) "-${seconds}s" else "+${seconds}s"
    val ripple = remember { Animatable(0f) }
    LaunchedEffect(token) {
        if (token > 0L) {
            ripple.snapTo(0f)
            ripple.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = PlayerEaseOut),
            )
        }
    }
    val alignment = if (isBackward) Alignment.CenterStart else Alignment.CenterEnd
    BoxWithConstraints(modifier = modifier) {
        val horizontalInset = (maxWidth * 0.14f).coerceIn(22.dp, 128.dp)
        val compact = maxWidth < 460.dp
        AnimatedVisibility(
            visible = visible && accumulatedDeltaMs != 0L,
            enter = fadeIn(tween(95, easing = PlayerEaseOut)) +
                scaleIn(
                    animationSpec = spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMedium),
                    initialScale = 0.86f,
                ),
            exit = fadeOut(tween(180, easing = PlayerEaseIn)) +
                scaleOut(tween(180, easing = PlayerEaseIn), targetScale = 0.94f),
            modifier = Modifier
                .align(alignment)
                .padding(horizontal = horizontalInset),
        ) {
            val r = ripple.value
            val nudgePx = (1f - r) * (if (isBackward) -8f else 8f)
            val popScale = 1f + 0.045f * (1f - r)
            Column(
                modifier = Modifier.graphicsLayer {
                    translationX = nudgePx
                    scaleX = popScale
                    scaleY = popScale
                },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
            ) {
                val chevronPath = remember { Path() }
                Canvas(
                    modifier = Modifier.size(
                        width = if (compact) 42.dp else 56.dp,
                        height = if (compact) 16.dp else 20.dp,
                    ),
                ) {
                    val chevronCount = 3
                    val spacing = size.width / (chevronCount + 1)
                    val cy = size.height * 0.5f
                    val halfH = size.height * 0.36f
                    val armW = (if (compact) 5.2.dp else 6.8.dp).toPx()
                    val strokeWidth = (if (compact) 2.2.dp else 2.6.dp).toPx()
                    val stroke = Stroke(
                        width = strokeWidth,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    )
                    val shadowOffset = 1.5.dp.toPx()
                    for (i in 0 until chevronCount) {
                        val orderIndex = if (isBackward) (chevronCount - 1 - i) else i
                        val phase = ((r * 1.45f) - orderIndex * 0.22f).coerceIn(0f, 1f)
                        val alpha = (0.30f + 0.70f * kotlin.math.sin(phase * Math.PI).toFloat()).coerceIn(0.26f, 1f)
                        val cx = spacing * (i + 1)
                        chevronPath.reset()
                        if (isBackward) {
                            chevronPath.moveTo(cx + armW * 0.5f, cy - halfH + shadowOffset)
                            chevronPath.lineTo(cx - armW * 0.5f, cy + shadowOffset)
                            chevronPath.lineTo(cx + armW * 0.5f, cy + halfH + shadowOffset)
                        } else {
                            chevronPath.moveTo(cx - armW * 0.5f, cy - halfH + shadowOffset)
                            chevronPath.lineTo(cx + armW * 0.5f, cy + shadowOffset)
                            chevronPath.lineTo(cx - armW * 0.5f, cy + halfH + shadowOffset)
                        }
                        drawPath(
                            path = chevronPath,
                            color = Color.Black.copy(alpha = 0.42f * alpha),
                            style = stroke,
                        )
                        chevronPath.reset()
                        if (isBackward) {
                            chevronPath.moveTo(cx + armW * 0.5f, cy - halfH)
                            chevronPath.lineTo(cx - armW * 0.5f, cy)
                            chevronPath.lineTo(cx + armW * 0.5f, cy + halfH)
                        } else {
                            chevronPath.moveTo(cx - armW * 0.5f, cy - halfH)
                            chevronPath.lineTo(cx + armW * 0.5f, cy)
                            chevronPath.lineTo(cx - armW * 0.5f, cy + halfH)
                        }
                        drawPath(
                            path = chevronPath,
                            color = Color.White.copy(alpha = alpha),
                            style = stroke,
                        )
                    }
                }
                Text(
                    text = signedLabel,
                    color = Color.White.copy(alpha = 0.96f),
                    fontSize = if (compact) 13.sp else 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(
                        fontFeatureSettings = "tnum",
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.65f),
                            offset = Offset(0f, 1.5f),
                            blurRadius = 8f,
                        ),
                    ),
                )
            }
        }
    }
}

@Composable
private fun AnimatedVolumeHudPill(
    visible: Boolean,
    volumeLevel: Float,
    isInPip: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val spec = resolveVolumeHudSpec(volumeLevel)
    val animFill by animateFloatAsState(
        targetValue = spec.totalFillFraction,
        animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMedium),
        label = "verticalVolumeFill",
    )
    val labelTint by animateColorAsState(
        targetValue = resolveVolumeFillColor(volumeLevel),
        animationSpec = tween(160, easing = PlayerEaseOut),
        label = "verticalVolumeLabelColor",
    )
    val hudProgress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (visible) 150 else 190,
            easing = if (visible) PlayerEaseOut else PlayerEaseIn,
        ),
        label = "verticalVolumeHudAlpha",
    )
    if (hudProgress <= 0.005f) return

    val pillWidth = if (isInPip) 5.dp else 7.dp
    val pillHeight = if (isInPip) 72.dp else 104.dp

    Column(
        modifier = modifier.graphicsLayer {
            alpha = hudProgress
            val s = 0.92f + 0.08f * hudProgress
            scaleX = s
            scaleY = s
            translationX = (1f - hudProgress) * 8.dp.toPx()
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .width(pillWidth)
                .height(pillHeight)
                .clip(RoundedCornerShape(999.dp))
                .background(Color.Black.copy(alpha = 0.40f))
                .background(Color.White.copy(alpha = 0.18f)),
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val fillH = (size.height * animFill).coerceIn(0f, size.height)
                if (fillH > 0.5f) {
                    val corner = CornerRadius(size.width * 0.5f, size.width * 0.5f)
                    if (animFill <= 0.502f) {
                        drawRoundRect(
                            color = VolumeNormalWhite,
                            topLeft = Offset(0f, size.height - fillH),
                            size = Size(size.width, fillH),
                            cornerRadius = corner,
                        )
                    } else {
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.00f to VolumeBoostRed,
                                    0.16f to VolumeBoostOrange,
                                    0.34f to VolumeBoostYellow,
                                    0.50f to VolumeNormalWhite,
                                    1.00f to VolumeNormalWhite,
                                ),
                                startY = 0f,
                                endY = size.height,
                            ),
                            topLeft = Offset(0f, size.height - fillH),
                            size = Size(size.width, fillH),
                            cornerRadius = corner,
                        )
                    }
                }
                // Subtle 100% unity mark at midpoint
                val midY = size.height * 0.5f
                val tickColor = if (animFill > 0.505f) {
                    Color.Black.copy(alpha = 0.24f)
                } else {
                    Color.White.copy(alpha = 0.28f)
                }
                drawLine(
                    color = tickColor,
                    start = Offset(size.width * 0.18f, midY),
                    end = Offset(size.width * 0.82f, midY),
                    strokeWidth = 1.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
        if (spec.isBoosted) {
            Text(
                text = "${spec.percent}%",
                color = labelTint,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(
                    fontFeatureSettings = "tnum",
                    shadow = Shadow(Color.Black.copy(alpha = 0.8f), Offset(0f, 1f), 6f),
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PipMinimalCircleButton(
    icon: ImageVector,
    contentDescription: String,
    size: Dp = 30.dp,
    iconSize: Dp = 15.dp,
    bgAlpha: Float = 0.0f,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.90f
            hovered -> 1.08f
            else -> 1f
        },
        animationSpec = PlayerSpringMicro,
        label = "pipBtnScale",
    )
    val bgColor by animateColorAsState(
        targetValue = when {
            hovered -> Color.White.copy(alpha = 0.18f)
            bgAlpha > 0.01f -> Color.Black.copy(alpha = bgAlpha)
            else -> Color.Transparent
        },
        animationSpec = tween(140, easing = PlayerEaseOut),
        label = "pipBtnBgColor",
    )
    Box(
        modifier = Modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(bgColor)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.Black.copy(alpha = 0.45f),
            modifier = Modifier
                .size(iconSize)
                .graphicsLayer { translationY = 1.dp.toPx() },
        )
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun OverlayCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    hoverColor: Color,
    tooltipText: String = "",
    tooltipAlign: PlayerTooltipAlign = PlayerTooltipAlign.Center,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.90f
            hovered -> 1.09f
            else -> 1f
        },
        animationSpec = PlayerSpringMicro,
    )
    val bgColor by animateColorAsState(
        targetValue = if (hovered) Color.White.copy(alpha = 0.14f) else Color.Transparent,
        animationSpec = tween(150, easing = PlayerEaseOut),
    )
    Box(
        modifier = Modifier.zIndex(if (hovered) 10f else 0f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(CircleShape)
                .background(bgColor)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.Black.copy(alpha = 0.45f),
                modifier = Modifier
                    .size(21.dp)
                    .graphicsLayer { translationY = 1.dp.toPx() },
            )
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = Color.White.copy(alpha = if (hovered) 1f else 0.92f),
                modifier = Modifier.size(21.dp),
            )
        }
        PlayerHoverTooltip(
            visible = hovered && tooltipText.isNotBlank(),
            text = tooltipText,
            placeAbove = false,
            anchorHalfWidth = 19.dp,
            anchorHalfHeight = 19.dp,
            gap = 6.dp,
            horizontalAlign = tooltipAlign,
        )
    }
}

@Composable
private fun BottomBarActionIcon(
    icon: ImageVector,
    label: String,
    hoverColor: Color,
    size: Dp = 38.dp,
    iconSize: Dp = 20.dp,
    iconTint: Color = Color.White,
    tooltipText: String = label,
    tooltipAlign: PlayerTooltipAlign = PlayerTooltipAlign.Center,
    showTooltip: Boolean = true,
    showActiveDot: Boolean = false,
    activeDotColor: Color = Color.White,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.90f
            hovered -> 1.09f
            else -> 1f
        },
        animationSpec = PlayerSpringMicro,
    )
    val bgColor by animateColorAsState(
        targetValue = if (hovered) Color.White.copy(alpha = 0.14f) else Color.Transparent,
        animationSpec = tween(150, easing = PlayerEaseOut),
    )
    val dotScale by animateFloatAsState(
        targetValue = if (showActiveDot) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "activeIndicatorDot",
    )
    Box(
        modifier = Modifier.zIndex(if (hovered) 10f else 0f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(CircleShape)
                .background(bgColor)
                .hoverable(interaction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = interaction, indication = null, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.Black.copy(alpha = 0.42f),
                modifier = Modifier
                    .size(iconSize)
                    .graphicsLayer { translationY = 1.dp.toPx() },
            )
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = iconTint,
                modifier = Modifier.size(iconSize),
            )
            if (dotScale > 0.02f) {
                Canvas(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 2.dp)
                        .size(10.dp)
                        .graphicsLayer {
                            scaleX = dotScale
                            scaleY = dotScale
                        },
                ) {
                    val canvasSize = this.size
                    val center = Offset(canvasSize.width * 0.5f, canvasSize.height * 0.5f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            0.0f to activeDotColor.copy(alpha = 0.55f),
                            1.0f to Color.Transparent,
                            center = center,
                            radius = canvasSize.minDimension * 0.5f,
                        ),
                        radius = canvasSize.minDimension * 0.5f,
                        center = center,
                    )
                    drawCircle(
                        color = activeDotColor,
                        radius = 2.1.dp.toPx(),
                        center = center,
                    )
                }
            }
        }
        PlayerHoverTooltip(
            visible = showTooltip && hovered && tooltipText.isNotBlank(),
            text = tooltipText,
            placeAbove = true,
            anchorHalfWidth = size / 2,
            anchorHalfHeight = size / 2,
            gap = 6.dp,
            horizontalAlign = tooltipAlign,
        )
    }
}

@Composable
private fun PauseMetadataView(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    positionMs: Long,
    durationMs: Long,
    playbackSpeed: Float,
    chromeVisible: Boolean,
    isInPip: Boolean,
    onLogoSamplesReady: (IntArray?) -> Unit = {},
) {
    var elapsedSinceRevealMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        var startNanos = 0L
        while (elapsedSinceRevealMs < 720L) {
            withFrameNanos { now ->
                if (startNanos == 0L) startNanos = now
                elapsedSinceRevealMs = ((now - startNanos) / 1_000_000L).coerceAtLeast(0L)
            }
        }
    }
    val nowEpochMs = rememberCurrentEpochMs(refreshIntervalMs = 15_000L)
    val endsAtLabel = remember(nowEpochMs, durationMs, positionMs, playbackSpeed) {
        if (durationMs > 0L) {
            formatEndsAtLabel(
                nowEpochMs = nowEpochMs,
                remainingMs = (durationMs - positionMs).coerceAtLeast(0L),
                playbackSpeed = playbackSpeed,
            )
        } else {
            null
        }
    }
    val bottomPadding by animateDpAsState(
        targetValue = when {
            isInPip -> 48.dp
            chromeVisible -> 172.dp
            else -> 92.dp
        },
        animationSpec = tween(240, easing = PlayerEaseOut),
        label = "pauseOverlayBottomPad",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.horizontalGradient(
                    0.0f to Color.Black.copy(alpha = 0.80f),
                    0.46f to Color.Black.copy(alpha = 0.36f),
                    1.0f to Color.Transparent,
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .widthIn(max = if (isInPip) 260.dp else 580.dp)
                .padding(
                    start = if (isInPip) 14.dp else 32.dp,
                    bottom = bottomPadding,
                    end = 24.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Stage 1: Watching label + Title logo / heading
            Column(
                modifier = Modifier.graphicsLayer {
                    val stagger = evaluatePauseOverlayStagger(elapsedSinceRevealMs)
                    alpha = stagger.titleLogoAlpha
                    translationY = stagger.titleLogoOffsetYDp.dp.toPx()
                },
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = state.pauseOverlayWatchingLabel,
                    color = Color.White.copy(alpha = 0.68f),
                    fontSize = if (isInPip) 11.sp else 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.5.sp,
                )
                val logoUrl = resolvePlayerTitleLogoUrl(state)
                if (!logoUrl.isNullOrBlank() && !isInPip) {
                    var pauseLogoError by remember(logoUrl) { mutableStateOf(false) }
                    if (!pauseLogoError) {
                        AsyncImage(
                            model = logoUrl,
                            contentDescription = state.title,
                            desktopImageScaling = NuvioDesktopImageScaling.Auto,
                            filterQuality = FilterQuality.High,
                            contentScale = ContentScale.Fit,
                            alignment = Alignment.CenterStart,
                            onSuccess = { success ->
                                onLogoSamplesReady(sampleArgbGridFromCoilImage(success.result.image, cols = 16, rows = 8))
                            },
                            onError = { pauseLogoError = true },
                            modifier = Modifier
                                .widthIn(max = 360.dp)
                                .heightIn(max = 104.dp),
                        )
                    } else if (state.title.isNotBlank()) {
                        Text(
                            text = state.title,
                            color = Color.White,
                            fontSize = 34.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (state.title.isNotBlank()) {
                    Text(
                        text = state.title,
                        color = Color.White,
                        fontSize = if (isInPip) 16.sp else 34.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Stage 2: Season/Episode info + clean inline "Ends at" typography + Episode Title
            val hasMetaRow = state.pauseOverlayEpisodeInfo.isNotBlank() ||
                state.pauseOverlayEpisodeTitle.isNotBlank() ||
                (!endsAtLabel.isNullOrBlank() && !isInPip)
            if (hasMetaRow) {
                Column(
                    modifier = Modifier.graphicsLayer {
                        val stagger = evaluatePauseOverlayStagger(elapsedSinceRevealMs)
                        alpha = stagger.metaRowAlpha
                        translationY = stagger.metaRowOffsetYDp.dp.toPx()
                    },
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (state.pauseOverlayEpisodeInfo.isNotBlank()) {
                            Text(
                                text = state.pauseOverlayEpisodeInfo,
                                color = Color.White.copy(alpha = 0.88f),
                                fontSize = if (isInPip) 11.sp else 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (!endsAtLabel.isNullOrBlank() && !isInPip) {
                            val prefix = if (state.pauseOverlayEpisodeInfo.isNotBlank()) "· " else ""
                            Text(
                                text = "$prefix$endsAtLabel",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }
                    if (state.pauseOverlayEpisodeTitle.isNotBlank()) {
                        Text(
                            text = state.pauseOverlayEpisodeTitle,
                            color = Color.White,
                            fontSize = if (isInPip) 12.sp else 17.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Stage 3: Description
            if (state.pauseOverlayDescription.isNotBlank() && !isInPip) {
                Text(
                    text = state.pauseOverlayDescription,
                    color = Color.White.copy(alpha = 0.74f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.graphicsLayer {
                        val stagger = evaluatePauseOverlayStagger(elapsedSinceRevealMs)
                        alpha = stagger.descriptionAlpha
                        translationY = stagger.descriptionOffsetYDp.dp.toPx()
                    },
                )
            }
        }
    }
}

internal data class SkipPromptVisualSpec(
    val canTrigger: Boolean,
    val label: String,
    val showCheckIcon: Boolean,
)

internal fun resolveSkipPromptVisualSpec(
    triggered: Boolean,
    promptLabel: String,
    skippedLabel: String = "Skipped",
): SkipPromptVisualSpec =
    if (triggered) {
        SkipPromptVisualSpec(
            canTrigger = false,
            label = skippedLabel,
            showCheckIcon = true,
        )
    } else {
        SkipPromptVisualSpec(
            canTrigger = true,
            label = promptLabel,
            showCheckIcon = false,
        )
    }

@Composable
private fun SkipPromptPill(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    positionMs: Long,
    isInPip: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val span = (state.skipPromptEndMs - state.skipPromptStartMs).coerceAtLeast(1L)
    val fraction = ((positionMs - state.skipPromptStartMs).toFloat() / span).coerceIn(0f, 1f)
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    var triggered by remember(state.skipPromptStartMs, state.skipPromptLabel) { mutableStateOf(false) }
    val clickFlash = remember(state.skipPromptStartMs, state.skipPromptLabel) { Animatable(0f) }

    LaunchedEffect(triggered) {
        if (triggered) {
            clickFlash.snapTo(1f)
            clickFlash.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = 320, easing = PlayerEaseOut),
            )
            delay(130L)
            triggered = false
        }
    }

    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.945f
            triggered -> 0.97f
            hovered -> 1.025f
            else -> 1f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "skip_prompt_scale",
    )
    val spec = resolveSkipPromptVisualSpec(triggered = triggered, promptLabel = state.skipPromptLabel)
    val flash = clickFlash.value
    val borderColor = when {
        flash > 0.05f || triggered -> theme.accent.copy(alpha = 0.55f + 0.30f * flash)
        pressed -> theme.accent.copy(alpha = 0.85f)
        hovered -> Color.White.copy(alpha = 0.34f)
        else -> Color.White.copy(alpha = 0.14f)
    }

    val pillShape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(pillShape)
            .background(Color(0xE0111318))
            .border(BorderStroke(1.dp, borderColor), pillShape)
            .hoverable(interactionSource)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(
                enabled = spec.canTrigger,
                interactionSource = interactionSource,
                indication = null,
            ) {
                triggered = true
                onClick()
            },
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (isInPip) 10.dp else 18.dp,
                vertical = if (isInPip) 7.dp else 12.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = if (spec.showCheckIcon) DesktopPlayerIcons.Check else DesktopPlayerIcons.SkipNext,
                contentDescription = null,
                tint = if (spec.showCheckIcon) theme.accent else Color.White,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = spec.label,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .background(Color.White.copy(alpha = 0.15f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction)
                    .background(if (triggered) theme.accent else Color.White),
            )
        }
    }
}

internal enum class NextEpisodeCardPhase {
    Idle,
    Starting,
}

internal data class NextEpisodeCardVisualSpec(
    val phase: NextEpisodeCardPhase,
    val canTriggerPlay: Boolean,
    val pillLabel: String,
    val showShimmerBar: Boolean,
    val showSpinner: Boolean,
)

internal fun resolveNextEpisodeCardVisualSpec(
    playable: Boolean,
    triggered: Boolean,
    actionLabel: String,
    startingLabel: String = "Starting…",
): NextEpisodeCardVisualSpec =
    if (triggered) {
        NextEpisodeCardVisualSpec(
            phase = NextEpisodeCardPhase.Starting,
            canTriggerPlay = false,
            pillLabel = startingLabel,
            showShimmerBar = true,
            showSpinner = true,
        )
    } else {
        NextEpisodeCardVisualSpec(
            phase = NextEpisodeCardPhase.Idle,
            canTriggerPlay = playable,
            pillLabel = actionLabel,
            showShimmerBar = false,
            showSpinner = false,
        )
    }

@Composable
private fun NextEpisodeFloatingCard(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    modifier: Modifier = Modifier,
    onPlay: () -> Unit,
    onDismiss: () -> Unit,
) {
    var triggered by remember(state.nextEpisodeTitle) { mutableStateOf(false) }
    var showCheckFlash by remember(state.nextEpisodeTitle) { mutableStateOf(false) }
    val borderPulse = remember(state.nextEpisodeTitle) { Animatable(0f) }

    LaunchedEffect(triggered) {
        if (triggered) {
            showCheckFlash = true
            borderPulse.snapTo(1f)
            launch {
                borderPulse.animateTo(
                    targetValue = 0.35f,
                    animationSpec = tween(durationMillis = 650, easing = PlayerEaseOut),
                )
            }
            delay(260L)
            showCheckFlash = false
        } else {
            showCheckFlash = false
            borderPulse.snapTo(0f)
        }
    }

    val visualSpec = resolveNextEpisodeCardVisualSpec(
        playable = state.nextEpisodePlayable,
        triggered = triggered,
        actionLabel = state.nextEpisodeActionLabel,
    )

    val cardInteraction = remember { MutableInteractionSource() }
    val cardPressed by cardInteraction.collectIsPressedAsState()
    val cardHovered by cardInteraction.collectIsHoveredAsState()

    val playInteraction = remember { MutableInteractionSource() }
    val playPressed by playInteraction.collectIsPressedAsState()
    val playHovered by playInteraction.collectIsHoveredAsState()

    val dismissInteraction = remember { MutableInteractionSource() }
    val dismissPressed by dismissInteraction.collectIsPressedAsState()
    val dismissHovered by dismissInteraction.collectIsHoveredAsState()

    val tactileSpring = remember {
        spring<Float>(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        )
    }

    val cardScale by animateFloatAsState(
        targetValue = when {
            cardPressed && !playPressed && !dismissPressed && visualSpec.canTriggerPlay -> 0.96f
            cardHovered && visualSpec.canTriggerPlay -> 1.012f
            else -> 1f
        },
        animationSpec = tactileSpring,
        label = "nextEpisodeCardScale",
    )
    val cardElevationShiftPx by animateFloatAsState(
        targetValue = when {
            cardPressed && !playPressed && !dismissPressed && visualSpec.canTriggerPlay -> 1.5f
            cardHovered && visualSpec.canTriggerPlay -> -2f
            else -> 0f
        },
        animationSpec = tactileSpring,
        label = "nextEpisodeCardLift",
    )
    val playPillScale by animateFloatAsState(
        targetValue = when {
            playPressed && visualSpec.canTriggerPlay -> 0.96f
            playHovered && visualSpec.canTriggerPlay -> 1.04f
            else -> 1f
        },
        animationSpec = tactileSpring,
        label = "nextEpisodePlayPillScale",
    )
    val dismissScale by animateFloatAsState(
        targetValue = when {
            dismissPressed -> 0.90f
            dismissHovered -> 1.08f
            else -> 1f
        },
        animationSpec = tactileSpring,
        label = "nextEpisodeDismissScale",
    )

    val triggerPlay: () -> Unit = {
        if (visualSpec.canTriggerPlay) {
            triggered = true
            onPlay()
        }
    }

    val luminousBorderColor = lerp(theme.accent, Color.White, 0.48f)
    val cardBorderColor by animateColorAsState(
        targetValue = when {
            triggered -> luminousBorderColor.copy(alpha = (0.45f + 0.55f * borderPulse.value).coerceIn(0f, 1f))
            cardHovered && visualSpec.canTriggerPlay -> Color.White.copy(alpha = 0.30f)
            else -> Color.White.copy(alpha = 0.14f)
        },
        animationSpec = tween(durationMillis = 180, easing = PlayerEaseOut),
        label = "nextEpisodeCardBorder",
    )
    val cardBgColor by animateColorAsState(
        targetValue = when {
            triggered -> lerp(Color(0xFF191919), theme.accent, 0.10f).copy(alpha = 0.94f)
            cardHovered && visualSpec.canTriggerPlay -> Color(0xFF202024).copy(alpha = 0.94f)
            else -> Color(0xFF191919).copy(alpha = 0.90f)
        },
        animationSpec = tween(durationMillis = 180, easing = PlayerEaseOut),
        label = "nextEpisodeCardBg",
    )
    val playPillBgColor by animateColorAsState(
        targetValue = when {
            triggered -> theme.accent.copy(alpha = 0.28f)
            playPressed && visualSpec.canTriggerPlay -> Color.White.copy(alpha = 0.24f)
            playHovered && visualSpec.canTriggerPlay -> Color.White.copy(alpha = 0.16f)
            else -> Color.White.copy(alpha = 0.08f)
        },
        animationSpec = tween(durationMillis = 150, easing = PlayerEaseOut),
        label = "nextEpisodePillBg",
    )
    val playPillBorderColor by animateColorAsState(
        targetValue = when {
            triggered -> luminousBorderColor.copy(alpha = 0.85f)
            playHovered && visualSpec.canTriggerPlay -> Color.White.copy(alpha = 0.52f)
            else -> Color.White.copy(alpha = 0.24f)
        },
        animationSpec = tween(durationMillis = 150, easing = PlayerEaseOut),
        label = "nextEpisodePillBorder",
    )
    val dismissBgColor by animateColorAsState(
        targetValue = when {
            dismissPressed -> Color.White.copy(alpha = 0.24f)
            dismissHovered -> Color.White.copy(alpha = 0.18f)
            else -> Color.White.copy(alpha = 0.08f)
        },
        animationSpec = tween(durationMillis = 140, easing = PlayerEaseOut),
        label = "nextEpisodeDismissBg",
    )
    val dismissBorderColor by animateColorAsState(
        targetValue = if (dismissHovered) Color.White.copy(alpha = 0.34f) else Color.Transparent,
        animationSpec = tween(durationMillis = 140, easing = PlayerEaseOut),
        label = "nextEpisodeDismissBorder",
    )

    val cardShape = RoundedCornerShape(18.dp)
    Surface(
        modifier = modifier
            .width(380.dp)
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
                translationY = cardElevationShiftPx
            }
            .hoverable(cardInteraction)
            .then(
                if (visualSpec.canTriggerPlay) {
                    Modifier.pointerHoverIcon(PointerIcon.Hand)
                } else {
                    Modifier
                },
            )
            .clickable(
                interactionSource = cardInteraction,
                indication = null,
                enabled = visualSpec.canTriggerPlay,
                onClick = triggerPlay,
            ),
        shape = cardShape,
        color = cardBgColor,
        border = BorderStroke(if (triggered) 1.35.dp else 1.dp, cardBorderColor),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.nextEpisodeThumbnail.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .width(108.dp)
                            .height(62.dp)
                            .clip(RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        AsyncImage(
                            model = state.nextEpisodeThumbnail,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.matchParentSize(),
                        )
                        if (state.nextEpisodeThumbnailBlurred) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(Color(0xD8101218)),
                            )
                        }
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(state.nextEpisodeHeaderLabel, color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp)
                    Text(
                        state.nextEpisodeTitle,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.nextEpisodeStatus.isNotBlank()) {
                        Text(
                            state.nextEpisodeStatus,
                            color = Color.White.copy(alpha = 0.74f),
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (state.nextEpisodePlayable || triggered) {
                        Row(
                            modifier = Modifier
                                .graphicsLayer {
                                    scaleX = playPillScale
                                    scaleY = playPillScale
                                }
                                .clip(RoundedCornerShape(999.dp))
                                .background(playPillBgColor)
                                .border(1.dp, playPillBorderColor, RoundedCornerShape(999.dp))
                                .hoverable(playInteraction)
                                .then(
                                    if (visualSpec.canTriggerPlay) {
                                        Modifier.pointerHoverIcon(PointerIcon.Hand)
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable(
                                    interactionSource = playInteraction,
                                    indication = null,
                                    enabled = visualSpec.canTriggerPlay,
                                    onClick = triggerPlay,
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            when {
                                triggered && showCheckFlash -> {
                                    Icon(
                                        DesktopPlayerIcons.Check,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                                visualSpec.showSpinner -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 1.75.dp,
                                        color = Color.White,
                                        trackColor = Color.White.copy(alpha = 0.22f),
                                    )
                                }
                                else -> {
                                    Icon(
                                        DesktopPlayerIcons.Play,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                            Text(
                                text = visualSpec.pillLabel,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (triggered) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .graphicsLayer {
                                scaleX = dismissScale
                                scaleY = dismissScale
                            }
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(dismissBgColor)
                            .border(1.dp, dismissBorderColor, CircleShape)
                            .hoverable(dismissInteraction)
                            .pointerHoverIcon(PointerIcon.Hand)
                            .clickable(
                                interactionSource = dismissInteraction,
                                indication = null,
                                onClick = onDismiss,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(DesktopPlayerIcons.Close, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                    }
                }
            }
            if (visualSpec.showShimmerBar) {
                NextEpisodeShimmerProgressBar(
                    accentColor = theme.accent,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(2.5.dp),
                )
            }
        }
    }
}

@Composable
private fun NextEpisodeShimmerProgressBar(
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "nextEpisodeShimmer")
    val progress by transition.animateFloat(
        initialValue = -0.45f,
        targetValue = 1.45f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "nextEpisodeShimmerSweep",
    )
    val luminousHighlight = remember(accentColor) { lerp(accentColor, Color.White, 0.55f) }
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        drawRect(color = accentColor.copy(alpha = 0.24f))
        val beamWidth = w * 0.45f
        val startX = progress * w - beamWidth * 0.5f
        val endX = startX + beamWidth
        drawRect(
            brush = Brush.horizontalGradient(
                colorStops = arrayOf(
                    0f to Color.Transparent,
                    0.35f to accentColor.copy(alpha = 0.85f),
                    0.5f to luminousHighlight,
                    0.65f to accentColor.copy(alpha = 0.85f),
                    1f to Color.Transparent,
                ),
                startX = startX,
                endX = endX,
            ),
        )
    }
}

private val OpeningZoomRevealEasing = CubicBezierEasing(0.20f, 0.0f, 0.12f, 1.0f)

@Composable
private fun OpeningOverlayRevealHost(
    visible: Boolean,
    videoFirstFrameReady: Boolean = true,
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    isFullscreen: Boolean,
    onRevealActiveChanged: (Boolean) -> Unit,
    onRevealFinished: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onBack: () -> Unit,
    onArtworkSamplesReady: (IntArray?) -> Unit = {},
    onLogoSamplesReady: (IntArray?) -> Unit = {},
) {
    var isMounted by remember { mutableStateOf(visible) }
    var isExiting by remember { mutableStateOf(false) }
    val enterAlpha = remember { Animatable(if (visible) 1f else 0f) }
    val revealProgressState = remember { mutableFloatStateOf(0f) }
    val displayProgressState = remember { mutableFloatStateOf(0f) }
    val shaderTimeState = remember { mutableFloatStateOf(0f) }
    val readyBeatProgressState = remember { mutableFloatStateOf(0f) }
    var firstFrameFallbackElapsed by remember { mutableStateOf(false) }
    val latestOpeningProgress = rememberUpdatedState(state.openingProgress)

    var cachedArtwork by remember { mutableStateOf(state.openingArtwork) }
    var cachedLogo by remember { mutableStateOf(state.openingLogo) }
    var cachedTitle by remember { mutableStateOf(state.openingTitle) }
    if (visible) {
        if (!state.openingArtwork.isNullOrBlank()) cachedArtwork = state.openingArtwork
        if (!state.openingLogo.isNullOrBlank()) cachedLogo = state.openingLogo
        if (state.openingTitle.isNotBlank()) cachedTitle = state.openingTitle
    }

    LaunchedEffect(visible, videoFirstFrameReady, isMounted) {
        if (visible || videoFirstFrameReady || !isMounted) {
            firstFrameFallbackElapsed = false
            return@LaunchedEffect
        }
        delay(2_500L)
        firstFrameFallbackElapsed = true
    }

    val curtainHeld = visible || (isMounted && !videoFirstFrameReady && !firstFrameFallbackElapsed)

    // Continuous native-refresh clock for the background SKSL eclipse shader (zero work when unmounted)
    LaunchedEffect(isMounted) {
        if (!isMounted) return@LaunchedEffect
        var prevNanos = 0L
        while (true) {
            withFrameNanos { nowNanos ->
                if (prevNanos != 0L && nowNanos > prevNanos) {
                    val deltaMs = (nowNanos - prevNanos) / 1_000_000f
                    shaderTimeState.floatValue = advanceOpeningShaderTimeSeconds(
                        currentTimeSeconds = shaderTimeState.floatValue,
                        frameDeltaMs = deltaMs,
                    )
                }
                prevNanos = nowNanos
            }
        }
    }

    // Smooth 120Hz progress glide while loading (zero recompositions on bar fill)
    LaunchedEffect(isMounted, isExiting, curtainHeld) {
        if (!isMounted || isExiting || !curtainHeld) return@LaunchedEffect
        var prevNanos = 0L
        while (true) {
            withFrameNanos { nowNanos ->
                if (prevNanos != 0L && nowNanos > prevNanos) {
                    val deltaMs = (nowNanos - prevNanos) / 1_000_000f
                    displayProgressState.floatValue = advanceOpeningLoadingProgress(
                        currentProgress = displayProgressState.floatValue,
                        externalProgress = latestOpeningProgress.value,
                        isReady = false,
                        deltaMs = deltaMs,
                    )
                }
                prevNanos = nowNanos
            }
        }
    }

    LaunchedEffect(curtainHeld) {
        if (curtainHeld) {
            if (!isMounted || isExiting) {
                displayProgressState.floatValue = 0f
            }
            isExiting = false
            readyBeatProgressState.floatValue = 0f
            isMounted = true
            onRevealActiveChanged(true)
            revealProgressState.floatValue = 0f
            if (enterAlpha.value < 1f) {
                enterAlpha.animateTo(1f, tween(durationMillis = 240, easing = PlayerEaseOut))
            }
        } else if (isMounted) {
            onRevealActiveChanged(true)
            enterAlpha.snapTo(1f)
            // 1. Glide slim progress bar smoothly to 100%
            var progPrevNanos = 0L
            while (displayProgressState.floatValue < 0.999f) {
                withFrameNanos { nowNanos ->
                    val deltaMs = if (progPrevNanos != 0L && nowNanos > progPrevNanos) {
                        (nowNanos - progPrevNanos) / 1_000_000f
                    } else {
                        16f
                    }
                    progPrevNanos = nowNanos
                    displayProgressState.floatValue = advanceOpeningLoadingProgress(
                        currentProgress = displayProgressState.floatValue,
                        externalProgress = 1f,
                        isReady = true,
                        deltaMs = deltaMs,
                    )
                }
            }
            displayProgressState.floatValue = 1f
            // 2. Brief 120ms settle ramp while video frame #1 settles underneath (no "Ready" pill)
            var readyElapsedMs = 0f
            var readyPrevNanos = 0L
            val readyDurationMs = 120f
            while (readyElapsedMs < readyDurationMs) {
                withFrameNanos { nowNanos ->
                    if (readyPrevNanos != 0L && nowNanos > readyPrevNanos) {
                        val deltaMs = (nowNanos - readyPrevNanos) / 1_000_000f
                        readyElapsedMs = advanceOpeningRevealClockMs(readyElapsedMs, deltaMs)
                    }
                    readyPrevNanos = nowNanos
                    readyBeatProgressState.floatValue = (readyElapsedMs / readyDurationMs).coerceIn(0f, 1f)
                }
            }
            readyBeatProgressState.floatValue = 1f
            // 3. Seamless organic liquid dissolve + logo fly-through reveal into live playback
            isExiting = true
            revealProgressState.floatValue = 0f
            repeat(2) { withFrameNanos { } }
            var elapsedMs = 0f
            var prevFrameNanos = 0L
            val durationMs = 1120f
            while (elapsedMs < durationMs) {
                withFrameNanos { nowNanos ->
                    if (prevFrameNanos != 0L && nowNanos > prevFrameNanos) {
                        val deltaMs = (nowNanos - prevFrameNanos) / 1_000_000f
                        elapsedMs = advanceOpeningRevealClockMs(elapsedMs, deltaMs)
                    }
                    prevFrameNanos = nowNanos
                    val fraction = (elapsedMs / durationMs).coerceIn(0f, 1f)
                    revealProgressState.floatValue = OpeningZoomRevealEasing.transform(fraction)
                }
            }
            revealProgressState.floatValue = 1f
            withFrameNanos { }
            isMounted = false
            isExiting = false
            readyBeatProgressState.floatValue = 0f
            onRevealActiveChanged(false)
            onRevealFinished()
        } else {
            onRevealActiveChanged(false)
        }
    }

    if (!isMounted) return

    OpeningOverlayView(
        state = state.copy(
            openingArtwork = cachedArtwork,
            openingLogo = cachedLogo,
            openingTitle = cachedTitle,
        ),
        theme = theme,
        isFullscreen = isFullscreen,
        isExiting = isExiting,
        displayProgress = { displayProgressState.floatValue },
        readyBeatProgress = { readyBeatProgressState.floatValue },
        revealProgress = { revealProgressState.floatValue },
        shaderTime = { shaderTimeState.floatValue },
        enterAlpha = { enterAlpha.value },
        onToggleFullscreen = onToggleFullscreen,
        onBack = onBack,
        onArtworkSamplesReady = onArtworkSamplesReady,
        onLogoSamplesReady = onLogoSamplesReady,
    )
}

@Composable
private fun OpeningOverlayView(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    isFullscreen: Boolean,
    isExiting: Boolean,
    displayProgress: () -> Float,
    readyBeatProgress: () -> Float,
    revealProgress: () -> Float,
    shaderTime: () -> Float,
    enterAlpha: () -> Float,
    onToggleFullscreen: () -> Unit,
    onBack: () -> Unit,
    onArtworkSamplesReady: (IntArray?) -> Unit = {},
    onLogoSamplesReady: (IntArray?) -> Unit = {},
) {
    val eclipseRenderer = remember { OpeningEclipseRenderer() }
    DisposableEffect(eclipseRenderer) {
        onDispose { eclipseRenderer.close() }
    }
    var artworkSamples by remember(state.openingArtwork) { mutableStateOf<IntArray?>(null) }
    var logoSamples by remember(state.openingLogo) { mutableStateOf<IntArray?>(null) }
    val targetPalette = remember(artworkSamples, logoSamples, theme.accent) {
        extractOpeningPaletteFromArgbPixels(
            artworkArgb = artworkSamples,
            logoArgb = logoSamples,
            fallbackAccent = theme.accent,
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Subtle atmospheric movie backdrop (hands off cleanly into live video as the fluid wave opens)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = revealProgress()
                    val frame = evaluateOpeningRevealFrame(t)
                    alpha = evaluateOpeningEclipseBackdropAlpha(t) * enterAlpha()
                    val breathe = 1f + 0.022f * (0.5f - 0.5f * kotlin.math.cos(shaderTime() * 0.85f)) * (1f - t.coerceIn(0f, 1f))
                    val s = breathe * frame.backdropScale
                    scaleX = s
                    scaleY = s
                }
                .background(Color.Black),
        ) {
            if (!state.openingArtwork.isNullOrBlank()) {
                AsyncImage(
                    model = state.openingArtwork,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onSuccess = { success ->
                        val sampled = sampleArgbGridFromCoilImage(success.result.image)
                        artworkSamples = sampled
                        onArtworkSamplesReady(sampled)
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.48f),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f)),
            )
        }

        // Full-viewport fluid SKSL halftone aurora & radial sweep reveal (zero recompositions)
        Canvas(modifier = Modifier.fillMaxSize()) {
            val timeSec = shaderTime()
            val params = evaluateOpeningEclipseParams(
                loadingProgress = displayProgress(),
                readyBeatProgress = readyBeatProgress(),
                revealProgress = revealProgress(),
                enterAlpha = enterAlpha(),
            )
            eclipseRenderer.draw(
                scope = this,
                timeSeconds = timeSec,
                params = params,
                targetPalette = targetPalette,
            )
        }

        // Top-right Fullscreen / Close buttons (glide away cleanly as the zoom begins)
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(horizontal = 24.dp, vertical = 20.dp)
                .graphicsLayer {
                    val frame = evaluateOpeningRevealFrame(revealProgress())
                    alpha = frame.chromeAlpha * enterAlpha()
                    translationY = -frame.chromeOffsetYDp.dp.toPx()
                },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OverlayCircleIconButton(
                icon = if (isFullscreen) DesktopPlayerIcons.FullscreenExit else DesktopPlayerIcons.Fullscreen,
                contentDescription = "Fullscreen",
                hoverColor = theme.selectedSurface,
                onClick = { if (!isExiting) onToggleFullscreen() },
            )
            OverlayCircleIconButton(
                icon = DesktopPlayerIcons.Close,
                contentDescription = state.closeLabel,
                hoverColor = theme.selectedSurface,
                onClick = { if (!isExiting) onBack() },
            )
        }

        // Centered Logo (seamless 1.0x -> 0.965x -> 5.2x GPU fly-through) + Loading Chrome underneath
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .widthIn(max = 680.dp)
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            var openingLogoError by remember(state.openingLogo) { mutableStateOf(false) }
            val hasArtworkLogo = !state.openingLogo.isNullOrBlank() && !openingLogoError

            // Hero Logo / Title layer
            Box(
                modifier = Modifier.graphicsLayer {
                    val t = revealProgress()
                    val ea = enterAlpha()
                    val frame = evaluateOpeningRevealFrame(t)
                    val enterGlide = 0.94f + 0.06f * ea
                    val logoBreathe = 1f + 0.011f * (0.5f - 0.5f * kotlin.math.cos(shaderTime() * 1.35f)) * (1f - t.coerceIn(0f, 1f))
                    val s = frame.logoScale * enterGlide * logoBreathe
                    scaleX = s
                    scaleY = s
                    alpha = frame.logoAlpha * ea
                },
                contentAlignment = Alignment.Center,
            ) {
                if (hasArtworkLogo) {
                    AsyncImage(
                        model = state.openingLogo,
                        contentDescription = state.openingTitle,
                        desktopImageScaling = NuvioDesktopImageScaling.Auto,
                        filterQuality = FilterQuality.High,
                        contentScale = ContentScale.Fit,
                        onSuccess = { success ->
                            val sampled = sampleArgbGridFromCoilImage(success.result.image, cols = 16, rows = 8)
                            logoSamples = sampled
                            onLogoSamplesReady(sampled)
                        },
                        onError = { openingLogoError = true },
                        modifier = Modifier
                            .widthIn(max = 360.dp)
                            .heightIn(max = 150.dp),
                    )
                } else if (state.openingTitle.isNotBlank()) {
                    Text(
                        text = state.openingTitle,
                        color = Color.White,
                        fontSize = 38.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Slim minimal progress bar & clean status line (glides cleanly to 100% and dissolves; zero "Ready" pill)
            Column(
                modifier = Modifier.graphicsLayer {
                    val frame = evaluateOpeningRevealFrame(revealProgress())
                    alpha = frame.chromeAlpha * enterAlpha()
                    translationY = frame.chromeOffsetYDp.dp.toPx()
                },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Canvas(
                    modifier = Modifier
                        .width(240.dp)
                        .height(3.5.dp)
                        .clip(RoundedCornerShape(999.dp)),
                ) {
                    val p = displayProgress().coerceIn(0f, 1f)
                    val radius = CornerRadius(size.height / 2f, size.height / 2f)
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.16f),
                        cornerRadius = radius,
                    )
                    if (p > 0.002f) {
                        val fillW = (size.width * p).coerceAtLeast(size.height)
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    theme.accent.copy(alpha = 0.85f),
                                    Color.White.copy(alpha = 0.92f),
                                ),
                                startX = 0f,
                                endX = fillW,
                            ),
                            size = Size(fillW, size.height),
                            cornerRadius = radius,
                        )
                    }
                }

                val pct by remember {
                    derivedStateOf { (displayProgress() * 100f).roundToInt().coerceIn(0, 100) }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (pct < 100) {
                        CircularProgressIndicator(
                            color = Color.White.copy(alpha = 0.78f),
                            trackColor = Color.White.copy(alpha = 0.18f),
                            strokeWidth = 1.75.dp,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    Text(
                        text = state.openingMessage?.takeIf { it.isNotBlank() } ?: "Loading…",
                        color = Color.White.copy(alpha = 0.78f),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "$pct%",
                        color = Color.White.copy(alpha = 0.54f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
            }
        }
    }
}

@Composable
private fun TactileGlassActionPill(
    label: String,
    icon: ImageVector? = null,
    primary: Boolean = false,
    accentColor: Color,
    onAccentColor: Color,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.94f
            hovered -> 1.035f
            else -> 1f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
        label = "tactileGlassPillScale",
    )
    val pillShape = RoundedCornerShape(999.dp)
    val bgColor = if (primary) {
        if (hovered) lerp(accentColor, Color.White, 0.10f) else accentColor
    } else {
        if (hovered) Color(0xFF23262F) else Color(0xFF191B22)
    }
    val borderColor = if (primary) {
        Color.Transparent
    } else {
        Color.White.copy(alpha = if (hovered) 0.22f else 0.12f)
    }
    val contentColor = if (primary) onAccentColor else Color.White
    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(pillShape)
            .background(bgColor)
            .border(BorderStroke(1.dp, borderColor), pillShape)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        icon?.let {
            Icon(
                imageVector = it,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = label,
            color = contentColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

@Composable
private fun PlaybackErrorOverlayView(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    onRetry: () -> Unit,
    onSwitchSource: (() -> Unit)? = null,
    onBack: () -> Unit,
) {
    val cardShape = RoundedCornerShape(20.dp)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xEB08090C))
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .widthIn(min = 380.dp, max = 540.dp)
                .clip(cardShape)
                .background(Color(0xF514161D))
                .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)), cardShape)
                .padding(horizontal = 32.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Subtle alert badge
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(theme.danger.copy(alpha = 0.16f))
                    .border(1.dp, theme.danger.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = DesktopPlayerIcons.Info,
                    contentDescription = null,
                    tint = lerp(theme.danger, Color.White, 0.25f),
                    modifier = Modifier.size(24.dp),
                )
            }

            Text(
                text = state.playbackErrorTitle,
                color = Color.White,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )

            Text(
                text = state.playbackErrorMessage,
                color = Color.White.copy(alpha = 0.74f),
                fontSize = 14.sp,
                lineHeight = 20.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(4.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TactileGlassActionPill(
                    label = "Retry",
                    icon = DesktopPlayerIcons.Replay,
                    primary = true,
                    accentColor = theme.accent,
                    onAccentColor = theme.onAccent,
                    onClick = onRetry,
                )
                if (onSwitchSource != null) {
                    TactileGlassActionPill(
                        label = "Switch Source",
                        icon = DesktopPlayerIcons.Sources,
                        primary = false,
                        accentColor = theme.accent,
                        onAccentColor = theme.onAccent,
                        onClick = onSwitchSource,
                    )
                }
                TactileGlassActionPill(
                    label = state.playbackErrorActionLabel,
                    icon = DesktopPlayerIcons.Back,
                    primary = false,
                    accentColor = theme.accent,
                    onAccentColor = theme.onAccent,
                    onClick = onBack,
                )
            }
        }
    }
}

@Composable
private fun LiveStatsHudCard(
    stats: DesktopPlayerLiveStats,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .widthIn(min = 240.dp, max = 330.dp)
            .clip(cardShape)
            .background(Color(0xD90C0E12))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.08f)), cardShape)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
            Text(
                text = "STATS FOR NERDS (Shift+I)",
                color = Color(0xFF9ECAFF),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
            )
            val rows = listOfNotNull(
                stats.streamingModeLabel.takeIf { it.isNotBlank() }?.let { "Mode" to it },
                stats.resolution.takeIf { it.isNotBlank() }?.let { "Video" to "$it ${stats.fps}".trim() },
                stats.videoCodec.takeIf { it.isNotBlank() }?.let { "Codec" to "$it (${stats.hwDecoder})" },
                stats.audioCodec.takeIf { it.isNotBlank() }?.let { "Audio" to it },
                stats.bitrateMbps.takeIf { it.isNotBlank() }?.let { "Bitrate" to it },
                stats.toneMapping.takeIf { it.isNotBlank() }?.let { tm ->
                    val pri = stats.primaries.takeIf { it.isNotBlank() }?.let { "$it · " }.orEmpty()
                    "Color" to "${pri}TM: $tm"
                },
                stats.bufferedAheadSec.takeIf { it.isNotBlank() }?.let { "Buffer Ahead" to it },
                stats.presentedFpsText.takeIf { it.isNotBlank() }?.let { "Present" to it },
                stats.frameJitterText.takeIf { it.isNotBlank() }?.let { "Frame Time" to it },
                stats.droppedFrames.takeIf { it.isNotBlank() }?.let { "Dropped" to it },
                stats.p2pSpeedText.takeIf { it.isNotBlank() }?.let { "P2P" to "$it (${stats.p2pPeersText})" },
            )
            rows.forEach { (label, value) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = label,
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(end = 10.dp),
                    )
                    Text(
                        text = value,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
}
