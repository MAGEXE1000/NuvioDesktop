package com.nuvio.app.features.updater

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitHubRepoConfigTest {

    @Test
    fun parsesStandardOwnerRepoSlugAndGitHubUrls() {
        assertEquals(
            GitHubRepoSlug("myuser", "NuvioDesktop"),
            parseGitHubRepoSlug("myuser/NuvioDesktop"),
        )
        assertEquals(
            GitHubRepoSlug("my-org-1", "nuvio.desktop_fork"),
            parseGitHubRepoSlug("  https://github.com/my-org-1/nuvio.desktop_fork.git  "),
        )
        assertEquals(
            GitHubRepoSlug("myuser", "NuvioDesktop"),
            parseGitHubRepoSlug("https://github.com/myuser/NuvioDesktop/releases/latest"),
        )
        assertEquals(
            GitHubRepoSlug("myuser", "NuvioDesktop"),
            parseGitHubRepoSlug("github.com/myuser/NuvioDesktop/"),
        )
    }

    @Test
    fun rejectsMalformedGitHubRepositories() {
        listOf(
            "",
            "   ",
            "onlyowner",
            "-leadinghyphen/repo",
            "trailinghyphen-/repo",
            "double--hyphen/repo",
            "owner/..",
            "owner/.",
            "owner/repo with spaces",
            "owner/repo/extra",
            "https://github.com/owner/repo/issues/1",
        ).forEach { invalid ->
            assertNull(parseGitHubRepoSlug(invalid), "Expected '$invalid' to be rejected")
            if (invalid.isBlank()) {
                assertIs<GitHubRepoValidationResult.Empty>(validateGitHubRepoInput(invalid))
            } else {
                assertIs<GitHubRepoValidationResult.Invalid>(validateGitHubRepoInput(invalid))
            }
        }
    }

    @Test
    fun buildsGitHubApiAndReleasePageUrlsFromReleaseSource() {
        val source = AppUpdateReleaseSource(
            owner = "friend-dev",
            repo = "NuvioFork",
            userAgent = "NuvioDesktop",
        )
        assertEquals(
            "https://api.github.com/repos/friend-dev/NuvioFork/releases/latest",
            buildGitHubReleasesApiUrl(source, UpdateChannel.STABLE),
        )
        assertEquals(
            "https://api.github.com/repos/friend-dev/NuvioFork/releases?per_page=100",
            buildGitHubReleasesApiUrl(source, UpdateChannel.BETA),
        )
        assertEquals(
            "https://api.github.com/repos/friend-dev/NuvioFork/releases?per_page=20",
            buildGitHubReleasesApiUrl(source, UpdateChannel.ALL_RELEASES),
        )
        assertEquals(
            "https://github.com/friend-dev/NuvioFork/releases",
            buildGitHubReleasesPageUrl(source),
        )
    }

    @Test
    fun repositoryAttachesSha256SumsAssetAndSupportsReleasePageFallback() {
        val responseWithAssets = """[
            {
                "tag_name": "v1.1.43",
                "name": "Nuvio 1.1.43",
                "body": "Bug fixes",
                "html_url": "https://github.com/myuser/NuvioDesktop/releases/tag/v1.1.43",
                "assets": [
                    {"name": "Nuvio-Installer-1.1.43-x64.msi", "browser_download_url": "https://example.com/Nuvio-Installer-1.1.43-x64.msi", "size": 90000000},
                    {"name": "Nuvio-Portable-1.1.43-x64.zip", "browser_download_url": "https://example.com/Nuvio-Portable-1.1.43-x64.zip", "size": 95000000},
                    {"name": "SHA256SUMS.txt", "browser_download_url": "https://example.com/SHA256SUMS.txt", "size": 256}
                ]
            }
        ]"""

        val portableUpdate = AppUpdaterRepository.selectUpdate(
            responseBody = responseWithAssets,
            channel = UpdateChannel.ALL_RELEASES,
            supportedAbis = emptyList(),
            selector = AppUpdateAssetSelector(
                fileExtensions = listOf(".zip"),
                preferredNameFragments = listOf("x64", "portable"),
                requiredNameFragments = listOf("portable"),
                allowReleasePageFallback = true,
            ),
        )
        assertEquals("v1.1.43", portableUpdate?.tag)
        assertEquals("Nuvio-Portable-1.1.43-x64.zip", portableUpdate?.assetName)
        assertEquals("https://example.com/SHA256SUMS.txt", portableUpdate?.checksumUrl)
        assertEquals("SHA256SUMS.txt", portableUpdate?.checksumAssetName)
        assertTrue(portableUpdate?.hasDirectAsset == true)

        val macOnlyResponse = """[
            {
                "tag_name": "v1.1.44",
                "name": "Nuvio 1.1.44",
                "body": "macOS release only",
                "html_url": "https://github.com/myuser/NuvioDesktop/releases/tag/v1.1.44",
                "assets": [
                    {"name": "Nuvio-macOS-arm64-1.1.44.dmg", "browser_download_url": "https://example.com/Nuvio.dmg"}
                ]
            }
        ]"""

        val fallbackUpdate = AppUpdaterRepository.selectUpdate(
            responseBody = macOnlyResponse,
            channel = UpdateChannel.ALL_RELEASES,
            supportedAbis = emptyList(),
            selector = AppUpdateAssetSelector(
                fileExtensions = listOf(".msi"),
                allowReleasePageFallback = true,
            ),
        )
        assertEquals("v1.1.44", fallbackUpdate?.tag)
        assertEquals("https://github.com/myuser/NuvioDesktop/releases/tag/v1.1.44", fallbackUpdate?.releaseUrl)
        assertFalse(fallbackUpdate?.hasDirectAsset == true)
    }

    @Test
    fun legacyDesktopComparisonRespectsSemverAndPrereleasePrecedence() {
        assertTrue(VersionUtils.isRemoteNewerLegacy("v1.1.43", "1.1.42"))
        assertTrue(VersionUtils.isRemoteNewerLegacy("1.1.42", "1.1.42-beta.1"))
        assertTrue(VersionUtils.isRemoteNewerLegacy("0.1.42", "0.1.42-alpha"))
        assertTrue(VersionUtils.isRemoteNewerLegacy("1.1.42-beta.10", "1.1.42-beta.9"))
        assertTrue(VersionUtils.isRemoteNewerLegacy("1.1.42-rc.1", "1.1.42-beta.9"))
        assertTrue(VersionUtils.isRemoteNewerLegacy("1.1.42", "0.1.42-alpha"))
        assertFalse(VersionUtils.isRemoteNewerLegacy("1.1.42-beta.1", "1.1.42"))
        assertFalse(VersionUtils.isRemoteNewerLegacy("v1.1.42", "1.1.42"))
        assertFalse(VersionUtils.isRemoteNewerLegacy("1.1.41", "1.1.42"))
    }
}
