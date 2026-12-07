package com.nuvio.app.features.addons

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio

private data class AdvisorTonePalette(
    val accent: Color,
    val badgeBackground: Color,
    val iconSurface: Color,
)

private val EmeraldTone = AdvisorTonePalette(
    accent = Color(0xFF72E3A6),
    badgeBackground = Color(0xFF173628),
    iconSurface = Color(0xFF1A3D2C),
)

private val AmberTone = AdvisorTonePalette(
    accent = Color(0xFFF6C46D),
    badgeBackground = Color(0xFF3D2E15),
    iconSurface = Color(0xFF423117),
)

private val CoralTone = AdvisorTonePalette(
    accent = Color(0xFFF48B8E),
    badgeBackground = Color(0xFF421C1F),
    iconSurface = Color(0xFF4A1F23),
)

private val CyanTone = AdvisorTonePalette(
    accent = Color(0xFF7AC4F6),
    badgeBackground = Color(0xFF172F44),
    iconSurface = Color(0xFF1A364E),
)

private val VioletTone = AdvisorTonePalette(
    accent = Color(0xFFB79EFF),
    badgeBackground = Color(0xFF2B2246),
    iconSurface = Color(0xFF312752),
)

@Composable
internal fun AddonAdvisorSection(
    addons: List<ManagedAddon>,
    hasBuiltInStreamSource: Boolean = false,
    modifier: Modifier = Modifier,
) {
    if (addons.isEmpty()) return

    val dismissedIds by AddonAdvisorDismissalStore.dismissedIds.collectAsStateWithLifecycle()
    val report = remember(addons, dismissedIds, hasBuiltInStreamSource) {
        AddonHealthAdvisor.analyze(
            addons = addons,
            dismissedIds = dismissedIds,
            hasBuiltInStreamSource = hasBuiltInStreamSource,
        )
    }

    var expanded by rememberSaveable {
        mutableStateOf(report.status == AdvisorHealthStatus.ActionRecommended)
    }
    var pendingRemoval by remember { mutableStateOf<AdvisorAction.RemoveAddon?>(null) }

    val tokens = MaterialTheme.nuvio
    val statusTone = when (report.status) {
        AdvisorHealthStatus.Optimized -> EmeraldTone
        AdvisorHealthStatus.CanBeImproved -> CyanTone
        AdvisorHealthStatus.ActionRecommended -> if (report.suggestions.any { it.severity == AdvisorSeverity.ActionRequired }) {
            CoralTone
        } else {
            AmberTone
        }
    }

    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(
            durationMillis = NuvioTokens.Motion.normalMillis,
            easing = NuvioTokens.Motion.standard,
        ),
        label = "advisor_chevron_rotation",
    )

    val cardShape = tokens.shapes.card
    val borderBrush = Brush.linearGradient(
        colors = listOf(
            statusTone.accent.copy(alpha = 0.42f),
            tokens.colors.borderSubtle.copy(alpha = 0.55f),
            statusTone.accent.copy(alpha = 0.16f),
        ),
    )
    val glassFillBrush = Brush.linearGradient(
        colors = listOf(
            statusTone.accent.copy(alpha = 0.08f),
            tokens.colors.surface.copy(alpha = 0.0f),
            statusTone.accent.copy(alpha = 0.03f),
        ),
    )

    val handleAction: (AdvisorAction) -> Unit = { action ->
        when (action) {
            is AdvisorAction.DisableAddon -> {
                if (AddonHealthAdvisor.canSafelyDeactivate(addons, action.manifestUrl)) {
                    AddonRepository.setAddonEnabled(action.manifestUrl, false)
                    NuvioToastController.show("Disabled ${action.addonName}")
                } else {
                    NuvioToastController.show("Kept ${action.addonName} active — it is your only metadata provider")
                }
            }

            is AdvisorAction.RemoveAddon -> {
                if (AddonHealthAdvisor.canSafelyDeactivate(addons, action.manifestUrl)) {
                    pendingRemoval = action
                } else {
                    NuvioToastController.show("Can't remove ${action.addonName} — it is your only metadata provider")
                }
            }

            is AdvisorAction.MoveAddonAbove -> {
                val fromIndex = addons.indexOfFirst { it.manifestUrl == action.sourceManifestUrl }
                val toIndex = addons.indexOfFirst { it.manifestUrl == action.targetManifestUrl }
                if (fromIndex >= 0 && toIndex >= 0 && fromIndex > toIndex) {
                    if (AddonRepository.moveAddon(fromIndex, toIndex)) {
                        NuvioToastController.show("Moved ${action.sourceName} above ${action.targetName}")
                    }
                }
            }

            is AdvisorAction.MoveAddonBelow -> {
                val fromIndex = addons.indexOfFirst { it.manifestUrl == action.sourceManifestUrl }
                val toIndex = addons.indexOfFirst { it.manifestUrl == action.targetManifestUrl }
                if (fromIndex >= 0 && toIndex >= 0 && fromIndex < toIndex) {
                    if (AddonRepository.moveAddon(fromIndex, toIndex)) {
                        NuvioToastController.show("Moved ${action.sourceName} below ${action.targetName}")
                    }
                }
            }

            is AdvisorAction.OpenMarketplace -> {
                AddonMarketplaceRepository.selectCategory(action.category)
                AddonMarketplaceRepository.selectTab(AddonsPageTab.Marketplace)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(tokens.colors.surface)
            .background(glassFillBrush)
            .border(width = 1.dp, brush = borderBrush, shape = cardShape)
            .animateContentSize(
                animationSpec = tween(
                    durationMillis = NuvioTokens.Motion.normalMillis,
                    easing = NuvioTokens.Motion.emphasized,
                ),
            ),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            AdvisorHeaderRow(
                report = report,
                tone = statusTone,
                expanded = expanded,
                chevronRotation = chevronRotation,
                onToggle = { expanded = !expanded },
            )

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(
                    animationSpec = tween(
                        durationMillis = NuvioTokens.Motion.normalMillis,
                        easing = NuvioTokens.Motion.emphasized,
                    ),
                ) + fadeIn(animationSpec = tween(NuvioTokens.Motion.fastMillis)),
                exit = shrinkVertically(
                    animationSpec = tween(
                        durationMillis = NuvioTokens.Motion.fastMillis,
                        easing = NuvioTokens.Motion.standard,
                    ),
                ) + fadeOut(animationSpec = tween(NuvioTokens.Motion.fastMillis)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        statusTone.accent.copy(alpha = 0.25f),
                                        tokens.colors.borderSubtle.copy(alpha = 0.5f),
                                        Color.Transparent,
                                    ),
                                ),
                            ),
                    )

                    CoverageStrip(coverage = report.coverage)

                    if (report.suggestions.isEmpty()) {
                        HealthySummaryBanner(coverage = report.coverage)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            report.suggestions.forEach { suggestion ->
                                AdvisorSuggestionCard(
                                    suggestion = suggestion,
                                    onAction = handleAction,
                                    onDismiss = { AddonAdvisorDismissalStore.dismiss(suggestion.id) },
                                )
                            }
                        }
                    }

                    if (report.dismissedCount > 0) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${report.dismissedCount} dismissed ${if (report.dismissedCount == 1) "suggestion" else "suggestions"}",
                                style = MaterialTheme.typography.labelMedium,
                                color = tokens.colors.textMuted,
                            )
                            Text(
                                text = "Show again",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = tokens.colors.accent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { AddonAdvisorDismissalStore.resetAll() }
                                    .pointerHoverIcon(PointerIcon.Hand)
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    pendingRemoval?.let { target ->
        NuvioStatusModal(
            title = "Remove ${target.addonName}?",
            message = "${target.addonName} will be removed from your installed addons. You can always re-add it later from the Marketplace.",
            isVisible = true,
            destructive = true,
            confirmText = "Remove",
            dismissText = "Cancel",
            onConfirm = {
                if (AddonHealthAdvisor.canSafelyDeactivate(addons, target.manifestUrl)) {
                    AddonRepository.removeAddon(target.manifestUrl)
                    NuvioToastController.show("Removed ${target.addonName}")
                }
                pendingRemoval = null
            },
            onDismiss = { pendingRemoval = null },
        )
    }
}

@Composable
private fun AdvisorHeaderRow(
    report: AddonAdvisorReport,
    tone: AdvisorTonePalette,
    expanded: Boolean,
    chevronRotation: Float,
    onToggle: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val count = report.suggestions.size
    val statusBadgeText = when {
        report.coverage.pendingManifestCount > 0 && count == 0 -> "Analyzing"
        count == 0 -> "Setup looks great"
        count == 1 -> "1 suggestion"
        else -> "$count suggestions"
    }
    val subtitleText = when {
        report.coverage.pendingManifestCount > 0 && report.coverage.activeAddonCount == 0 ->
            "Waiting for addon manifests to finish loading…"
        count == 0 ->
            "No redundancies, ordering issues, or duplicate providers detected"
        !expanded -> {
            val topTitle = report.suggestions.first().title
            if (count > 1) "$topTitle · +${count - 1} more" else topTitle
        }
        else ->
            "${report.coverage.activeAddonCount} active ${if (report.coverage.activeAddonCount == 1) "addon" else "addons"} analyzed"
    }
    val headerIcon = when (report.status) {
        AdvisorHealthStatus.Optimized -> Icons.Rounded.CheckCircle
        AdvisorHealthStatus.CanBeImproved -> Icons.Rounded.Tune
        AdvisorHealthStatus.ActionRecommended -> Icons.Rounded.Bolt
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(tone.iconSurface)
                .border(
                    width = 1.dp,
                    color = tone.accent.copy(alpha = 0.35f),
                    shape = RoundedCornerShape(14.dp),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = headerIcon,
                contentDescription = null,
                tint = tone.accent,
                modifier = Modifier.size(22.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Smart Addon Advisor",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AdvisorPillBadge(
                    text = statusBadgeText,
                    backgroundColor = tone.badgeBackground,
                    contentColor = tone.accent,
                )
            }
            Text(
                text = subtitleText,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (report.coverage.activeAddonCount > 0) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(tokens.colors.surfaceCard)
                        .border(
                            width = 1.dp,
                            color = tone.accent.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(999.dp),
                        )
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "${report.healthScore}%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = tone.accent,
                    )
                }
            }
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = if (expanded) "Collapse advisor" else "Expand advisor",
                tint = tokens.colors.textMuted,
                modifier = Modifier
                    .size(22.dp)
                    .rotate(chevronRotation),
            )
        }
    }
}

@Composable
private fun CoverageStrip(coverage: AddonCoverageSummary) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        CoverageChip(label = "Metadata", covered = coverage.hasMetadata, required = true)
        CoverageChip(label = "Search", covered = coverage.hasSearch, required = true)
        CoverageChip(label = "Streams", covered = coverage.hasStreams, required = true)
        CoverageChip(label = "Subtitles", covered = coverage.hasSubtitles, required = false)
    }
}

@Composable
private fun CoverageChip(
    label: String,
    covered: Boolean,
    required: Boolean,
) {
    val tokens = MaterialTheme.nuvio
    val dotColor = when {
        covered -> EmeraldTone.accent
        required -> AmberTone.accent
        else -> tokens.colors.textMuted
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(tokens.colors.surfaceCard.copy(alpha = 0.72f))
            .border(
                width = 1.dp,
                color = tokens.colors.borderSubtle.copy(alpha = 0.55f),
                shape = RoundedCornerShape(999.dp),
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (covered) tokens.colors.textPrimary else tokens.colors.textMuted,
            fontWeight = if (covered) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

@Composable
private fun HealthySummaryBanner(coverage: AddonCoverageSummary) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(EmeraldTone.badgeBackground.copy(alpha = 0.45f))
            .border(
                width = 1.dp,
                color = EmeraldTone.accent.copy(alpha = 0.25f),
                shape = RoundedCornerShape(16.dp),
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.CheckCircle,
            contentDescription = null,
            tint = EmeraldTone.accent,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = if (coverage.pendingManifestCount > 0) {
                "Still loading ${coverage.pendingManifestCount} addon manifest(s). Recommendations will update automatically."
            } else {
                "Your addon stack is lean and well-ordered — no redundant metadata providers, duplicate installs, or search bloat detected."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.colors.textSecondary,
        )
    }
}

@Composable
private fun AdvisorSuggestionCard(
    suggestion: AddonAdvisorSuggestion,
    onAction: (AdvisorAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val tone = suggestion.tonePalette()
    val icon = suggestion.categoryIcon()
    val cardShape = RoundedCornerShape(18.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(tokens.colors.surfaceCard.copy(alpha = 0.78f))
            .border(
                width = 1.dp,
                color = tone.accent.copy(alpha = 0.22f),
                shape = cardShape,
            )
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(28.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(tone.iconSurface),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = tone.accent,
                    modifier = Modifier.size(16.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = suggestion.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.colors.textPrimary,
                    )
                    AdvisorPillBadge(
                        text = suggestion.badgeText,
                        backgroundColor = tone.badgeBackground,
                        contentColor = tone.accent,
                    )
                }

                if (
                    suggestion.primaryAddonName != null &&
                    suggestion.secondaryAddonName != null &&
                    (suggestion.category == AdvisorCategory.Redundancy || suggestion.category == AdvisorCategory.Order)
                ) {
                    Spacer(modifier = Modifier.height(2.dp))
                    ProviderComparisonStrip(
                        preferredName = suggestion.primaryAddonName,
                        otherName = suggestion.secondaryAddonName,
                        connectorLabel = if (suggestion.category == AdvisorCategory.Redundancy) "supersedes" else "above",
                        accentColor = tone.accent,
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = suggestion.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textSecondary,
                )
            }

            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss)
                    .pointerHoverIcon(PointerIcon.Hand),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Dismiss suggestion",
                    tint = tokens.colors.textMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        val actions = listOfNotNull(
            suggestion.primaryAction,
            suggestion.secondaryAction,
            suggestion.tertiaryAction,
        )
        if (actions.isNotEmpty()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                suggestion.primaryAction?.let { primary ->
                    AdvisorPrimaryActionButton(
                        action = primary,
                        accentColor = tone.accent,
                        onClick = { onAction(primary) },
                    )
                }
                suggestion.secondaryAction?.let { secondary ->
                    AdvisorSecondaryActionButton(
                        action = secondary,
                        onClick = { onAction(secondary) },
                    )
                }
                suggestion.tertiaryAction?.let { tertiary ->
                    TextButton(
                        onClick = { onAction(tertiary) },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .height(36.dp)
                            .pointerHoverIcon(PointerIcon.Hand),
                    ) {
                        Icon(
                            imageVector = tertiary.icon(),
                            contentDescription = null,
                            tint = tokens.colors.textSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = tertiary.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = tokens.colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderComparisonStrip(
    preferredName: String,
    otherName: String,
    connectorLabel: String,
    accentColor: Color,
) {
    val tokens = MaterialTheme.nuvio
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(accentColor.copy(alpha = 0.14f))
                .border(
                    width = 1.dp,
                    color = accentColor.copy(alpha = 0.30f),
                    shape = RoundedCornerShape(8.dp),
                )
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Star,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = preferredName,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = tokens.colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = connectorLabel,
            style = MaterialTheme.typography.labelMedium,
            color = tokens.colors.textMuted,
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(tokens.colors.surface.copy(alpha = 0.7f))
                .border(
                    width = 1.dp,
                    color = tokens.colors.borderSubtle.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(8.dp),
                )
                .padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
            Text(
                text = otherName,
                style = MaterialTheme.typography.labelMedium,
                color = tokens.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AdvisorPrimaryActionButton(
    action: AdvisorAction,
    accentColor: Color,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = accentColor.copy(alpha = 0.20f),
            contentColor = accentColor,
        ),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.42f)),
        modifier = Modifier
            .height(36.dp)
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(
            imageVector = action.icon(),
            contentDescription = null,
            modifier = Modifier.size(15.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = action.label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun AdvisorSecondaryActionButton(
    action: AdvisorAction,
    onClick: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val isDestructive = action is AdvisorAction.RemoveAddon
    val contentColor = if (isDestructive) CoralTone.accent else tokens.colors.textSecondary
    val borderColor = if (isDestructive) {
        CoralTone.accent.copy(alpha = 0.35f)
    } else {
        tokens.colors.borderDefault.copy(alpha = 0.65f)
    }
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = contentColor),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .height(36.dp)
            .pointerHoverIcon(PointerIcon.Hand),
    ) {
        Icon(
            imageVector = action.icon(),
            contentDescription = null,
            modifier = Modifier.size(15.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = action.label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun AdvisorPillBadge(
    text: String,
    backgroundColor: Color,
    contentColor: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(backgroundColor)
            .padding(horizontal = 9.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
        )
    }
}

private fun AddonAdvisorSuggestion.tonePalette(): AdvisorTonePalette =
    when (category) {
        AdvisorCategory.Redundancy -> AmberTone
        AdvisorCategory.Order -> CyanTone
        AdvisorCategory.Duplicate -> CoralTone
        AdvisorCategory.Search -> CyanTone
        AdvisorCategory.Performance -> VioletTone
        AdvisorCategory.Coverage -> when (severity) {
            AdvisorSeverity.ActionRequired -> CoralTone
            AdvisorSeverity.Recommended -> AmberTone
            else -> VioletTone
        }
    }

private fun AddonAdvisorSuggestion.categoryIcon(): ImageVector =
    when (category) {
        AdvisorCategory.Redundancy -> Icons.Rounded.Bolt
        AdvisorCategory.Order -> Icons.Rounded.SwapVert
        AdvisorCategory.Duplicate -> Icons.Rounded.PriorityHigh
        AdvisorCategory.Search -> Icons.Rounded.Search
        AdvisorCategory.Performance -> Icons.Rounded.Speed
        AdvisorCategory.Coverage -> Icons.Rounded.Info
    }

private fun AdvisorAction.icon(): ImageVector =
    when (this) {
        is AdvisorAction.DisableAddon -> Icons.Rounded.VisibilityOff
        is AdvisorAction.RemoveAddon -> Icons.Rounded.DeleteOutline
        is AdvisorAction.MoveAddonAbove -> Icons.Rounded.ArrowUpward
        is AdvisorAction.MoveAddonBelow -> Icons.Rounded.ArrowDownward
        is AdvisorAction.OpenMarketplace -> Icons.Rounded.TravelExplore
    }
