package com.nuvio.app.features.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.nuvio.app.core.nativeopt.WindowsRustCore
import com.nuvio.app.core.ui.AppPresenceState
import com.nuvio.app.core.ui.LocalNuvioPlatformDensity
import com.nuvio.app.core.ui.PresenceSnapshot
import com.nuvio.app.features.player.desktop.DesktopComposeVideoSurface
import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.nuvio.app.features.player.desktop.DesktopInlinePlayerOverlay
import com.nuvio.app.features.player.desktop.DesktopLatAmSubtitleTranslator
import com.nuvio.app.features.player.desktop.DesktopNativePlayerOverlay
import com.nuvio.app.features.player.desktop.DesktopPlayerPictureInPicture
import com.nuvio.app.features.player.desktop.DesktopSubtitleDropBus
import com.nuvio.app.features.player.desktop.NativePlayerBridge
import com.nuvio.app.features.player.desktop.NativePlayerController
import com.nuvio.app.features.player.desktop.NativePlayerHost
import com.nuvio.app.features.player.desktop.computeEndCreditsVideoTransform
import com.nuvio.app.features.player.desktop.desktopFullscreenChanges
import com.nuvio.app.features.player.desktop.installDesktopSubtitleDropTarget
import com.nuvio.app.features.player.desktop.prewarmOpeningEclipseShader
import com.nuvio.app.features.audiosync.createDesktopAudioSyncFallback
import com.nuvio.app.features.audiosync.createDesktopInstantAudioSyncFallback
import com.nuvio.app.features.autosync.AutoSyncMpvCoordinator
import com.nuvio.app.features.autosync.DesktopAutoSyncMpvPlatform
import com.nuvio.app.features.autosync.EmbeddedSubtitleTimelineLoader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@Composable
actual fun PlatformPlayerSurface(
    sourceUrl: String,
    sourceAudioUrl: String?,
    sourceHeaders: Map<String, String>,
    sourceResponseHeaders: Map<String, String>,
    clearKeys: String?,
    externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle>,
    streamType: String?,
    useYoutubeChunkedPlayback: Boolean,
    modifier: Modifier,
    playWhenReady: Boolean,
    initialPositionMs: Long?,
    initialPositionRequestKey: String?,
    resizeMode: PlayerResizeMode,
    playbackEngine: com.nuvio.app.features.player.AndroidPlaybackEngine?,
    useNativeController: Boolean,
    playerControlsState: PlayerControlsState,
    onPlayerControlsAction: (PlayerControlsAction) -> Boolean,
    onPlayerControlsEvent: (String, Double) -> Boolean,
    onPlayerControlsScrubChange: (Long) -> Boolean,
    onPlayerControlsScrubFinished: (Long) -> Boolean,
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
    sourceAvailable: Boolean,
) {
    if (DesktopHostOs.current == DesktopHostOs.MACOS ||
        DesktopHostOs.current == DesktopHostOs.WINDOWS ||
        DesktopHostOs.current == DesktopHostOs.LINUX
    ) {
        NativePlayerSurface(
            sourceUrl = sourceUrl,
            sourceAvailable = sourceAvailable,
            sourceHeaders = sourceHeaders,
            clearKeys = clearKeys,
            externalSubtitles = externalSubtitles,
            modifier = modifier,
            playWhenReady = playWhenReady,
            resizeMode = resizeMode,
            initialPositionMs = initialPositionMs ?: 0L,
            initialPositionRequestKey = initialPositionRequestKey,
            playerControlsState = playerControlsState,
            onPlayerControlsAction = onPlayerControlsAction,
            onPlayerControlsEvent = onPlayerControlsEvent,
            onPlayerControlsScrubChange = onPlayerControlsScrubChange,
            onPlayerControlsScrubFinished = onPlayerControlsScrubFinished,
            onInitialPositionHandled = onInitialPositionHandled,
            onControllerReady = onControllerReady,
            onSnapshot = onSnapshot,
            onError = onError,
        )
        return
    }

    DesktopStubPlayerSurface(
        modifier = modifier,
        initialPositionRequestKey = initialPositionRequestKey,
        onInitialPositionHandled = onInitialPositionHandled,
        onControllerReady = onControllerReady,
        onSnapshot = onSnapshot,
    )
}

@Composable
private fun NativePlayerSurface(
    sourceUrl: String,
    sourceAvailable: Boolean,
    sourceHeaders: Map<String, String>,
    clearKeys: String?,
    externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle>,
    modifier: Modifier,
    playWhenReady: Boolean,
    resizeMode: PlayerResizeMode,
    initialPositionMs: Long,
    initialPositionRequestKey: String?,
    playerControlsState: PlayerControlsState,
    onPlayerControlsAction: (PlayerControlsAction) -> Boolean,
    onPlayerControlsEvent: (String, Double) -> Boolean,
    onPlayerControlsScrubChange: (Long) -> Boolean,
    onPlayerControlsScrubFinished: (Long) -> Boolean,
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
) {
    val platformDensity = LocalNuvioPlatformDensity.current
    LaunchedEffect(Unit) {
        withContext(Dispatchers.Default) {
            prewarmOpeningEclipseShader()
        }
    }
    LaunchedEffect(sourceUrl) {
        delay(4_500L)
        withContext(Dispatchers.IO) {
            runCatching {
                SingletonImageLoader.get(PlatformContext.INSTANCE).memoryCache?.clear()
            }
        }
    }
    DisposableEffect(Unit) {
        WindowsRustCore.setPlaybackQos(true)
        onDispose {
            WindowsRustCore.setPlaybackQos(false)
            WindowsRustCore.trimWorkingSet()
        }
    }
    val host = remember { NativePlayerHost() }
    val controller = remember(host) { NativePlayerController(host) }
    val hostFirstPaintComplete = remember { mutableStateOf(false) }
    val hostFirstFullSizePaintComplete = remember { mutableStateOf(false) }
    val playbackHeaders = remember(sourceHeaders) { sanitizePlaybackHeaders(sourceHeaders) }
    val latestExternalSubtitles = rememberUpdatedState(externalSubtitles)
    val autoSyncScope = rememberCoroutineScope()
    val localLoopbackStartupReady = remember(sourceUrl) { CompletableDeferred<Unit>() }
    val latestLocalLoopbackStartupReady = rememberUpdatedState(localLoopbackStartupReady)
    val autoSyncCoordinator = remember(sourceUrl, playbackHeaders, autoSyncScope, localLoopbackStartupReady) {
        val subtitleHeaders: (String) -> Map<String, String> = { subtitleUrl ->
            latestExternalSubtitles.value
                .firstOrNull { it.url == subtitleUrl }
                ?.headers
                .orEmpty()
        }
        val deferForLocalLoopback = isLocalLoopbackHttpUrl(sourceUrl)
        AutoSyncMpvCoordinator(
            scope = autoSyncScope,
            sourceUrl = sourceUrl,
            sourceHeaders = playbackHeaders,
            getSubtitleHeaders = subtitleHeaders,
            getPreferredLanguage = { PlayerSettingsRepository.uiState.value.preferredSubtitleLanguage },
            platform = DesktopAutoSyncMpvPlatform,
            allowAutomaticStart = false,
            audioFallbackFactory = {
                createDesktopAudioSyncFallback(
                    scope = autoSyncScope,
                    controller = controller,
                    sourceUrl = sourceUrl,
                    sourceHeaders = playbackHeaders,
                    getSubtitleHeaders = subtitleHeaders,
                )
            },
            forcedAudioFallbackFactory = {
                createDesktopInstantAudioSyncFallback(
                    scope = autoSyncScope,
                    controller = controller,
                    sourceUrl = sourceUrl,
                    sourceHeaders = playbackHeaders,
                    getSubtitleHeaders = subtitleHeaders,
                )
            },
            awaitStartupReady = if (deferForLocalLoopback) {
                {
                    withTimeoutOrNull(30_000L) {
                        localLoopbackStartupReady.await()
                    }
                }
            } else {
                null
            },
        )
    }
    DisposableEffect(autoSyncCoordinator) {
        onDispose { autoSyncCoordinator.dispose() }
    }
    val readyController = remember(controller, autoSyncCoordinator) {
        // setSubtitleUri replaces the external subtitles, so the retimed copy takes the original's place.
        autoSyncCoordinator.wrap(controller) { _, path -> controller.setSubtitleUri(path) }
    }
    val latestControlsState = rememberUpdatedState(playerControlsState)
    val latestOnPlayerControlsAction = rememberUpdatedState(onPlayerControlsAction)
    val latestOnPlayerControlsEvent = rememberUpdatedState(onPlayerControlsEvent)
    val latestOnPlayerControlsScrubChange = rememberUpdatedState(onPlayerControlsScrubChange)
    val latestOnPlayerControlsScrubFinished = rememberUpdatedState(onPlayerControlsScrubFinished)
    val latestOnInitialPositionHandled = rememberUpdatedState(onInitialPositionHandled)
    val latestOnError = rememberUpdatedState(onError)
    val playerSettings by PlayerSettingsRepository.uiState.collectAsState()
    val decoderPriority = playerSettings.decoderPriority
    val nvidiaRtxSuperResolutionEnabled = playerSettings.nvidiaRtxSuperResolutionEnabled
    val nvidiaRtxHdrEnabled = playerSettings.nvidiaRtxHdrEnabled
    val streamingFriendlyMode = playerSettings.streamingFriendlyMode
    val hostReadyForAttach = if (DesktopHostOs.current == DesktopHostOs.WINDOWS && streamingFriendlyMode) {
        hostFirstPaintComplete.value
    } else {
        hostFirstFullSizePaintComplete.value
    }

    SideEffect {
        onControllerReady(readyController)
    }

    DisposableEffect(host) {
        DesktopPlayerPictureInPicture.setHost(host)
        DesktopPlayerPictureInPicture.setController(controller)
        host.onDisplayableChanged = { displayable ->
            if (!displayable) {
                hostFirstPaintComplete.value = false
                hostFirstFullSizePaintComplete.value = false
            }
        }
        host.onFirstPaint = {
            hostFirstPaintComplete.value = true
        }
        host.onFirstFullSizePaint = {
            hostFirstFullSizePaintComplete.value = true
        }
        onDispose {
            DesktopPlayerPictureInPicture.release()
            host.onDisplayableChanged = null
            host.onFirstPaint = null
            host.onFirstFullSizePaint = null
        }
    }

    LaunchedEffect(controller) {
        controller.setControlCallbacks(
            onAction = { action -> latestOnPlayerControlsAction.value(action) },
            onEvent = { type, value -> latestOnPlayerControlsEvent.value(type, value) },
            onScrubChange = { positionMs -> latestOnPlayerControlsScrubChange.value(positionMs) },
            onScrubFinished = { positionMs -> latestOnPlayerControlsScrubFinished.value(positionMs) },
        )
    }

    DisposableEffect(controller, sourceAvailable, sourceUrl, playbackHeaders, clearKeys) {
        onDispose { controller.dispose() }
    }

    // The controls overlay owns the player shortcuts. After alt-tab, desktop
    // window focus can return to the AWT/Compose host instead of the embedded
    // WebView, so explicitly hand keyboard focus back to the native controls
    // whenever the player window becomes active again.
    DisposableEffect(controller, hostReadyForAttach) {
        val uninstall = if (hostReadyForAttach) {
            controller.installWindowFocusForwarding()
        } else {
            null
        }
        onDispose { uninstall?.invoke() }
    }

    DisposableEffect(host, controller, hostFirstPaintComplete.value) {
        val uninstallDrop = if (hostFirstPaintComplete.value) {
            installDesktopSubtitleDropTarget(host) { droppedFile ->
                DesktopLatAmSubtitleTranslator.cancelActive()
                controller.setSubtitleUri(droppedFile.absolutePath)
                controller.setSubtitleVisible(true)
                DesktopSubtitleDropBus.notifyDropped(droppedFile.name)
            }
        } else {
            null
        }
        onDispose { uninstallDrop?.invoke() }
    }

    LaunchedEffect(
        controller,
        sourceAvailable,
        sourceUrl,
        playbackHeaders,
        clearKeys,
        decoderPriority,
        nvidiaRtxSuperResolutionEnabled,
        nvidiaRtxHdrEnabled,
        streamingFriendlyMode,
        hostReadyForAttach,
        initialPositionMs,
        initialPositionRequestKey,
    ) {
        if (!sourceAvailable || !hostReadyForAttach) {
            return@LaunchedEffect
        }
        delay(16L)
        withContext(Dispatchers.IO) {
            runCatching {
                NativePlayerBridge.ensureLoaded()
                NativePlayerBridge.setStreamingFriendlyMode(streamingFriendlyMode)
            }
        }
        val effectiveInitialPositionMs = controller.currentPositionMsForReattach(
            sourceUrl = sourceUrl,
            fallbackMs = initialPositionMs,
        )
        controller.attach(
            sourceUrl = sourceUrl,
            sourceHeaders = playbackHeaders,
            lavfOptions = clearKeys?.let(::clearKeyLavfOptions).orEmpty(),
            playWhenReady = playWhenReady,
            initialPositionMs = effectiveInitialPositionMs,
            decoderPriority = decoderPriority,
            nvidiaRtxSuperResolutionEnabled = nvidiaRtxSuperResolutionEnabled,
            nvidiaRtxHdrEnabled = nvidiaRtxHdrEnabled,
            onError = { message -> latestOnError.value(message) },
        )
        initialPositionRequestKey?.let { key ->
            latestOnInitialPositionHandled.value(key, initialPositionMs > 0L)
        }
        onControllerReady(readyController)
    }

    LaunchedEffect(controller, sourceAvailable, playWhenReady) {
        if (!sourceAvailable) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            if (playWhenReady) {
                controller.play()
            } else {
                controller.pause()
            }
        }
    }

    LaunchedEffect(sourceUrl, playbackHeaders, sourceAvailable) {
        if (!sourceAvailable ||
            !(sourceUrl.startsWith("http://", ignoreCase = true) || sourceUrl.startsWith("https://", ignoreCase = true))
        ) {
            return@LaunchedEffect
        }
        if (isLocalLoopbackHttpUrl(sourceUrl)) {
            withTimeoutOrNull(30_000L) {
                localLoopbackStartupReady.await()
            }
            delay(1_200L)
        } else {
            delay(3_200L)
        }
        EmbeddedSubtitleTimelineLoader.prefetch(autoSyncScope, sourceUrl, playbackHeaders)
    }

    LaunchedEffect(controller, resizeMode) {
        withContext(Dispatchers.IO) {
            controller.setResizeMode(resizeMode)
        }
    }

    if (DesktopHostOs.current == DesktopHostOs.WINDOWS) {
        LaunchedEffect(
            controller,
            playerControlsState.controlsVisible,
            playerControlsState.pipWindowTitle,
        ) {
            val latest = latestControlsState.value
            withContext(Dispatchers.IO) {
                controller.updateControls(latest)
            }
            DesktopPlayerPictureInPicture.setWindowTitle(latest.pipWindowTitle)
        }
    } else {
        LaunchedEffect(controller, playerControlsState) {
            withContext(Dispatchers.IO) {
                controller.updateControls(playerControlsState)
            }
            DesktopPlayerPictureInPicture.setWindowTitle(playerControlsState.pipWindowTitle)
        }
    }

    LaunchedEffect(controller) {
        DesktopPlayerPictureInPicture.changes.drop(1).collect {
            val latest = latestControlsState.value
            withContext(Dispatchers.IO) {
                controller.updateControls(latest)
            }
        }
    }

    val mprisPlayer = remember(controller) {
        if (DesktopHostOs.current == DesktopHostOs.LINUX) {
            LinuxMprisPlayer(onCommand = { command ->
                controller.dispatchMediaPlayback(
                    when (command) {
                        LinuxMediaCommand.Play -> true
                        LinuxMediaCommand.Pause, LinuxMediaCommand.Stop -> false
                        LinuxMediaCommand.PlayPause -> null
                    },
                )
            })
        } else {
            null
        }
    }

    DisposableEffect(mprisPlayer) {
        mprisPlayer?.start()
        onDispose { mprisPlayer?.close() }
    }

    LaunchedEffect(controller) {
        AppPresenceState.current.collect { snapshot ->
            val player = snapshot as? PresenceSnapshot.Player
            controller.setNowPlayingMetadata(player?.title, player?.episodeLabel, player?.posterUrl)
            mprisPlayer?.setMetadata(player?.title, player?.episodeLabel, player?.posterUrl)
        }
    }

    LaunchedEffect(controller) {
        desktopFullscreenChanges.drop(1).collect {
            controller.onDesktopFullscreenChanged()
        }
    }

    var firstVideoFrameDrawn by remember(sourceUrl) { mutableStateOf(false) }
    LaunchedEffect(controller) {
        while (true) {
            var nextDelayMs = 250L
            if (!controller.isReleasing) {
                val snapshot = if (mprisPlayer != null) {
                    val (snap, paused) = withContext(Dispatchers.IO) {
                        controller.snapshot() to controller.isPausedForMediaControls()
                    }
                    mprisPlayer.setPlaying(!paused)
                    snap
                } else {
                    withContext(Dispatchers.IO) {
                        controller.snapshot()
                    }
                }
                if (!snapshot.isLoading && (snapshot.positionMs > 0L || snapshot.videoWidth > 0 || snapshot.durationMs > 0L)) {
                    latestLocalLoopbackStartupReady.value.complete(Unit)
                    if (DesktopHostOs.current != DesktopHostOs.WINDOWS || !streamingFriendlyMode) {
                        firstVideoFrameDrawn = true
                    }
                }
                onSnapshot(snapshot)
                val controls = latestControlsState.value
                nextDelayMs = if (
                    snapshot.isLoading ||
                    snapshot.isSeeking ||
                    controls.controlsVisible ||
                    controls.showOpeningOverlay
                ) {
                    160L
                } else {
                    450L
                }
            }
            delay(nextDelayMs)
        }
    }

    val pipChanges by DesktopPlayerPictureInPicture.changes.collectAsState()
    val isInPip = pipChanges >= 0 && DesktopPlayerPictureInPicture.isEnabled
    val useComposeVideoSurface = DesktopHostOs.current == DesktopHostOs.WINDOWS &&
        streamingFriendlyMode &&
        !isInPip
    val videoFirstFrameReady = if (useComposeVideoSurface) {
        firstVideoFrameDrawn
    } else {
        !playerControlsState.showOpeningOverlay
    }

    var creditsExpandedByUser by remember(sourceUrl, playerControlsState.nextEpisodeVisible) {
        mutableStateOf(false)
    }
    val endCreditsShrinkActive = useComposeVideoSurface &&
        playerControlsState.nextEpisodeVisible &&
        !isInPip &&
        !playerControlsState.showOpeningOverlay &&
        playerControlsState.playbackErrorMessage.isBlank() &&
        !creditsExpandedByUser
    val endCreditsShrinkProgress by animateFloatAsState(
        targetValue = if (endCreditsShrinkActive) 1f else 0f,
        animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing),
    )
    var playerContainerSize by remember { mutableStateOf(IntSize.Zero) }

    // In Windows native HWND overlay mode (ComposeDialog over SwingPanel), fractional DPI
    // rounding (e.g. 125%: round vs floor) and Windows DWM's 1-logical-px fullscreen safety
    // margin can otherwise make SkiaLayer 1-2 physical px shorter than libmpv's child HWND.
    // Inset SwingPanel by 2.dp against the pure black root Box so ComposeDialog (+1 logical
    // px overhang, still strictly < monitor height) always extends cleanly past the bottom
    // edge of the video surface with zero bright un-darkened pixels peeking out when paused.
    val matchWindowsNativeOverlayBottomInset =
        DesktopHostOs.current == DesktopHostOs.WINDOWS &&
            !isInPip &&
            !useComposeVideoSurface

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { playerContainerSize = it }
            .background(if (endCreditsShrinkProgress > 0.02f) Color(0xFF0A0C10) else Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        // SwingPanel keeps the stable AWT host. In streaming-friendly Compose video mode it
        // remains a 1x1 peer for PiP fallback while video + controls render in the single
        // Compose window so screen-sharing (Discord/OBS/Zoom) captures both reliably.
        CompositionLocalProvider(LocalDensity provides platformDensity) {
            SwingPanel(
                factory = { host },
                modifier = if (isInPip || useComposeVideoSurface || !hostFirstPaintComplete.value) {
                    Modifier
                        .align(Alignment.BottomEnd)
                        .requiredSize(1.dp)
                } else if (matchWindowsNativeOverlayBottomInset) {
                    Modifier
                        .fillMaxSize()
                        .padding(bottom = 2.dp)
                } else {
                    Modifier.fillMaxSize()
                },
                background = Color.Black,
            )
        }

        if (useComposeVideoSurface && sourceAvailable && !controller.isReleasing) {
            val creditsTransform = computeEndCreditsVideoTransform(
                progress = endCreditsShrinkProgress,
                containerW = playerContainerSize.width.toFloat(),
                containerH = playerContainerSize.height.toFloat(),
            )
            DesktopComposeVideoSurface(
                controller = controller,
                sourceKey = sourceUrl,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = creditsTransform.scale
                        scaleY = creditsTransform.scale
                        translationX = creditsTransform.translationX
                        translationY = creditsTransform.translationY
                        if (endCreditsShrinkProgress > 0.01f) {
                            clip = true
                            shape = RoundedCornerShape(creditsTransform.cornerRadiusDp.dp)
                        }
                    },
                onFirstFrameDrawn = { firstVideoFrameDrawn = true },
            )
            if (endCreditsShrinkActive && endCreditsShrinkProgress > 0.7f && playerContainerSize.width > 0 && playerContainerSize.height > 0) {
                val previewLeftPx = (playerContainerSize.width * 0.045f).roundToInt()
                val previewTopPx = (playerContainerSize.height * 0.08f + playerContainerSize.height * 0.54f).roundToInt() + 8
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .offset { IntOffset(previewLeftPx, previewTopPx) }
                        .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(999.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                        .clickable {
                            creditsExpandedByUser = true
                            latestOnPlayerControlsEvent.value("dismissNextEpisode", 0.0)
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "Watch Credits",
                        color = Color.White,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        // Placeholder overlay shown when video has moved to PiP window
        if (isInPip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(24.dp),
                ) {
                    Text(
                        text = playerControlsState.pipPlaceholderTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { DesktopPlayerPictureInPicture.clear() },
                    ) {
                        Text(playerControlsState.pipRestoreLabel)
                    }
                }
            }
        }

        if (useComposeVideoSurface && !controller.isReleasing) {
            DesktopInlinePlayerOverlay(
                controller = controller,
                state = playerControlsState,
                videoFirstFrameReady = videoFirstFrameReady,
                onScrubChange = { latestOnPlayerControlsScrubChange.value(it) },
                onScrubFinished = { latestOnPlayerControlsScrubFinished.value(it) },
                onRetryPlayback = {
                    latestOnError.value(null)
                    controller.retry()
                },
            )
        } else if (DesktopHostOs.current == DesktopHostOs.WINDOWS &&
            (hostFirstPaintComplete.value || isInPip) &&
            !controller.isReleasing
        ) {
            DesktopNativePlayerOverlay(
                host = host,
                controller = controller,
                state = playerControlsState,
                isInPip = isInPip,
                videoFirstFrameReady = videoFirstFrameReady,
                onScrubChange = { latestOnPlayerControlsScrubChange.value(it) },
                onScrubFinished = { latestOnPlayerControlsScrubFinished.value(it) },
                onRetryPlayback = {
                    latestOnError.value(null)
                    controller.retry()
                },
            )
        }
    }
}

@Composable
private fun DesktopStubPlayerSurface(
    modifier: Modifier,
    initialPositionRequestKey: String?,
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
) {
    val controller = remember { DesktopStubPlayerController() }

    LaunchedEffect(controller) {
        onControllerReady(controller)
        onSnapshot(PlayerPlaybackSnapshot(isLoading = false))
    }

    LaunchedEffect(initialPositionRequestKey) {
        initialPositionRequestKey?.let { key -> onInitialPositionHandled(key, false) }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = "Desktop in-app playback is not available yet.",
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

private class DesktopStubPlayerController : PlayerEngineController {
    override fun play() = Unit
    override fun pause() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun seekBy(offsetMs: Long) = Unit
    override fun retry() = Unit
    override fun setPlaybackSpeed(speed: Float) = Unit
    override fun getAudioTracks(): List<AudioTrack> = emptyList()
    override fun getSubtitleTracks(): List<SubtitleTrack> = emptyList()
    override fun applyAudioLanguagePreferences(languages: List<String>) = Unit
    override fun selectAudioTrack(index: Int) = Unit
    override fun selectSubtitleTrack(index: Int) = Unit
    override fun setSubtitleUri(url: String) = Unit
    override fun clearExternalSubtitle() = Unit
    override fun clearExternalSubtitleAndSelect(trackIndex: Int) = Unit
}
