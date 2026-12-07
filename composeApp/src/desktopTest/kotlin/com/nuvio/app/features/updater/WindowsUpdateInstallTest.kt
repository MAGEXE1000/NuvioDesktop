package com.nuvio.app.features.updater

import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsUpdateInstallTest {

    private val mixedReleaseAssets = listOf(
        asset("Nuvio-Linux-x86_64-1.1.43.AppImage"),
        asset("Nuvio-macOS-arm64-1.1.43.dmg"),
        asset("Nuvio-Source-1.1.43.zip"),
        asset("Nuvio-Windows-arm64-1.1.43.msi"),
        asset("Nuvio-Portable-1.1.43-arm64.zip"),
        asset("Nuvio-1.1.43-x64.exe"),
        asset("Nuvio-Installer-1.1.43-x64.msi"),
        asset("Nuvio-Windows-1.1.43-x64.zip"),
        asset("Nuvio-Portable-1.1.43-x64.zip"),
        asset("SHA256SUMS.txt"),
    )

    // --- 1. Custom owner/repo validation & GitHub API URL construction ---

    @Test
    fun `validates and normalizes custom github repository formats`() {
        val slugResult = validateGitHubRepoInput("myuser/NuvioDesktop")
        assertIs<GitHubRepoValidationResult.Valid>(slugResult)
        assertEquals("myuser/NuvioDesktop", slugResult.slug.fullName)

        val urlResult = validateGitHubRepoInput("https://github.com/my-team/NuvioDesktop.git")
        assertIs<GitHubRepoValidationResult.Valid>(urlResult)
        assertEquals("my-team/NuvioDesktop", urlResult.slug.fullName)

        assertIs<GitHubRepoValidationResult.Empty>(validateGitHubRepoInput("   "))
        assertIs<GitHubRepoValidationResult.Invalid>(validateGitHubRepoInput("not-a-repo"))
        assertIs<GitHubRepoValidationResult.Invalid>(validateGitHubRepoInput("-bad/repo"))
        assertIs<GitHubRepoValidationResult.Invalid>(validateGitHubRepoInput("owner/repo/extra"))
    }

    @Test
    fun `resolves default desktop repo with system property, env, sidecar, and fallback precedence`() {
        assertEquals(
            GitHubRepoSlug("sysuser", "SysRepo"),
            resolveDesktopDefaultRepoSlug(
                systemProperty = "sysuser/SysRepo",
                envVar = "envuser/EnvRepo",
                sidecarFileContent = "fileuser/FileRepo",
            ),
        )
        assertEquals(
            GitHubRepoSlug("envuser", "EnvRepo"),
            resolveDesktopDefaultRepoSlug(
                systemProperty = "invalid",
                envVar = "https://github.com/envuser/EnvRepo",
                sidecarFileContent = "fileuser/FileRepo",
            ),
        )
        assertEquals(
            GitHubRepoSlug("fileuser", "FileRepo"),
            resolveDesktopDefaultRepoSlug(
                systemProperty = null,
                envVar = null,
                sidecarFileContent = "# Fork release repo\nfileuser/FileRepo\n",
            ),
        )
        assertEquals("MAGEXE1000", DEFAULT_DESKTOP_UPDATE_OWNER)
        assertEquals("NuvioDesktop", DEFAULT_DESKTOP_UPDATE_REPO)
        assertEquals("MAGEXE1000/NuvioDesktop", DEFAULT_DESKTOP_UPDATE_SLUG)
        assertEquals(
            GitHubRepoSlug("MAGEXE1000", "NuvioDesktop"),
            resolveDesktopDefaultRepoSlug(
                systemProperty = null,
                envVar = null,
                sidecarFileContent = null,
            ),
        )
    }

    @Test
    fun `builds github api url using MAGEXE1000 default and custom override when configured`() {
        val defaultSlug = resolveDesktopDefaultRepoSlug(
            systemProperty = null,
            envVar = null,
            sidecarFileContent = null,
        )
        val customSource = resolveEffectiveDesktopReleaseSource("friend/NuvioCustom", defaultSlug)
        assertEquals(
            "https://api.github.com/repos/friend/NuvioCustom/releases?per_page=20",
            buildGitHubReleasesApiUrl(customSource, UpdateChannel.ALL_RELEASES),
        )

        val fallbackSource = resolveEffectiveDesktopReleaseSource(null, defaultSlug)
        assertEquals(
            "https://api.github.com/repos/MAGEXE1000/NuvioDesktop/releases?per_page=20",
            buildGitHubReleasesApiUrl(fallbackSource, UpdateChannel.ALL_RELEASES),
        )
    }

    // --- 2. Windows Install Mode Detection (MSI vs Portable) ---

    @Test
    fun `detects portable mode for writable user directory outside program files`() {
        val mode = resolveWindowsInstallMode(
            appDir = """C:\Users\Friend\Desktop\Nuvio""",
            hasPortableMarker = false,
            hasMsiMarker = false,
            isUnderProgramFiles = false,
            matchesMsiInstallLocation = false,
            isAppDirWritable = true,
        )
        assertEquals(WindowsInstallMode.PORTABLE, mode)
    }

    @Test
    fun `detects msi mode for program files or registered msi install location`() {
        assertTrue(
            isPathUnderProgramFiles(
                path = """C:\Program Files\Nuvio""",
                programFilesEnv = """C:\Program Files""",
                programFilesX86Env = """C:\Program Files (x86)""",
                programW6432Env = """C:\Program Files""",
            ),
        )
        assertFalse(
            isPathUnderProgramFiles(
                path = """C:\Users\Friend\Desktop\Nuvio""",
                programFilesEnv = """C:\Program Files""",
                programFilesX86Env = """C:\Program Files (x86)""",
                programW6432Env = """C:\Program Files""",
            ),
        )

        assertEquals(
            WindowsInstallMode.MSI,
            resolveWindowsInstallMode(
                appDir = """C:\Program Files\Nuvio""",
                hasPortableMarker = false,
                hasMsiMarker = false,
                isUnderProgramFiles = true,
                matchesMsiInstallLocation = false,
                isAppDirWritable = true,
            ),
        )
        assertEquals(
            WindowsInstallMode.MSI,
            resolveWindowsInstallMode(
                appDir = """D:\Apps\Nuvio""",
                hasPortableMarker = false,
                hasMsiMarker = false,
                isUnderProgramFiles = false,
                matchesMsiInstallLocation = true,
                isAppDirWritable = true,
            ),
        )
        assertEquals(
            WindowsInstallMode.MSI,
            resolveWindowsInstallMode(
                appDir = null,
                hasPortableMarker = false,
                hasMsiMarker = false,
                isUnderProgramFiles = false,
                matchesMsiInstallLocation = false,
                isAppDirWritable = false,
            ),
        )
    }

    @Test
    fun `portable marker and env override take priority over heuristics`() {
        assertEquals(
            WindowsInstallMode.PORTABLE,
            resolveWindowsInstallMode(
                appDir = """C:\Program Files\Nuvio""",
                hasPortableMarker = true,
                hasMsiMarker = false,
                isUnderProgramFiles = true,
                matchesMsiInstallLocation = true,
                isAppDirWritable = false,
            ),
        )
        assertEquals(
            WindowsInstallMode.MSI,
            resolveWindowsInstallMode(
                appDir = """C:\Users\Friend\Desktop\Nuvio""",
                hasPortableMarker = true,
                hasMsiMarker = false,
                isUnderProgramFiles = false,
                matchesMsiInstallLocation = false,
                isAppDirWritable = true,
                envOverride = "msi",
            ),
        )
    }

    @Test
    fun `parses windows uninstall registry install locations`() {
        val sampleRegOutput = """
            HKEY_LOCAL_MACHINE\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\{395990EE-9B8A-3548-922C-E7A23A495B8D}
                InstallLocation    REG_SZ    C:\Program Files\Nuvio\

            HKEY_LOCAL_MACHINE\SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\{OTHER-GUID}
                InstallLocation    REG_SZ    D:\Apps\Custom Nuvio\
        """.trimIndent()

        val locations = parseRegUninstallInstallLocations(sampleRegOutput)
        assertEquals(2, locations.size)
        assertEquals(
            normalizeWindowsPathForCompare("""C:\Program Files\Nuvio"""),
            normalizeWindowsPathForCompare(locations[0]),
        )
        assertEquals(
            normalizeWindowsPathForCompare("""D:\Apps\Custom Nuvio"""),
            normalizeWindowsPathForCompare(locations[1]),
        )
    }

    @Test
    fun `resolves running windows app directory from jpackage path, launcher command, or resources dir`() {
        assertEquals(
            File("""C:\Users\Friend\Nuvio""").absolutePath,
            resolveWindowsAppDirectory(
                jpackageAppPath = """C:\Users\Friend\Nuvio\Nuvio.exe""",
                processCommand = """C:\Program Files\Java\bin\java.exe""",
                resourcesDir = null,
            ),
        )
        assertEquals(
            File("""C:\Users\Friend\Nuvio""").absolutePath,
            resolveWindowsAppDirectory(
                jpackageAppPath = null,
                processCommand = """C:\Users\Friend\Nuvio\NuvioApp.exe""",
                resourcesDir = null,
            ),
        )
        assertNull(
            resolveWindowsAppDirectory(
                jpackageAppPath = null,
                processCommand = """C:\Program Files\Eclipse Adoptium\jdk-21\bin\java.exe""",
                resourcesDir = null,
            ),
        )
        assertEquals(
            File("""C:\Users\Friend\Nuvio""").absolutePath,
            resolveWindowsAppDirectory(
                jpackageAppPath = null,
                processCommand = """C:\Program Files\Eclipse Adoptium\jdk-21\bin\java.exe""",
                resourcesDir = """C:\Users\Friend\Nuvio\app\resources""",
            ),
        )
    }

    // --- 3. Asset Selection for Windows MSI vs Portable ZIP & Fallback ---

    @Test
    fun `msi mode selects x64 msi over exe, arm64 msi, and portable zip`() {
        val selector = windowsAssetSelector(
            mode = WindowsInstallMode.MSI,
            archFragments = listOf("x64", "x86_64", "amd64"),
            excludedArchFragments = windowsExcludedArchitectureFragments("amd64"),
        )
        val selected = selectBestUpdateAsset(mixedReleaseAssets, selector)
        assertEquals("Nuvio-Installer-1.1.43-x64.msi", selected?.name)
    }

    @Test
    fun `portable mode selects portable x64 zip over generic windows zip, arm64 zip, source zip, and msi`() {
        val selector = windowsAssetSelector(
            mode = WindowsInstallMode.PORTABLE,
            archFragments = listOf("x64", "x86_64", "amd64"),
            excludedArchFragments = windowsExcludedArchitectureFragments("amd64"),
        )
        val selected = selectBestUpdateAsset(mixedReleaseAssets, selector)
        assertEquals("Nuvio-Portable-1.1.43-x64.zip", selected?.name)
    }

    @Test
    fun `portable mode falls back to github release page when release only contains msi`() {
        val msiOnlyReleaseJson = """[
            {
                "tag_name": "v1.1.43",
                "name": "Nuvio 1.1.43",
                "body": "MSI only release",
                "html_url": "https://github.com/NuvioMedia/NuvioDesktop/releases/tag/v1.1.43",
                "assets": [
                    {"name": "Nuvio-Windows-x64-1.1.43.msi", "browser_download_url": "https://example.test/Nuvio.msi"}
                ]
            }
        ]"""
        val portableSelector = windowsAssetSelector(
            mode = WindowsInstallMode.PORTABLE,
            archFragments = listOf("x64", "x86_64", "amd64"),
            excludedArchFragments = windowsExcludedArchitectureFragments("amd64"),
        )

        val update = AppUpdaterRepository.selectUpdate(
            responseBody = msiOnlyReleaseJson,
            channel = UpdateChannel.ALL_RELEASES,
            supportedAbis = emptyList(),
            selector = portableSelector,
        )
        assertNotNull(update)
        assertEquals("v1.1.43", update.tag)
        assertFalse(update.hasDirectAsset)
        assertEquals("https://github.com/NuvioMedia/NuvioDesktop/releases/tag/v1.1.43", update.releaseUrl)
    }

    @Test
    fun `windows installer command uses msiexec for msi and direct executable for exe`() {
        val msi = File("""C:\Users\Friend\AppData\Roaming\Nuvio\updates\Nuvio-Installer-1.1.43-x64.msi""")
        assertEquals(listOf("msiexec.exe", "/i", msi.absolutePath), windowsInstallerCommand(msi))

        val exe = File("""C:\Users\Friend\AppData\Roaming\Nuvio\updates\Nuvio-Setup.exe""")
        assertEquals(listOf(exe.absolutePath), windowsInstallerCommand(exe))
    }

    // --- 4. SHA-256 Verification Helper ---

    @Test
    fun `parses sha256 checksums across standard formats and verifies downloaded file`() {
        val tempDir = Files.createTempDirectory("nuvio-sha256-test").toFile()
        try {
            val payloadFile = File(tempDir, "Nuvio-Portable-1.1.43-x64.zip")
            payloadFile.writeBytes("nuvio-update-payload-v1.1.43".toByteArray(StandardCharsets.UTF_8))
            val expectedHash = computeFileSha256Hex(payloadFile)
            assertEquals(64, expectedHash.length)

            val gnuManifest = "\uFEFF# Release checksums\n" +
                "${"a".repeat(64)}  Nuvio-Installer-1.1.43-x64.msi\n" +
                "${expectedHash.uppercase()} *releases/Nuvio-Portable-1.1.43-x64.zip\n"
            val verified = verifyFileSha256(payloadFile, gnuManifest, "Nuvio-Portable-1.1.43-x64.zip")
            assertIs<Sha256VerificationResult.Verified>(verified)
            assertEquals(expectedHash, verified.sha256)

            val bsdManifest = "SHA256 (Nuvio-Portable-1.1.43-x64.zip) = $expectedHash"
            assertEquals(expectedHash, parseSha256ForAsset(bsdManifest, "Nuvio-Portable-1.1.43-x64.zip"))

            val bareHash = expectedHash
            assertNull(parseSha256ForAsset(bareHash, "Nuvio-Portable-1.1.43-x64.zip", allowBareHash = false))
            assertEquals(expectedHash, parseSha256ForAsset(bareHash, "Nuvio-Portable-1.1.43-x64.zip", allowBareHash = true))

            val wrongManifest = "${"0".repeat(64)}  Nuvio-Portable-1.1.43-x64.zip\n"
            val mismatch = verifyFileSha256(payloadFile, wrongManifest, "Nuvio-Portable-1.1.43-x64.zip")
            assertIs<Sha256VerificationResult.Mismatch>(mismatch)
            assertEquals("0".repeat(64), mismatch.expected)
            assertEquals(expectedHash, mismatch.actual)

            val otherOnlyManifest = "${"b".repeat(64)}  Nuvio-Linux-x86_64.AppImage\n"
            assertIs<Sha256VerificationResult.MissingEntry>(
                verifyFileSha256(payloadFile, otherOnlyManifest, "Nuvio-Portable-1.1.43-x64.zip"),
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // --- 5. Portable ZIP Extraction & PowerShell Self-Updater Script Generation ---

    @Test
    fun `extracts nested portable zip, locates payload root, and writes utf8-bom powershell updater`() {
        val tempRoot = Files.createTempDirectory("nuvio-portable-update-test").toFile()
        try {
            val zipFile = File(tempRoot, "Nuvio-Portable-1.1.43-x64.zip")
            createZip(
                zipFile,
                mapOf(
                    "Nuvio/Nuvio.exe" to "exe-bytes",
                    "Nuvio/app/Nuvio.cfg" to "[Application]\napp.name=Nuvio\n",
                    "Nuvio/runtime/release" to "JAVA_VERSION=21",
                ),
            )
            val portableDir = File(tempRoot, "O'Brien's Portable Nuvio").apply { mkdirs() }
            val updatesDir = File(tempRoot, "updates").apply { mkdirs() }

            val prepared = prepareWindowsPortableUpdate(
                zipFile = zipFile,
                portableAppDir = portableDir,
                updatesDir = updatesDir,
                waitPids = listOf(4242L, 4200L),
            )

            assertTrue(File(prepared.payloadDir, "Nuvio.exe").isFile)
            assertTrue(File(prepared.payloadDir, "app/Nuvio.cfg").isFile)
            assertTrue(prepared.scriptFile.isFile)
            assertEquals(PORTABLE_UPDATE_SCRIPT_NAME, prepared.scriptFile.name)

            // Verify UTF-8 BOM for PowerShell 5.1 Unicode path safety.
            val rawBytes = prepared.scriptFile.readBytes()
            assertTrue(rawBytes.size >= 3)
            assertEquals(0xEF.toByte(), rawBytes[0])
            assertEquals(0xBB.toByte(), rawBytes[1])
            assertEquals(0xBF.toByte(), rawBytes[2])

            val scriptText = String(rawBytes, 3, rawBytes.size - 3, StandardCharsets.UTF_8)
            assertTrue(scriptText.contains("\$WaitPids = @(4242, 4200)"))
            assertTrue(scriptText.contains("O''Brien''s Portable Nuvio"))
            assertFalse(scriptText.contains("O'Brien"))
            assertTrue(scriptText.contains("robocopy.exe"))
            assertTrue(scriptText.contains("'/MIR'"))
            assertTrue(scriptText.contains("updater-repo.txt"))
            assertTrue(scriptText.contains("if (\$copyExit -ge 8)"))
            assertTrue(scriptText.contains("Start-Process -FilePath \$RelaunchExe -WorkingDirectory \$TargetDir"))
            assertFalse(scriptText.contains("&&"))
            assertFalse(scriptText.contains("||"))

            assertEquals("powershell.exe", prepared.command[0])
            assertTrue(prepared.command.contains("-ExecutionPolicy"))
            assertTrue(prepared.command.contains("Bypass"))
            assertTrue(prepared.command.contains("-File"))
            assertEquals(prepared.scriptFile.absolutePath, prepared.command.last())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun `blocks zip slip path traversal entries during portable extraction`() {
        val tempRoot = Files.createTempDirectory("nuvio-zipslip-test").toFile()
        try {
            val maliciousZip = File(tempRoot, "bad.zip")
            createZip(
                maliciousZip,
                mapOf("../../escaped.txt" to "pwned"),
            )
            val stagingDir = File(tempRoot, "staging")
            assertFailsWith<IllegalArgumentException> {
                extractZipSafely(maliciousZip, stagingDir)
            }
            assertFalse(File(tempRoot.parentFile, "escaped.txt").exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    // --- 6. Version Comparison (SemVer + Prerelease) ---

    @Test
    fun `selects msi, portable zip, and sha256sums cleanly from MAGEXE1000 NuvioDesktop alpha release`() {
        val releaseJson = """[
            {
                "tag_name": "v0.1.43-alpha",
                "name": "Nuvio Desktop v0.1.43-alpha",
                "body": "Performance and stability release",
                "prerelease": true,
                "html_url": "https://github.com/MAGEXE1000/NuvioDesktop/releases/tag/v0.1.43-alpha",
                "assets": [
                    {
                        "name": "Nuvio-Installer-0.1.43-alpha-x64.msi",
                        "browser_download_url": "https://github.com/MAGEXE1000/NuvioDesktop/releases/download/v0.1.43-alpha/Nuvio-Installer-0.1.43-alpha-x64.msi",
                        "size": 104857600
                    },
                    {
                        "name": "Nuvio-Portable-0.1.43-alpha-x64.zip",
                        "browser_download_url": "https://github.com/MAGEXE1000/NuvioDesktop/releases/download/v0.1.43-alpha/Nuvio-Portable-0.1.43-alpha-x64.zip",
                        "size": 110000000
                    },
                    {
                        "name": "SHA256SUMS.txt",
                        "browser_download_url": "https://github.com/MAGEXE1000/NuvioDesktop/releases/download/v0.1.43-alpha/SHA256SUMS.txt",
                        "size": 212
                    }
                ]
            }
        ]"""

        val arch = listOf("x64", "x86_64", "amd64")
        val excluded = windowsExcludedArchitectureFragments("amd64")

        val msiUpdate = AppUpdaterRepository.selectUpdate(
            responseBody = releaseJson,
            channel = UpdateChannel.ALL_RELEASES,
            supportedAbis = emptyList(),
            selector = windowsAssetSelector(WindowsInstallMode.MSI, arch, excluded),
        )
        assertNotNull(msiUpdate)
        assertEquals("v0.1.43-alpha", msiUpdate.tag)
        assertEquals("Nuvio-Installer-0.1.43-alpha-x64.msi", msiUpdate.assetName)
        assertEquals("SHA256SUMS.txt", msiUpdate.checksumAssetName)
        assertEquals(
            "https://github.com/MAGEXE1000/NuvioDesktop/releases/download/v0.1.43-alpha/SHA256SUMS.txt",
            msiUpdate.checksumUrl,
        )
        assertTrue(msiUpdate.hasDirectAsset)

        val portableUpdate = AppUpdaterRepository.selectUpdate(
            responseBody = releaseJson,
            channel = UpdateChannel.ALL_RELEASES,
            supportedAbis = emptyList(),
            selector = windowsAssetSelector(WindowsInstallMode.PORTABLE, arch, excluded),
        )
        assertNotNull(portableUpdate)
        assertEquals("v0.1.43-alpha", portableUpdate.tag)
        assertEquals("Nuvio-Portable-0.1.43-alpha-x64.zip", portableUpdate.assetName)
        assertEquals("SHA256SUMS.txt", portableUpdate.checksumAssetName)
        assertEquals(
            "https://github.com/MAGEXE1000/NuvioDesktop/releases/download/v0.1.43-alpha/SHA256SUMS.txt",
            portableUpdate.checksumUrl,
        )
        assertTrue(portableUpdate.hasDirectAsset)
    }

    @Test
    fun `compares semver and prerelease tags accurately for windows desktop releases`() {
        assertTrue(VersionUtils.isRemoteNewer("v1.1.43", "1.1.42"))
        assertTrue(VersionUtils.isRemoteNewer("1.1.43", "1.1.43-rc.1"))
        assertTrue(VersionUtils.isRemoteNewer("1.1.43-beta.10", "1.1.43-beta.2"))
        assertTrue(VersionUtils.isRemoteNewer("1.1.43-rc.1", "1.1.43-beta.5"))
        assertFalse(VersionUtils.isRemoteNewer("1.1.43-beta.1", "1.1.43"))
        assertFalse(VersionUtils.isRemoteNewer("1.1.42", "1.1.42"))

        // Desktop ALL_RELEASES uses isRemoteNewerLegacy
        assertTrue(VersionUtils.isRemoteNewerLegacy("v1.1.43", "0.1.42-alpha"))
        assertTrue(VersionUtils.isRemoteNewerLegacy("v0.1.43-alpha", "0.1.42-alpha"))
        assertTrue(VersionUtils.isRemoteNewerLegacy("v0.1.42-alpha.1", "0.1.42-alpha"))
        assertTrue(VersionUtils.isRemoteNewerLegacy("0.1.42", "0.1.42-alpha"))
        assertTrue(VersionUtils.isRemoteNewerLegacy("1.1.43", "1.1.43-beta.2"))
        assertFalse(VersionUtils.isRemoteNewerLegacy("1.1.43-beta.2", "1.1.43"))
        assertFalse(VersionUtils.isRemoteNewerLegacy("v0.1.42-alpha", "0.1.42-alpha"))
        assertFalse(VersionUtils.isRemoteNewerLegacy("0.1.42-alpha", "0.1.42-alpha"))
        assertFalse(VersionUtils.isRemoteNewerLegacy("v0.1.41-alpha", "0.1.42-alpha"))
        assertFalse(VersionUtils.isRemoteNewerLegacy("v1.1.42", "1.1.42"))
        // Publishing a jpackage-coerced tag v1.1.42 against a 0.1.42-alpha binary evaluates true
        // (infinite loop trap), which is why publish-release.ps1 matches tags to DESKTOP_VERSION_NAME.
        assertTrue(VersionUtils.isRemoteNewerLegacy("v1.1.42", "0.1.42-alpha"))
    }

    private fun asset(name: String): AppUpdateAssetCandidate =
        AppUpdateAssetCandidate(
            name = name,
            downloadUrl = "https://example.test/$name",
        )

    private fun createZip(zipFile: File, entries: Map<String, String>) {
        ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
            entries.forEach { (entryName, content) ->
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(content.toByteArray(StandardCharsets.UTF_8))
                zos.closeEntry()
            }
        }
    }
}
