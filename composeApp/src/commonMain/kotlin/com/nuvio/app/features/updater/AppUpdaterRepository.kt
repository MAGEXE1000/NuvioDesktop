package com.nuvio.app.features.updater

import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.updates_github_api_error
import org.jetbrains.compose.resources.getString

@Serializable
internal data class GitHubReleaseDto(
    @SerialName("tag_name") val tagName: String? = null,
    val name: String? = null,
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("html_url") val htmlUrl: String? = null,
    val assets: List<GitHubAssetDto> = emptyList(),
)

@Serializable
internal data class GitHubAssetDto(
    val name: String,
    @SerialName("browser_download_url") val browserDownloadUrl: String,
    val size: Long? = null,
    @SerialName("content_type") val contentType: String? = null,
)

internal class NoChannelReleaseException : IllegalStateException()

internal data class AppUpdateAssetCandidate(
    val name: String,
    val downloadUrl: String,
    val size: Long? = null,
    val contentType: String? = null,
)

internal fun selectBestUpdateAsset(
    assets: List<AppUpdateAssetCandidate>,
    selector: AppUpdateAssetSelector,
): AppUpdateAssetCandidate? {
    val updateAssets = assets.filter { asset ->
        val matchesType = selector.fileExtensions.any { extension -> asset.name.endsWith(extension, ignoreCase = true) } ||
            selector.contentTypes.any { it.equals(asset.contentType, ignoreCase = true) }
        if (!matchesType) return@filter false
        if (selector.excludedNameFragments.any { fragment -> asset.name.contains(fragment, ignoreCase = true) }) {
            return@filter false
        }
        if (selector.requiredNameFragments.isNotEmpty() &&
            selector.requiredNameFragments.none { fragment -> asset.name.contains(fragment, ignoreCase = true) }
        ) {
            return@filter false
        }
        true
    }
    if (updateAssets.isEmpty()) return null
    if (updateAssets.size == 1) return updateAssets.first()

    fun extensionRank(asset: AppUpdateAssetCandidate): Int {
        val index = selector.fileExtensions.indexOfFirst { ext -> asset.name.endsWith(ext, ignoreCase = true) }
        return if (index >= 0) index else selector.fileExtensions.size
    }

    val preferredMatches = updateAssets.filter { asset ->
        selector.preferredNameFragments.any { fragment -> asset.name.contains(fragment, ignoreCase = true) }
    }
    if (preferredMatches.isNotEmpty()) {
        return preferredMatches.reduce { best, candidate ->
            if (isBetterPreferredCandidate(candidate, best, selector.preferredNameFragments, ::extensionRank)) {
                candidate
            } else {
                best
            }
        }
    }

    val fallbackMatches = updateAssets.filter { asset ->
        selector.fallbackNameFragments.any { fragment -> asset.name.contains(fragment, ignoreCase = true) }
    }
    if (fallbackMatches.isNotEmpty()) {
        return fallbackMatches.minBy(::extensionRank)
    }

    return updateAssets.minBy(::extensionRank)
}

private fun isBetterPreferredCandidate(
    candidate: AppUpdateAssetCandidate,
    currentBest: AppUpdateAssetCandidate,
    preferredNameFragments: List<String>,
    extensionRank: (AppUpdateAssetCandidate) -> Int,
): Boolean {
    for (fragment in preferredNameFragments) {
        val candidateMatches = candidate.name.contains(fragment, ignoreCase = true)
        val bestMatches = currentBest.name.contains(fragment, ignoreCase = true)
        if (candidateMatches != bestMatches) {
            return candidateMatches
        }
    }
    return extensionRank(candidate) < extensionRank(currentBest)
}

private val aggregateChecksumNames = listOf(
    "SHA256SUMS.txt",
    "SHA256SUMS",
    "sha256sums.txt",
    "checksums.txt",
    "checksums-sha256.txt",
    "sha256.txt",
)

internal fun selectChecksumAsset(
    assets: List<AppUpdateAssetCandidate>,
    selectedAsset: AppUpdateAssetCandidate,
): AppUpdateAssetCandidate? {
    val perAssetNames = listOf(
        "${selectedAsset.name}.sha256",
        "${selectedAsset.name}.sha256sum",
        "${selectedAsset.name}.sha256.txt",
    )
    for (name in perAssetNames) {
        assets.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return it }
    }
    for (name in aggregateChecksumNames) {
        assets.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return it }
    }
    return null
}

internal object AppUpdaterRepository {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun getLatestChannelUpdate(channel: UpdateChannel): Result<AppUpdate> = runCatching {
        val source = AppUpdaterPlatform.releaseSource
        val response = httpRequestRaw(
            method = "GET",
            url = buildGitHubReleasesApiUrl(source, channel),
            headers = mapOf(
                "Accept" to "application/vnd.github+json",
                "User-Agent" to source.userAgent,
            ),
            body = "",
        )
        currentCoroutineContext().ensureActive()
        if (response.status == 404) {
            if (channel == UpdateChannel.STABLE) {
                throw NoChannelReleaseException()
            }
            error("GitHub repository ${source.owner}/${source.repo} was not found (HTTP 404).")
        }
        if (response.status == 403 || response.status == 429) {
            error("GitHub API rate limit reached (HTTP ${response.status}). Please try again later.")
        }
        if (response.status !in 200..299) {
            error(getString(Res.string.updates_github_api_error, response.status))
        }
        selectUpdate(
            responseBody = response.body,
            channel = channel,
            supportedAbis = AppUpdaterPlatform.getSupportedAbis(),
            selector = AppUpdaterPlatform.assetSelector,
        )
            ?: throw NoChannelReleaseException()
    }

    internal fun releasePath(channel: UpdateChannel): String = when (channel) {
        UpdateChannel.STABLE -> "releases/latest"
        UpdateChannel.BETA -> "releases?per_page=100"
        UpdateChannel.ALL_RELEASES -> "releases?per_page=20"
    }

    internal fun selectUpdate(
        responseBody: String,
        channel: UpdateChannel,
        supportedAbis: List<String>,
        selector: AppUpdateAssetSelector = AppUpdateAssetSelector(
            fileExtensions = listOf(".apk"),
            contentTypes = listOf("application/vnd.android.package-archive"),
            preferredNameFragments = supportedAbis,
            fallbackNameFragments = listOf("universal", "all"),
        ),
    ): AppUpdate? {
        val releases = when (channel) {
            UpdateChannel.STABLE -> listOf(json.decodeFromString<GitHubReleaseDto>(responseBody))
            UpdateChannel.BETA, UpdateChannel.ALL_RELEASES ->
                json.decodeFromString<List<GitHubReleaseDto>>(responseBody)
        }
        val eligibleReleases = ReleaseSelector.eligibleReleases(releases, channel)
        val releasesToCheck = if (channel == UpdateChannel.ALL_RELEASES) {
            eligibleReleases.take(1)
        } else {
            eligibleReleases
        }
        val assetMatch = releasesToCheck.firstNotNullOfOrNull { release ->
            val candidates = release.assets.map { candidate ->
                AppUpdateAssetCandidate(
                    name = candidate.name,
                    downloadUrl = candidate.browserDownloadUrl,
                    size = candidate.size,
                    contentType = candidate.contentType,
                )
            }
            val asset = selectBestUpdateAsset(
                assets = candidates,
                selector = selector,
            ) ?: return@firstNotNullOfOrNull null
            val checksumAsset = selectChecksumAsset(
                assets = candidates,
                selectedAsset = asset,
            )
            val tag = resolveReleaseTag(release, channel) ?: return@firstNotNullOfOrNull null
            AppUpdate(
                tag = tag,
                title = release.name?.takeIf { it.isNotBlank() } ?: tag,
                notes = release.body.orEmpty(),
                releaseUrl = release.htmlUrl,
                assetName = asset.name,
                assetUrl = asset.downloadUrl,
                assetSizeBytes = asset.size,
                checksumUrl = checksumAsset?.downloadUrl,
                checksumAssetName = checksumAsset?.name,
            )
        }
        if (assetMatch != null || !selector.allowReleasePageFallback) {
            return assetMatch
        }

        return releasesToCheck.firstNotNullOfOrNull { release ->
            val releaseUrl = release.htmlUrl?.takeIf { it.isNotBlank() } ?: return@firstNotNullOfOrNull null
            val tag = resolveReleaseTag(release, channel) ?: return@firstNotNullOfOrNull null
            AppUpdate(
                tag = tag,
                title = release.name?.takeIf { it.isNotBlank() } ?: tag,
                notes = release.body.orEmpty(),
                releaseUrl = releaseUrl,
                assetName = "",
                assetUrl = "",
                assetSizeBytes = null,
                checksumUrl = null,
                checksumAssetName = null,
            )
        }
    }

    private fun resolveReleaseTag(release: GitHubReleaseDto, channel: UpdateChannel): String? =
        if (channel == UpdateChannel.ALL_RELEASES) {
            release.tagName?.takeIf(String::isNotBlank)
                ?: release.name?.takeIf(String::isNotBlank)
        } else {
            release.tagName?.takeIf { VersionUtils.parse(it) != null }
                ?: release.name.orEmpty()
        }
}
