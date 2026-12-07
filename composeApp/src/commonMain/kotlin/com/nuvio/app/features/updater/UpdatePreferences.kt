package com.nuvio.app.features.updater

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class UpdatePreferences(versionName: String = AppUpdaterPlatform.currentVersionName) {
    private val storedChannel = UpdateChannel.fromStoredValue(AppUpdaterPlatform.getUpdateChannel())
    private val singleChannel = AppUpdaterPlatform.hasSingleUpdateChannel
    private val defaultChannel = if (singleChannel) {
        UpdateChannel.ALL_RELEASES
    } else {
        storedChannel ?: UpdateChannel.defaultForVersion(versionName)
    }
    private val _channel = MutableStateFlow(defaultChannel)
    val channel = _channel.asStateFlow()

    private val _customReleaseRepo = MutableStateFlow(
        DesktopUpdaterExtrasRegistry.current?.getCustomReleaseRepo(),
    )
    val customReleaseRepo = _customReleaseRepo.asStateFlow()

    private val _autoCheckEnabled = MutableStateFlow(
        DesktopUpdaterExtrasRegistry.current?.getAutoCheckEnabled() ?: true,
    )
    val autoCheckEnabled = _autoCheckEnabled.asStateFlow()

    init {
        if (AppUpdaterPlatform.isSupported && (storedChannel == null || storedChannel != defaultChannel)) {
            AppUpdaterPlatform.setUpdateChannel(_channel.value.storedValue)
        }
    }

    fun setChannel(channel: UpdateChannel) {
        val selectedChannel = if (singleChannel) UpdateChannel.ALL_RELEASES else channel
        if (_channel.value == selectedChannel) return
        AppUpdaterPlatform.setUpdateChannel(selectedChannel.storedValue)
        AppUpdaterPlatform.setIgnoredTag(null)
        _channel.value = selectedChannel
    }

    fun setCustomReleaseRepo(rawInput: String?): Result<GitHubRepoSlug?> {
        val extras = DesktopUpdaterExtrasRegistry.current
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            if (_customReleaseRepo.value != null) {
                extras?.setCustomReleaseRepo(null)
                AppUpdaterPlatform.setIgnoredTag(null)
                _customReleaseRepo.value = null
            }
            return Result.success(null)
        }

        val slug = parseGitHubRepoSlug(trimmed)
            ?: return Result.failure(
                IllegalArgumentException("Enter a valid GitHub repository in owner/repo format."),
            )
        val defaultSlug = extras?.defaultRepoSlug
        val storedValue = if (defaultSlug != null && slug.fullName.equals(defaultSlug, ignoreCase = true)) {
            null
        } else {
            slug.fullName
        }
        if (_customReleaseRepo.value != storedValue) {
            extras?.setCustomReleaseRepo(storedValue)
            AppUpdaterPlatform.setIgnoredTag(null)
            _customReleaseRepo.value = storedValue
        }
        return Result.success(slug)
    }

    fun resetCustomReleaseRepo() {
        setCustomReleaseRepo(null)
    }

    fun setAutoCheckEnabled(enabled: Boolean) {
        if (_autoCheckEnabled.value == enabled) return
        DesktopUpdaterExtrasRegistry.current?.setAutoCheckEnabled(enabled)
        _autoCheckEnabled.value = enabled
    }

    fun effectiveReleaseRepoSlug(): String {
        val extras = DesktopUpdaterExtrasRegistry.current
        return _customReleaseRepo.value
            ?: extras?.defaultRepoSlug
            ?: "${AppUpdaterPlatform.releaseSource.owner}/${AppUpdaterPlatform.releaseSource.repo}"
    }

    fun defaultReleaseRepoSlug(): String =
        DesktopUpdaterExtrasRegistry.current?.defaultRepoSlug
            ?: "${AppUpdaterPlatform.releaseSource.owner}/${AppUpdaterPlatform.releaseSource.repo}"

    companion object {
        val shared by lazy { UpdatePreferences() }
    }
}
