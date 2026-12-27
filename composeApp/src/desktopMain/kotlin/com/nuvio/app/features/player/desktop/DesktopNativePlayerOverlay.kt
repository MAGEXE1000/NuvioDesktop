package com.nuvio.app.features.player.desktop

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asComposeImageBitmap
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.format.formatEndsAtLabel
import com.nuvio.app.core.format.rememberCurrentEpochMs
import com.nuvio.app.core.nativeopt.WindowsRustCore
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import com.nuvio.app.core.ui.NuvioDesktopImageScaling
import com.nuvio.app.features.autosync.AutoSyncState
import com.nuvio.app.features.autosync.AutoSyncSyncedSubtitle
import com.nuvio.app.features.player.AudioTrack
import com.nuvio.app.features.player.NightMode
import com.nuvio.app.features.player.PlayerControlChapter
import com.nuvio.app.features.player.PlayerControlsAction
import com.nuvio.app.features.player.PlayerControlsState
import com.nuvio.app.features.player.PlayerResizeMode
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.SubtitleRepository
import com.nuvio.app.features.player.subtitleFontSizeRangeSp
import kotlin.math.abs
import java.awt.Component
import java.awt.Cursor
import java.awt.Dialog
import java.awt.Point
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.image.BufferedImage
import java.util.concurrent.atomic.AtomicLong
import javax.swing.JComponent
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import kotlinx.coroutines.Dispatchers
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

private val EmptyHiddenAwtCursor: Cursor by lazy {
    val img = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
    Toolkit.getDefaultToolkit().createCustomCursor(img, Point(0, 0), "nuvio-overlay-hidden-cursor")
}

private val HiddenPointerIcon: PointerIcon by lazy { PointerIcon(EmptyHiddenAwtCursor) }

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
): java.awt.Rectangle {
    val safeW = hostWidth.coerceAtLeast(1)
    val safeH = hostHeight.coerceAtLeast(1)
    if (!avoidExactMonitorMatch || monitorBounds == null) {
        return java.awt.Rectangle(hostX, hostY, safeW, safeH)
    }
    val coversFullMonitor =
        hostX <= monitorBounds.x &&
            hostY <= monitorBounds.y &&
            hostX + safeW >= monitorBounds.x + monitorBounds.width &&
            hostY + safeH >= monitorBounds.y + monitorBounds.height
    val matchesFullscreenSize =
        isFullscreen && safeW >= monitorBounds.width && safeH >= monitorBounds.height
    return if (coversFullMonitor || matchesFullscreenSize) {
        // Keep the transparent GPU-backed ComposeDialog 1 logical pixel shorter than the
        // full monitor rect on Windows so DWM does not promote it to opaque fullscreen flip.
        java.awt.Rectangle(hostX, hostY, safeW, (safeH - 1).coerceAtLeast(1))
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
) {
    val theme = rememberDesktopPlayerThemeColors(state)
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
    var lastPointerPos by remember { mutableStateOf<Offset?>(null) }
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
    LaunchedEffect(chromeVisible, state.isPlaying, activeModal, isScrubbing, state.showOpeningOverlay, state.playbackErrorMessage) {
        if (!chromeVisible ||
            !state.isPlaying ||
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

    val hideCursor = !chromeVisible &&
        activeModal == DesktopPlayerModal.None &&
        state.isPlaying &&
        !state.showOpeningOverlay &&
        state.playbackErrorMessage.isBlank() &&
        !(isInPip && pipLocked)

    if (dialog != null) {
        LaunchedEffect(hideCursor) {
            SwingUtilities.invokeLater {
                val cursor = if (hideCursor) EmptyHiddenAwtCursor else Cursor.getDefaultCursor()
                dialog.cursor = cursor
                dialog.contentPane?.cursor = cursor
            }
        }
    }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    fun adjustVolumeFraction(delta: Float) {
        val next = (localVolume + delta).coerceIn(0f, 2.0f)
        localVolume = next
        if (next > 0.01f) preMuteVolume = next
        controller.dispatchOverlayEvent("volumeChange", next.toDouble())
        showToast("${(next * 100f).roundToInt()}%", if (next <= 0.001f) DesktopPlayerIcons.VolumeMuted else DesktopPlayerIcons.Volume)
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
        showToast("${(next * 100f).roundToInt()}%", if (next <= 0.001f) DesktopPlayerIcons.VolumeMuted else DesktopPlayerIcons.Volume)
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
                audioTracks = controller.getAudioTracks()
                activeModal = DesktopPlayerModal.Audio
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
        val targetMs = computeRewindTargetMs(currentPosMs, 8_000L)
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
                    restoreHideAtMs = currentPosMs + 500L,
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
        controller.seekTo(targetMs)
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
                controller.dispatchOverlayAction(PlayerControlsAction.KeyboardTogglePlayback)
                return true
            }
            Key.DirectionLeft, Key.J -> {
                val delta = if (event.isShiftPressed) -5_000L else -10_000L
                val action = PlayerControlsAction.KeyboardSeekBack
                if (event.isShiftPressed) controller.seekBy(delta) else controller.dispatchOverlayAction(action)
                showToast("${delta / 1000L}s")
                return true
            }
            Key.DirectionRight, Key.L -> {
                val delta = if (event.isShiftPressed) 5_000L else 10_000L
                if (event.isShiftPressed) controller.seekBy(delta) else controller.dispatchOverlayAction(PlayerControlsAction.KeyboardSeekForward)
                showToast("+${delta / 1000L}s")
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
                triggerWhatDidTheySay(state.positionMs)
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
                if (controller.frameStep(true)) {
                    showToast("Frame +1")
                }
                return true
            }
            Key.Comma -> {
                if (controller.frameStep(false)) {
                    showToast("Frame -1")
                }
                return true
            }
            Key.S -> {
                triggerScreenshot(includeSubs = event.isShiftPressed)
                return true
            }
            Key.MediaPlayPause -> {
                controller.dispatchMediaPlayback(null)
                return true
            }
            Key.MediaPlay -> {
                controller.dispatchMediaPlayback(true)
                return true
            }
            Key.MediaPause, Key.MediaStop -> {
                controller.dispatchMediaPlayback(false)
                return true
            }
            Key.MediaNext -> {
                if (state.nextEpisodePlayable) {
                    controller.dispatchOverlayEvent("playNextEpisode", 0.0)
                } else {
                    controller.dispatchOverlayAction(PlayerControlsAction.KeyboardSeekForward)
                }
                return true
            }
            Key.MediaPrevious -> {
                controller.dispatchOverlayAction(PlayerControlsAction.KeyboardSeekBack)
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

    val displayedPositionMs = if (isScrubbing) scrubPositionMs else state.positionMs
    val latestDisplayedPositionMs = rememberUpdatedState(displayedPositionMs)
    val effectiveDurationMs = state.durationMs.coerceAtLeast(0L)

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

    // When hosted inside a transparent ComposeDialog (PiP / non-streaming mode), a tiny
    // non-zero alpha keeps DirectComposition routing pointer & keyboard events cleanly.
    // Inside DesktopInlinePlayerOverlay (dialog == null), Transparent keeps crisp frames
    // inside the single Skia window with zero extra tint.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (dialog != null) Color.Black.copy(alpha = 1f / 255f) else Color.Transparent)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent(::handleKeyEvent)
            .pointerHoverIcon(
                icon = if (hideCursor) HiddenPointerIcon else PointerIcon.Default,
                overrideDescendants = hideCursor,
            )
            .onPointerEvent(PointerEventType.Move) { event ->
                val pos = event.changes.firstOrNull()?.position ?: return@onPointerEvent
                val prev = lastPointerPos
                if (prev == null) {
                    lastPointerPos = pos
                } else if (hasMeaningfulPointerMove(prev, pos)) {
                    lastPointerPos = pos
                    noteActivity()
                }
            }
            .onPointerEvent(PointerEventType.Scroll) { event ->
                noteActivity()
                if (!(isInPip && pipLocked) && activeModal == DesktopPlayerModal.None) {
                    val dy = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                    if (dy != 0f) {
                        adjustVolumeFraction((-dy * 0.05f).coerceIn(-0.15f, 0.15f))
                    }
                }
            }
            .pointerInput(isInPip, pipLocked, activeModal) {
                if (isInPip && pipLocked) {
                    detectDragGestures { _, _ ->
                        controller.dispatchOverlayEvent("dragWindow", 0.0)
                    }
                } else {
                    detectTapGestures(
                        onTap = {
                            noteActivity()
                            if (activeModal != DesktopPlayerModal.None) {
                                dismissAllModals()
                            } else {
                                controller.dispatchOverlayAction(PlayerControlsAction.TogglePlayback)
                            }
                        },
                        onDoubleTap = {
                            if (!isInPip && activeModal == DesktopPlayerModal.None) {
                                controller.dispatchOverlayEvent("toggleFullscreen", 0.0)
                                isFullscreen = !isFullscreen
                            }
                        },
                    )
                }
            },
    ) {
        // Scrim Gradients
        if (chromeMounted) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isInPip) 64.dp else 148.dp)
                    .align(Alignment.TopCenter)
                    .graphicsLayer { alpha = chromeProgressState.value }
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.68f), Color.Transparent),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isInPip) 110.dp else 250.dp)
                    .align(Alignment.BottomCenter)
                    .graphicsLayer { alpha = chromeProgressState.value }
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)),
                        ),
                    ),
            )
        }

        // Pause Metadata Overlay
        val showPauseMeta = !isError &&
            !state.showOpeningOverlay &&
            !(isInPip && pipLocked) &&
            state.pauseOverlayEnabled &&
            !state.isPlaying &&
            !state.isLoading &&
            !chromeVisible &&
            activeModal == DesktopPlayerModal.None
        AnimatedVisibility(
            visible = showPauseMeta,
            enter = fadeIn(tween(360, easing = PlayerEaseOut)) +
                slideInVertically(tween(360, easing = PlayerEaseOut)) { 18 },
            exit = fadeOut(tween(240, easing = PlayerEaseIn)),
        ) {
            PauseMetadataView(state = state, isInPip = isInPip)
        }

        // Center Buffering Spinner
        AnimatedVisibility(
            visible = state.isLoading && !state.showOpeningOverlay && !isError && !(isInPip && pipLocked),
            enter = fadeIn(tween(200)) + scaleIn(tween(220, easing = PlayerEaseOut), initialScale = 0.85f),
            exit = fadeOut(tween(180)) + scaleOut(tween(180), targetScale = 0.85f),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.25f),
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(44.dp),
                )
                val rebufferMsg = state.rebufferMessage
                if (!rebufferMsg.isNullOrBlank()) {
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(alpha = 0.68f))
                            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = rebufferMsg,
                            color = Color.White.copy(alpha = 0.90f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                        state.rebufferProgress?.let { progress ->
                            Box(
                                modifier = Modifier
                                    .width(160.dp)
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color.White.copy(alpha = 0.2f)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                                        .background(theme.accent),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Top-Left Active Sleep Timer Badge
        val sleepBadgeText = if (!isInPip) sleepTimer.formatBadgeText(sleepTimerNowMs) else null
        if (sleepBadgeText != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 24.dp, top = 20.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .border(1.dp, theme.accent.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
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
            val hPad = if (isInPip) 10.dp else 24.dp
            val vPad = if (isInPip) 10.dp else 20.dp
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(horizontal = hPad, vertical = vPad)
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
                if (!isInPip) {
                    if (state.showSubmitIntro) {
                        OverlayCircleIconButton(
                            icon = DesktopPlayerIcons.Flag,
                            contentDescription = state.submitIntroLabel,
                            hoverColor = theme.selectedSurface,
                            onClick = { openModal(DesktopPlayerModal.SubmitIntro) },
                        )
                    }
                    if (state.party.available) {
                        OverlayCircleIconButton(
                            icon = DesktopPlayerIcons.Party,
                            contentDescription = "Watch party",
                            hoverColor = theme.selectedSurface,
                            onClick = { openModal(DesktopPlayerModal.Party) },
                        )
                    }
                    if (state.showVideoSettings) {
                        OverlayCircleIconButton(
                            icon = DesktopPlayerIcons.Build,
                            contentDescription = state.videoSettingsLabel,
                            hoverColor = theme.selectedSurface,
                            onClick = { controller.dispatchOverlayAction(PlayerControlsAction.VideoSettings) },
                        )
                    }
                    if (state.showExternalPlayer) {
                        OverlayCircleIconButton(
                            icon = DesktopPlayerIcons.ExternalPlayer,
                            contentDescription = state.externalPlayerLabel,
                            hoverColor = theme.selectedSurface,
                            onClick = { controller.dispatchOverlayAction(PlayerControlsAction.OpenExternalPlayer) },
                        )
                    }
                } else {
                    OverlayCircleIconButton(
                        icon = DesktopPlayerIcons.Lock,
                        contentDescription = state.lockLabel,
                        hoverColor = theme.selectedSurface,
                        onClick = { pipLocked = true },
                    )
                }
                if (state.pipLabel.isNotBlank()) {
                    OverlayCircleIconButton(
                        icon = DesktopPlayerIcons.Pip,
                        contentDescription = state.pipLabel,
                        hoverColor = theme.selectedSurface,
                        onClick = { controller.dispatchOverlayAction(PlayerControlsAction.PictureInPicture) },
                    )
                }
                if (!isInPip) {
                    OverlayCircleIconButton(
                        icon = if (isFullscreen) DesktopPlayerIcons.FullscreenExit else DesktopPlayerIcons.Fullscreen,
                        contentDescription = "Fullscreen",
                        hoverColor = theme.selectedSurface,
                        onClick = {
                            controller.dispatchOverlayEvent("toggleFullscreen", 0.0)
                            isFullscreen = !isFullscreen
                        },
                    )
                    OverlayCircleIconButton(
                        icon = DesktopPlayerIcons.Close,
                        contentDescription = state.closeLabel,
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
                onClick = { controller.dispatchOverlayEvent("skipInterval", 0.0) },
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
        if (chromeMounted) {
            val hPad = if (isInPip) 12.dp else 24.dp
            val bPad = if (isInPip) 12.dp else 22.dp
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
                    targetValue = if (seekHoverOverlapsMetadata) 0f else 1f,
                    animationSpec = tween(120, easing = PlayerEaseOut),
                )
                if (!isInPip) {
                    Box(modifier = Modifier.graphicsLayer { alpha = metadataAlpha }) {
                        BottomMetadataBlock(state = state, positionMs = displayedPositionMs)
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

                SegmentedChapterSeekBar(
                    positionMs = displayedPositionMs,
                    bufferedMs = state.bufferedPositionMs,
                    durationMs = effectiveDurationMs,
                    chapters = state.chapters,
                    accentColors = state.themeAccentGradientColors,
                    fillFallback = parsePlayerCssColor(state.themeTimelineFillColor, Color.White),
                    trackColor = parsePlayerCssColor(state.themeTimelineTrackColor, Color.White.copy(alpha = 0.24f)),
                    bufferColor = Color(0xFFD8DCE4).copy(alpha = 0.54f),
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
                        if (!onScrubFinished(targetMs)) {
                            controller.dispatchOverlayEvent("scrubFinish", targetMs.toDouble())
                        }
                    },
                )

                Spacer(Modifier.height(if (isInPip) 10.dp else 14.dp))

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
                        // Signature Solid White Circular Play/Pause Button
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
                        Box(
                            modifier = Modifier
                                .size(if (isInPip) 36.dp else 44.dp)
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
                                    controller.dispatchOverlayAction(PlayerControlsAction.TogglePlayback)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (state.isPlaying) DesktopPlayerIcons.Pause else DesktopPlayerIcons.Play,
                                contentDescription = if (state.isPlaying) state.pauseLabel else state.playLabel,
                                tint = Color(0xFF101116),
                                modifier = Modifier.size(if (isInPip) 18.dp else 21.dp),
                            )
                        }

                        if (!isInPip && state.nextEpisodePlayable) {
                            BottomBarActionIcon(
                                icon = DesktopPlayerIcons.SkipNext,
                                label = state.nextEpisodeActionLabel,
                                hoverColor = theme.selectedSurface,
                            ) {
                                noteActivity()
                                controller.dispatchOverlayEvent("playNextEpisode", 0.0)
                            }
                        }

                        BottomBarActionIcon(
                            icon = DesktopPlayerIcons.Subtitles,
                            label = state.subtitlesLabel,
                            hoverColor = theme.selectedSurface,
                        ) {
                            openModal(DesktopPlayerModal.Subtitles)
                        }

                        BottomBarActionIcon(
                            icon = DesktopPlayerIcons.Audio,
                            label = state.audioLabel,
                            hoverColor = theme.selectedSurface,
                        ) {
                            openModal(DesktopPlayerModal.Audio)
                        }

                        if (!isInPip) {
                            if (state.showSources) {
                                BottomBarActionIcon(
                                    icon = DesktopPlayerIcons.Sources,
                                    label = state.sourcesLabel,
                                    hoverColor = theme.selectedSurface,
                                ) {
                                    openModal(DesktopPlayerModal.Sources)
                                }
                            }
                            if (state.showEpisodes) {
                                BottomBarActionIcon(
                                    icon = DesktopPlayerIcons.Episodes,
                                    label = state.episodesLabel,
                                    hoverColor = theme.selectedSurface,
                                ) {
                                    openModal(DesktopPlayerModal.Episodes)
                                }
                            }
                            val hasModifiedMoreTool = sleepTimer.mode != SleepTimerMode.OFF ||
                                kotlin.math.abs(controller.cachedPlaybackSpeed - 1f) > 0.02f ||
                                pictureState != DesktopVideoPictureState()
                            BottomBarActionIcon(
                                icon = DesktopPlayerIcons.More,
                                label = "More tools",
                                hoverColor = theme.selectedSurface,
                                iconTint = if (hasModifiedMoreTool) theme.accent else Color.White,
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
                            hoverColor = theme.selectedSurface,
                            size = 34.dp,
                            iconSize = 20.dp,
                            onClick = {
                                noteActivity()
                                toggleMute()
                            },
                        )

                        BoostVolumeSlider(
                            level = localVolume,
                            accentColor = theme.accent,
                            width = if (isInPip) 76.dp else 144.dp,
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
                                showToast("${(next * 100f).roundToInt()}%", DesktopPlayerIcons.Volume)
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
                    .background(Color(0xFF121318).copy(alpha = 0.85f))
                    .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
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
                controller.selectAudioTrack(index)
                audioTracks = controller.getAudioTracks()
                dismissAllModals()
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

        // Toast Notification (Top-Center)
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
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xFF161618).copy(alpha = 0.90f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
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
    fillFallback: Color,
    trackColor: Color,
    bufferColor: Color,
    sourceKey: String = "",
    requestThumbnail: (suspend (Long) -> SeekThumbnailFrame?)? = null,
    onHoverOverlapsMetadataChange: (Boolean) -> Unit = {},
    onScrubStartOrMove: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
) {
    val safeDuration = durationMs.coerceAtLeast(1L)
    val playedFraction = (positionMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    val bufferedFraction = (bufferedMs.toFloat() / safeDuration).coerceIn(0f, 1f)
    val progressBrush = remember(accentColors, fillFallback) {
        val parsed = accentColors.map { parsePlayerCssColor(it, fillFallback) }
        if (parsed.size >= 2) {
            Brush.horizontalGradient(parsed)
        } else {
            Brush.horizontalGradient(listOf(fillFallback, fillFallback))
        }
    }

    var widthPx by remember { mutableFloatStateOf(1f) }
    var hoverX by remember { mutableFloatStateOf(-1f) }
    var lastTooltipHoverX by remember { mutableFloatStateOf(0f) }
    if (hoverX >= 0f) lastTooltipHoverX = hoverX
    val barHeight by animateDpAsState(
        targetValue = if (hoverX >= 0f) 11.dp else 8.dp,
        animationSpec = tween(160, easing = PlayerEaseOut),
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

    val showTooltip = hoverX >= 0f && durationMs > 0L
    val hoverMs = xToMs(lastTooltipHoverX)
    val bucketMs = thumbCache.quantize(hoverMs)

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
            .height(22.dp),
    ) {
        // Zero-footprint floating hover thumbnail card + timestamp & chapter tooltip so it never shifts the seekbar bounds
        val tooltipDensity = LocalDensity.current
        val activeThumb = hoveredThumb?.takeIf { !it.bitmap.isClosed }
        val overlapsMetadata = showTooltip && lastTooltipHoverX < with(tooltipDensity) { 440.dp.toPx() }
        LaunchedEffect(overlapsMetadata) {
            onHoverOverlapsMetadataChange(overlapsMetadata)
        }
        AnimatedVisibility(
            visible = showTooltip,
            enter = fadeIn(tween(140, easing = PlayerEaseOut)) +
                scaleIn(tween(140, easing = PlayerEaseOut), initialScale = 0.92f),
            exit = fadeOut(tween(120, easing = PlayerEaseOut)),
            modifier = Modifier.layout { measurable, constraints ->
                val placeable = measurable.measure(
                    constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity),
                )
                layout(0, 0) {
                    val x = (lastTooltipHoverX - placeable.width / 2f)
                        .coerceIn(0f, (widthPx - placeable.width).coerceAtLeast(0f))
                        .roundToInt()
                    val y = -placeable.height - 10.dp.roundToPx()
                    placeable.place(x, y)
                }
            },
        ) {
            val hoverChapter = chapters.lastOrNull { it.startMs <= hoverMs }?.title.orEmpty()
            val label = if (hoverChapter.isNotBlank()) {
                "${formatClockDuration(hoverMs)} · $hoverChapter"
            } else {
                formatClockDuration(hoverMs)
            }
            if (activeThumb != null) {
                Column(
                    modifier = Modifier
                        .width(204.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF14151B).copy(alpha = 0.96f))
                        .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                        .padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        bitmap = activeThumb.image,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(196.dp)
                            .height(110.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color.Black),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = label,
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF14151B).copy(alpha = 0.92f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(label, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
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
                            lastDragMs = xToMs(start.x)
                            onScrubStartOrMove(lastDragMs)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            lastDragMs = xToMs(change.position.x)
                            onScrubStartOrMove(lastDragMs)
                        },
                        onDragEnd = { onScrubCommit(lastDragMs) },
                        onDragCancel = { onScrubCommit(lastDragMs) },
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
                    .height(barHeight)
                    .clip(RoundedCornerShape(999.dp)),
            ) {
                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(color = trackColor, cornerRadius = radius)
                if (bufferedFraction > 0f) {
                    drawRect(
                        color = bufferColor,
                        size = Size(size.width * bufferedFraction, size.height),
                    )
                }
                if (playedFraction > 0f) {
                    drawRect(
                        brush = progressBrush,
                        size = Size(size.width * playedFraction, size.height),
                    )
                }
                // Chapter tick separators matching controls.css `.chapter-mark`
                if (durationMs > 0L && chapters.size > 1) {
                    val markW = 2.dp.toPx()
                    chapters.forEach { chapter ->
                        if (chapter.startMs > 0L && chapter.startMs < safeDuration) {
                            val x = (chapter.startMs.toFloat() / safeDuration) * size.width
                            drawRect(
                                color = Color.Black.copy(alpha = 0.65f),
                                topLeft = Offset((x - markW / 2f).coerceIn(0f, size.width - markW), 0f),
                                size = Size(markW, size.height),
                            )
                        }
                    }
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
    onChanging: (Float) -> Unit,
    onCommitted: (Float) -> Unit,
) {
    val fraction = (level / 2f).coerceIn(0f, 1f)
    var widthPx by remember { mutableFloatStateOf(1f) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }
    val thumbScale by animateFloatAsState(
        targetValue = if (hovered || dragging) 1.15f else 1f,
        animationSpec = PlayerSpringMicro,
    )
    val trackHeight = 6.dp
    val thumbDiameter = 20.dp

    fun xToLevel(x: Float): Float =
        ((x / widthPx.coerceAtLeast(1f)).coerceIn(0f, 1f) * 2f)

    Box(
        modifier = Modifier
            .width(width)
            .height(24.dp)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    val next = xToLevel(offset.x)
                    onChanging(next)
                    onCommitted(next)
                }
            }
            .pointerInput(Unit) {
                var lastLevel = level
                detectDragGestures(
                    onDragStart = { start ->
                        dragging = true
                        lastLevel = xToLevel(start.x)
                        onChanging(lastLevel)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        lastLevel = xToLevel(change.position.x)
                        onChanging(lastLevel)
                    },
                    onDragEnd = {
                        dragging = false
                        onCommitted(lastLevel)
                    },
                    onDragCancel = {
                        dragging = false
                        onCommitted(lastLevel)
                    },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cy = size.height / 2f
            val th = trackHeight.toPx()
            val top = cy - th / 2f
            val r = CornerRadius(th / 2f, th / 2f)

            // Base track
            drawRoundRect(
                color = Color.White.copy(alpha = 0.26f),
                topLeft = Offset(0f, top),
                size = Size(size.width, th),
                cornerRadius = r,
            )

            // Left fill (0..200%)
            if (fraction > 0f) {
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(0f, top),
                    size = Size(size.width * fraction, th),
                    cornerRadius = r,
                )
            }

            // Boost region (100%..200% = right half gradient matching controls.css)
            val halfW = size.width * 0.5f
            drawRect(
                brush = Brush.horizontalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Transparent,
                        0.2f to Color(0xFFE0BD55).copy(alpha = 0.28f),
                        0.45f to Color(0xFFE0BD55).copy(alpha = 0.56f),
                        0.72f to Color(0xFFFFAD32).copy(alpha = 0.84f),
                        1.0f to Color(0xFFFF4D4D),
                    ),
                    startX = halfW,
                    endX = size.width,
                ),
                topLeft = Offset(halfW, top),
                size = Size(size.width - halfW, th),
            )

            // Crisp white thumb
            val thumbR = (thumbDiameter.toPx() / 2f) * thumbScale
            val cx = (size.width * fraction).coerceIn(thumbR, size.width - thumbR)
            drawCircle(
                color = Color.White,
                radius = thumbR,
                center = Offset(cx, cy),
            )
        }
    }
}

@Composable
private fun OverlayCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    hoverColor: Color,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.91f
            hovered -> 1.08f
            else -> 1f
        },
        animationSpec = PlayerSpringMicro,
    )
    val bgColor by animateColorAsState(
        targetValue = if (hovered) hoverColor else Color.Black.copy(alpha = 0.35f),
        animationSpec = tween(160, easing = PlayerEaseOut),
    )
    Box(
        modifier = Modifier
            .size(40.dp)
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
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(20.dp),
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
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = when {
            pressed -> 0.90f
            hovered -> 1.10f
            else -> 1f
        },
        animationSpec = PlayerSpringMicro,
    )
    val bgColor by animateColorAsState(
        targetValue = if (hovered) hoverColor else Color.Transparent,
        animationSpec = tween(160, easing = PlayerEaseOut),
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
            contentDescription = label,
            tint = iconTint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun PauseMetadataView(
    state: PlayerControlsState,
    isInPip: Boolean,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.horizontalGradient(
                    0.0f to Color.Black.copy(alpha = 0.85f),
                    0.48f to Color.Black.copy(alpha = 0.45f),
                    1.0f to Color.Transparent,
                ),
            ),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .widthIn(max = if (isInPip) 260.dp else 560.dp)
                .padding(
                    start = if (isInPip) 14.dp else 28.dp,
                    bottom = if (isInPip) 48.dp else 96.dp,
                    end = 24.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = state.pauseOverlayWatchingLabel,
                color = Color(0xFFB8B8B8),
                fontSize = if (isInPip) 11.sp else 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (!state.pauseOverlayLogo.isNullOrBlank() && !isInPip) {
                var pauseLogoError by remember(state.pauseOverlayLogo) { mutableStateOf(false) }
                if (!pauseLogoError) {
                    AsyncImage(
                        model = state.pauseOverlayLogo,
                        contentDescription = state.title,
                        desktopImageScaling = NuvioDesktopImageScaling.Auto,
                        filterQuality = FilterQuality.Low,
                        contentScale = ContentScale.Fit,
                        onError = { pauseLogoError = true },
                        modifier = Modifier
                            .widthIn(max = 360.dp)
                            .heightIn(max = 110.dp),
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
            if (state.pauseOverlayEpisodeInfo.isNotBlank()) {
                Text(
                    text = state.pauseOverlayEpisodeInfo,
                    color = Color.White.copy(alpha = 0.86f),
                    fontSize = if (isInPip) 11.sp else 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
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
            if (state.pauseOverlayDescription.isNotBlank() && !isInPip) {
                Text(
                    text = state.pauseOverlayDescription,
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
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

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF1E1E1E).copy(alpha = if (hovered || triggered) 0.94f else 0.85f))
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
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
) {
    var isMounted by remember { mutableStateOf(visible) }
    var isExiting by remember { mutableStateOf(false) }
    var isReadyBeat by remember { mutableStateOf(false) }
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
            isReadyBeat = false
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
            // 1. Glide progress bar smoothly to 100%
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
            // 2. Smooth 280ms "Ready" beat ramp while frame #1 settles underneath
            isReadyBeat = true
            var readyElapsedMs = 0f
            var readyPrevNanos = 0L
            val readyDurationMs = 280f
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
            // 3. Immersive 1120ms radial halftone eclipse sweep + logo zoom-through reveal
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
            isReadyBeat = false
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
        isReadyBeat = isReadyBeat,
        displayProgress = { displayProgressState.floatValue },
        readyBeatProgress = { readyBeatProgressState.floatValue },
        revealProgress = { revealProgressState.floatValue },
        shaderTime = { shaderTimeState.floatValue },
        enterAlpha = { enterAlpha.value },
        onToggleFullscreen = onToggleFullscreen,
        onBack = onBack,
    )
}

@Composable
private fun OpeningOverlayView(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    isFullscreen: Boolean,
    isExiting: Boolean,
    isReadyBeat: Boolean,
    displayProgress: () -> Float,
    readyBeatProgress: () -> Float,
    revealProgress: () -> Float,
    shaderTime: () -> Float,
    enterAlpha: () -> Float,
    onToggleFullscreen: () -> Unit,
    onBack: () -> Unit,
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
                        artworkSamples = sampleArgbGridFromCoilImage(success.result.image)
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .alpha(0.34f),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.58f)),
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
                            logoSamples = sampleArgbGridFromCoilImage(success.result.image, cols = 16, rows = 8)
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

            // Immersive smooth gradient progress bar & Ready status chrome (vanishes early at 0.00 -> 0.14)
            Column(
                modifier = Modifier.graphicsLayer {
                    val frame = evaluateOpeningRevealFrame(revealProgress())
                    alpha = frame.chromeAlpha * enterAlpha()
                    translationY = frame.chromeOffsetYDp.dp.toPx()
                },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Canvas(
                    modifier = Modifier
                        .width(260.dp)
                        .height(5.dp)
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
                                colors = if (isReadyBeat) {
                                    listOf(theme.accent, Color.White.copy(alpha = 0.92f))
                                } else {
                                    listOf(
                                        theme.accent.copy(alpha = 0.85f),
                                        theme.accent,
                                        Color.White.copy(alpha = 0.85f),
                                    )
                                },
                                startX = 0f,
                                endX = fillW,
                            ),
                            size = Size(fillW, size.height),
                            cornerRadius = radius,
                        )
                    }
                }

                if (isReadyBeat) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.Black.copy(alpha = 0.52f))
                            .border(1.dp, theme.accent.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = DesktopPlayerIcons.Check,
                            contentDescription = null,
                            tint = theme.accent,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = "Ready",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "100%",
                            color = theme.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                } else {
                    val pct by remember {
                        derivedStateOf { (displayProgress() * 100f).roundToInt().coerceIn(0, 99) }
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            color = theme.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = state.openingMessage?.takeIf { it.isNotBlank() } ?: "Preparing stream...",
                            color = Color.White.copy(alpha = 0.80f),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "$pct%",
                            color = Color.White.copy(alpha = 0.58f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackErrorOverlayView(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    onBack: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.90f))
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 560.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = state.playbackErrorTitle,
                color = Color.White,
                fontSize = 34.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = state.playbackErrorMessage,
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 16.sp,
                lineHeight = 22.sp,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            Button(
                onClick = onBack,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.onAccent),
                modifier = Modifier.widthIn(min = 200.dp),
            ) {
                Text(state.playbackErrorActionLabel, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun LiveStatsHudCard(
    stats: DesktopPlayerLiveStats,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .widthIn(min = 240.dp, max = 330.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF0E1016).copy(alpha = 0.80f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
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
