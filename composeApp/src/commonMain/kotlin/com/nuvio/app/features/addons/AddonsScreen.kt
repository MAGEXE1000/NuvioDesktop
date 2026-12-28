package com.nuvio.app.features.addons

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.core.ui.Chip
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioAsyncImage as AsyncImage
import com.nuvio.app.core.ui.LocalNuvioReorderSession
import com.nuvio.app.core.ui.NuvioDragHandle
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioInfoBadge
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioReorderableItem
import com.nuvio.app.core.ui.NuvioScreen
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioSectionLabel
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.*
import com.nuvio.app.features.usenet.UsenetNoticeDialog
import com.nuvio.app.features.usenet.UsenetRepository
import com.nuvio.app.features.usenet.UsenetSourceConfiguration
import org.jetbrains.compose.resources.stringResource
import sh.calvin.reorderable.ReorderableCollectionItemScope

@Composable
fun AddonsScreen(
    modifier: Modifier = Modifier,
    title: String? = null,
    onBack: (() -> Unit)? = null,
) {
    val rows = rememberAddonListRows()
    NuvioScreen(
        modifier = modifier,
        onReorder = ::moveAddonListRow,
    ) {
        stickyHeader {
            NuvioScreenHeader(
                title = title ?: stringResource(Res.string.addon_title),
                onBack = onBack,
            ) {
            }
        }
        addonsPageContent(rows)
    }
}

internal fun LazyListScope.addonsPageContent(rows: List<AddonListRow>) {
    val hasBuiltInStreamSource = rows.any { it is AddonListRow.BuiltInUsenet && it.sources.enabled }
    item(key = ADDONS_PAGE_HEADER_KEY) {
        AddonsPageHeader(
            filteredMarketplaceCount = rows.size,
            hasBuiltInStreamSource = hasBuiltInStreamSource,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    items(rows, key = { it.reorderKey }) { row ->
        when (row) {
            is AddonListRow.Marketplace -> MarketplaceAddonCard(item = row.item)
            else -> AddonListRowItem(row)
        }
    }
}

private const val ADDONS_PAGE_HEADER_KEY = "addons-page-header"

@Composable
private fun AddonsPageHeader(
    filteredMarketplaceCount: Int,
    hasBuiltInStreamSource: Boolean,
    modifier: Modifier = Modifier,
) {
    val uiState by AddonRepository.uiState.collectAsStateWithLifecycle()
    val marketplaceState by AddonMarketplaceRepository.uiState.collectAsStateWithLifecycle()
    val healthChecking by AddonHealthRepository.isChecking.collectAsStateWithLifecycle()
    val pendingTrackingConsent by AddonRepository.pendingTrackingConsent.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()
    val clipboardManager = LocalClipboardManager.current
    var addonUrl by rememberSaveable { mutableStateOf("") }
    var formMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var installModalState by remember { mutableStateOf<AddonInstallModalState?>(null) }
    var clipboardManifestUrl by remember { mutableStateOf<String?>(null) }
    var dismissedClipboardUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var showImportDialog by rememberSaveable { mutableStateOf(false) }
    val enterAddonUrlMessage = stringResource(Res.string.addons_error_enter_url)
    val usePersonalMediaCopy = AppFeaturePolicy.personalMediaAddonCopyEnabled

    fun refreshClipboardAddonCandidate() {
        val candidate = runCatching { extractInstallableAddonManifestUrl(clipboardManager.getText()?.text) }.getOrNull()
        val alreadyInstalled = candidate != null && uiState.addons.any {
            canonicalMarketplaceUrlKey(it.manifestUrl) == canonicalMarketplaceUrlKey(candidate)
        }
        clipboardManifestUrl = if (candidate != null && !alreadyInstalled && candidate != dismissedClipboardUrl) {
            candidate
        } else {
            null
        }
    }

    LaunchedEffect(uiState.addons, marketplaceState.activeTab, dismissedClipboardUrl) {
        refreshClipboardAddonCandidate()
        while (isActive) {
            delay(1_500L)
            refreshClipboardAddonCandidate()
        }
    }

    LaunchedEffect(uiState.addons, dismissedClipboardUrl) {
        AppForegroundMonitor.events().collect { visibility ->
            if (visibility == AppVisibility.Foreground) {
                refreshClipboardAddonCandidate()
            }
        }
    }

    val overview = remember(uiState.addons) { uiState.addons.toOverview() }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Chip(
                label = "Installed (${uiState.addons.size})",
                selected = marketplaceState.activeTab == AddonsPageTab.Installed,
                onClick = { AddonMarketplaceRepository.selectTab(AddonsPageTab.Installed) },
            )
            Chip(
                label = "Marketplace (${marketplaceState.allItems.size})",
                selected = marketplaceState.activeTab == AddonsPageTab.Marketplace,
                onClick = { AddonMarketplaceRepository.selectTab(AddonsPageTab.Marketplace) },
            )
        }

        clipboardManifestUrl?.let { detectedUrl ->
            val isUpdateForExistingHost = remember(detectedUrl, uiState.addons) {
                val detectedHost = detectedUrl.substringAfter("://").substringBefore('/').lowercase()
                detectedHost.isNotBlank() && uiState.addons.any { existing ->
                    existing.manifestUrl.substringAfter("://").substringBefore('/').lowercase() == detectedHost
                }
            }
            ClipboardAddonBanner(
                manifestUrl = detectedUrl,
                isUpdate = isUpdateForExistingHost,
                onInstall = {
                    installModalState = AddonInstallModalState.Checking
                    coroutineScope.launch {
                        installModalState = when (val result = AddonRepository.addAddon(detectedUrl)) {
                            is AddAddonResult.Success -> {
                                clipboardManifestUrl = null
                                AddonInstallModalState.Success(result.manifest.name, updated = result.updated)
                            }
                            is AddAddonResult.TrackingConsentRequired -> {
                                clipboardManifestUrl = null
                                AddonRepository.requestTrackingConsent(result.manifest)
                                null
                            }
                            is AddAddonResult.Error -> AddonInstallModalState.Error(result.message)
                        }
                    }
                },
                onDismiss = {
                    dismissedClipboardUrl = detectedUrl
                    clipboardManifestUrl = null
                },
            )
        }

        if (marketplaceState.activeTab == AddonsPageTab.Installed) {
            SectionHeader(stringResource(Res.string.addons_section_overview))
            OverviewCard(overview = overview)

            SectionHeader(stringResource(Res.string.addons_section_add_addon))
            AddAddonCard(
                addonUrl = addonUrl,
                formMessage = formMessage,
                usePersonalMediaCopy = usePersonalMediaCopy,
                onAddonUrlChange = {
                    addonUrl = it
                    formMessage = null
                },
                onPasteClick = {
                    val pasted = clipboardManager.getText()?.text?.trim().orEmpty()
                    if (pasted.isNotEmpty()) {
                        addonUrl = pasted
                        formMessage = null
                    } else {
                        NuvioToastController.show("Clipboard is empty")
                    }
                },
                onAddClick = {
                    val requestedUrl = addonUrl.trim()
                    if (requestedUrl.isBlank()) {
                        formMessage = enterAddonUrlMessage
                        return@AddAddonCard
                    }

                    formMessage = null
                    installModalState = AddonInstallModalState.Checking
                    coroutineScope.launch {
                        val result = AddonRepository.addAddon(requestedUrl)
                        installModalState = when (result) {
                            is AddAddonResult.Success -> {
                                addonUrl = ""
                                AddonInstallModalState.Success(result.manifest.name, updated = result.updated)
                            }

                            is AddAddonResult.TrackingConsentRequired -> {
                                AddonRepository.requestTrackingConsent(result.manifest)
                                null
                            }

                            is AddAddonResult.Error -> {
                                AddonInstallModalState.Error(result.message)
                            }
                        }
                    }
                },
            )

            SectionHeader(stringResource(Res.string.addons_section_installed))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Chip(
                    label = if (healthChecking) "Checking Health…" else "Check Health",
                    selected = healthChecking,
                    onClick = {
                        if (!healthChecking) AddonHealthRepository.checkAll(uiState.addons)
                    },
                )
                Chip(
                    label = "Copy Backup",
                    selected = false,
                    onClick = {
                        val payload = exportInstalledAddonsJson(uiState.addons)
                        clipboardManager.setText(AnnotatedString(payload))
                        NuvioToastController.show("Copied ${uiState.addons.size} addons backup to clipboard")
                    },
                )
                Chip(
                    label = "Import Backup",
                    selected = false,
                    onClick = { showImportDialog = true },
                )
            }
            if (uiState.addons.isEmpty()) {
                EmptyStateCard(usePersonalMediaCopy = usePersonalMediaCopy)
            } else {
                AddonAdvisorSection(
                    addons = uiState.addons,
                    hasBuiltInStreamSource = hasBuiltInStreamSource,
                )
            }
        } else {
            MarketplaceHeaderSection(
                state = marketplaceState,
                filteredCount = filteredMarketplaceCount,
            )
        }
    }

    val trackingConsentManifest = pendingTrackingConsent
    if (trackingConsentManifest != null) {
        TrackingAddonConsentDialog(
            manifest = trackingConsentManifest,
            onInstall = {
                installModalState = AddonInstallModalState.Checking
                coroutineScope.launch {
                    installModalState = when (val result = AddonRepository.installWithTrackingConsent(trackingConsentManifest)) {
                        is AddAddonResult.Success -> {
                            addonUrl = ""
                            AddonInstallModalState.Success(result.manifest.name, updated = result.updated)
                        }

                        is AddAddonResult.TrackingConsentRequired -> null

                        is AddAddonResult.Error -> AddonInstallModalState.Error(result.message)
                    }
                }
            },
            onDismiss = AddonRepository::dismissTrackingConsent,
        )
    }

    if (showImportDialog) {
        ImportAddonsBackupDialog(
            onDismiss = { showImportDialog = false },
            onImported = { summaryMessage ->
                showImportDialog = false
                NuvioToastController.show(summaryMessage)
            },
        )
    }

    val modalState = installModalState
    if (modalState != null) {
        val modalTitle = when (modalState) {
            AddonInstallModalState.Checking -> stringResource(Res.string.addons_modal_checking_title)
            is AddonInstallModalState.Success -> if (modalState.updated) {
                "Addon Updated"
            } else {
                stringResource(Res.string.addons_modal_success_title)
            }
            is AddonInstallModalState.Error -> stringResource(Res.string.addons_modal_failure_title)
        }
        val modalMessage = when (modalState) {
            AddonInstallModalState.Checking -> stringResource(Res.string.addons_modal_checking_message)
            is AddonInstallModalState.Success -> if (modalState.updated) {
                "Updated ${modalState.addonName} configuration."
            } else {
                stringResource(
                    Res.string.addons_modal_success_message,
                    modalState.addonName,
                )
            }
            is AddonInstallModalState.Error -> modalState.reason
        }
        val modalConfirmText = when (modalState) {
            AddonInstallModalState.Checking -> stringResource(Res.string.addon_installing)
            is AddonInstallModalState.Success -> stringResource(Res.string.action_done)
            is AddonInstallModalState.Error -> stringResource(Res.string.action_close)
        }
        NuvioStatusModal(
            title = modalTitle,
            message = modalMessage,
            isVisible = true,
            isBusy = modalState.isBusy,
            confirmText = modalConfirmText,
            onConfirm = {
                if (!modalState.isBusy) {
                    installModalState = null
                }
            },
        )
    }
}


@Composable
private fun LazyItemScope.AddonListRowItem(row: AddonListRow) {
    NuvioReorderableItem(key = row.reorderKey) { dragHandleScope, isDragging ->
        AddonListRowCard(row = row, dragHandleScope = dragHandleScope, isDragging = isDragging)
    }
}

@Composable
private fun AddonListRowCard(
    row: AddonListRow,
    dragHandleScope: ReorderableCollectionItemScope?,
    isDragging: Boolean,
) {
    val compact = LocalNuvioReorderSession.current?.isCompact == true
    val cardModifier = Modifier.shadow(
        elevation = if (isDragging) 8.dp else 0.dp,
        shape = MaterialTheme.nuvio.shapes.card,
        clip = false,
    )
    when (row) {
        is AddonListRow.Installed -> InstalledAddonRow(
            addon = row.addon,
            dragHandleScope = dragHandleScope,
            modifier = cardModifier,
            compact = compact,
        )
        is AddonListRow.BuiltInUsenet -> BuiltInUsenetAddonRow(
            sources = row.sources,
            dragHandleScope = dragHandleScope,
            modifier = cardModifier,
            compact = compact,
        )
        is AddonListRow.Marketplace -> MarketplaceAddonCard(
            item = row.item,
            modifier = cardModifier,
        )
    }
}

@Composable
private fun MarketplaceHeaderSection(
    state: AddonMarketplaceUiState,
    filteredCount: Int,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        NuvioSurfaceCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    NuvioInputField(
                        value = state.searchQuery,
                        onValueChange = AddonMarketplaceRepository::setSearchQuery,
                        placeholder = "Search addons (Torrentio, Comet, subtitles, anime, catalogs…)",
                        trailingContent = if (state.searchQuery.isNotEmpty()) {
                            {
                                NuvioIconActionButton(
                                    icon = Icons.Rounded.Clear,
                                    contentDescription = "Clear search",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    onClick = { AddonMarketplaceRepository.setSearchQuery("") },
                                )
                            }
                        } else {
                            null
                        },
                    )
                }
                if (state.isLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    NuvioIconActionButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "Refresh addon marketplace",
                        tint = MaterialTheme.colorScheme.primary,
                        onClick = { AddonMarketplaceRepository.refresh(force = true) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyRow(
                contentPadding = PaddingValues(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(
                    items = AddonMarketplaceCategory.entries,
                    key = { category -> category.name },
                ) { category ->
                    Chip(
                        label = category.label,
                        selected = state.selectedCategory == category,
                        onClick = { AddonMarketplaceRepository.selectCategory(category) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = when {
                        state.isLoading && !state.hasLoadedRemote -> "Loading community & Stremio registries…"
                        state.isLoading -> "Showing $filteredCount addons (updating catalog…)"
                        else -> "Showing $filteredCount addons"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AddonMarketplaceSort.entries.forEach { sortOption ->
                        Chip(
                            label = sortOption.label,
                            selected = state.sort == sortOption,
                            onClick = { AddonMarketplaceRepository.setSort(sortOption) },
                        )
                    }
                }
            }

            state.errorMessage?.let { errorText ->
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Chip(
                        label = "Retry",
                        selected = false,
                        onClick = { AddonMarketplaceRepository.refresh(force = true) },
                    )
                }
            }
        }

        if (filteredCount == 0 && !state.isLoading) {
            NuvioSurfaceCard {
                Text(
                    text = "No matching addons",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Try another keyword or reset the category filter to browse all ${state.allItems.size} addons.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(14.dp))
                NuvioPrimaryButton(
                    text = "Reset Filters",
                    onClick = {
                        AddonMarketplaceRepository.setSearchQuery("")
                        AddonMarketplaceRepository.selectCategory(AddonMarketplaceCategory.All)
                    },
                )
            }
        }
    }
}

@Composable
private fun MarketplaceAddonCard(
    item: MarketplaceAddon,
    modifier: Modifier = Modifier,
) {
    val addonsState by AddonRepository.uiState.collectAsStateWithLifecycle()
    val marketplaceState by AddonMarketplaceRepository.uiState.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()

    val itemUrlKey = remember(item.manifestUrl) { canonicalMarketplaceUrlKey(item.manifestUrl) }
    val installedAddon = remember(addonsState.addons, itemUrlKey, item.id) {
        addonsState.addons.firstOrNull { installed ->
            canonicalMarketplaceUrlKey(installed.manifestUrl) == itemUrlKey ||
                (item.id.isNotBlank() && installed.manifest?.id.equals(item.id, ignoreCase = true))
        }
    }
    val isInstalled = installedAddon != null
    val isInstalling = item.manifestUrl in marketplaceState.installingUrls

    var modalState by remember(item.manifestUrl) { mutableStateOf<AddonInstallModalState?>(null) }
    var trackingConsentManifest by remember(item.manifestUrl) { mutableStateOf<AddonManifest?>(null) }
    var confirmRemove by remember(item.manifestUrl) { mutableStateOf(false) }

    val triggerInstall: () -> Unit = {
        modalState = AddonInstallModalState.Checking
        coroutineScope.launch {
            val result = AddonMarketplaceRepository.installMarketplaceAddon(item)
            modalState = when (result) {
                is AddAddonResult.Success -> AddonInstallModalState.Success(result.manifest.name)
                is AddAddonResult.TrackingConsentRequired -> {
                    trackingConsentManifest = result.manifest
                    null
                }
                is AddAddonResult.Error -> AddonInstallModalState.Error(result.message)
            }
        }
    }

    NuvioSurfaceCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            AddonIconBadge(
                imageUrl = item.logoUrl,
                icon = Icons.Rounded.Extension,
                tint = Color(0xFF71BDE8),
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    item.version?.let { ver ->
                        Text(
                            text = "v$ver",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (item.description.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = item.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (item.stars > 0) {
                        Row(
                            modifier = Modifier
                                .background(
                                    color = MaterialTheme.nuvio.colors.surfaceCard,
                                    shape = MaterialTheme.nuvio.shapes.chip,
                                )
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Star,
                                contentDescription = null,
                                tint = Color(0xFFF6C453),
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "${item.stars}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    NuvioInfoBadge(
                        text = if (item.configurationRequired) "Setup Required" else "1-Click Install",
                    )
                    item.categories.take(3).forEach { category ->
                        NuvioInfoBadge(text = category.label)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = item.sourceLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )

            val configUrl = item.configureUrl
            if ((item.configurable || item.configurationRequired) && !configUrl.isNullOrBlank()) {
                OutlinedButton(
                    onClick = {
                        launchAddonConfigurator(
                            configureUrl = configUrl,
                            manifestUrl = installedAddon?.manifestUrl ?: item.manifestUrl,
                            existingManifest = installedAddon?.manifest,
                            addonName = item.name,
                            logoUrl = item.logoUrl,
                            isReconfiguring = installedAddon != null,
                            replacingManifestUrl = installedAddon?.manifestUrl,
                            coroutineScope = coroutineScope,
                            onModalState = { modalState = it },
                            onTrackingConsent = { trackingConsentManifest = it },
                        )
                    },
                    shape = MaterialTheme.nuvio.shapes.button,
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Configure")
                }
            }

            if (isInstalled) {
                OutlinedButton(
                    onClick = { confirmRemove = true },
                    shape = MaterialTheme.nuvio.shapes.button,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.primary,
                    ),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = "Installed")
                }
            } else {
                Button(
                    onClick = triggerInstall,
                    enabled = !isInstalling,
                    shape = MaterialTheme.nuvio.shapes.button,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.nuvio.colors.accent,
                        contentColor = MaterialTheme.nuvio.colors.onAccent,
                    ),
                    modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                ) {
                    if (isInstalling) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.nuvio.colors.onAccent,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = "Installing…")
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = "Install")
                    }
                }
            }
        }
    }

    AddonInstallFlowDialogs(
        modalState = modalState,
        trackingConsentManifest = trackingConsentManifest,
        coroutineScope = coroutineScope,
        onModalState = { modalState = it },
        onTrackingConsent = { trackingConsentManifest = it },
    )

    if (confirmRemove && installedAddon != null) {
        NuvioStatusModal(
            title = stringResource(Res.string.addons_delete_confirm_title),
            message = stringResource(Res.string.action_delete_confirm_message),
            isVisible = true,
            destructive = true,
            confirmText = stringResource(Res.string.action_yes),
            dismissText = stringResource(Res.string.action_no),
            onConfirm = {
                AddonRepository.removeAddon(installedAddon.manifestUrl)
                confirmRemove = false
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

@Composable
private fun InstalledAddonRow(
    addon: ManagedAddon,
    dragHandleScope: ReorderableCollectionItemScope?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val coroutineScope = rememberCoroutineScope()
    var confirmDeletion by rememberSaveable(addon.manifestUrl) { mutableStateOf(false) }
    var modalState by remember(addon.manifestUrl) { mutableStateOf<AddonInstallModalState?>(null) }
    var trackingConsentManifest by remember(addon.manifestUrl) { mutableStateOf<AddonManifest?>(null) }
    val showConfigureAction = addon.manifest?.isConfigurable == true ||
        decodeAddonConfigFromUrl(addon.manifestUrl).hasConfigSegment
    val configureUrl = addon.manifestUrl.toConfigureUrl()
    InstalledAddonCard(
        addon = addon,
        dragHandleScope = dragHandleScope,
        modifier = modifier,
        compact = compact,
        onRefreshClick = {
            AddonRepository.refreshAddon(
                manifestUrl = addon.manifestUrl,
                forceRefresh = true,
            )
        },
        onEnabledChange = { enabled ->
            AddonRepository.setAddonEnabled(addon.manifestUrl, enabled)
        },
        onConfigureClick = if (showConfigureAction && configureUrl.isNotBlank()) {
            {
                launchAddonConfigurator(
                    configureUrl = configureUrl,
                    manifestUrl = addon.manifestUrl,
                    existingManifest = addon.manifest,
                    addonName = addon.manifest?.name ?: addon.manifestUrl,
                    logoUrl = addon.manifest?.logoUrl,
                    isReconfiguring = true,
                    replacingManifestUrl = addon.manifestUrl,
                    coroutineScope = coroutineScope,
                    onModalState = { modalState = it },
                    onTrackingConsent = { trackingConsentManifest = it },
                )
            }
        } else {
            null
        },
        onDeleteClick = { confirmDeletion = true },
    )

    AddonInstallFlowDialogs(
        modalState = modalState,
        trackingConsentManifest = trackingConsentManifest,
        coroutineScope = coroutineScope,
        onModalState = { modalState = it },
        onTrackingConsent = { trackingConsentManifest = it },
    )

    if (confirmDeletion) {
        NuvioStatusModal(
            title = stringResource(Res.string.addons_delete_confirm_title),
            message = stringResource(Res.string.action_delete_confirm_message),
            isVisible = true,
            destructive = true,
            confirmText = stringResource(Res.string.action_yes),
            dismissText = stringResource(Res.string.action_no),
            onConfirm = {
                AddonRepository.removeAddon(addon.manifestUrl)
                confirmDeletion = false
            },
            onDismiss = { confirmDeletion = false },
        )
    }
}

private fun launchAddonConfigurator(
    configureUrl: String,
    manifestUrl: String? = null,
    existingManifest: AddonManifest? = null,
    addonName: String,
    logoUrl: String? = null,
    isReconfiguring: Boolean = false,
    replacingManifestUrl: String? = null,
    coroutineScope: kotlinx.coroutines.CoroutineScope,
    onModalState: (AddonInstallModalState?) -> Unit,
    onTrackingConsent: (AddonManifest?) -> Unit,
) {
    val handleCapturedUrl: (String) -> Unit = { capturedUrl ->
        coroutineScope.launch {
            onModalState(AddonInstallModalState.Checking)
            val result = AddonRepository.addAddon(
                rawUrl = capturedUrl,
                replacingManifestUrl = replacingManifestUrl,
            )
            when (result) {
                is AddAddonResult.Success -> {
                    onModalState(AddonInstallModalState.Success(result.manifest.name, updated = result.updated))
                }
                is AddAddonResult.TrackingConsentRequired -> {
                    onTrackingConsent(result.manifest)
                    onModalState(null)
                }
                is AddAddonResult.Error -> {
                    onModalState(AddonInstallModalState.Error(result.message))
                }
            }
        }
    }

    AddonConfiguratorHostState.open(
        AddonConfiguratorSession(
            url = configureUrl,
            manifestUrl = manifestUrl,
            existingManifest = existingManifest,
            addonName = addonName,
            logoUrl = logoUrl,
            isReconfiguring = isReconfiguring,
            replacingManifestUrl = replacingManifestUrl,
            onInstallUrlCaptured = handleCapturedUrl,
            onApplyManifestUrl = { targetUrl ->
                AddonRepository.addAddon(
                    rawUrl = targetUrl,
                    replacingManifestUrl = replacingManifestUrl,
                )
            },
            onTrackingConsentRequired = { manifest ->
                onTrackingConsent(manifest)
            },
        ),
    )
}

@Composable
private fun AddonInstallFlowDialogs(
    modalState: AddonInstallModalState?,
    trackingConsentManifest: AddonManifest?,
    coroutineScope: kotlinx.coroutines.CoroutineScope,
    onModalState: (AddonInstallModalState?) -> Unit,
    onTrackingConsent: (AddonManifest?) -> Unit,
) {
    trackingConsentManifest?.let { manifest ->
        TrackingAddonConsentDialog(
            manifest = manifest,
            onInstall = {
                onTrackingConsent(null)
                onModalState(AddonInstallModalState.Checking)
                coroutineScope.launch {
                    val result = AddonRepository.installWithTrackingConsent(manifest)
                    when (result) {
                        is AddAddonResult.Success -> onModalState(AddonInstallModalState.Success(result.manifest.name))
                        is AddAddonResult.TrackingConsentRequired -> onModalState(null)
                        is AddAddonResult.Error -> onModalState(AddonInstallModalState.Error(result.message))
                    }
                }
            },
            onDismiss = { onTrackingConsent(null) },
        )
    }

    modalState?.let { activeModal ->
        val modalTitle = when (activeModal) {
            AddonInstallModalState.Checking -> stringResource(Res.string.addons_modal_checking_title)
            is AddonInstallModalState.Success -> stringResource(Res.string.addons_modal_success_title)
            is AddonInstallModalState.Error -> stringResource(Res.string.addons_modal_failure_title)
        }
        val modalMessage = when (activeModal) {
            AddonInstallModalState.Checking -> stringResource(Res.string.addons_modal_checking_message)
            is AddonInstallModalState.Success -> stringResource(
                Res.string.addons_modal_success_message,
                activeModal.addonName,
            )
            is AddonInstallModalState.Error -> activeModal.reason
        }
        val modalConfirmText = when (activeModal) {
            AddonInstallModalState.Checking -> stringResource(Res.string.addon_installing)
            is AddonInstallModalState.Success -> stringResource(Res.string.action_done)
            is AddonInstallModalState.Error -> stringResource(Res.string.action_close)
        }
        NuvioStatusModal(
            title = modalTitle,
            message = modalMessage,
            isVisible = true,
            isBusy = activeModal.isBusy,
            confirmText = modalConfirmText,
            onConfirm = {
                if (!activeModal.isBusy) {
                    onModalState(null)
                }
            },
        )
    }
}

@Composable
private fun BuiltInUsenetAddonRow(
    sources: UsenetSourceConfiguration,
    dragHandleScope: ReorderableCollectionItemScope?,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    var showUsenetNotice by remember { mutableStateOf(false) }
    BuiltInUsenetAddonCard(
        enabled = sources.enabled,
        dragHandleScope = dragHandleScope,
        modifier = modifier,
        compact = compact,
        onEnabledChange = { enabled ->
            if (enabled && !sources.firstUseAccepted) {
                showUsenetNotice = true
            } else {
                UsenetRepository.updateSources { it.copy(enabled = enabled) }
            }
        },
    )

    if (showUsenetNotice) {
        UsenetNoticeDialog(
            onTurnOn = {
                showUsenetNotice = false
                UsenetRepository.updateSources { it.copy(enabled = true, firstUseAccepted = true) }
            },
            onDismiss = { showUsenetNotice = false },
        )
    }
}

@Composable
private fun SectionHeader(text: String) {
    NuvioSectionLabel(text = text)
}

@Composable
private fun OverviewCard(overview: AddonOverview) {
    NuvioSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OverviewStat(
                value = overview.totalAddons.toString(),
                label = stringResource(Res.string.addons_overview_addons),
                modifier = Modifier.weight(1f),
            )
            VerticalSeparator()
            OverviewStat(
                value = overview.activeAddons.toString(),
                label = stringResource(Res.string.addons_overview_active),
                modifier = Modifier.weight(1f),
            )
            VerticalSeparator()
            OverviewStat(
                value = overview.totalCatalogs.toString(),
                label = stringResource(Res.string.addons_overview_catalogs),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun OverviewStat(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun VerticalSeparator() {
    Box(
        modifier = Modifier
            .padding(horizontal = 10.dp)
            .width(1.dp)
            .height(64.dp)
            .background(MaterialTheme.colorScheme.outline),
    )
}

@Composable
private fun AddAddonCard(
    addonUrl: String,
    formMessage: String?,
    usePersonalMediaCopy: Boolean,
    onAddonUrlChange: (String) -> Unit,
    onPasteClick: () -> Unit,
    onAddClick: () -> Unit,
) {
    NuvioSurfaceCard {
        NuvioInputField(
            value = addonUrl,
            onValueChange = onAddonUrlChange,
            placeholder = stringResource(
                if (usePersonalMediaCopy) {
                    Res.string.addons_appstore_input_placeholder
                } else {
                    Res.string.addons_input_placeholder
                },
            ),
            trailingContent = {
                if (addonUrl.isBlank()) {
                    TextButton(
                        onClick = onPasteClick,
                        modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Text(
                            text = "Paste",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                } else {
                    NuvioIconActionButton(
                        icon = Icons.Rounded.Clear,
                        contentDescription = "Clear URL",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        onClick = { onAddonUrlChange("") },
                    )
                }
            },
        )
        Spacer(modifier = Modifier.height(18.dp))
        NuvioPrimaryButton(
            text = stringResource(
                if (usePersonalMediaCopy) {
                    Res.string.addons_appstore_install_button
                } else {
                    Res.string.addons_install_button
                },
            ),
            enabled = addonUrl.isNotBlank(),
            onClick = onAddClick,
        )
        if (usePersonalMediaCopy) {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = stringResource(Res.string.addons_appstore_add_description),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        formMessage?.let { message ->
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

private sealed interface AddonInstallModalState {
    val isBusy: Boolean

    data object Checking : AddonInstallModalState {
        override val isBusy: Boolean = true
    }

    data class Success(
        val addonName: String,
        val updated: Boolean = false,
    ) : AddonInstallModalState {
        override val isBusy: Boolean = false
    }

    data class Error(
        val reason: String,
    ) : AddonInstallModalState {
        override val isBusy: Boolean = false
    }
}

@Composable
private fun EmptyStateCard(
    usePersonalMediaCopy: Boolean,
) {
    NuvioSurfaceCard {
        Text(
            text = stringResource(
                if (usePersonalMediaCopy) {
                    Res.string.addons_appstore_empty_title
                } else {
                    Res.string.addons_empty_title
                },
            ),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(
                if (usePersonalMediaCopy) {
                    Res.string.addons_appstore_empty_subtitle
                } else {
                    Res.string.addons_empty_subtitle
                },
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun InstalledAddonCard(
    addon: ManagedAddon,
    dragHandleScope: ReorderableCollectionItemScope?,
    onRefreshClick: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onConfigureClick: (() -> Unit)?,
    onDeleteClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val manifest = addon.manifest

    NuvioSurfaceCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            AddonIconBadge(
                imageUrl = manifest?.logoUrl,
                icon = Icons.Rounded.Extension,
                tint = if (manifest != null) Color(0xFF71BDE8) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = addon.displayTitle,
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                manifest?.version?.let { version ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(Res.string.addons_version_format, version),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                val healthStatuses by AddonHealthRepository.statuses.collectAsStateWithLifecycle()
                val healthStatus = healthStatuses[addon.manifestUrl]
                if (healthStatus != null && healthStatus !is AddonHealthStatus.Idle) {
                    Spacer(modifier = Modifier.height(8.dp))
                    AddonHealthPill(healthStatus)
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = addon.enabled,
                onCheckedChange = onEnabledChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    uncheckedTrackColor = MaterialTheme.colorScheme.outlineVariant,
                ),
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AddonDragHandle(dragHandleScope)
            NuvioIconActionButton(
                icon = Icons.Rounded.Refresh,
                contentDescription = stringResource(Res.string.addons_refresh),
                tint = MaterialTheme.colorScheme.primary,
                onClick = onRefreshClick,
            )
            onConfigureClick?.let { onConfigure ->
                NuvioIconActionButton(
                    icon = Icons.Rounded.Settings,
                    contentDescription = stringResource(Res.string.addons_configure),
                    tint = MaterialTheme.colorScheme.tertiary,
                    onClick = onConfigure,
                )
            }
            NuvioIconActionButton(
                icon = Icons.Rounded.Delete,
                contentDescription = stringResource(Res.string.addons_delete),
                tint = MaterialTheme.colorScheme.error,
                onClick = onDeleteClick,
            )
        }

        if (!compact) {
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Spacer(modifier = Modifier.height(18.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NuvioInfoBadge(
                    text = when {
                        !addon.enabled -> stringResource(Res.string.addons_badge_disabled)
                        addon.isRefreshing -> stringResource(Res.string.addons_badge_refreshing)
                        manifest != null -> stringResource(Res.string.addons_badge_active)
                        else -> stringResource(Res.string.addons_badge_unavailable)
                    },
                )
                manifest?.let {
                    NuvioInfoBadge(text = stringResource(Res.string.addons_badge_resources, it.resources.size))
                    NuvioInfoBadge(text = stringResource(Res.string.addons_badge_catalogs, it.catalogs.size))
                    if (it.isConfigurable) {
                        NuvioInfoBadge(text = stringResource(Res.string.addons_badge_configurable))
                    }
                }
            }

            when {
                addon.isRefreshing -> {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(Res.string.addons_loading_manifest_details),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                addon.errorMessage != null && manifest == null -> {
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = addon.errorMessage,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                manifest != null -> {
                    Spacer(modifier = Modifier.height(16.dp))
                    manifest.description.takeIf { it.isNotBlank() }?.let { description ->
                        Text(
                            text = description,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    Text(
                        text = manifestSummary(manifest),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    addon.errorMessage?.let { staleError ->
                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = staleError,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

/** Built-in Usenet among the addons: its place sets where its results are listed. It has nothing to remove. */
@Composable
private fun BuiltInUsenetAddonCard(
    enabled: Boolean,
    dragHandleScope: ReorderableCollectionItemScope?,
    onEnabledChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    NuvioSurfaceCard(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
        ) {
            AddonIconBadge(imageUrl = null, icon = Icons.Rounded.Dns, tint = Color(0xFF71BDE8))
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(Res.string.usenet_builtin_addon_title),
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(Res.string.usenet_builtin_addon_desc),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Switch(
                checked = enabled,
                onCheckedChange = onEnabledChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary,
                    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    uncheckedTrackColor = MaterialTheme.colorScheme.outlineVariant,
                ),
            )
        }
        if (dragHandleScope != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AddonDragHandle(dragHandleScope)
            }
        }
        if (!compact) {
            Spacer(modifier = Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
            Spacer(modifier = Modifier.height(18.dp))
            NuvioInfoBadge(
                text = stringResource(if (enabled) Res.string.addons_badge_active else Res.string.addons_badge_disabled),
            )
        }
    }
}

@Composable
private fun AddonDragHandle(dragHandleScope: ReorderableCollectionItemScope?) {
    if (dragHandleScope == null) return
    with(dragHandleScope) {
        NuvioDragHandle(
            contentDescription = stringResource(Res.string.settings_homescreen_reorder),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AddonIconBadge(
    imageUrl: String?,
    icon: ImageVector,
    tint: Color,
) {
    Box(
        modifier = Modifier
            .size(64.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = imageUrl,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(34.dp),
            )
        }
    }
}

@Composable
private fun manifestSummary(manifest: AddonManifest): String {
    val resources = manifest.resources.joinToString(separator = ", ") { it.name }
    val types = manifest.types.joinToString(separator = " / ") { it.replaceFirstChar(Char::uppercase) }
    return buildString {
        append(types)
        append(" • ")
        append(resources)
        if (manifest.idPrefixes.isNotEmpty()) {
            append(" • ")
            append(stringResource(Res.string.addons_summary_id_rules, manifest.idPrefixes.size))
        }
        if (manifest.behaviorHints.p2p) {
            append(" • P2P")
        }
    }
}

internal fun String.toConfigureUrl(): String {
    var base = trim().substringBefore("#").substringBefore("?").trimEnd('/')
    if (base.contains(TMDB_BEAMUP_HOST, ignoreCase = true)) {
        base = base.replace(TMDB_BEAMUP_HOST, TMDB_ELFHOSTED_HOST, ignoreCase = true)
    }
    if (base.endsWith("/manifest.json", ignoreCase = true)) {
        base = base.dropLast("/manifest.json".length).trimEnd('/')
    }
    if (base.endsWith("/configure", ignoreCase = true)) {
        base = base.dropLast("/configure".length).trimEnd('/')
    }
    return "$base/configure"
}

@Composable
private fun ClipboardAddonBanner(
    manifestUrl: String,
    isUpdate: Boolean,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    val host = remember(manifestUrl) {
        manifestUrl.substringAfter("://").substringBefore('/')
    }
    NuvioSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (isUpdate) {
                        "Updated Addon Link in Clipboard"
                    } else {
                        "Addon Link Detected in Clipboard"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = host.ifBlank { manifestUrl },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            OutlinedButton(
                onClick = onDismiss,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text("Dismiss")
            }
            Button(
                onClick = onInstall,
                modifier = Modifier.pointerHoverIcon(PointerIcon.Hand),
            ) {
                Text(if (isUpdate) "Update" else "Install")
            }
        }
    }
}

@Composable
private fun AddonHealthPill(status: AddonHealthStatus) {
    val (label, bgColor, fgColor) = when (status) {
        AddonHealthStatus.Idle -> return
        AddonHealthStatus.Checking -> Triple(
            "Checking…",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
        is AddonHealthStatus.Healthy -> if (status.latencyMs > 800L) {
            Triple(
                "Slow (${status.latencyMs} ms)",
                Color(0xFF3E3018),
                Color(0xFFF6C46D),
            )
        } else {
            Triple(
                "Online · ${status.latencyMs} ms",
                Color(0xFF193829),
                Color(0xFF7AE2A7),
            )
        }
        is AddonHealthStatus.Failed -> Triple(
            "Offline (${status.latencyMs} ms)",
            Color(0xFF421C1F),
            Color(0xFFF48B8E),
        )
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = fgColor,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ImportAddonsBackupDialog(
    onDismiss: () -> Unit,
    onImported: (String) -> Unit,
) {
    val clipboardManager = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var payload by rememberSaveable { mutableStateOf("") }
    var isImporting by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    DialogSurface(
        onDismissRequest = { if (!isImporting) onDismiss() },
        title = "Import Addons Backup",
        message = "Paste a Nuvio JSON backup or one manifest URL per line.",
    ) {
        NuvioInputField(
            value = payload,
            onValueChange = {
                payload = it
                errorMessage = null
            },
            placeholder = "{\"addons\": [\"https://.../manifest.json\"]}",
            trailingContent = {
                NuvioIconActionButton(
                    icon = Icons.Rounded.Add,
                    contentDescription = "Paste from clipboard",
                    tint = MaterialTheme.colorScheme.primary,
                    onClick = {
                        clipboardManager.getText()?.text?.let { text ->
                            payload = text
                            errorMessage = null
                        }
                    },
                )
            },
        )
        errorMessage?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        DialogButtons {
            DialogButton(
                text = "Cancel",
                onClick = { if (!isImporting) onDismiss() },
            )
            DialogButton(
                text = if (isImporting) "Importing…" else "Import",
                style = DialogButtonStyle.Primary,
                onClick = {
                    if (isImporting) return@DialogButton
                    val urls = parseImportedAddonUrls(payload)
                    if (urls.isEmpty()) {
                        errorMessage = "No valid addon manifest URLs found."
                        return@DialogButton
                    }
                    isImporting = true
                    scope.launch {
                        var added = 0
                        var skippedOrFailed = 0
                        for (url in urls) {
                            when (val res = AddonRepository.addAddon(url)) {
                                is AddAddonResult.Success -> added += 1
                                is AddAddonResult.TrackingConsentRequired -> {
                                    AddonRepository.installWithTrackingConsent(res.manifest)
                                    added += 1
                                }
                                is AddAddonResult.Error -> skippedOrFailed += 1
                            }
                        }
                        isImporting = false
                        onImported("Imported $added addon(s)" + if (skippedOrFailed > 0) " ($skippedOrFailed skipped)" else "")
                    }
                },
            )
        }
    }
}
