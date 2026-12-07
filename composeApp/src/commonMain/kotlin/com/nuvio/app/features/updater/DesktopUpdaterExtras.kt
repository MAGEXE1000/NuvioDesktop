package com.nuvio.app.features.updater

import kotlin.concurrent.Volatile

data class GitHubRepoSlug(
    val owner: String,
    val repo: String,
) {
    val fullName: String
        get() = "$owner/$repo"

    val releasesPageUrl: String
        get() = "https://github.com/$owner/$repo/releases"
}

sealed interface GitHubRepoValidationResult {
    data object Empty : GitHubRepoValidationResult
    data class Valid(val slug: GitHubRepoSlug) : GitHubRepoValidationResult
    data class Invalid(val message: String) : GitHubRepoValidationResult
}

private val gitHubOwnerPattern = Regex("^[A-Za-z0-9](?:[A-Za-z0-9]|-(?=[A-Za-z0-9])){0,38}$")
private val gitHubRepoPattern = Regex("^[A-Za-z0-9._-]{1,100}$")

internal fun parseGitHubRepoSlug(raw: String?): GitHubRepoSlug? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null

    var normalized = trimmed
        .removePrefix("https://")
        .removePrefix("http://")
        .removePrefix("www.")

    if (normalized.startsWith("github.com/", ignoreCase = true)) {
        normalized = normalized.substring("github.com/".length)
    } else if (normalized.startsWith("api.github.com/repos/", ignoreCase = true)) {
        normalized = normalized.substring("api.github.com/repos/".length)
    }

    normalized = normalized
        .substringBefore('?')
        .substringBefore('#')
        .trim('/')

    val segments = normalized.split('/').filter { it.isNotEmpty() }
    if (segments.size < 2) return null

    // Allow full GitHub repository/releases URLs like github.com/owner/repo/releases(/latest|/tag/...)
    // while rejecting arbitrary extra path segments when entered as a plain slug.
    val enteredAsUrl = trimmed.contains("github.com/", ignoreCase = true)
    if (segments.size > 2) {
        val third = segments[2].lowercase()
        if (!enteredAsUrl || (third != "releases" && third != "tags")) {
            return null
        }
    }

    val owner = segments[0]
    val repo = segments[1].removeSuffix(".git")

    if (!gitHubOwnerPattern.matches(owner)) return null
    if (repo == "." || repo == ".." || !gitHubRepoPattern.matches(repo)) return null

    return GitHubRepoSlug(owner = owner, repo = repo)
}

internal fun validateGitHubRepoInput(raw: String): GitHubRepoValidationResult {
    if (raw.isBlank()) return GitHubRepoValidationResult.Empty
    val parsed = parseGitHubRepoSlug(raw)
        ?: return GitHubRepoValidationResult.Invalid(
            "Enter a valid GitHub repository in owner/repo format (for example: myuser/NuvioDesktop).",
        )
    return GitHubRepoValidationResult.Valid(parsed)
}

internal fun buildGitHubReleasesApiUrl(
    source: AppUpdateReleaseSource,
    channel: UpdateChannel,
): String = "https://api.github.com/repos/${source.owner}/${source.repo}/${AppUpdaterRepository.releasePath(channel)}"

internal fun buildGitHubReleasesPageUrl(source: AppUpdateReleaseSource): String =
    "https://github.com/${source.owner}/${source.repo}/releases"

internal data class DesktopUpdaterInstallInfo(
    val modeLabel: String,
    val assetHint: String,
    val isPortable: Boolean,
)

internal interface DesktopUpdaterExtras {
    val defaultRepoSlug: String
    val installInfo: DesktopUpdaterInstallInfo

    fun getCustomReleaseRepo(): String?
    fun setCustomReleaseRepo(repoSlug: String?)

    fun getAutoCheckEnabled(): Boolean
    fun setAutoCheckEnabled(enabled: Boolean)

    suspend fun downloadAndVerifyUpdateAsset(
        assetUrl: String,
        assetName: String,
        checksumUrl: String?,
        checksumAssetName: String?,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
        onVerifying: () -> Unit,
    ): Result<String>

    fun openExternalUrl(url: String): Boolean
}

internal object DesktopUpdaterExtrasRegistry {
    @Volatile
    var current: DesktopUpdaterExtras? = null
}
