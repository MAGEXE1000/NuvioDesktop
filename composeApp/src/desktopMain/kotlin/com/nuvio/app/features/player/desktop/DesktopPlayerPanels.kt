package com.nuvio.app.features.player.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.desktopSmoothWheelScroll
import com.nuvio.app.features.player.AudioTrack
import com.nuvio.app.features.autosync.AutoSyncState
import com.nuvio.app.features.autosync.AutoSyncSyncedSubtitle
import com.nuvio.app.features.player.BuiltInSubtitleFonts
import com.nuvio.app.features.player.NightMode
import com.nuvio.app.features.player.PlayerControlChapter
import com.nuvio.app.features.player.PlayerControlEpisodeItem
import com.nuvio.app.features.player.PlayerControlFilterItem
import com.nuvio.app.features.player.PlayerControlSourceItem
import com.nuvio.app.features.player.PlayerControlsState
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.player.SubtitleColorSwatches
import java.net.URLEncoder
import kotlin.math.abs
import kotlin.math.roundToInt

internal enum class DesktopPlayerModal {
    None,
    More,
    Speed,
    Audio,
    Subtitles,
    Sources,
    Episodes,
    Chapters,
    StreamInfo,
    Picture,
    Shortcuts,
    SubmitIntro,
    Party,
    SleepTimer,
}

internal data class DesktopPlayerThemeColors(
    val accent: Color,
    val onAccent: Color,
    val focus: Color,
    val selectedSurface: Color,
    val surfaceElevated: Color,
    val surfaceCard: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val borderDefault: Color,
    val danger: Color,
)

@Composable
internal fun rememberDesktopPlayerThemeColors(state: PlayerControlsState): DesktopPlayerThemeColors =
    remember(
        state.themeAccentColor,
        state.themeOnAccentColor,
        state.themeFocusColor,
        state.themeSelectedSurfaceColor,
        state.themeSurfaceElevatedColor,
        state.themeSurfaceCardColor,
        state.themeTextPrimaryColor,
        state.themeTextSecondaryColor,
        state.themeTextMutedColor,
        state.themeBorderDefaultColor,
        state.themeDangerColor,
    ) {
        DesktopPlayerThemeColors(
            accent = parsePlayerCssColor(state.themeAccentColor, Color(0xFF2F6FED)),
            onAccent = parsePlayerCssColor(state.themeOnAccentColor, Color.White),
            focus = parsePlayerCssColor(state.themeFocusColor, Color(0xFF9ECAFF)),
            selectedSurface = parsePlayerCssColor(state.themeSelectedSurfaceColor, Color(0xFF26384F)),
            surfaceElevated = parsePlayerCssColor(state.themeSurfaceElevatedColor, Color(0xFF16171D)).copy(alpha = 0.94f),
            surfaceCard = parsePlayerCssColor(state.themeSurfaceCardColor, Color.White.copy(alpha = 0.08f)),
            textPrimary = parsePlayerCssColor(state.themeTextPrimaryColor, Color.White),
            textSecondary = parsePlayerCssColor(state.themeTextSecondaryColor, Color.White.copy(alpha = 0.72f)),
            textMuted = parsePlayerCssColor(state.themeTextMutedColor, Color.White.copy(alpha = 0.60f)),
            borderDefault = parsePlayerCssColor(state.themeBorderDefaultColor, Color.White.copy(alpha = 0.12f)),
            danger = parsePlayerCssColor(state.themeDangerColor, Color(0xFFE5484D)),
        )
    }

internal fun parsePlayerCssColor(raw: String, fallback: Color): Color {
    val value = raw.trim()
    if (value.isEmpty()) return fallback
    if (value.startsWith('#')) {
        val hex = value.drop(1)
        val parsed = hex.toLongOrNull(16) ?: return fallback
        return when (hex.length) {
            6 -> Color(
                red = ((parsed shr 16) and 0xFF).toInt(),
                green = ((parsed shr 8) and 0xFF).toInt(),
                blue = (parsed and 0xFF).toInt(),
                alpha = 255,
            )
            8 -> Color(
                alpha = ((parsed shr 24) and 0xFF).toInt(),
                red = ((parsed shr 16) and 0xFF).toInt(),
                green = ((parsed shr 8) and 0xFF).toInt(),
                blue = (parsed and 0xFF).toInt(),
            )
            else -> fallback
        }
    }
    if (value.startsWith("rgba(", ignoreCase = true) || value.startsWith("rgb(", ignoreCase = true)) {
        val inner = value.substringAfter('(').substringBefore(')').split(',')
        if (inner.size >= 3) {
            val r = inner[0].trim().toFloatOrNull()?.roundToInt()?.coerceIn(0, 255) ?: return fallback
            val g = inner[1].trim().toFloatOrNull()?.roundToInt()?.coerceIn(0, 255) ?: return fallback
            val b = inner[2].trim().toFloatOrNull()?.roundToInt()?.coerceIn(0, 255) ?: return fallback
            val a = inner.getOrNull(3)?.trim()?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f
            return Color(r / 255f, g / 255f, b / 255f, a)
        }
    }
    return fallback
}

@Composable
internal fun DesktopPlayerModalHost(
    modal: DesktopPlayerModal,
    state: PlayerControlsState,
    positionMs: Long,
    durationMs: Long,
    currentSpeed: Float,
    audioTracks: List<AudioTrack>,
    showStatsHud: Boolean,
    pictureState: DesktopVideoPictureState,
    theme: DesktopPlayerThemeColors,
    onDismiss: () -> Unit,
    onSendEvent: (String, Double) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectAudioTrack: (Int) -> Unit,
    onToggleStatsHud: () -> Unit,
    onPictureStateChange: (DesktopVideoPictureState) -> Unit,
    onResetPictureState: () -> Unit,
    getPositionMs: () -> Long = { positionMs },
    audioEnhancement: DesktopAudioEnhancementState = DesktopAudioEnhancementState(),
    onNightModeChange: (NightMode) -> Unit = {},
    onVoiceBoostChange: (Boolean) -> Unit = {},
    onAudioAmplificationChange: (Int) -> Unit = {},
    sleepTimer: DesktopSleepTimerState = DesktopSleepTimerState(),
    onSelectSleepTimer: (DesktopSleepTimerState) -> Unit = {},
    useLocalSmoothWheel: Boolean = false,
    onOpenModal: (DesktopPlayerModal) -> Unit = {},
    onBack: (() -> Unit)? = null,
    onCycleResizeMode: () -> Unit = {},
    onWhatDidTheySay: () -> Unit = {},
    onScreenshot: () -> Unit = {},
) {
    var renderedModal by remember { mutableStateOf(DesktopPlayerModal.None) }
    if (modal != DesktopPlayerModal.None) {
        renderedModal = modal
    }
    val isModalVisible = !state.showP2pConsent && modal != DesktopPlayerModal.None

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = state.showP2pConsent,
            enter = fadeIn(tween(150, easing = PlayerEaseOut)),
            exit = fadeOut(tween(110, easing = PlayerEaseIn)),
            modifier = Modifier.fillMaxSize(),
        ) {
            P2pConsentOverlayModal(
                state = state,
                theme = theme,
                onDismiss = {
                    onSendEvent("cancelP2pForPlayerControls", 0.0)
                },
                onSendEvent = onSendEvent,
            )
        }

        // Scrim backdrop
        val scrimInteraction = remember { MutableInteractionSource() }
        AnimatedVisibility(
            visible = isModalVisible,
            enter = fadeIn(tween(150, easing = PlayerEaseOut)),
            exit = fadeOut(tween(110, easing = PlayerEaseIn)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.42f))
                    .clickable(interactionSource = scrimInteraction, indication = null, onClick = onDismiss),
            )
        }

        // Modal surface: Apple TV+ / Infuse smooth spring entrance + 0.97 -> 1.0 scale (zero blur)
        val alignment = when (renderedModal) {
            DesktopPlayerModal.Subtitles -> Alignment.Center
            else -> Alignment.CenterEnd
        }
        AnimatedVisibility(
            visible = isModalVisible,
            enter = fadeIn(tween(180, easing = PlayerEaseOut)) +
                slideInVertically(
                    animationSpec = spring(
                        dampingRatio = 0.84f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                ) { 22 } +
                scaleIn(
                    animationSpec = spring(
                        dampingRatio = 0.84f,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                    initialScale = 0.97f,
                ),
            exit = fadeOut(tween(120, easing = PlayerEaseIn)) +
                slideOutVertically(tween(120, easing = PlayerEaseIn)) { 14 } +
                scaleOut(tween(120, easing = PlayerEaseIn), targetScale = 0.97f),
            modifier = Modifier
                .align(alignment)
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
            Box(
                modifier = Modifier
                    .then(if (useLocalSmoothWheel) Modifier.desktopSmoothWheelScroll(enabled = true) else Modifier)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            ) {
                when (renderedModal) {
                    DesktopPlayerModal.More -> MoreToolsSidePanel(
                        state = state,
                        currentSpeed = currentSpeed,
                        sleepTimer = sleepTimer,
                        theme = theme,
                        onSelectSpeed = onSelectSpeed,
                        onCycleResizeMode = onCycleResizeMode,
                        onWhatDidTheySay = {
                            onDismiss()
                            onWhatDidTheySay()
                        },
                        onOpenModal = onOpenModal,
                        onScreenshot = {
                            onDismiss()
                            onScreenshot()
                        },
                        onDismiss = onDismiss,
                    )
                    DesktopPlayerModal.Speed -> SpeedRailPanel(
                        state = state,
                        currentSpeed = currentSpeed,
                        theme = theme,
                        onSelectSpeed = onSelectSpeed,
                        onBack = onBack,
                        onDismiss = onDismiss,
                    )
                    DesktopPlayerModal.Audio -> AudioTracksRailPanel(
                        state = state,
                        audioTracks = audioTracks,
                        audioEnhancement = audioEnhancement,
                        theme = theme,
                        onSelectAudioTrack = onSelectAudioTrack,
                        onNightModeChange = onNightModeChange,
                        onVoiceBoostChange = onVoiceBoostChange,
                        onAudioAmplificationChange = onAudioAmplificationChange,
                    )
                    DesktopPlayerModal.SleepTimer -> SleepTimerSidePanel(
                        sleepTimer = sleepTimer,
                        theme = theme,
                        onSelectSleepTimer = onSelectSleepTimer,
                        onBack = onBack,
                        onDismiss = onDismiss,
                    )
                    DesktopPlayerModal.Subtitles -> SubtitlesMultiRailPanel(
                        state = state,
                        theme = theme,
                        getPositionMs = getPositionMs,
                        onDismiss = onDismiss,
                        onSendEvent = onSendEvent,
                    )
                    DesktopPlayerModal.Sources -> SourcesSidePanel(
                        state = state,
                        theme = theme,
                        onDismiss = onDismiss,
                        onSendEvent = onSendEvent,
                    )
                    DesktopPlayerModal.Episodes -> EpisodesSidePanel(
                        state = state,
                        theme = theme,
                        onDismiss = onDismiss,
                        onSendEvent = onSendEvent,
                    )
                    DesktopPlayerModal.Chapters -> ChaptersSidePanel(
                        state = state,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        theme = theme,
                        onBack = onBack,
                        onDismiss = onDismiss,
                        onSendEvent = onSendEvent,
                    )
                    DesktopPlayerModal.StreamInfo -> StreamInfoSidePanel(
                        state = state,
                        showStatsHud = showStatsHud,
                        theme = theme,
                        onToggleStatsHud = onToggleStatsHud,
                        onBack = onBack,
                        onDismiss = onDismiss,
                    )
                    DesktopPlayerModal.Picture -> PictureSidePanel(
                        pictureState = pictureState,
                        theme = theme,
                        onPictureStateChange = onPictureStateChange,
                        onReset = onResetPictureState,
                        onBack = onBack,
                        onDismiss = onDismiss,
                    )
                    DesktopPlayerModal.Shortcuts -> ShortcutsSidePanel(
                        theme = theme,
                        onBack = onBack,
                        onDismiss = onDismiss,
                    )
                    DesktopPlayerModal.SubmitIntro -> SubmitIntroSidePanel(
                        state = state,
                        positionMs = positionMs,
                        theme = theme,
                        onDismiss = onDismiss,
                        onSendEvent = onSendEvent,
                    )
                    DesktopPlayerModal.Party -> WatchPartySidePanel(
                        state = state,
                        theme = theme,
                        onDismiss = onDismiss,
                        onSendEvent = onSendEvent,
                    )
                    DesktopPlayerModal.None -> Unit
                }
            }
        }
    }
}

@Composable
private fun PanelSurface(
    theme: DesktopPlayerThemeColors,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = modifier,
        shape = shape,
        color = theme.surfaceElevated.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
        shadowElevation = 0.dp,
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            content = content,
        )
    }
}

@Composable
private fun PanelBackButton(
    theme: DesktopPlayerThemeColors,
    backLabel: String = "Back",
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = Color.White.copy(alpha = if (hovered) 0.18f else 0.08f)
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(bg)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = DesktopPlayerIcons.Back,
            contentDescription = backLabel.ifBlank { "Back" },
            tint = theme.textPrimary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun PanelHeaderRow(
    title: String,
    theme: DesktopPlayerThemeColors,
    leadingAction: (@Composable () -> Unit)? = null,
    trailingAction: (@Composable () -> Unit)? = null,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        leadingAction?.invoke()
        Text(
            text = title,
            color = theme.textPrimary,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailingAction?.invoke()
        val closeInteraction = remember { MutableInteractionSource() }
        val closeHovered by closeInteraction.collectIsHoveredAsState()
        val closeBg = Color.White.copy(alpha = if (closeHovered) 0.18f else 0.08f)
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(closeBg)
                .hoverable(closeInteraction)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(interactionSource = closeInteraction, indication = null, onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = DesktopPlayerIcons.Close,
                contentDescription = null,
                tint = theme.textPrimary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MoreToolsSidePanel(
    state: PlayerControlsState,
    currentSpeed: Float,
    sleepTimer: DesktopSleepTimerState,
    theme: DesktopPlayerThemeColors,
    onSelectSpeed: (Float) -> Unit,
    onCycleResizeMode: () -> Unit,
    onWhatDidTheySay: () -> Unit,
    onOpenModal: (DesktopPlayerModal) -> Unit,
    onScreenshot: () -> Unit,
    onDismiss: () -> Unit,
) {
    val speeds = remember { listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f) }
    val activeSleepBadge = sleepTimer.formatBadgeText(System.currentTimeMillis())

    PanelSurface(
        theme = theme,
        modifier = Modifier
            .width(340.dp)
            .heightIn(max = 580.dp),
    ) {
        PanelHeaderRow(
            title = "More Tools",
            theme = theme,
            onClose = onDismiss,
        )
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StyleSectionCard(theme) {
                Text(
                    text = state.speedPanelTitle,
                    color = theme.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    speeds.forEach { speed ->
                        val selected = abs(currentSpeed - speed) < 0.02f
                        val label = if (speed == 1f) "1x" else "${speed.toString().trimEnd('0').trimEnd('.')}x"
                        SmallPillButton(
                            label = label,
                            theme = theme,
                            highlighted = selected,
                        ) { onSelectSpeed(speed) }
                    }
                }
            }

            MoreToolRowItem(
                icon = DesktopPlayerIcons.Aspect,
                label = "Aspect Ratio",
                trailing = state.resizeModeLabel,
                theme = theme,
                onClick = onCycleResizeMode,
            )
            MoreToolRowItem(
                icon = DesktopPlayerIcons.Replay,
                label = "What Did They Say? (-8s)",
                trailing = "W",
                theme = theme,
                onClick = onWhatDidTheySay,
            )
            MoreToolRowItem(
                icon = DesktopPlayerIcons.SleepTimer,
                label = "Sleep Timer",
                trailing = activeSleepBadge ?: "T",
                highlighted = sleepTimer.mode != SleepTimerMode.OFF,
                theme = theme,
                onClick = { onOpenModal(DesktopPlayerModal.SleepTimer) },
            )
            MoreToolRowItem(
                icon = DesktopPlayerIcons.Tune,
                label = "Picture & HDR",
                trailing = "V",
                theme = theme,
                onClick = { onOpenModal(DesktopPlayerModal.Picture) },
            )
            if (state.chapters.isNotEmpty()) {
                MoreToolRowItem(
                    icon = DesktopPlayerIcons.Chapters,
                    label = state.chaptersLabel,
                    trailing = "${state.chapters.size}",
                    theme = theme,
                    onClick = { onOpenModal(DesktopPlayerModal.Chapters) },
                )
            }
            MoreToolRowItem(
                icon = DesktopPlayerIcons.Camera,
                label = "Take Screenshot",
                trailing = "S",
                theme = theme,
                onClick = onScreenshot,
            )
            MoreToolRowItem(
                icon = DesktopPlayerIcons.Info,
                label = "Stream Info & Stats",
                trailing = "I",
                theme = theme,
                onClick = { onOpenModal(DesktopPlayerModal.StreamInfo) },
            )
            MoreToolRowItem(
                icon = DesktopPlayerIcons.Build,
                label = "Keyboard Shortcuts",
                trailing = "H",
                theme = theme,
                onClick = { onOpenModal(DesktopPlayerModal.Shortcuts) },
            )
        }
    }
}

@Composable
private fun MoreToolRowItem(
    icon: ImageVector,
    label: String,
    trailing: String,
    theme: DesktopPlayerThemeColors,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val bgColor = when {
        highlighted -> theme.selectedSurface
        pressed -> Color.White.copy(alpha = 0.16f)
        hovered -> Color.White.copy(alpha = 0.13f)
        else -> theme.surfaceCard
    }
    val borderColor = when {
        highlighted -> theme.focus.copy(alpha = 0.55f)
        hovered -> Color.White.copy(alpha = 0.16f)
        else -> Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (highlighted) theme.accent else theme.textSecondary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            color = theme.textPrimary,
            fontSize = 13.sp,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (trailing.isNotBlank()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (highlighted) theme.accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.10f))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            ) {
                Text(
                    text = trailing,
                    color = if (highlighted) theme.accent else theme.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun SpeedRailPanel(
    state: PlayerControlsState,
    currentSpeed: Float,
    theme: DesktopPlayerThemeColors,
    onSelectSpeed: (Float) -> Unit,
    onBack: (() -> Unit)? = null,
    onDismiss: () -> Unit = {},
) {
    val speeds = remember { listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f) }
    PanelSurface(
        theme = theme,
        modifier = Modifier
            .width(300.dp)
            .heightIn(max = 520.dp),
    ) {
        PanelHeaderRow(
            title = state.speedPanelTitle,
            theme = theme,
            leadingAction = onBack?.let { { PanelBackButton(theme, state.backLabel, it) } },
            onClose = onDismiss,
        )
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(speeds) { speed ->
                val selected = abs(currentSpeed - speed) < 0.02f
                val label = if (speed == 1f) "1x" else "${speed.toString().trimEnd('0').trimEnd('.')}x"
                TrackRowItem(
                    label = label,
                    selected = selected,
                    theme = theme,
                    onClick = { onSelectSpeed(speed) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AudioTracksRailPanel(
    state: PlayerControlsState,
    audioTracks: List<AudioTrack>,
    audioEnhancement: DesktopAudioEnhancementState,
    theme: DesktopPlayerThemeColors,
    onSelectAudioTrack: (Int) -> Unit,
    onNightModeChange: (NightMode) -> Unit,
    onVoiceBoostChange: (Boolean) -> Unit,
    onAudioAmplificationChange: (Int) -> Unit,
) {
    PanelSurface(
        theme = theme,
        modifier = Modifier
            .width(400.dp)
            .heightIn(max = 580.dp),
    ) {
        Text(
            text = state.audioTracksPanelTitle,
            color = theme.textPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (audioTracks.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = state.noAudioTracksLabel,
                        color = theme.textMuted,
                        fontSize = 14.sp,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    audioTracks.forEach { track ->
                        val label = track.label.ifBlank {
                            track.language?.takeIf(String::isNotBlank) ?: "Track ${track.index + 1}"
                        }
                        TrackRowItem(
                            label = label,
                            selected = track.isSelected,
                            theme = theme,
                            onClick = { onSelectAudioTrack(track.index) },
                        )
                    }
                }
            }

            StyleSectionCard(theme) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Audio Enhancement",
                        color = theme.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (audioEnhancement.isModified) {
                        SmallPillButton("Reset", theme) {
                            onNightModeChange(NightMode.OFF)
                            onVoiceBoostChange(false)
                            onAudioAmplificationChange(0)
                        }
                    }
                }
                Text(
                    text = "Night Mode (lifts quiet dialogue, tames explosions)",
                    color = theme.textMuted,
                    fontSize = 11.sp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        NightMode.OFF to "Off",
                        NightMode.LIGHT to "Light",
                        NightMode.MEDIUM to "Medium",
                        NightMode.STRONG to "Strong",
                    ).forEach { (mode, label) ->
                        SmallPillButton(
                            label = label,
                            theme = theme,
                            highlighted = audioEnhancement.nightMode == mode,
                        ) { onNightModeChange(mode) }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Voice Boost (Clarity EQ)", color = theme.textPrimary, fontSize = 12.sp)
                    SmallPillButton(
                        label = if (audioEnhancement.voiceBoost) state.onLabel else state.offLabel,
                        theme = theme,
                        highlighted = audioEnhancement.voiceBoost,
                    ) { onVoiceBoostChange(!audioEnhancement.voiceBoost) }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Volume Boost", color = theme.textPrimary, fontSize = 12.sp)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StepCircleButton("-", theme) {
                            onAudioAmplificationChange((audioEnhancement.amplificationDb - 2).coerceIn(0, 12))
                        }
                        Text(
                            text = if (audioEnhancement.amplificationDb > 0) "+${audioEnhancement.amplificationDb} dB" else "0 dB",
                            color = theme.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        StepCircleButton("+", theme) {
                            onAudioAmplificationChange((audioEnhancement.amplificationDb + 2).coerceIn(0, 12))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SleepTimerSidePanel(
    sleepTimer: DesktopSleepTimerState,
    theme: DesktopPlayerThemeColors,
    onSelectSleepTimer: (DesktopSleepTimerState) -> Unit,
    onBack: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(sleepTimer.mode, sleepTimer.expiresAtEpochMs) {
        while (sleepTimer.mode == SleepTimerMode.DURATION) {
            nowMs = System.currentTimeMillis()
            kotlinx.coroutines.delay(1_000L)
        }
    }
    PanelSurface(
        theme = theme,
        modifier = Modifier
            .width(340.dp)
            .heightIn(max = 520.dp),
    ) {
        PanelHeaderRow(
            title = "Sleep Timer",
            theme = theme,
            leadingAction = onBack?.let { { PanelBackButton(theme, "Back", it) } },
            onClose = onDismiss,
        )
        if (sleepTimer.mode != SleepTimerMode.OFF) {
            StyleSectionCard(theme) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val statusText = when (sleepTimer.mode) {
                        SleepTimerMode.DURATION -> "Stopping in ${DesktopSleepTimerState.formatCountdown(sleepTimer.remainingMs(nowMs))}"
                        SleepTimerMode.END_OF_CONTENT -> "Stopping at end of video"
                        SleepTimerMode.OFF -> ""
                    }
                    Text(statusText, color = theme.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    if (sleepTimer.mode == SleepTimerMode.DURATION) {
                        SmallPillButton("+15m", theme) {
                            val now = System.currentTimeMillis()
                            onSelectSleepTimer(DesktopSleepTimerState.extendDuration(sleepTimer, now, 15))
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TrackRowItem(
                label = "Off",
                selected = sleepTimer.mode == SleepTimerMode.OFF,
                theme = theme,
            ) {
                onSelectSleepTimer(DesktopSleepTimerState())
                if (onBack == null) onDismiss()
            }
            listOf(15, 30, 45, 60).forEach { minutes ->
                val activeMinutes = if (sleepTimer.mode == SleepTimerMode.DURATION) {
                    ((sleepTimer.remainingMs(nowMs) + 59_999L) / 60_000L).toInt()
                } else {
                    -1
                }
                TrackRowItem(
                    label = "$minutes minutes",
                    selected = sleepTimer.mode == SleepTimerMode.DURATION && activeMinutes in (minutes - 1)..minutes,
                    theme = theme,
                ) {
                    onSelectSleepTimer(DesktopSleepTimerState.startDuration(System.currentTimeMillis(), minutes))
                    if (onBack == null) onDismiss()
                }
            }
            TrackRowItem(
                label = "End of Episode / Movie",
                selected = sleepTimer.mode == SleepTimerMode.END_OF_CONTENT,
                theme = theme,
            ) {
                onSelectSleepTimer(DesktopSleepTimerState.startEndOfContent())
                if (onBack == null) onDismiss()
            }
        }
    }
}

@Composable
private fun TrackRowItem(
    label: String,
    selected: Boolean,
    theme: DesktopPlayerThemeColors,
    trailing: String? = null,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val bgColor = when {
        selected -> theme.selectedSurface
        pressed -> Color.White.copy(alpha = 0.16f)
        hovered -> Color.White.copy(alpha = 0.13f)
        else -> theme.surfaceCard
    }
    val borderColor = when {
        selected -> theme.focus.copy(alpha = 0.55f)
        hovered -> Color.White.copy(alpha = 0.16f)
        else -> Color.Transparent
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .border(
                width = 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(12.dp),
            )
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            color = theme.textPrimary,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!trailing.isNullOrBlank()) {
            Text(
                text = trailing,
                color = theme.textMuted,
                fontSize = 12.sp,
            )
        }
        if (selected) {
            Icon(
                imageVector = DesktopPlayerIcons.Check,
                contentDescription = null,
                tint = theme.accent,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubtitlesMultiRailPanel(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    getPositionMs: () -> Long,
    onDismiss: () -> Unit,
    onSendEvent: (String, Double) -> Unit,
) {
    var activeLanguageKey by remember(state.selectedSubtitleLanguageKey, state.subtitleLanguageItems) {
        val selected = state.subtitleLanguageItems.firstOrNull { it.isSelected }?.key
            ?: state.subtitleLanguageItems.firstOrNull { it.key == state.selectedSubtitleLanguageKey }?.key
            ?: state.subtitleOptionItems.firstOrNull { it.isSelected }?.languageKey
            ?: "__off__"
        mutableStateOf(selected)
    }
    var pendingOptionId by remember(state.selectedSubtitleOptionId, state.subtitleOptionItems) {
        mutableStateOf(
            state.selectedSubtitleOptionId.ifBlank {
                state.subtitleOptionItems.firstOrNull { it.isSelected }?.id.orEmpty()
            },
        )
    }
    var activeSubTab by remember { mutableIntStateOf(0) } // 0 = Tracks, 1 = Style
    var showFontPicker by remember { mutableStateOf(false) }
    var showAiKeyEditor by remember { mutableStateOf(false) }
    val savedAiKey by DesktopSubtitleAiKeyStore.apiKey.collectAsState()
    var aiKeyDraft by remember(savedAiKey) { mutableStateOf(savedAiKey) }
    val autoTranslateNoSpanish by DesktopSubtitleAiKeyStore.autoTranslateWhenNoSpanish.collectAsState()
    val translationState by DesktopLatAmSubtitleTranslator.state.collectAsState()

    val activeOptions = remember(state.subtitleOptionItems, activeLanguageKey) {
        state.subtitleOptionItems.filter { it.languageKey == activeLanguageKey }
    }
    val hasActiveTrack = activeLanguageKey != "__off__" &&
        activeOptions.any { it.id == pendingOptionId || (pendingOptionId.isBlank() && it.isSelected) }
    val hasAnyAddonSubtitle = remember(state.subtitleOptionItems) {
        state.subtitleOptionItems.any { it.kind != "builtIn" && it.languageKey != "__off__" }
    }

    PanelSurface(
        theme = theme,
        modifier = Modifier
            .widthIn(min = 680.dp, max = 840.dp)
            .fillMaxWidth(0.82f)
            .heightIn(max = 620.dp),
    ) {
        PanelHeaderRow(
            title = state.subtitlesPanelTitle,
            theme = theme,
            trailingAction = {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SmallPillButton(
                        label = state.subtitlesLabel,
                        theme = theme,
                        highlighted = activeSubTab == 0,
                    ) { activeSubTab = 0 }
                    SmallPillButton(
                        label = state.subtitleStyleTabLabel,
                        theme = theme,
                        highlighted = activeSubTab == 1,
                    ) { activeSubTab = 1 }
                }
            },
            onClose = onDismiss,
        )

        if (activeSubTab == 0) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Languages Rail
                    Column(
                        modifier = Modifier
                            .width(190.dp)
                            .fillMaxHeight(),
                    ) {
                        Text(
                            text = state.subtitleLanguagesLabel,
                            color = theme.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        LazyColumn(
                            modifier = Modifier.weight(1f, fill = false),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(state.subtitleLanguageItems, key = { it.key }) { item ->
                                TrackRowItem(
                                    label = item.label,
                                    selected = item.key == activeLanguageKey,
                                    trailing = if (item.count > 0) item.count.toString() else null,
                                    theme = theme,
                                    onClick = {
                                        activeLanguageKey = item.key
                                        val matching = state.subtitleOptionItems.filter { it.languageKey == item.key }
                                        if (matching.none { it.id == pendingOptionId }) {
                                            pendingOptionId = ""
                                        }
                                        onSendEvent("subtitleVisibility", 1.0)
                                        if (item.key == "__off__") {
                                            onSendEvent("selectBuiltInSubtitleTrack", -1.0)
                                        }
                                    },
                                )
                            }
                        }
                    }

                    // Options Rail (spacious right column)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        Text(
                            text = state.subtitlesLabel,
                            color = theme.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                        when {
                            activeLanguageKey == "__off__" -> {
                                EmptyRailMessage(state.noneLabel, theme)
                            }
                            activeOptions.isEmpty() && state.isLoadingAddonSubtitles -> {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        color = theme.accent,
                                        modifier = Modifier.size(28.dp),
                                        strokeWidth = 2.5.dp,
                                    )
                                }
                            }
                            activeOptions.isEmpty() -> {
                                EmptyRailMessage(state.noSubtitlesLabel, theme)
                            }
                            else -> {
                                LazyColumn(
                                    modifier = Modifier.weight(1f, fill = false),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    items(activeOptions, key = { it.id }) { option ->
                                        val selected = option.id == pendingOptionId ||
                                            (pendingOptionId.isBlank() && option.isSelected)
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(if (selected) theme.selectedSurface else theme.surfaceCard)
                                                .border(
                                                    1.dp,
                                                    if (selected) theme.focus.copy(alpha = 0.55f) else Color.Transparent,
                                                    RoundedCornerShape(12.dp),
                                                )
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .clickable {
                                                    pendingOptionId = option.id
                                                    onSendEvent("subtitleVisibility", 1.0)
                                                    if (option.kind == "builtIn") {
                                                        onSendEvent("selectBuiltInSubtitleTrack", option.index.toDouble())
                                                    } else {
                                                        onSendEvent("selectAddonSubtitle", option.index.toDouble())
                                                    }
                                                }
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(3.dp),
                                            ) {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = option.sourceLabel,
                                                        color = theme.textMuted,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    if (option.isAutoSynced) {
                                                        Text(
                                                            text = state.autoSyncedLabel,
                                                            color = theme.accent,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1,
                                                        )
                                                    }
                                                    if (option.formatBadge.isNotBlank()) {
                                                        Box(
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(6.dp))
                                                                .background(Color.White.copy(alpha = 0.12f))
                                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                                        ) {
                                                            Text(
                                                                text = option.formatBadge,
                                                                color = theme.textPrimary,
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                maxLines = 1,
                                                            )
                                                        }
                                                    }
                                                }
                                                Text(
                                                    text = option.title,
                                                    color = theme.textPrimary,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (option.metadata.isNotBlank()) {
                                                    Text(
                                                        text = option.metadata,
                                                        color = theme.textSecondary,
                                                        fontSize = 12.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            if (selected) {
                                                Icon(
                                                    imageVector = DesktopPlayerIcons.Check,
                                                    contentDescription = null,
                                                    tint = theme.accent,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Full-Width Bottom Auto-Sync, LatAm Translation & Timing Bar
                if (hasActiveTrack || hasAnyAddonSubtitle) {
                    val autoSyncStatus by AutoSyncSyncedSubtitle.status.collectAsState()
                    val isSyncing = autoSyncStatus?.state == AutoSyncState.IN_PROGRESS
                    val isSynced = autoSyncStatus?.state == AutoSyncState.SYNCED ||
                        autoSyncStatus?.state == AutoSyncState.NOT_NEEDED
                    val canSync = hasAnyAddonSubtitle || state.hasSelectedAddonSubtitle

                    val isTranslating = translationState.phase == DesktopSubtitleTranslationPhase.TRANSLATING
                    val isTranslationReady = translationState.phase == DesktopSubtitleTranslationPhase.PRIORITY_READY ||
                        translationState.phase == DesktopSubtitleTranslationPhase.COMPLETED
                    val activeProvider = remember(savedAiKey) { detectSubtitleAiProvider(savedAiKey) }

                    val syncButtonLabel = when {
                        isSyncing -> "Syncing..."
                        autoSyncStatus?.state == AutoSyncState.SYNCED -> "Subtitles Synced"
                        autoSyncStatus?.state == AutoSyncState.NOT_NEEDED -> "Already in Sync"
                        else -> "Auto-Sync Subtitles"
                    }
                    val translateButtonLabel = when (translationState.phase) {
                        DesktopSubtitleTranslationPhase.TRANSLATING -> "Español (MX) ${translationState.progressPercent}%"
                        DesktopSubtitleTranslationPhase.PRIORITY_READY -> "Español (MX) ${translationState.progressPercent}%"
                        DesktopSubtitleTranslationPhase.COMPLETED -> "Español (MX)"
                        else -> "Español (MX)"
                    }

                    StyleSectionCard(theme) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (hasActiveTrack) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            when {
                                                isSynced -> theme.accent.copy(alpha = 0.22f)
                                                canSync -> theme.accent
                                                else -> Color.White.copy(alpha = 0.08f)
                                            },
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = when {
                                                isSynced -> theme.accent.copy(alpha = 0.7f)
                                                canSync -> theme.accent
                                                else -> Color.White.copy(alpha = 0.12f)
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                        )
                                        .then(
                                            if (canSync && !isSyncing) {
                                                Modifier
                                                    .pointerHoverIcon(PointerIcon.Hand)
                                                    .clickable {
                                                        onSendEvent("subtitleOneClickAutoSync", 0.0)
                                                    }
                                            } else {
                                                Modifier
                                            },
                                        )
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    when {
                                        isSyncing -> {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(14.dp),
                                                strokeWidth = 2.dp,
                                                color = if (isSynced) theme.accent else theme.onAccent,
                                            )
                                        }
                                        isSynced -> {
                                            Icon(
                                                imageVector = DesktopPlayerIcons.Check,
                                                contentDescription = null,
                                                tint = theme.accent,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                        else -> {
                                            Icon(
                                                imageVector = DesktopPlayerIcons.AutoSync,
                                                contentDescription = null,
                                                tint = if (canSync) theme.onAccent else theme.textMuted,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    }
                                    Text(
                                        text = syncButtonLabel,
                                        color = when {
                                            isSynced -> theme.accent
                                            canSync -> theme.onAccent
                                            else -> theme.textMuted
                                        },
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                    )
                                }
                            }

                            // 1-Click Mexican / Latin American Spanish Progressive Translator
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        when {
                                            isTranslationReady -> theme.accent.copy(alpha = 0.22f)
                                            hasAnyAddonSubtitle || hasActiveTrack -> Color.White.copy(alpha = 0.12f)
                                            else -> Color.White.copy(alpha = 0.06f)
                                        },
                                    )
                                    .border(
                                        width = 1.dp,
                                        color = when {
                                            isTranslationReady -> theme.accent.copy(alpha = 0.7f)
                                            hasAnyAddonSubtitle || hasActiveTrack -> Color.White.copy(alpha = 0.22f)
                                            else -> Color.White.copy(alpha = 0.10f)
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                    )
                                    .then(
                                        if ((hasAnyAddonSubtitle || hasActiveTrack) && !isTranslating) {
                                            Modifier
                                                .pointerHoverIcon(PointerIcon.Hand)
                                                .clickable {
                                                    onSendEvent("subtitleTranslateLatAm", getPositionMs().toDouble())
                                                }
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (isTranslating || translationState.phase == DesktopSubtitleTranslationPhase.PRIORITY_READY) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = theme.accent,
                                    )
                                } else if (translationState.phase == DesktopSubtitleTranslationPhase.COMPLETED) {
                                    Icon(
                                        imageVector = DesktopPlayerIcons.Check,
                                        contentDescription = null,
                                        tint = theme.accent,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                                Text(
                                    text = translateButtonLabel,
                                    color = if (isTranslationReady) theme.accent else theme.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                            }

                            SmallPillButton(
                                label = if (activeProvider == SubtitleAiProvider.FREE_NATURAL) {
                                    "AI Key"
                                } else {
                                    "AI: ${activeProvider.displayName}"
                                },
                                theme = theme,
                                highlighted = showAiKeyEditor || activeProvider != SubtitleAiProvider.FREE_NATURAL,
                            ) {
                                showAiKeyEditor = !showAiKeyEditor
                            }

                            SmallPillButton(
                                label = if (autoTranslateNoSpanish) "Auto MX: On" else "Auto MX",
                                theme = theme,
                                highlighted = autoTranslateNoSpanish,
                            ) {
                                DesktopSubtitleAiKeyStore.setAutoTranslateWhenNoSpanish(!autoTranslateNoSpanish)
                            }

                            Spacer(Modifier.weight(1f))

                            if (hasActiveTrack) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    SmallPillButton("-1s", theme) { onSendEvent("subtitleDelayDelta", -1000.0) }
                                    StepCircleButton("-", theme) { onSendEvent("subtitleDelayDelta", -100.0) }
                                    Box(
                                        modifier = Modifier.widthIn(min = 48.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = formatSubtitleDelayLabel(state.subtitleDelayMs),
                                            color = theme.textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                            maxLines = 1,
                                        )
                                    }
                                    StepCircleButton("+", theme) { onSendEvent("subtitleDelayDelta", 100.0) }
                                    SmallPillButton("+1s", theme) { onSendEvent("subtitleDelayDelta", 1000.0) }
                                    SmallPillButton(state.resetLabel, theme) { onSendEvent("subtitleDelayReset", 0.0) }
                                }
                            }
                        }

                        if (showAiKeyEditor) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OutlinedTextField(
                                    value = aiKeyDraft,
                                    onValueChange = { aiKeyDraft = it },
                                    singleLine = true,
                                    placeholder = {
                                        Text(
                                            "Opcional: clave Gemini / Groq / OpenRouter / OpenAI",
                                            color = theme.textMuted,
                                            fontSize = 11.sp,
                                        )
                                    },
                                    modifier = Modifier.weight(1f),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedTextColor = theme.textPrimary,
                                        unfocusedTextColor = theme.textPrimary,
                                        focusedBorderColor = theme.accent,
                                        unfocusedBorderColor = theme.borderDefault,
                                    ),
                                )
                                SmallPillButton("Save", theme, highlighted = aiKeyDraft.trim() != savedAiKey) {
                                    DesktopSubtitleAiKeyStore.setApiKey(aiKeyDraft)
                                    showAiKeyEditor = false
                                }
                                if (savedAiKey.isNotEmpty() || aiKeyDraft.isNotEmpty()) {
                                    SmallPillButton("Clear", theme) {
                                        aiKeyDraft = ""
                                        DesktopSubtitleAiKeyStore.setApiKey("")
                                    }
                                }
                            }
                            Text(
                                text = "Gratis sin clave (${SubtitleAiProvider.FREE_NATURAL.displayName}). Con clave Gemini / Groq / OpenRouter / OpenAI usa IA de cine.",
                                color = theme.textMuted,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        val translationHint = translationState.message.takeIf {
                            translationState.phase != DesktopSubtitleTranslationPhase.IDLE && it.isNotBlank()
                        }
                        val syncHint = if (!canSync && hasActiveTrack) {
                            "Select or load an online subtitle to auto-sync."
                        } else if (!isSyncing && hasActiveTrack) {
                            when (autoSyncStatus?.state) {
                                AutoSyncState.NO_REFERENCE -> "Syncs directly against the movie audio."
                                AutoSyncState.NO_FIT -> "Didn't match container timing — press again to match audio."
                                AutoSyncState.FAILED -> "Auto-sync couldn't finish — press to retry or adjust delay."
                                else -> null
                            }
                        } else {
                            null
                        }
                        val footerHint = translationHint ?: syncHint
                        if (footerHint != null) {
                            Text(
                                text = footerHint,
                                color = if (translationState.phase == DesktopSubtitleTranslationPhase.FAILED) {
                                    Color(0xFFFF8A80)
                                } else {
                                    theme.textMuted
                                },
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        } else {
            // Dedicated Style Tab (lightweight separation prevents lag while browsing subtitle tracks)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.showCustomSubtitleStyleToggle) {
                    StyleSectionCard(theme) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(state.customSubtitleStyleLabel, color = theme.textPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            SmallPillButton(
                                label = if (state.customSubtitleStylingEnabled) state.onLabel else state.offLabel,
                                theme = theme,
                                highlighted = state.customSubtitleStylingEnabled,
                            ) { onSendEvent("subtitleCustomStyleToggle", 0.0) }
                        }
                    }
                }

                val style = state.subtitleStyle
                StyleSectionCard(theme) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(state.fontSizeLabel, color = theme.textSecondary, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            StepCircleButton("-", theme) { onSendEvent("subtitleFontSizeDelta", -2.0) }
                            Text("${style.fontSizeSp}", color = theme.textPrimary, fontSize = 13.sp)
                            StepCircleButton("+", theme) { onSendEvent("subtitleFontSizeDelta", 2.0) }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(state.bottomOffsetLabel, color = theme.textSecondary, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            StepCircleButton("-", theme) { onSendEvent("subtitleBottomOffsetDelta", -5.0) }
                            Text("${style.bottomOffset}", color = theme.textPrimary, fontSize = 13.sp)
                            StepCircleButton("+", theme) { onSendEvent("subtitleBottomOffsetDelta", 5.0) }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallPillButton(
                            label = "${state.boldLabel}: ${if (style.bold) state.onLabel else state.offLabel}",
                            theme = theme,
                            highlighted = style.bold,
                            modifier = Modifier.weight(1f),
                        ) { onSendEvent("subtitleBoldToggle", 0.0) }
                        SmallPillButton(
                            label = "${state.outlineLabel}: ${if (style.outlineEnabled) state.onLabel else state.offLabel}",
                            theme = theme,
                            highlighted = style.outlineEnabled,
                            modifier = Modifier.weight(1f),
                        ) { onSendEvent("subtitleOutlineToggle", 0.0) }
                    }
                }

                StyleSectionCard(theme) {
                    Text(state.colorLabel, color = theme.textSecondary, fontSize = 12.sp)
                    SwatchRow(
                        selectedColor = style.textColor,
                        theme = theme,
                        onSelect = { idx -> onSendEvent("subtitleTextColor", idx.toDouble()) },
                    )
                    val textOpacityPct = (style.textColor.alpha * 100f).roundToInt()
                    SliderRow(
                        label = state.textOpacityLabel,
                        valueText = "$textOpacityPct%",
                        value = textOpacityPct.toFloat(),
                        range = 10f..100f,
                        theme = theme,
                        onChange = { onSendEvent("subtitleTextOpacity", it.roundToInt().toDouble()) },
                    )

                    Text(state.outlineColorLabel, color = theme.textSecondary, fontSize = 12.sp)
                    SwatchRow(
                        selectedColor = style.outlineColor,
                        theme = theme,
                        onSelect = { idx -> onSendEvent("subtitleOutlineColor", idx.toDouble()) },
                    )

                    Text(state.backgroundColorLabel, color = theme.textSecondary, fontSize = 12.sp)
                    SwatchRow(
                        selectedColor = style.backgroundColor,
                        theme = theme,
                        onSelect = { idx -> onSendEvent("subtitleBackgroundColor", idx.toDouble()) },
                    )
                    val bgOpacityPct = (style.backgroundColor.alpha * 100f).roundToInt()
                    SliderRow(
                        label = state.backgroundOpacityLabel,
                        valueText = "$bgOpacityPct%",
                        value = bgOpacityPct.toFloat(),
                        range = 0f..100f,
                        theme = theme,
                        onChange = { onSendEvent("subtitleBackgroundOpacity", it.roundToInt().toDouble()) },
                    )
                }

                StyleSectionCard(theme) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(state.shadowLabel, color = theme.textSecondary, fontSize = 12.sp)
                        SmallPillButton(
                            label = if (style.appearance.shadowEnabled) state.onLabel else state.offLabel,
                            theme = theme,
                            highlighted = style.appearance.shadowEnabled,
                        ) { onSendEvent("subtitleShadowToggle", 0.0) }
                    }
                    if (style.appearance.shadowEnabled) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(state.shadowOpacityLabel, color = theme.textSecondary, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                StepCircleButton("-", theme) { onSendEvent("subtitleShadowOpacityDelta", -15.0) }
                                Text("${style.appearance.shadowOpacity}%", color = theme.textPrimary, fontSize = 12.sp)
                                StepCircleButton("+", theme) { onSendEvent("subtitleShadowOpacityDelta", 15.0) }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text(state.shadowSizeLabel, color = theme.textSecondary, fontSize = 12.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                StepCircleButton("-", theme) { onSendEvent("subtitleShadowSizeDelta", -1.0) }
                                Text("${style.appearance.shadowSize}", color = theme.textPrimary, fontSize = 12.sp)
                                StepCircleButton("+", theme) { onSendEvent("subtitleShadowSizeDelta", 1.0) }
                            }
                        }
                    }
                    if (state.subtitleFonts.isNotEmpty()) {
                        val activeFont = state.subtitleFonts.firstOrNull { it.id == style.appearance.fontId }
                            ?: state.subtitleFonts.first()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(state.fontLabel, color = theme.textSecondary, fontSize = 12.sp)
                            SmallPillButton(activeFont.label, theme) { showFontPicker = !showFontPicker }
                        }
                        if (showFontPicker) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                state.subtitleFonts.forEachIndexed { idx, font ->
                                    SmallPillButton(
                                        label = font.label,
                                        theme = theme,
                                        highlighted = font.id == style.appearance.fontId,
                                    ) {
                                        onSendEvent("subtitleFont", idx.toDouble())
                                        showFontPicker = false
                                    }
                                }
                                if (state.fontImportLabel.isNotBlank()) {
                                    SmallPillButton(state.fontImportLabel, theme) {
                                        onSendEvent("subtitleFontImport", 0.0)
                                    }
                                }
                            }
                            val installedStart = BuiltInSubtitleFonts.size
                            if (state.subtitleFonts.size > installedStart) {
                                state.subtitleFonts.drop(installedStart).forEachIndexed { offset, font ->
                                    val fullIdx = installedStart + offset
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(font.label, color = theme.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        SmallPillButton("x", theme) { onSendEvent("subtitleFontRemove", fullIdx.toDouble()) }
                                    }
                                }
                            }
                        }
                    }
                }

                SmallPillButton(
                    label = state.resetDefaultsLabel,
                    theme = theme,
                    modifier = Modifier.fillMaxWidth(),
                ) { onSendEvent("subtitleStyleReset", 0.0) }
            }
        }
    }
}

@Composable
private fun SourcesSidePanel(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    onDismiss: () -> Unit,
    onSendEvent: (String, Double) -> Unit,
) {
    var selectedFilterId by remember(state.sourceFilters) {
        mutableStateOf(
            state.sourceFilters.firstOrNull { it.isSelected }?.id ?: "__all__",
        )
    }
    val visibleItems = remember(state.sourceItems, selectedFilterId) {
        if (selectedFilterId == "__all__") {
            state.sourceItems
        } else {
            state.sourceItems.filter { it.filterId == selectedFilterId }
        }
    }

    PanelSurface(
        theme = theme,
        modifier = Modifier
            .width(460.dp)
            .fillMaxHeight(0.88f),
    ) {
        PanelHeaderRow(
            title = state.sourcesPanelTitle,
            theme = theme,
            trailingAction = {
                SmallPillButton(state.reloadLabel, theme) { onSendEvent("reloadSources", 0.0) }
            },
            onClose = onDismiss,
        )
        FilterChipRow(
            filters = state.sourceFilters,
            selectedFilterId = selectedFilterId,
            theme = theme,
            onSelect = { selectedFilterId = it },
        )
        Spacer(Modifier.height(10.dp))
        when {
            state.sourceIsLoading && visibleItems.isEmpty() -> CenteredLoader(theme)
            visibleItems.isEmpty() -> EmptyRailMessage(state.noStreamsLabel, theme)
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(visibleItems, key = { idx, item -> "${item.index}:$idx" }) { _, item ->
                    SourceCardRow(
                        item = item,
                        playingLabel = state.playingLabel,
                        theme = theme,
                        onClick = {
                            if (item.isEnabled) {
                                onSendEvent("selectSource", item.index.toDouble())
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun EpisodesSidePanel(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    onDismiss: () -> Unit,
    onSendEvent: (String, Double) -> Unit,
) {
    var selectedSeason by remember(state.episodeSeasons) {
        mutableStateOf(
            state.episodeSeasons.firstOrNull { it.isSelected }?.season
                ?: state.episodeSeasons.firstOrNull()?.season,
        )
    }
    var selectedStreamFilter by remember(state.episodeStreamFilters) {
        mutableStateOf(
            state.episodeStreamFilters.firstOrNull { it.isSelected }?.id ?: "__all__",
        )
    }

    PanelSurface(
        theme = theme,
        modifier = Modifier
            .width(470.dp)
            .fillMaxHeight(0.88f),
    ) {
        if (state.episodeStreamsVisible) {
            PanelHeaderRow(
                title = state.selectedEpisodeLabel.ifBlank { state.streamsPanelTitle },
                theme = theme,
                leadingAction = {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f))
                            .clickable { onSendEvent("backToEpisodes", 0.0) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = DesktopPlayerIcons.Back,
                            contentDescription = state.backLabel,
                            tint = theme.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                },
                trailingAction = {
                    SmallPillButton(state.reloadLabel, theme) { onSendEvent("reloadEpisodeStreams", 0.0) }
                },
                onClose = onDismiss,
            )
            FilterChipRow(
                filters = state.episodeStreamFilters,
                selectedFilterId = selectedStreamFilter,
                theme = theme,
                onSelect = { selectedStreamFilter = it },
            )
            Spacer(Modifier.height(10.dp))
            val streams = remember(state.episodeStreamItems, selectedStreamFilter) {
                if (selectedStreamFilter == "__all__") {
                    state.episodeStreamItems
                } else {
                    state.episodeStreamItems.filter { it.filterId == selectedStreamFilter }
                }
            }
            when {
                state.episodeStreamsIsLoading && streams.isEmpty() -> CenteredLoader(theme)
                streams.isEmpty() -> EmptyRailMessage(state.noStreamsLabel, theme)
                else -> LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(streams, key = { idx, item -> "${item.index}:$idx" }) { _, item ->
                        SourceCardRow(
                            item = item,
                            playingLabel = state.playingLabel,
                            theme = theme,
                            onClick = {
                                if (item.isEnabled) {
                                    onSendEvent("selectEpisodeStream", item.index.toDouble())
                                }
                            },
                        )
                    }
                }
            }
        } else {
            PanelHeaderRow(
                title = state.episodesPanelTitle,
                theme = theme,
                onClose = onDismiss,
            )
            if (state.episodeSeasons.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.episodeSeasons.forEach { season ->
                        SmallPillButton(
                            label = season.label,
                            theme = theme,
                            highlighted = season.season == selectedSeason,
                        ) { selectedSeason = season.season }
                    }
                }
            }
            val episodes = remember(state.episodeItems, selectedSeason) {
                if (selectedSeason == null) {
                    state.episodeItems
                } else {
                    state.episodeItems.filter { it.season == selectedSeason }
                }
            }
            if (episodes.isEmpty()) {
                EmptyRailMessage(state.noEpisodesLabel, theme)
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(episodes, key = { "${it.season}:${it.episode}:${it.index}" }) { ep ->
                        EpisodeCardRow(
                            episode = ep,
                            blurUnwatched = state.blurUnwatchedEpisodes && !ep.isWatched,
                            playingLabel = state.playingLabel,
                            theme = theme,
                            onClick = { onSendEvent("selectEpisode", ep.index.toDouble()) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChaptersSidePanel(
    state: PlayerControlsState,
    positionMs: Long,
    durationMs: Long,
    theme: DesktopPlayerThemeColors,
    onBack: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSendEvent: (String, Double) -> Unit,
) {
    PanelSurface(
        theme = theme,
        modifier = Modifier
            .width(420.dp)
            .fillMaxHeight(0.84f),
    ) {
        PanelHeaderRow(
            title = state.chaptersPanelTitle,
            theme = theme,
            leadingAction = onBack?.let { { PanelBackButton(theme, state.backLabel, it) } },
            onClose = onDismiss,
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(state.chapters) { index, chapter ->
                val endMs = state.chapters.getOrNull(index + 1)?.startMs ?: durationMs.coerceAtLeast(chapter.startMs)
                val isCurrent = positionMs >= chapter.startMs && (index == state.chapters.lastIndex || positionMs < endMs)
                val chapterDuration = (endMs - chapter.startMs).coerceAtLeast(1L)
                val fraction = if (isCurrent) ((positionMs - chapter.startMs).toFloat() / chapterDuration).coerceIn(0f, 1f) else 0f
                val remaining = if (isCurrent) {
                    state.chapterRemainingTemplate.replace("{time}", formatClockDuration((endMs - positionMs).coerceAtLeast(0L)))
                } else {
                    ""
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(theme.surfaceCard)
                        .border(
                            width = if (isCurrent) 2.dp else 0.dp,
                            color = if (isCurrent) theme.focus else Color.Transparent,
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clickable {
                            onSendEvent("selectChapter", index.toDouble())
                            onDismiss()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(modifier = Modifier.width(28.dp), contentAlignment = Alignment.Center) {
                            if (isCurrent) {
                                Icon(
                                    imageVector = DesktopPlayerIcons.Play,
                                    contentDescription = null,
                                    tint = theme.accent,
                                    modifier = Modifier.size(16.dp),
                                )
                            } else {
                                Text(
                                    text = "${index + 1}",
                                    color = theme.textMuted,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        Text(
                            text = chapter.title.ifBlank { "Chapter ${index + 1}" },
                            color = if (isCurrent) theme.accent else theme.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = formatClockDuration(chapter.startMs),
                            color = theme.textSecondary,
                            fontSize = 13.sp,
                        )
                    }
                    if (isCurrent) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 40.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color.White.copy(alpha = 0.2f)),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth(fraction)
                                        .background(theme.accent),
                                )
                            }
                            Text(
                                text = remaining,
                                color = theme.textMuted,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamInfoSidePanel(
    state: PlayerControlsState,
    showStatsHud: Boolean,
    theme: DesktopPlayerThemeColors,
    onToggleStatsHud: () -> Unit,
    onBack: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    PanelSurface(
        theme = theme,
        modifier = Modifier
            .width(420.dp)
            .fillMaxHeight(0.84f),
    ) {
        PanelHeaderRow(
            title = state.streamInfoLabel,
            theme = theme,
            leadingAction = onBack?.let { { PanelBackButton(theme, state.backLabel, it) } },
            trailingAction = {
                SmallPillButton(
                    label = if (showStatsHud) "HUD: On" else "Stats HUD",
                    theme = theme,
                    highlighted = showStatsHud,
                    onClick = onToggleStatsHud,
                )
            },
            onClose = onDismiss,
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(state.streamInfoSections) { section ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(theme.surfaceCard)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = section.title,
                        color = theme.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (!section.name.isNullOrBlank()) {
                        Text(
                            text = section.name,
                            color = theme.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (!section.subtitle.isNullOrBlank()) {
                        Text(
                            text = section.subtitle,
                            color = theme.textSecondary,
                            fontSize = 13.sp,
                        )
                    }
                    if (!section.description.isNullOrBlank()) {
                        Text(
                            text = section.description,
                            color = theme.textMuted,
                            fontSize = 12.sp,
                        )
                    }
                    section.items.forEach { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = entry.label,
                                color = theme.textMuted,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(end = 12.dp),
                            )
                            Text(
                                text = entry.value,
                                color = theme.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubmitIntroSidePanel(
    state: PlayerControlsState,
    positionMs: Long,
    theme: DesktopPlayerThemeColors,
    onDismiss: () -> Unit,
    onSendEvent: (String, Double) -> Unit,
) {
    PanelSurface(
        theme = theme,
        modifier = Modifier.width(380.dp),
    ) {
        PanelHeaderRow(
            title = state.submitIntroPanelTitle,
            theme = theme,
            onClose = onDismiss,
        )
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(state.submitIntroSegmentTypeLabel, color = theme.textMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val segs = listOf(
                    "intro" to state.submitIntroSegmentIntroLabel,
                    "recap" to state.submitIntroSegmentRecapLabel,
                    "outro" to state.submitIntroSegmentOutroLabel,
                )
                segs.forEachIndexed { idx, (key, label) ->
                    SmallPillButton(
                        label = label,
                        theme = theme,
                        highlighted = state.submitIntroSegmentType == key,
                        modifier = Modifier.weight(1f),
                    ) { onSendEvent("submitIntroSegment", idx.toDouble()) }
                }
            }
            StyleSectionCard(theme) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text(state.submitIntroStartTimeLabel, color = theme.textMuted, fontSize = 10.sp)
                        Text(state.submitIntroStartTime, color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    SmallPillButton(state.submitIntroCaptureLabel, theme) {
                        onSendEvent("submitIntroStart", positionMs / 1000.0)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column {
                        Text(state.submitIntroEndTimeLabel, color = theme.textMuted, fontSize = 10.sp)
                        Text(state.submitIntroEndTime, color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    SmallPillButton(state.submitIntroCaptureLabel, theme) {
                        onSendEvent("submitIntroEnd", positionMs / 1000.0)
                    }
                }
            }
            if (state.submitIntroStatusMessage.isNotBlank()) {
                Text(state.submitIntroStatusMessage, color = theme.danger, fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, theme.borderDefault),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = theme.textPrimary),
                ) {
                    Text(state.cancelLabel)
                }
                Button(
                    onClick = { onSendEvent("submitIntroCommit", 0.0) },
                    enabled = !state.isSubmitIntroSubmitting,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.onAccent),
                ) {
                    Text(state.submitIntroSubmitLabel)
                }
            }
        }
    }
}

@Composable
private fun P2pConsentOverlayModal(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    onDismiss: () -> Unit,
    onSendEvent: (String, Double) -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.65f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        PanelSurface(
            theme = theme,
            modifier = Modifier
                .width(420.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        ) {
            Text(state.p2pConsentTitle, color = theme.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            Text(state.p2pConsentBody, color = theme.textSecondary, fontSize = 14.sp, lineHeight = 20.sp)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, theme.borderDefault),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = theme.textPrimary),
                ) {
                    Text(state.p2pConsentCancelLabel)
                }
                Button(
                    onClick = { onSendEvent("enableP2pForPlayerControls", 0.0) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.onAccent),
                ) {
                    Text(state.p2pConsentEnableLabel)
                }
            }
        }
    }
}

@Composable
private fun WatchPartySidePanel(
    state: PlayerControlsState,
    theme: DesktopPlayerThemeColors,
    onDismiss: () -> Unit,
    onSendEvent: (String, Double) -> Unit,
) {
    val party = state.party
    var chatDraft by remember { mutableStateOf("") }
    PanelSurface(
        theme = theme,
        modifier = Modifier
            .width(400.dp)
            .fillMaxHeight(0.84f),
    ) {
        PanelHeaderRow(
            title = party.labels["title"] ?: "Watch Party",
            theme = theme,
            onClose = onDismiss,
        )
        if (!party.active) {
            if (party.startNote.isNotBlank()) {
                Text(party.startNote, color = theme.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(bottom = 12.dp))
            }
            if (party.canStart) {
                Button(
                    onClick = { onSendEvent("partyStart", 0.0) },
                    enabled = !party.busy,
                    colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.onAccent),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(party.labels["startAction"] ?: "Start Watch Party")
                }
            }
        } else {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (party.code.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(theme.surfaceCard)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(party.code, color = theme.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        SmallPillButton(party.labels["copyInvite"] ?: "Copy", theme) {
                            onSendEvent("partyCopyInvite", 0.0)
                        }
                    }
                }
                Text("${party.members.size} ${party.seatsLabel}".trim(), color = theme.textSecondary, fontSize = 12.sp)
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(party.members, key = { it.id }) { member ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(theme.surfaceCard)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(member.name, color = theme.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                if (member.status.isNotBlank()) {
                                    Text(member.status, color = theme.textMuted, fontSize = 11.sp)
                                }
                            }
                            if (member.canRemove) {
                                SmallPillButton("x", theme) {
                                    onSendEvent("partyRemoveMember:${member.id}", 0.0)
                                }
                            }
                        }
                    }
                    items(party.chat.messages, key = { it.key }) { msg ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (msg.mine) theme.selectedSurface else theme.surfaceCard)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                        ) {
                            if (msg.startsGroup) {
                                Text(msg.name, color = theme.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Text(msg.body, color = theme.textPrimary, fontSize = 13.sp)
                        }
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = chatDraft,
                        onValueChange = { chatDraft = it },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = theme.textPrimary,
                            unfocusedTextColor = theme.textPrimary,
                            focusedBorderColor = theme.accent,
                            unfocusedBorderColor = theme.borderDefault,
                        ),
                    )
                    Button(
                        onClick = {
                            val trimmed = chatDraft.trim()
                            if (trimmed.isNotEmpty()) {
                                val encoded = URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")
                                onSendEvent("partyChatSend:$encoded", 0.0)
                                chatDraft = ""
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = theme.accent, contentColor = theme.onAccent),
                    ) {
                        Text(party.labels["send"] ?: "Send")
                    }
                }
                if (party.canEnd) {
                    OutlinedButton(
                        onClick = { onSendEvent("partyEnd", 0.0) },
                        border = BorderStroke(1.dp, theme.danger.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = theme.danger),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(party.labels["endAction"] ?: "End Watch Party")
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterChipRow(
    filters: List<PlayerControlFilterItem>,
    selectedFilterId: String,
    theme: DesktopPlayerThemeColors,
    onSelect: (String) -> Unit,
) {
    if (filters.isEmpty()) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        filters.forEach { filter ->
            SmallPillButton(
                label = filter.label,
                theme = theme,
                highlighted = filter.id == selectedFilterId,
            ) { onSelect(filter.id) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SourceCardRow(
    item: PlayerControlSourceItem,
    playingLabel: String,
    theme: DesktopPlayerThemeColors,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (item.isCurrent) theme.selectedSurface else theme.surfaceCard)
            .border(
                width = 1.dp,
                color = if (item.isCurrent) theme.focus.copy(alpha = 0.6f) else theme.borderDefault,
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(enabled = item.isEnabled, onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = item.addonName,
                color = theme.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (item.formattedSize.isNotBlank()) {
                    Text(item.formattedSize, color = theme.textMuted, fontSize = 11.sp)
                }
                if (item.isCurrent) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(theme.accent)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(playingLabel, color = theme.onAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Text(
            text = item.label,
            color = theme.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.subtitle.isNotBlank()) {
            Text(
                text = item.subtitle,
                color = theme.textSecondary,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.badges.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item.badges.take(6).forEach { badge ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.1f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(badge.name, color = theme.textSecondary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun EpisodeCardRow(
    episode: PlayerControlEpisodeItem,
    blurUnwatched: Boolean,
    playingLabel: String,
    theme: DesktopPlayerThemeColors,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (episode.isCurrent) theme.selectedSurface else theme.surfaceCard)
            .border(
                width = 1.dp,
                color = if (episode.isCurrent) theme.focus.copy(alpha = 0.6f) else theme.borderDefault,
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(108.dp)
                .height(62.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.08f)),
        ) {
            if (episode.thumbnail.isNotBlank()) {
                AsyncImage(
                    model = episode.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (blurUnwatched) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xE00E1016)),
                    )
                }
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (episode.code.isNotBlank()) {
                    Text(episode.code, color = theme.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
                if (episode.isCurrent) {
                    Text(playingLabel, color = theme.focus, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(
                text = episode.title,
                color = theme.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (episode.overview.isNotBlank()) {
                Text(
                    text = episode.overview,
                    color = theme.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun StyleSectionCard(
    theme: DesktopPlayerThemeColors,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(13.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.05f))
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.09f)), shape)
            .padding(11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun SwatchRow(
    selectedColor: Color,
    theme: DesktopPlayerThemeColors,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SubtitleColorSwatches.forEachIndexed { idx, swatch ->
            val selected = sameRgbColor(swatch, selectedColor)
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (swatch.alpha == 0f) Color(0xFF2B2D35) else swatch.copy(alpha = 1f))
                    .border(
                        width = if (selected) 2.5.dp else 1.dp,
                        color = if (selected) theme.focus else Color.White.copy(alpha = 0.25f),
                        shape = CircleShape,
                    )
                    .clickable { onSelect(idx) },
            )
        }
    }
}

private fun sameRgbColor(left: Color, right: Color): Boolean =
    ((left.red * 255f).roundToInt() == (right.red * 255f).roundToInt()) &&
        ((left.green * 255f).roundToInt() == (right.green * 255f).roundToInt()) &&
        ((left.blue * 255f).roundToInt() == (right.blue * 255f).roundToInt())

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    theme: DesktopPlayerThemeColors,
    onChange: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = theme.textSecondary, fontSize = 11.sp)
            Text(valueText, color = theme.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = theme.accent,
                inactiveTrackColor = Color.White.copy(alpha = 0.2f),
            ),
            modifier = Modifier.height(26.dp),
        )
    }
}

@Composable
private fun StepCircleButton(
    text: String,
    theme: DesktopPlayerThemeColors,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val bgColor = when {
        pressed -> Color.White.copy(alpha = 0.24f)
        hovered -> Color.White.copy(alpha = 0.19f)
        else -> Color.White.copy(alpha = 0.10f)
    }
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(bgColor)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = theme.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SmallPillButton(
    label: String,
    theme: DesktopPlayerThemeColors,
    highlighted: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    val bgColor = when {
        highlighted -> theme.accent
        pressed -> Color.White.copy(alpha = 0.22f)
        hovered -> Color.White.copy(alpha = 0.18f)
        else -> Color.White.copy(alpha = 0.10f)
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .hoverable(interaction)
            .pointerHoverIcon(PointerIcon.Hand)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (highlighted) theme.onAccent else theme.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CenteredLoader(theme: DesktopPlayerThemeColors) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(color = theme.accent, strokeWidth = 3.dp)
    }
}

@Composable
private fun EmptyRailMessage(message: String, theme: DesktopPlayerThemeColors) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(message, color = theme.textMuted, fontSize = 14.sp)
    }
}

internal fun formatClockDuration(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0) {
        "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
    } else {
        "${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
    }
}

private fun formatDelaySec(delayMs: Int): String {
    val sign = if (delayMs >= 0) "+" else "-"
    val absMs = abs(delayMs)
    val sec = absMs / 1000
    val frac = absMs % 1000
    return "$sign$sec.${frac.toString().padStart(3, '0')}s"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PictureSidePanel(
    pictureState: DesktopVideoPictureState,
    theme: DesktopPlayerThemeColors,
    onPictureStateChange: (DesktopVideoPictureState) -> Unit,
    onReset: () -> Unit,
    onBack: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    PanelSurface(
        theme = theme,
        modifier = Modifier
            .width(410.dp)
            .fillMaxHeight(0.84f),
    ) {
        PanelHeaderRow(
            title = "Picture & HDR",
            theme = theme,
            leadingAction = onBack?.let { { PanelBackButton(theme, "Back", it) } },
            trailingAction = {
                SmallPillButton(
                    label = "Reset",
                    theme = theme,
                    onClick = onReset,
                )
            },
            onClose = onDismiss,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (DesktopHostOs.current == DesktopHostOs.WINDOWS) {
                val playerSettings by PlayerSettingsRepository.uiState.collectAsState()
                StyleSectionCard(theme) {
                    Text(
                        "Screen Share & Streaming",
                        color = theme.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        "Fixes black video in Discord, OBS, and Zoom, tone-maps HDR to SDR, and mixes surround audio to stereo.",
                        color = theme.textMuted,
                        fontSize = 11.sp,
                    )
                    SmallPillButton(
                        label = if (playerSettings.streamingFriendlyMode) {
                            "Streaming Mode: On (Discord / OBS Safe)"
                        } else {
                            "Streaming Mode: Off (Native HDR / RTX)"
                        },
                        theme = theme,
                        highlighted = playerSettings.streamingFriendlyMode,
                    ) {
                        PlayerSettingsRepository.setStreamingFriendlyMode(!playerSettings.streamingFriendlyMode)
                    }
                }
            }
            StyleSectionCard(theme) {
                Text("HDR Tone Mapping", color = theme.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Prevents washed-out HDR on SDR monitors while keeping colors natural.",
                    color = theme.textMuted,
                    fontSize = 11.sp,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DesktopToneMappingMode.entries.forEach { mode ->
                        SmallPillButton(
                            label = mode.label,
                            theme = theme,
                            highlighted = pictureState.toneMapping == mode,
                        ) {
                            onPictureStateChange(pictureState.copy(toneMapping = mode))
                        }
                    }
                }
            }
            StyleSectionCard(theme) {
                Text("Picture Adjustments", color = theme.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                SliderRow(
                    label = "Brightness",
                    valueText = "${pictureState.brightness}",
                    value = pictureState.brightness.toFloat(),
                    range = -50f..50f,
                    theme = theme,
                ) { v -> onPictureStateChange(pictureState.copy(brightness = v.roundToInt())) }
                SliderRow(
                    label = "Contrast",
                    valueText = "${pictureState.contrast}",
                    value = pictureState.contrast.toFloat(),
                    range = -50f..50f,
                    theme = theme,
                ) { v -> onPictureStateChange(pictureState.copy(contrast = v.roundToInt())) }
                SliderRow(
                    label = "Saturation",
                    valueText = "${pictureState.saturation}",
                    value = pictureState.saturation.toFloat(),
                    range = -50f..50f,
                    theme = theme,
                ) { v -> onPictureStateChange(pictureState.copy(saturation = v.roundToInt())) }
                SliderRow(
                    label = "Gamma",
                    valueText = "${pictureState.gamma}",
                    value = pictureState.gamma.toFloat(),
                    range = -50f..50f,
                    theme = theme,
                ) { v -> onPictureStateChange(pictureState.copy(gamma = v.roundToInt())) }
                SliderRow(
                    label = "Sharpen",
                    valueText = String.format(java.util.Locale.US, "%.2f", pictureState.sharpen),
                    value = pictureState.sharpen,
                    range = 0f..1.5f,
                    theme = theme,
                ) { v ->
                    val stepped = ((v.coerceIn(0f, 1.5f) * 20f).roundToInt() / 20f)
                    onPictureStateChange(pictureState.copy(sharpen = stepped))
                }
            }
        }
    }
}

@Composable
private fun ShortcutsSidePanel(
    theme: DesktopPlayerThemeColors,
    onBack: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val shortcuts = remember {
        listOf(
            "Space / K" to "Play / Pause",
            "Left / Right / J / L" to "Seek +/- 10s (Shift for 5s)",
            "Up / Down / Wheel" to "Volume +/- 5%",
            "M" to "Mute / Unmute",
            "F / F11 / Double-click" to "Toggle Fullscreen",
            "C / A" to "Subtitles / Audio tracks",
            "Z / X (or [ / ])" to "Subtitle delay -/+ 0.1s (Shift: 0.5s)",
            "\\" to "Reset subtitle delay",
            "Alt + Up / Down" to "Subtitle position",
            "Alt + + / -" to "Subtitle size",
            "Drag & Drop" to "Load local .srt / .vtt / .ass",
            "W" to "What did they say? (-8s + temp subs)",
            "T" to "Sleep timer",
            ", / ." to "Frame step backward / forward",
            "S / Shift+S" to "Save PNG screenshot (+ subs)",
            "V" to "Picture & HDR panel",
            "I / Shift+I" to "Stream Info / Live Stats HUD",
            "H" to "Keyboard shortcuts",
            "Media Keys" to "Play, Pause, Next Ep, Volume",
        )
    }
    PanelSurface(
        theme = theme,
        modifier = Modifier
            .width(380.dp)
            .fillMaxHeight(0.80f),
    ) {
        PanelHeaderRow(
            title = "Keyboard Shortcuts",
            theme = theme,
            leadingAction = onBack?.let { { PanelBackButton(theme, "Back", it) } },
            onClose = onDismiss,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            shortcuts.forEach { (keys, action) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(theme.surfaceCard)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(action, color = theme.textSecondary, fontSize = 12.sp)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(keys, color = theme.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
