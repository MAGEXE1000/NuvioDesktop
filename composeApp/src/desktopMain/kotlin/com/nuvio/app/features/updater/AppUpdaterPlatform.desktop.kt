package com.nuvio.app.features.updater

import com.nuvio.app.DesktopSingleInstanceManager
import com.nuvio.app.core.build.AppVersionConfig
import com.nuvio.app.core.storage.DesktopStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.updates_download_failed
import nuvio.composeapp.generated.resources.updates_download_failed_http
import nuvio.composeapp.generated.resources.updates_downloaded_file_missing
import nuvio.composeapp.generated.resources.updates_empty_download_body
import org.jetbrains.compose.resources.getString
import java.awt.Desktop
import java.awt.Window
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption.WRITE
import java.time.Duration
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess

private const val desktopUpdaterPreferencesName = "nuvio_updater"
private const val ignoredTagKey = "ignored_release_tag"
private const val updateChannelKey = "update_channel"
private const val customReleaseRepoKey = "custom_release_repo"
private const val autoCheckEnabledKey = "auto_check_enabled"
private const val downloadBufferBytes = 64 * 1024

private val desktopUpdaterHttpClient: HttpClient = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(30))
    .followRedirects(HttpClient.Redirect.NORMAL)
    .build()

actual object AppUpdaterPlatform {
    private val currentOs: DesktopUpdaterOs = DesktopUpdaterOs.current()
    private val store = DesktopStorage.store(desktopUpdaterPreferencesName)
    actual val isDebugBuild: Boolean = false
    actual val hasSingleUpdateChannel: Boolean = true

    // Linux ships four package formats and the running app is the only place
    // that can tell which one it was installed from, so the format is resolved
    // once and then drives both the asset choice and the install command.
    private val linuxInstallMethod: LinuxInstallMethod by lazy {
        if (currentOs == DesktopUpdaterOs.LINUX) detectLinuxInstallMethod() else LinuxInstallMethod.UNKNOWN
    }

    // Windows ships both an MSI installer and a Portable ZIP archive. Detecting
    // the running mode once drives both asset selection and the update mechanism.
    private val windowsInstallMode: WindowsInstallMode by lazy {
        if (currentOs == DesktopUpdaterOs.WINDOWS) detectWindowsInstallMode() else WindowsInstallMode.MSI
    }

    private val defaultRepoSlug: GitHubRepoSlug by lazy {
        val sidecar = if (currentOs == DesktopUpdaterOs.WINDOWS) {
            readSidecarUpdaterRepo(detectWindowsAppDirectory())
        } else {
            null
        }
        resolveDesktopDefaultRepoSlug(
            systemProperty = System.getProperty(UPDATER_REPO_SYS_PROP),
            envVar = System.getenv(UPDATER_REPO_ENV_VAR),
            sidecarFileContent = sidecar,
        )
    }

    private val desktopExtras = object : DesktopUpdaterExtras {
        override val defaultRepoSlug: String
            get() = this@AppUpdaterPlatform.defaultRepoSlug.fullName

        override val installInfo: DesktopUpdaterInstallInfo
            get() = when (currentOs) {
                DesktopUpdaterOs.WINDOWS -> windowsInstallMode.toInstallInfo()
                DesktopUpdaterOs.MACOS -> DesktopUpdaterInstallInfo(
                    modeLabel = "macOS Package (DMG)",
                    assetHint = "Downloads macOS installer package.",
                    isPortable = false,
                )
                DesktopUpdaterOs.LINUX -> DesktopUpdaterInstallInfo(
                    modeLabel = "Linux (${linuxInstallMethod.name})",
                    assetHint = "Downloads matching Linux package.",
                    isPortable = linuxInstallMethod == LinuxInstallMethod.APP_IMAGE,
                )
                DesktopUpdaterOs.UNKNOWN -> DesktopUpdaterInstallInfo(
                    modeLabel = "Desktop",
                    assetHint = "Checks GitHub Releases for updates.",
                    isPortable = false,
                )
            }

        override fun getCustomReleaseRepo(): String? =
            parseGitHubRepoSlug(store.getString(customReleaseRepoKey))?.fullName

        override fun setCustomReleaseRepo(repoSlug: String?) {
            val normalized = parseGitHubRepoSlug(repoSlug)?.fullName
            store.putString(customReleaseRepoKey, normalized)
        }

        override fun getAutoCheckEnabled(): Boolean =
            store.getBoolean(autoCheckEnabledKey) ?: true

        override fun setAutoCheckEnabled(enabled: Boolean) {
            store.putBoolean(autoCheckEnabledKey, enabled)
        }

        override suspend fun downloadAndVerifyUpdateAsset(
            assetUrl: String,
            assetName: String,
            checksumUrl: String?,
            checksumAssetName: String?,
            onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
            onVerifying: () -> Unit,
        ): Result<String> = downloadUpdateAssetInternal(
            assetUrl = assetUrl,
            assetName = assetName,
            checksumUrl = checksumUrl,
            checksumAssetName = checksumAssetName,
            onProgress = onProgress,
            onVerifying = onVerifying,
        )

        override fun openExternalUrl(url: String): Boolean = openDesktopExternalUrl(url, currentOs)
    }

    init {
        DesktopUpdaterExtrasRegistry.current = desktopExtras
    }

    // A Flatpak cannot install anything for itself: the sandbox has no write
    // access to /app and the manifest grants no talk-name for the host Flatpak
    // service, so the update belongs to the user's store, not to this dialog.
    actual val isSupported: Boolean
        get() = currentOs != DesktopUpdaterOs.UNKNOWN && linuxInstallMethod != LinuxInstallMethod.FLATPAK

    actual val releaseSource: AppUpdateReleaseSource
        get() = resolveEffectiveDesktopReleaseSource(
            customRepoSlug = store.getString(customReleaseRepoKey),
            defaultRepoSlug = defaultRepoSlug,
        )

    actual val assetSelector: AppUpdateAssetSelector
        get() = currentOs.assetSelector(
            linuxInstallMethod = linuxInstallMethod,
            windowsInstallMode = windowsInstallMode,
        )

    actual val currentVersionName: String = AppVersionConfig.DESKTOP_VERSION_NAME

    actual fun getSupportedAbis(): List<String> = emptyList()

    actual fun getIgnoredTag(): String? = store.getString(ignoredTagKey)

    actual fun setIgnoredTag(tag: String?) {
        store.putString(ignoredTagKey, tag)
    }

    actual fun getUpdateChannel(): String? = store.getString(updateChannelKey)

    actual fun setUpdateChannel(channel: String) {
        store.putString(updateChannelKey, channel)
    }

    actual fun deleteDownloadedUpdate(path: String) {
        runCatching {
            val file = File(path).toPath()
            if (file.parent == updateDirectory(DesktopStorage.rootDir) && Files.isRegularFile(file, NOFOLLOW_LINKS)) {
                Files.deleteIfExists(file)
            }
        }
    }

    actual suspend fun downloadUpdateAsset(
        assetUrl: String,
        assetName: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    ): Result<String> = downloadUpdateAssetInternal(
        assetUrl = assetUrl,
        assetName = assetName,
        checksumUrl = null,
        checksumAssetName = null,
        onProgress = onProgress,
        onVerifying = {},
    )

    private suspend fun downloadUpdateAssetInternal(
        assetUrl: String,
        assetName: String,
        checksumUrl: String?,
        checksumAssetName: String?,
        onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
        onVerifying: () -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        var tempFile: Path? = null
        var destination: Path? = null
        try {
            currentCoroutineContext().ensureActive()
            val safeName = assetName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            require(safeName.isNotEmpty() && safeName != "." && safeName != "..")

            val request = HttpRequest.newBuilder()
                .uri(URI(assetUrl))
                .header("User-Agent", releaseSource.userAgent)
                .header("Accept", "application/octet-stream")
                .timeout(Duration.ofMinutes(15))
                .GET()
                .build()
            val response = desktopUpdaterHttpClient.send(request, HttpResponse.BodyHandlers.ofInputStream())
            currentCoroutineContext().ensureActive()
            if (response.statusCode() !in 200..299) {
                runCatching { response.body()?.close() }
                error(runBlocking { getString(Res.string.updates_download_failed_http, response.statusCode()) })
            }

            val totalBytes = response.headers().firstValue("Content-Length").orElse(null)
                ?.toLongOrNull()
                ?.takeIf { it > 0L }
            var downloadedBytes = 0L

            val downloadedPath = response.body()?.use { input ->
                val directory = updateDirectory(DesktopStorage.rootDir)
                val dest = directory.resolve(safeName)
                val temp = Files.createTempFile(directory, "Nuvio-update-", ".part")
                destination = dest
                tempFile = temp
                try {
                    Files.newOutputStream(temp, WRITE, NOFOLLOW_LINKS).use { output ->
                        val buffer = ByteArray(downloadBufferBytes)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read.toLong()
                            onProgress(downloadedBytes, totalBytes)
                        }
                    }

                    currentCoroutineContext().ensureActive()
                    if (totalBytes != null && downloadedBytes != totalBytes) {
                        error(runBlocking { getString(Res.string.updates_download_failed) })
                    }

                    clearOldUpdates(directory, assetSelector.fileExtensions, temp)
                    Files.move(temp, dest, StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    runCatching { Files.deleteIfExists(temp) }
                }
            } ?: error(runBlocking { getString(Res.string.updates_empty_download_body) })

            if (!checksumUrl.isNullOrBlank()) {
                currentCoroutineContext().ensureActive()
                onVerifying()
                verifyDownloadedChecksum(
                    file = downloadedPath.toFile(),
                    assetName = assetName,
                    checksumUrl = checksumUrl,
                    checksumAssetName = checksumAssetName,
                )
            }

            Result.success(downloadedPath.toAbsolutePath().toString())
        } catch (cancelled: CancellationException) {
            tempFile?.let { runCatching { Files.deleteIfExists(it) } }
            destination?.let { runCatching { Files.deleteIfExists(it) } }
            throw cancelled
        } catch (t: Throwable) {
            tempFile?.let { runCatching { Files.deleteIfExists(it) } }
            destination?.let { runCatching { Files.deleteIfExists(it) } }
            Result.failure(t)
        }
    }

    private fun verifyDownloadedChecksum(
        file: File,
        assetName: String,
        checksumUrl: String,
        checksumAssetName: String?,
    ) {
        val request = HttpRequest.newBuilder()
            .uri(URI(checksumUrl))
            .header("User-Agent", releaseSource.userAgent)
            .timeout(Duration.ofSeconds(30))
            .GET()
            .build()
        val response = desktopUpdaterHttpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
        if (response.statusCode() !in 200..299) {
            error("Failed to download SHA-256 checksums (HTTP ${response.statusCode()}).")
        }

        val isPerAssetChecksum = checksumAssetName != null &&
            checksumAssetName.startsWith(assetName, ignoreCase = true)
        when (
            val verification = verifyFileSha256(
                file = file,
                checksumsContent = response.body().orEmpty(),
                assetName = assetName,
                allowBareHash = isPerAssetChecksum,
            )
        ) {
            is Sha256VerificationResult.Verified -> Unit
            is Sha256VerificationResult.Mismatch -> error(
                "SHA-256 checksum mismatch for $assetName (expected ${verification.expected.take(12)}…, got ${verification.actual.take(12)}…).",
            )
            Sha256VerificationResult.MissingEntry -> {
                if (isPerAssetChecksum) {
                    error("SHA-256 checksum file $checksumAssetName did not contain a valid digest for $assetName.")
                }
            }
        }
    }

    actual fun canInstallDownloadedUpdate(): Boolean = true

    actual fun openInstallPermissionSettings() = Unit

    actual fun installDownloadedUpdate(path: String): Result<Unit> = runCatching {
        val updateFile = File(path)
        check(updateFile.exists()) { runBlocking { getString(Res.string.updates_downloaded_file_missing) } }

        launchInstaller(updateFile)
        scheduleAppExit()
    }

    private fun updatesDir(): File =
        updateDirectory(DesktopStorage.rootDir).toFile()

    private fun launchInstaller(updateFile: File) {
        when (currentOs) {
            DesktopUpdaterOs.WINDOWS -> launchWindowsInstaller(updateFile)
            DesktopUpdaterOs.MACOS -> ProcessBuilder("open", updateFile.absolutePath).start()
            DesktopUpdaterOs.LINUX -> {
                val command = linuxInstallerCommand(
                    method = linuxInstallMethod,
                    updateFile = updateFile,
                    appImagePath = System.getenv(appImageEnvName),
                    currentPid = ProcessHandle.current().pid(),
                )
                ProcessBuilder(command).start()
            }
            DesktopUpdaterOs.UNKNOWN -> error("Desktop updates are not supported on this operating system.")
        }
    }

    private fun launchWindowsInstaller(updateFile: File) {
        val updatesDirectory = updatesDir()
        if (updateFile.extension.equals("zip", ignoreCase = true)) {
            val portableAppDir = detectWindowsAppDirectory()
                ?: error("Could not locate the running portable Nuvio folder to apply this update.")
            val prepared = prepareWindowsPortableUpdate(
                zipFile = updateFile,
                portableAppDir = portableAppDir,
                updatesDir = updatesDirectory,
                waitPids = collectWindowsPidsToWait(portableAppDir),
            )
            ProcessBuilder(prepared.command)
                .directory(prepared.workingDir)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            return
        }

        ProcessBuilder(windowsInstallerCommand(updateFile))
            .directory(updatesDirectory)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
    }

    private fun scheduleAppExit() {
        thread(name = "nuvio-updater-exit", isDaemon = true) {
            runCatching { Thread.sleep(350L) }
            runCatching {
                Window.getWindows().forEach { openWindow ->
                    runCatching {
                        openWindow.isVisible = false
                        openWindow.dispose()
                    }
                }
            }
            runCatching { DesktopSingleInstanceManager.release() }
            thread(name = "nuvio-updater-halt-watchdog", isDaemon = true) {
                runCatching { Thread.sleep(2_500L) }
                Runtime.getRuntime().halt(0)
            }
            exitProcess(0)
        }
    }
}

private fun openDesktopExternalUrl(url: String, os: DesktopUpdaterOs): Boolean {
    val trimmed = url.trim()
    if (!trimmed.startsWith("https://", ignoreCase = true) &&
        !trimmed.startsWith("http://", ignoreCase = true)
    ) {
        return false
    }
    if (runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(trimmed))
                true
            } else {
                false
            }
        }.getOrDefault(false)
    ) {
        return true
    }

    return runCatching {
        val command = when (os) {
            DesktopUpdaterOs.WINDOWS -> listOf("rundll32.exe", "url.dll,FileProtocolHandler", trimmed)
            DesktopUpdaterOs.MACOS -> listOf("open", trimmed)
            DesktopUpdaterOs.LINUX -> listOf("xdg-open", trimmed)
            DesktopUpdaterOs.UNKNOWN -> return@runCatching false
        }
        ProcessBuilder(command)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        true
    }.getOrDefault(false)
}

private enum class DesktopUpdaterOs {
    WINDOWS,
    MACOS,
    LINUX,
    UNKNOWN;

    fun assetSelector(
        linuxInstallMethod: LinuxInstallMethod,
        windowsInstallMode: WindowsInstallMode,
    ): AppUpdateAssetSelector {
        val archFragments = desktopArchitectureFragments()
        return when (this) {
            WINDOWS -> windowsAssetSelector(
                mode = windowsInstallMode,
                archFragments = archFragments,
                excludedArchFragments = windowsExcludedArchitectureFragments(),
            )
            MACOS -> AppUpdateAssetSelector(
                fileExtensions = listOf(".dmg", ".pkg"),
                preferredNameFragments = archFragments + listOf("macos", "mac", "darwin"),
                fallbackNameFragments = listOf("universal", "all"),
                allowReleasePageFallback = true,
            )
            LINUX -> AppUpdateAssetSelector(
                fileExtensions = linuxUpdateFileExtensions(linuxInstallMethod),
                preferredNameFragments = archFragments + listOf("linux"),
                fallbackNameFragments = listOf("universal", "all"),
                allowReleasePageFallback = true,
            )
            UNKNOWN -> AppUpdateAssetSelector(fileExtensions = emptyList())
        }
    }

    companion object {
        fun current(): DesktopUpdaterOs {
            val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
            return when {
                osName.contains("win") -> WINDOWS
                osName.contains("mac") -> MACOS
                osName.contains("linux") -> LINUX
                else -> UNKNOWN
            }
        }
    }
}

private fun desktopArchitectureFragments(): List<String> {
    val arch = System.getProperty("os.arch").orEmpty().lowercase(Locale.ROOT)
    return when {
        arch == "aarch64" || arch == "arm64" -> listOf("arm64", "aarch64")
        arch == "x86" || arch == "i386" || arch == "i686" -> listOf("x86", "i386", "i686")
        arch.contains("64") -> listOf("x64", "x86_64", "amd64")
        else -> emptyList()
    }
}

internal enum class LinuxInstallMethod {
    APP_IMAGE,
    FLATPAK,
    RPM,
    DEB,
    UNKNOWN,
}

internal const val appImageEnvName = "APPIMAGE"
private const val flatpakIdEnvName = "FLATPAK_ID"
private const val flatpakInfoPath = "/.flatpak-info"
private const val jpackageAppPathProperty = "jpackage.app-path"
private const val javaExecutableName = "java"
private const val packageQueryTimeoutSeconds = 3L
private const val appImageExitWaitTicks = 100

// A release carries every Linux format at once, so the extension list has to be
// the one the running install can actually consume. An unresolved install keeps
// the previous list, leaving source and tarball builds no worse off than before.
internal fun linuxUpdateFileExtensions(method: LinuxInstallMethod): List<String> = when (method) {
    LinuxInstallMethod.APP_IMAGE -> listOf(".AppImage")
    LinuxInstallMethod.RPM -> listOf(".rpm")
    LinuxInstallMethod.DEB -> listOf(".deb")
    LinuxInstallMethod.FLATPAK -> emptyList()
    LinuxInstallMethod.UNKNOWN -> listOf(".deb", ".AppImage")
}

internal fun resolveLinuxInstallMethod(
    appImagePath: String?,
    appImageExists: Boolean,
    flatpakId: String?,
    flatpakInfoExists: Boolean,
    launcherPath: String?,
    isOwnedByRpm: (String) -> Boolean,
    isOwnedByDpkg: (String) -> Boolean,
): LinuxInstallMethod {
    if (!appImagePath.isNullOrBlank() && appImageExists) return LinuxInstallMethod.APP_IMAGE
    if (!flatpakId.isNullOrBlank() || flatpakInfoExists) return LinuxInstallMethod.FLATPAK

    val path = launcherPath?.takeIf { it.isNotBlank() } ?: return LinuxInstallMethod.UNKNOWN
    if (isOwnedByRpm(path)) return LinuxInstallMethod.RPM
    if (isOwnedByDpkg(path)) return LinuxInstallMethod.DEB
    return LinuxInstallMethod.UNKNOWN
}

private fun detectLinuxInstallMethod(): LinuxInstallMethod {
    val appImagePath = System.getenv(appImageEnvName)
    return resolveLinuxInstallMethod(
        appImagePath = appImagePath,
        appImageExists = !appImagePath.isNullOrBlank() && File(appImagePath).exists(),
        flatpakId = System.getenv(flatpakIdEnvName),
        flatpakInfoExists = File(flatpakInfoPath).exists(),
        launcherPath = linuxLauncherPath(),
        isOwnedByRpm = { path -> packageQuerySucceeds(listOf("rpm", "-qf", path)) },
        isOwnedByDpkg = { path -> packageQuerySucceeds(listOf("dpkg", "-S", path)) },
    )
}

private fun linuxLauncherPath(): String? = linuxLauncherPathFrom(
    jpackageAppPath = System.getProperty(jpackageAppPathProperty),
    processCommand = ProcessHandle.current().info().command().orElse(null),
)

// jpackage records the launcher it started, which is the only path that belongs
// to this app's package. Without it the process command is the JVM itself, and
// the JVM belongs to the distribution's own java package -- asking rpm or dpkg
// who owns that would report a packaged install that is not Nuvio, so a source
// or tarball run is left unresolved instead.
internal fun linuxLauncherPathFrom(
    jpackageAppPath: String?,
    processCommand: String?,
): String? {
    jpackageAppPath?.takeIf { it.isNotBlank() }?.let { return it }

    return processCommand?.takeIf { it.isNotBlank() && File(it).name != javaExecutableName }
}

private fun packageQuerySucceeds(command: List<String>): Boolean = runCatching {
    val process = ProcessBuilder(command)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    if (!process.waitFor(packageQueryTimeoutSeconds, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        return@runCatching false
    }
    process.exitValue() == 0
}.getOrDefault(false)

internal fun linuxInstallerCommand(
    method: LinuxInstallMethod,
    updateFile: File,
    appImagePath: String?,
    currentPid: Long,
): List<String> {
    if (method == LinuxInstallMethod.APP_IMAGE && !appImagePath.isNullOrBlank()) {
        return listOf("sh", "-c", appImageReplaceScript(updateFile.absolutePath, appImagePath, currentPid))
    }

    return listOf("xdg-open", updateFile.absolutePath)
}

// An AppImage has no installer: updating one means replacing the file that is
// running. The copy waits for this process to exit first, both because the
// running image is still mounted from that file and because a half-written one
// would leave nothing to start. When the image sits somewhere this user cannot
// write, the download is handed to the desktop rather than failing in silence.
internal fun appImageReplaceScript(
    downloadedPath: String,
    appImagePath: String,
    currentPid: Long,
): String {
    val downloaded = singleQuote(downloadedPath)
    val target = singleQuote(appImagePath)
    return buildString {
        append("i=0; ")
        append("while [ \$i -lt $appImageExitWaitTicks ] && kill -0 $currentPid 2>/dev/null; do ")
        append("sleep 0.1; i=\$((i+1)); ")
        append("done; ")
        append("if cp -f -- $downloaded $target; then ")
        append("chmod +x -- $target; rm -f -- $downloaded; exec $target; ")
        append("else xdg-open $downloaded; fi")
    }
}

private fun singleQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"
