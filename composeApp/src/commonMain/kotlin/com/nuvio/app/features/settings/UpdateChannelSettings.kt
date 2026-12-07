package com.nuvio.app.features.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.updater.AppUpdaterPlatform
import com.nuvio.app.features.updater.DesktopUpdaterExtras
import com.nuvio.app.features.updater.DesktopUpdaterExtrasRegistry
import com.nuvio.app.features.updater.GitHubRepoValidationResult
import com.nuvio.app.features.updater.UpdateChannel
import com.nuvio.app.features.updater.UpdatePreferences
import com.nuvio.app.features.updater.validateGitHubRepoInput
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun UpdateChannelSettingsRow(isTablet: Boolean) {
    // Ensure platform updater singleton is initialized before querying desktop extras.
    val updaterSupported = AppUpdaterPlatform.isSupported
    val desktopExtras = DesktopUpdaterExtrasRegistry.current

    if (desktopExtras != null && updaterSupported) {
        DesktopUpdaterSettingsRows(
            isTablet = isTablet,
            extras = desktopExtras,
        )
        if (!AppUpdaterPlatform.hasSingleUpdateChannel) {
            SettingsGroupDivider(isTablet = isTablet)
        }
    }

    if (AppUpdaterPlatform.hasSingleUpdateChannel) return

    val channel by UpdatePreferences.shared.channel.collectAsState()
    var showDialog by rememberSaveable { mutableStateOf(false) }
    val tokens = MaterialTheme.nuvio
    SettingsNavigationRow(
        title = stringResource(Res.string.updates_channel_title),
        description = stringResource(Res.string.updates_channel_description),
        icon = Icons.Rounded.SystemUpdate,
        isTablet = isTablet,
        trailingContent = {
            Text(
                text = updateChannelLabel(channel),
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.textSecondary,
            )
        },
        onClick = { showDialog = true },
    )
    if (showDialog) {
        DialogSurface(
            onDismissRequest = { showDialog = false },
            title = stringResource(Res.string.updates_channel_title),
        ) {
            Column(
                modifier = Modifier.selectableGroup().verticalScroll(rememberScrollState()),
            ) {
                UpdateChannel.entries.filter { it != UpdateChannel.ALL_RELEASES }.forEach { option ->
                    Row(
                        modifier = Modifier.fillMaxWidth().selectable(
                            selected = option == channel,
                            role = Role.RadioButton,
                            onClick = {
                                UpdatePreferences.shared.setChannel(option)
                                showDialog = false
                            },
                        ).padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(tokens.spacing.controlGap),
                    ) {
                        RadioButton(selected = option == channel, onClick = null)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = updateChannelLabel(option),
                                style = MaterialTheme.typography.bodyLarge,
                                color = tokens.colors.textPrimary,
                            )
                            Text(
                                text = stringResource(
                                    when (option) {
                                        UpdateChannel.STABLE -> Res.string.updates_channel_stable_description
                                        UpdateChannel.BETA -> Res.string.updates_channel_beta_description
                                        UpdateChannel.ALL_RELEASES -> Res.string.updates_channel_all_releases_description
                                    },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.colors.textSecondary,
                            )
                        }
                    }
                }
            }
            DialogButtons {
                DialogButton(
                    text = stringResource(Res.string.action_cancel),
                    onClick = { showDialog = false },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DesktopUpdaterSettingsRows(
    isTablet: Boolean,
    extras: DesktopUpdaterExtras,
) {
    val tokens = MaterialTheme.nuvio
    val customRepo by UpdatePreferences.shared.customReleaseRepo.collectAsState()
    val autoCheckEnabled by UpdatePreferences.shared.autoCheckEnabled.collectAsState()
    val defaultRepo = remember(extras) { extras.defaultRepoSlug }
    val installInfo = remember(extras) { extras.installInfo }
    val effectiveRepo = customRepo ?: defaultRepo
    var showRepoDialog by rememberSaveable { mutableStateOf(false) }

    SettingsNavigationRow(
        title = "Update Repository",
        description = "$effectiveRepo • ${installInfo.modeLabel}",
        icon = Icons.Rounded.CloudDownload,
        isTablet = isTablet,
        trailingContent = {
            Text(
                text = if (customRepo != null) "Custom" else "Default",
                style = MaterialTheme.typography.bodyMedium,
                color = if (customRepo != null) tokens.colors.accent else tokens.colors.textSecondary,
            )
        },
        onClick = { showRepoDialog = true },
    )

    SettingsGroupDivider(isTablet = isTablet)

    SettingsSwitchRow(
        title = "Check for updates on startup",
        description = "Automatically check GitHub Releases when Nuvio launches",
        checked = autoCheckEnabled,
        isTablet = isTablet,
        onCheckedChange = { enabled ->
            UpdatePreferences.shared.setAutoCheckEnabled(enabled)
        },
    )

    if (showRepoDialog) {
        var repoInput by rememberSaveable(showRepoDialog, customRepo) {
            mutableStateOf(customRepo.orEmpty())
        }
        val validation = remember(repoInput) { validateGitHubRepoInput(repoInput) }
        val canSave = validation !is GitHubRepoValidationResult.Invalid
        val canReset = customRepo != null || repoInput.isNotBlank()

        DialogSurface(
            onDismissRequest = { showRepoDialog = false },
            title = "GitHub Update Repository",
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Point Nuvio to any GitHub repository hosting desktop releases (owner/repo or GitHub URL). Leave blank to use the default repository.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textSecondary,
                )
                Text(
                    text = "Install mode: ${installInfo.modeLabel} — ${installInfo.assetHint}",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.textMuted,
                )
                OutlinedTextField(
                    value = repoInput,
                    onValueChange = { repoInput = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .onKeyEvent { event ->
                            event.key == Key.Spacebar &&
                                (event.type == KeyEventType.KeyDown || event.type == KeyEventType.KeyUp)
                        },
                    singleLine = true,
                    isError = validation is GitHubRepoValidationResult.Invalid,
                    label = { Text("GitHub repository (owner/repo)") },
                    placeholder = { Text(defaultRepo) },
                    supportingText = {
                        when (val result = validation) {
                            GitHubRepoValidationResult.Empty -> Text(
                                text = "Uses default: $defaultRepo",
                                color = tokens.colors.textMuted,
                            )
                            is GitHubRepoValidationResult.Valid -> Text(
                                text = "Will check github.com/${result.slug.fullName}/releases",
                                color = tokens.colors.accent,
                            )
                            is GitHubRepoValidationResult.Invalid -> Text(
                                text = result.message,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = tokens.colors.borderFocus.copy(alpha = tokens.opacity.strong),
                        unfocusedBorderColor = tokens.colors.borderDefault.copy(alpha = tokens.opacity.medium),
                        focusedContainerColor = tokens.colors.surface,
                        unfocusedContainerColor = tokens.colors.surface,
                        disabledContainerColor = tokens.colors.surface,
                    ),
                )
            }
            DialogButtons {
                if (canReset) {
                    DialogButton(
                        text = "Reset Default",
                        onClick = {
                            UpdatePreferences.shared.resetCustomReleaseRepo()
                            NuvioToastController.show("Update repository reset to $defaultRepo")
                            showRepoDialog = false
                        },
                    )
                }
                DialogButton(
                    text = stringResource(Res.string.action_cancel),
                    onClick = { showRepoDialog = false },
                )
                DialogButton(
                    text = "Save",
                    enabled = canSave,
                    style = DialogButtonStyle.Primary,
                    onClick = {
                        UpdatePreferences.shared.setCustomReleaseRepo(repoInput)
                            .onSuccess { slug ->
                                val message = if (slug == null || slug.fullName.equals(defaultRepo, ignoreCase = true)) {
                                    "Update repository set to default ($defaultRepo)"
                                } else {
                                    "Update repository set to ${slug.fullName}"
                                }
                                NuvioToastController.show(message)
                                showRepoDialog = false
                            }
                            .onFailure { err ->
                                NuvioToastController.show(err.message ?: "Invalid GitHub repository")
                            }
                    },
                )
            }
        }
    }
}

@Composable
private fun updateChannelLabel(channel: UpdateChannel): String = stringResource(
    when (channel) {
        UpdateChannel.STABLE -> Res.string.updates_channel_stable
        UpdateChannel.BETA -> Res.string.updates_channel_beta
        UpdateChannel.ALL_RELEASES -> Res.string.updates_channel_all_releases
    },
)
