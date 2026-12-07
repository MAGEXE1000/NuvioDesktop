package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.p2p.P2pCacheClearResult
import com.nuvio.app.features.p2p.P2pCacheSize
import com.nuvio.app.features.p2p.P2pConsentDialog
import com.nuvio.app.features.p2p.P2pSettingsRepository
import com.nuvio.app.features.p2p.P2pStreamingEngine
import com.nuvio.app.features.p2p.P2pStreamingState
import com.nuvio.app.features.p2p.P2pTorrentProfile
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlaybackP2pSettings(
    isTablet: Boolean,
) {
    var showP2pConsentDialog by remember { mutableStateOf(false) }
    var showP2pProfileDialog by remember { mutableStateOf(false) }
    var showDesktopSpeedProfileDialog by remember { mutableStateOf(false) }
    var showDesktopTuningDialog by remember { mutableStateOf(false) }
    var showP2pCacheSizeDialog by remember { mutableStateOf(false) }
    val p2pSettings by remember {
        P2pSettingsRepository.ensureLoaded()
        P2pSettingsRepository.uiState
    }.collectAsStateWithLifecycle()
    val perfController = remember { DesktopPerformanceControlRegistry.current }
    val perfState by perfController?.uiState?.collectAsStateWithLifecycle()
        ?: remember { mutableStateOf(DesktopPerformanceUiState()) }
    var showUploadCapDialog by remember { mutableStateOf(false) }
    val p2pCacheState by P2pStreamingEngine.cacheState.collectAsStateWithLifecycle()
    val p2pStreamingState by P2pStreamingEngine.state.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    var p2pCacheClearResult by remember { mutableStateOf<P2pCacheClearResult?>(null) }
    var p2pCacheClearFailed by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(if (isTablet) 18.dp else 12.dp)) {
        SettingsSection(
            title = stringResource(Res.string.settings_playback_section_p2p),
            isTablet = isTablet,
        ) {
            SettingsGroup(isTablet = isTablet) {
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_p2p_title),
                    description = stringResource(Res.string.settings_p2p_subtitle),
                    checked = p2pSettings.p2pEnabled,
                    isTablet = isTablet,
                    onCheckedChange = { enabled ->
                        if (enabled && !p2pSettings.p2pEnabled) {
                            showP2pConsentDialog = true
                        } else {
                            P2pSettingsRepository.setP2pEnabled(enabled)
                        }
                    },
                )
                SettingsGroupDivider(isTablet = isTablet)
                SettingsSwitchRow(
                    title = stringResource(Res.string.settings_p2p_hide_stats_title),
                    description = stringResource(Res.string.settings_p2p_hide_stats_subtitle),
                    checked = p2pSettings.hideTorrentStats,
                    isTablet = isTablet,
                    onCheckedChange = P2pSettingsRepository::setHideTorrentStats,
                )
                SettingsGroupDivider(isTablet = isTablet)
                if (perfController != null) {
                    val tuning = perfState.p2pTuning
                    SettingsNavigationRow(
                        title = "Torrent Speed Profile",
                        description = if (tuning.speedProfile == DesktopP2pSpeedProfile.Custom) {
                            "Custom (${tuning.maxConnections} peers · ${tuning.readaheadShortLabel})"
                        } else {
                            tuning.speedProfile.label
                        },
                        isTablet = isTablet,
                        onClick = { showDesktopSpeedProfileDialog = true },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = "Advanced P2P Tuning",
                        description = tuning.summaryLabel,
                        isTablet = isTablet,
                        onClick = { showDesktopTuningDialog = true },
                    )
                    SettingsGroupDivider(isTablet = isTablet)
                    SettingsNavigationRow(
                        title = "Upload Speed Cap",
                        description = perfState.uploadCap.label,
                        isTablet = isTablet,
                        onClick = { showUploadCapDialog = true },
                    )
                } else {
                    SettingsNavigationRow(
                        title = stringResource(Res.string.settings_p2p_profile_title),
                        description = p2pProfileLabel(p2pSettings.torrentProfile),
                        isTablet = isTablet,
                        onClick = { showP2pProfileDialog = true },
                    )
                }
                SettingsGroupDivider(isTablet = isTablet)
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_p2p_cache_size_title),
                    description = p2pCacheSizeLabel(p2pSettings.cacheSize),
                    isTablet = isTablet,
                    onClick = { showP2pCacheSizeDialog = true },
                )
                SettingsGroupDivider(isTablet = isTablet)
                val cacheClearAvailable = p2pStreamingState !is P2pStreamingState.Connecting &&
                    p2pStreamingState !is P2pStreamingState.Streaming &&
                    !p2pCacheState.isClearing
                SettingsNavigationRow(
                    title = stringResource(Res.string.settings_p2p_clear_cache_title),
                    description = when {
                        p2pCacheState.isClearing ->
                            stringResource(Res.string.settings_p2p_clear_cache_clearing)
                        !cacheClearAvailable ->
                            stringResource(Res.string.settings_p2p_clear_cache_playback_active)
                        p2pCacheClearFailed ->
                            stringResource(Res.string.settings_p2p_clear_cache_failed)
                        p2pCacheClearResult != null -> stringResource(
                            Res.string.settings_p2p_clear_cache_done,
                            formatP2pCacheBytes(p2pCacheClearResult!!.reclaimedBytes),
                        )
                        !p2pCacheState.hasMeasurement ->
                            stringResource(Res.string.settings_p2p_clear_cache_usage_pending)
                        else -> stringResource(
                            Res.string.settings_p2p_clear_cache_usage,
                            formatP2pCacheBytes(p2pCacheState.usedBytes),
                        )
                    },
                    enabled = cacheClearAvailable,
                    isTablet = isTablet,
                    onClick = {
                        p2pCacheClearResult = null
                        p2pCacheClearFailed = false
                        coroutineScope.launch {
                            runCatching { P2pStreamingEngine.clearCache() }
                                .onSuccess { p2pCacheClearResult = it }
                                .onFailure { p2pCacheClearFailed = true }
                        }
                    },
                )
            }
        }
    }

    if (showP2pProfileDialog) {
        SettingsChoiceDialog(
            title = stringResource(Res.string.settings_p2p_profile_title),
            options = P2pTorrentProfile.entries,
            selected = p2pSettings.torrentProfile,
            label = { p2pProfileLabel(it) },
            description = { profile ->
                when (profile) {
                    P2pTorrentProfile.SOFT ->
                        stringResource(Res.string.settings_p2p_profile_soft_description)
                    P2pTorrentProfile.BALANCED ->
                        stringResource(Res.string.settings_p2p_profile_balanced_description)
                    P2pTorrentProfile.FAST ->
                        stringResource(Res.string.settings_p2p_profile_fast_description)
                }
            },
            onSelect = { profile ->
                P2pSettingsRepository.setTorrentProfile(profile)
                showP2pProfileDialog = false
            },
            onDismiss = { showP2pProfileDialog = false },
        )
    }

    if (showDesktopSpeedProfileDialog && perfController != null) {
        SettingsChoiceDialog(
            title = "Torrent Speed Profile",
            options = DesktopP2pSpeedProfile.entries,
            selected = perfState.p2pTuning.speedProfile,
            label = { it.label },
            description = { it.description },
            onSelect = { profile ->
                showDesktopSpeedProfileDialog = false
                if (profile == DesktopP2pSpeedProfile.Custom) {
                    showDesktopTuningDialog = true
                } else {
                    perfController.setP2pSpeedProfile(profile)
                }
            },
            onDismiss = { showDesktopSpeedProfileDialog = false },
        )
    }

    if (showDesktopTuningDialog && perfController != null) {
        DesktopP2pTuningDialog(
            tuning = perfState.p2pTuning,
            isTablet = isTablet,
            onSelectConnections = perfController::setP2pMaxConnections,
            onSelectReadahead = perfController::setP2pReadaheadWindow,
            onSelectRequestQueue = perfController::setP2pRequestQueueMode,
            onToggleUtp = perfController::setP2pUtpEnabled,
            onResetToPreset = perfController::resetP2pTuningToPreset,
            onDismiss = { showDesktopTuningDialog = false },
        )
    }

    if (showP2pCacheSizeDialog) {
        SettingsChoiceDialog(
            title = stringResource(Res.string.settings_p2p_cache_size_title),
            options = P2pCacheSize.entries,
            selected = p2pSettings.cacheSize,
            label = { p2pCacheSizeLabel(it) },
            description = { p2pCacheSizeDescription(it) },
            onSelect = { size ->
                P2pSettingsRepository.setCacheSize(size)
                p2pCacheClearResult = null
                showP2pCacheSizeDialog = false
            },
            onDismiss = { showP2pCacheSizeDialog = false },
        )
    }

    if (showUploadCapDialog && perfController != null) {
        SettingsChoiceDialog(
            title = "Upload Speed Cap",
            options = DesktopP2pUploadCap.entries,
            selected = perfState.uploadCap,
            label = { it.label },
            description = { cap ->
                when (cap) {
                    DesktopP2pUploadCap.Kib256 -> "Prevents P2P upload saturation from slowing down downloads."
                    DesktopP2pUploadCap.Disabled -> "Seeding disabled (0 KB/s upload)."
                    else -> null
                }
            },
            onSelect = { cap ->
                perfController.setUploadCap(cap)
                showUploadCapDialog = false
            },
            onDismiss = { showUploadCapDialog = false },
        )
    }

    if (showP2pConsentDialog) {
        P2pConsentDialog(
            onEnableP2p = {
                P2pSettingsRepository.setP2pEnabled(true)
                showP2pConsentDialog = false
            },
            onDismiss = { showP2pConsentDialog = false },
        )
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun DesktopP2pTuningDialog(
    tuning: DesktopP2pTuningState,
    isTablet: Boolean,
    onSelectConnections: (DesktopP2pConnectionLimit) -> Unit,
    onSelectReadahead: (DesktopP2pReadaheadWindow) -> Unit,
    onSelectRequestQueue: (DesktopP2pRequestQueueMode) -> Unit,
    onToggleUtp: (Boolean) -> Unit,
    onResetToPreset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    var showConnectionsPicker by remember { mutableStateOf(false) }
    var showReadaheadPicker by remember { mutableStateOf(false) }
    var showQueuePicker by remember { mutableStateOf(false) }

    DialogSurface(
        onDismissRequest = onDismiss,
        title = "Advanced P2P Tuning",
    ) {
        Text(
            text = "Applies on next stream start (or immediately when idle). Minimums stay safe for smooth 1080p/4K playback.",
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textMuted,
        )
        SettingsGroup(isTablet = isTablet) {
            SettingsNavigationRow(
                title = "Max Peer Connections",
                description = "${tuning.maxConnections} peers (minimum 80)",
                isTablet = isTablet,
                onClick = { showConnectionsPicker = true },
            )
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = "Engine Readahead Window",
                description = "${tuning.readaheadShortLabel} ahead of playhead",
                isTablet = isTablet,
                onClick = { showReadaheadPicker = true },
            )
            SettingsGroupDivider(isTablet = isTablet)
            SettingsNavigationRow(
                title = "Request Queue Mode",
                description = tuning.requestQueueMode.label,
                isTablet = isTablet,
                onClick = { showQueuePicker = true },
            )
            SettingsGroupDivider(isTablet = isTablet)
            SettingsSwitchRow(
                title = "uTP Peer Transport",
                description = if (tuning.enableUtp) {
                    "Enabled (Recommended) — reaches NAT & uTP-only peers"
                } else {
                    "TCP Only — disable uTP if your ISP throttles UDP"
                },
                checked = tuning.enableUtp,
                isTablet = isTablet,
                onCheckedChange = onToggleUtp,
            )
        }
        DialogButtons {
            DialogButton(
                text = "Reset to ${tuning.basePreset.label.substringBefore(" (")}",
                onClick = onResetToPreset,
            )
            DialogButton(
                text = stringResource(Res.string.action_done),
                onClick = onDismiss,
                style = DialogButtonStyle.Primary,
            )
        }
    }

    if (showConnectionsPicker) {
        SettingsChoiceDialog(
            title = "Max Peer Connections",
            options = DesktopP2pConnectionLimit.entries,
            selected = tuning.closestConnectionOption,
            label = { it.label },
            description = { limit ->
                when (limit) {
                    DesktopP2pConnectionLimit.Peers80 -> "Safe floor — gentle on routers while streaming 1080p/4K."
                    DesktopP2pConnectionLimit.Peers250 -> "Strong balance for 4K HDR streams."
                    DesktopP2pConnectionLimit.Peers500 -> "High concurrency for fast fiber connections."
                    DesktopP2pConnectionLimit.Peers600 -> "Maximum peer cap for difficult or huge 4K remuxes."
                    else -> null
                }
            },
            onSelect = {
                onSelectConnections(it)
                showConnectionsPicker = false
            },
            onDismiss = { showConnectionsPicker = false },
        )
    }

    if (showReadaheadPicker) {
        SettingsChoiceDialog(
            title = "Engine Readahead Window",
            options = DesktopP2pReadaheadWindow.entries,
            selected = tuning.closestReadaheadOption,
            label = { it.label },
            description = { window ->
                when (window) {
                    DesktopP2pReadaheadWindow.Mib128 -> "Light floor — lowest disk activity."
                    DesktopP2pReadaheadWindow.Mib768 -> "Deep Stremio-beating buffer for high-bitrate 4K."
                    DesktopP2pReadaheadWindow.Mib1024 -> "Maximum 1 GiB engine readahead for large remuxes."
                    else -> null
                }
            },
            onSelect = {
                onSelectReadahead(it)
                showReadaheadPicker = false
            },
            onDismiss = { showReadaheadPicker = false },
        )
    }

    if (showQueuePicker) {
        SettingsChoiceDialog(
            title = "Request Queue Mode",
            options = DesktopP2pRequestQueueMode.entries,
            selected = tuning.requestQueueMode,
            label = { it.label },
            description = { mode ->
                when (mode) {
                    DesktopP2pRequestQueueMode.Standard -> "3 MiB/peer pipeline — steady on modest connections."
                    DesktopP2pRequestQueueMode.High -> "6 MiB/peer pipeline — beats Stremio Fast."
                    DesktopP2pRequestQueueMode.Max -> "7.8 MiB/peer pipeline — saturates 165+ Mbps links."
                }
            },
            onSelect = {
                onSelectRequestQueue(it)
                showQueuePicker = false
            },
            onDismiss = { showQueuePicker = false },
        )
    }
}

@Composable
private fun p2pProfileLabel(profile: P2pTorrentProfile): String = when (profile) {
    P2pTorrentProfile.SOFT -> stringResource(Res.string.settings_p2p_profile_soft)
    P2pTorrentProfile.BALANCED -> stringResource(Res.string.settings_p2p_profile_balanced)
    P2pTorrentProfile.FAST -> stringResource(Res.string.settings_p2p_profile_fast)
}

@Composable
private fun p2pCacheSizeLabel(size: P2pCacheSize): String = when (size) {
    P2pCacheSize.MEMORY_ONLY -> stringResource(Res.string.settings_p2p_cache_memory_only)
    P2pCacheSize.NONE -> stringResource(Res.string.settings_p2p_cache_none)
    P2pCacheSize.GB_2 -> stringResource(Res.string.settings_p2p_cache_2_gb)
    P2pCacheSize.GB_5 -> stringResource(Res.string.settings_p2p_cache_5_gb)
    P2pCacheSize.GB_10 -> stringResource(Res.string.settings_p2p_cache_10_gb)
}

@Composable
private fun p2pCacheSizeDescription(size: P2pCacheSize): String? = when (size) {
    P2pCacheSize.MEMORY_ONLY -> stringResource(Res.string.settings_p2p_cache_memory_only_description)
    else -> null
}

private fun formatP2pCacheBytes(bytes: Long): String {
    val gibibyte = 1024.0 * 1024.0 * 1024.0
    val mebibyte = 1024.0 * 1024.0
    return if (bytes >= gibibyte) {
        "${kotlin.math.round(bytes / gibibyte * 10.0) / 10.0} GB"
    } else {
        "${kotlin.math.round(bytes / mebibyte * 10.0) / 10.0} MB"
    }
}
