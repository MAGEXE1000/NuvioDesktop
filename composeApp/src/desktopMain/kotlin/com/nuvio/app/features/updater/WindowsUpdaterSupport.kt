package com.nuvio.app.features.updater

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

internal const val DEFAULT_DESKTOP_UPDATE_OWNER = "MAGEXE1000"
internal const val DEFAULT_DESKTOP_UPDATE_REPO = "NuvioDesktop"
internal const val DEFAULT_DESKTOP_UPDATE_SLUG = "$DEFAULT_DESKTOP_UPDATE_OWNER/$DEFAULT_DESKTOP_UPDATE_REPO"
internal const val UPDATER_REPO_SYS_PROP = "nuvio.updater.repo"
internal const val UPDATER_REPO_ENV_VAR = "NUVIO_UPDATER_REPO"
internal const val INSTALL_MODE_ENV_VAR = "NUVIO_INSTALL_MODE"
internal const val PORTABLE_UPDATE_SCRIPT_NAME = "nuvio-portable-update.ps1"

private val portableMarkerNames = listOf("portable.marker", ".portable", "nuvio-portable.txt")
private val msiMarkerNames = listOf("msi.marker", ".msi-installed")
private val sidecarRepoFileNames = listOf("updater-repo.txt", "app/updater-repo.txt")
private val sha256HexPattern = Regex("^[0-9a-fA-F]{64}$")
private val sha256ParenPattern = Regex("^SHA256\\s*\\((.+)\\)\\s*=\\s*([0-9a-fA-F]{64})$", RegexOption.IGNORE_CASE)

internal enum class WindowsInstallMode {
    MSI,
    PORTABLE;

    fun toInstallInfo(): DesktopUpdaterInstallInfo = when (this) {
        MSI -> DesktopUpdaterInstallInfo(
            modeLabel = "Windows Installer (MSI)",
            assetHint = "Downloads Windows MSI installer and launches Windows Installer.",
            isPortable = false,
        )
        PORTABLE -> DesktopUpdaterInstallInfo(
            modeLabel = "Windows Portable (ZIP)",
            assetHint = "Downloads Portable ZIP and updates this portable folder in place.",
            isPortable = true,
        )
    }
}

internal sealed interface Sha256VerificationResult {
    data class Verified(val sha256: String) : Sha256VerificationResult
    data class Mismatch(val expected: String, val actual: String) : Sha256VerificationResult
    data object MissingEntry : Sha256VerificationResult
}

internal data class PreparedPortableUpdate(
    val stagingRootDir: File,
    val payloadDir: File,
    val scriptFile: File,
    val command: List<String>,
    val workingDir: File,
)

internal fun resolveDesktopDefaultRepoSlug(
    systemProperty: String?,
    envVar: String?,
    sidecarFileContent: String?,
    fallback: String = DEFAULT_DESKTOP_UPDATE_SLUG,
): GitHubRepoSlug {
    val candidates = listOf(systemProperty, envVar, sidecarFileContent, fallback)
    for (candidate in candidates) {
        val cleaned = candidate
            ?.lineSequence()
            ?.map(String::trim)
            ?.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
        parseGitHubRepoSlug(cleaned)?.let { return it }
    }
    return GitHubRepoSlug(DEFAULT_DESKTOP_UPDATE_OWNER, DEFAULT_DESKTOP_UPDATE_REPO)
}

internal fun resolveEffectiveDesktopReleaseSource(
    customRepoSlug: String?,
    defaultRepoSlug: GitHubRepoSlug,
): AppUpdateReleaseSource {
    val effectiveSlug = parseGitHubRepoSlug(customRepoSlug) ?: defaultRepoSlug
    return AppUpdateReleaseSource(
        owner = effectiveSlug.owner,
        repo = effectiveSlug.repo,
        channelBranch = null,
        includePrereleases = true,
        userAgent = "NuvioDesktop",
    )
}

internal fun readSidecarUpdaterRepo(appDir: File?): String? {
    if (appDir == null || !appDir.isDirectory) return null
    for (relativePath in sidecarRepoFileNames) {
        val file = File(appDir, relativePath)
        if (file.isFile) {
            val content = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull()
            if (!content.isNullOrBlank()) return content
        }
    }
    return null
}

internal fun resolveWindowsAppDirectory(
    jpackageAppPath: String?,
    processCommand: String?,
    resourcesDir: String?,
): String? {
    jpackageAppPath?.trim()?.takeIf { it.isNotEmpty() }?.let { launcher ->
        File(launcher).parentFile?.absolutePath?.let { return it }
    }

    processCommand?.trim()?.takeIf { it.isNotEmpty() }?.let { command ->
        val exeFile = File(command)
        val exeName = exeFile.name.lowercase(Locale.ROOT)
        if (exeName == "nuvio.exe" || exeName == "nuvioapp.exe") {
            exeFile.parentFile?.absolutePath?.let { return it }
        }
    }

    resourcesDir?.trim()?.takeIf { it.isNotEmpty() }?.let { resDir ->
        val resFile = File(resDir)
        val appFolder = resFile.parentFile
        val rootFolder = appFolder?.parentFile
        if (appFolder?.name.equals("app", ignoreCase = true) && rootFolder != null) {
            return rootFolder.absolutePath
        }
    }

    return null
}

internal fun detectWindowsAppDirectory(): File? {
    val resolved = resolveWindowsAppDirectory(
        jpackageAppPath = System.getProperty("jpackage.app-path"),
        processCommand = ProcessHandle.current().info().command().orElse(null),
        resourcesDir = System.getProperty("compose.application.resources.dir"),
    ) ?: return null
    return File(resolved).takeIf { it.isDirectory }
}

internal fun normalizeWindowsPathForCompare(path: String): String =
    path.trim()
        .replace('/', '\\')
        .trimEnd('\\')
        .lowercase(Locale.ROOT)

internal fun isPathUnderProgramFiles(
    path: String,
    programFilesEnv: String? = System.getenv("ProgramFiles"),
    programFilesX86Env: String? = System.getenv("ProgramFiles(x86)"),
    programW6432Env: String? = System.getenv("ProgramW6432"),
): Boolean {
    val normalizedTarget = normalizeWindowsPathForCompare(path)
    if (normalizedTarget.isEmpty()) return false

    val roots = listOfNotNull(programFilesEnv, programFilesX86Env, programW6432Env)
        .map(::normalizeWindowsPathForCompare)
        .filter { it.isNotEmpty() }

    if (roots.any { root -> normalizedTarget == root || normalizedTarget.startsWith("$root\\") }) {
        return true
    }

    return normalizedTarget.contains("\\program files\\") ||
        normalizedTarget.endsWith("\\program files") ||
        normalizedTarget.contains("\\program files (x86)\\") ||
        normalizedTarget.endsWith("\\program files (x86)")
}

internal fun resolveWindowsInstallMode(
    appDir: String?,
    hasPortableMarker: Boolean,
    hasMsiMarker: Boolean,
    isUnderProgramFiles: Boolean,
    matchesMsiInstallLocation: Boolean,
    isAppDirWritable: Boolean,
    envOverride: String? = null,
): WindowsInstallMode {
    when (envOverride?.trim()?.lowercase(Locale.ROOT)) {
        "portable", "zip" -> return WindowsInstallMode.PORTABLE
        "msi", "installer", "installed" -> return WindowsInstallMode.MSI
    }

    if (hasPortableMarker) return WindowsInstallMode.PORTABLE
    if (hasMsiMarker) return WindowsInstallMode.MSI
    if (appDir.isNullOrBlank()) return WindowsInstallMode.MSI
    if (matchesMsiInstallLocation) return WindowsInstallMode.MSI
    if (isUnderProgramFiles) return WindowsInstallMode.MSI

    return if (isAppDirWritable) WindowsInstallMode.PORTABLE else WindowsInstallMode.MSI
}

internal fun parseRegUninstallInstallLocations(regQueryOutput: String): List<String> {
    val results = mutableListOf<String>()
    regQueryOutput.lineSequence().forEach { line ->
        val trimmed = line.trim()
        if (trimmed.startsWith("InstallLocation", ignoreCase = true)) {
            val parts = trimmed.split(Regex("\\s+"), limit = 3)
            if (parts.size >= 3) {
                val location = parts[2].trim()
                if (location.isNotEmpty()) {
                    results += location
                }
            }
        }
    }
    return results
}

internal fun detectWindowsInstallMode(): WindowsInstallMode {
    val envOverride = System.getenv(INSTALL_MODE_ENV_VAR)
    val appDir = detectWindowsAppDirectory()
    val hasPortableMarker = appDir != null && portableMarkerNames.any { File(appDir, it).exists() }
    val hasMsiMarker = appDir != null && msiMarkerNames.any { File(appDir, it).exists() }
    val underProgramFiles = appDir != null && isPathUnderProgramFiles(appDir.absolutePath)

    // Avoid registry queries if an explicit override, marker, or Program Files already decides the mode.
    val matchesMsiRegistry = if (
        envOverride.isNullOrBlank() &&
        appDir != null &&
        !hasPortableMarker &&
        !hasMsiMarker &&
        !underProgramFiles
    ) {
        isDirectoryRegisteredInWindowsUninstall(appDir.absolutePath)
    } else {
        false
    }

    val writable = if (
        envOverride.isNullOrBlank() &&
        appDir != null &&
        !hasPortableMarker &&
        !hasMsiMarker &&
        !underProgramFiles &&
        !matchesMsiRegistry
    ) {
        isDirectoryActuallyWritable(appDir)
    } else {
        false
    }

    return resolveWindowsInstallMode(
        appDir = appDir?.absolutePath,
        hasPortableMarker = hasPortableMarker,
        hasMsiMarker = hasMsiMarker,
        isUnderProgramFiles = underProgramFiles,
        matchesMsiInstallLocation = matchesMsiRegistry,
        isAppDirWritable = writable,
        envOverride = envOverride,
    )
}

private fun isDirectoryActuallyWritable(dir: File): Boolean = runCatching {
    if (!dir.isDirectory) return@runCatching false
    val probe = Files.createTempFile(dir.toPath(), ".nuvio-write-probe-", ".tmp")
    runCatching { Files.deleteIfExists(probe) }
    true
}.getOrDefault(false)

private fun isDirectoryRegisteredInWindowsUninstall(appDirPath: String): Boolean {
    val normalizedTarget = normalizeWindowsPathForCompare(appDirPath)
    if (normalizedTarget.isEmpty()) return false
    val hives = listOf(
        "HKLM\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
        "HKLM\\SOFTWARE\\WOW6432Node\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
        "HKCU\\SOFTWARE\\Microsoft\\Windows\\CurrentVersion\\Uninstall",
    )
    for (hive in hives) {
        val output = runCommandCapture(listOf("reg.exe", "query", hive, "/s", "/v", "InstallLocation")) ?: continue
        val matched = parseRegUninstallInstallLocations(output).any { location ->
            normalizeWindowsPathForCompare(location) == normalizedTarget
        }
        if (matched) return true
    }
    return false
}

private fun runCommandCapture(command: List<String>, timeoutSeconds: Long = 3L): String? = runCatching {
    val process = ProcessBuilder(command)
        .redirectErrorStream(true)
        .start()
    val output = process.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        return@runCatching null
    }
    output
}.getOrNull()

internal fun windowsExcludedArchitectureFragments(osArch: String = System.getProperty("os.arch").orEmpty()): List<String> {
    val arch = osArch.lowercase(Locale.ROOT)
    return when {
        arch == "aarch64" || arch == "arm64" -> listOf("x64", "x86_64", "amd64", "win32", "i386", "i686")
        arch == "x86" || arch == "i386" || arch == "i686" -> listOf("arm64", "aarch64", "x64", "x86_64", "amd64")
        arch.contains("64") -> listOf("arm64", "aarch64", "win32", "i386", "i686")
        else -> emptyList()
    }
}

internal fun windowsAssetSelector(
    mode: WindowsInstallMode,
    archFragments: List<String>,
    excludedArchFragments: List<String> = emptyList(),
): AppUpdateAssetSelector {
    val nonWindowsExclusions = listOf("macos", "darwin", "linux", "android", "ios", "source", "symbols", "zsync") +
        excludedArchFragments
    return when (mode) {
        WindowsInstallMode.MSI -> AppUpdateAssetSelector(
            fileExtensions = listOf(".msi", ".exe"),
            preferredNameFragments = archFragments + listOf("installer", "windows", "win"),
            fallbackNameFragments = listOf("universal", "all"),
            excludedNameFragments = nonWindowsExclusions + listOf("portable"),
            allowReleasePageFallback = true,
        )
        WindowsInstallMode.PORTABLE -> AppUpdateAssetSelector(
            fileExtensions = listOf(".zip"),
            preferredNameFragments = archFragments + listOf("portable", "windows", "win"),
            fallbackNameFragments = listOf("portable", "universal", "all"),
            requiredNameFragments = listOf("portable", "windows", "win"),
            excludedNameFragments = nonWindowsExclusions,
            allowReleasePageFallback = true,
        )
    }
}

internal fun windowsInstallerCommand(updateFile: File): List<String> {
    if (!updateFile.extension.equals("msi", ignoreCase = true)) {
        return listOf(updateFile.absolutePath)
    }

    return listOf("msiexec.exe", "/i", updateFile.absolutePath)
}

internal fun parseSha256ForAsset(
    checksumsContent: String,
    assetName: String,
    allowBareHash: Boolean = false,
): String? {
    val targetBasename = extractFilenameBasename(assetName)
    val lines = checksumsContent
        .removePrefix("\uFEFF")
        .lineSequence()
        .map(String::trim)
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .toList()

    if (lines.isEmpty()) return null

    for (line in lines) {
        // Format: SHA256 (Nuvio-Installer-1.1.43-x64.msi) = <64-hex>
        val parenMatch = sha256ParenPattern.matchEntire(line)
        if (parenMatch != null) {
            val fileInLine = extractFilenameBasename(parenMatch.groupValues[1])
            if (fileInLine.equals(targetBasename, ignoreCase = true)) {
                return parenMatch.groupValues[2].lowercase(Locale.ROOT)
            }
            continue
        }

        // Format: <64-hex>  *<filename>  OR  <64-hex> <filename>
        val parts = line.split(Regex("\\s+"), limit = 2)
        if (parts.size == 2) {
            val first = parts[0].trim()
            val second = parts[1].trim()
            if (sha256HexPattern.matches(first)) {
                val fileInLine = extractFilenameBasename(second.removePrefix("*"))
                if (fileInLine.equals(targetBasename, ignoreCase = true)) {
                    return first.lowercase(Locale.ROOT)
                }
            } else if (sha256HexPattern.matches(second)) {
                val fileInLine = extractFilenameBasename(first.removePrefix("*"))
                if (fileInLine.equals(targetBasename, ignoreCase = true)) {
                    return second.lowercase(Locale.ROOT)
                }
            }
        }
    }

    if (allowBareHash && lines.size == 1 && sha256HexPattern.matches(lines[0])) {
        return lines[0].lowercase(Locale.ROOT)
    }

    return null
}

private fun extractFilenameBasename(rawPath: String): String =
    rawPath.trim()
        .trim('"', '\'')
        .substringAfterLast('/')
        .substringAfterLast('\\')

internal fun computeFileSha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    FileInputStream(file).use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString(separator = "") { byte ->
        "%02x".format(Locale.ROOT, byte.toInt() and 0xFF)
    }
}

internal fun verifyFileSha256(
    file: File,
    checksumsContent: String,
    assetName: String,
    allowBareHash: Boolean = false,
): Sha256VerificationResult {
    val expected = parseSha256ForAsset(
        checksumsContent = checksumsContent,
        assetName = assetName,
        allowBareHash = allowBareHash,
    ) ?: return Sha256VerificationResult.MissingEntry

    val actual = computeFileSha256Hex(file)
    return if (actual.equals(expected, ignoreCase = true)) {
        Sha256VerificationResult.Verified(actual)
    } else {
        Sha256VerificationResult.Mismatch(expected = expected, actual = actual)
    }
}

internal fun extractZipSafely(zipFile: File, destinationDir: File) {
    if (destinationDir.exists()) {
        destinationDir.deleteRecursively()
    }
    destinationDir.mkdirs()
    val canonicalDestPrefix = destinationDir.canonicalPath + File.separator

    ZipInputStream(FileInputStream(zipFile)).use { zis ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val entry = zis.nextEntry ?: break
            val entryName = entry.name.replace('\\', '/')
            if (entryName.isBlank()) {
                zis.closeEntry()
                continue
            }
            val outFile = File(destinationDir, entryName)
            val canonicalOut = outFile.canonicalPath
            require(canonicalOut.startsWith(canonicalDestPrefix)) {
                "Blocked unsafe ZIP entry path outside staging directory: ${entry.name}"
            }
            if (entry.isDirectory) {
                outFile.mkdirs()
            } else {
                outFile.parentFile?.mkdirs()
                FileOutputStream(outFile).use { output ->
                    while (true) {
                        val read = zis.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            zis.closeEntry()
        }
    }
}

internal fun resolveExtractedPortableRoot(stagingDir: File): File? {
    fun isPortablePayloadDir(dir: File): Boolean {
        if (!dir.isDirectory) return false
        val hasLauncher = File(dir, "Nuvio.exe").isFile || File(dir, "NuvioApp.exe").isFile
        val hasAppDir = File(dir, "app").isDirectory
        return hasLauncher && hasAppDir
    }

    if (isPortablePayloadDir(stagingDir)) return stagingDir

    val queue = ArrayDeque<Pair<File, Int>>()
    queue.add(stagingDir to 0)
    while (queue.isNotEmpty()) {
        val (dir, depth) = queue.removeFirst()
        if (depth >= 3) continue
        val children = dir.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase(Locale.ROOT) }.orEmpty()
        for (child in children) {
            if (isPortablePayloadDir(child)) return child
            queue.add(child to (depth + 1))
        }
    }
    return null
}

internal fun escapePowerShellSingleQuoted(value: String): String = value.replace("'", "''")

internal fun collectWindowsPidsToWait(
    appDir: File,
    currentHandle: ProcessHandle = ProcessHandle.current(),
): List<Long> {
    val pids = linkedSetOf<Long>()
    pids += currentHandle.pid()

    val normalizedAppDir = normalizeWindowsPathForCompare(appDir.absolutePath)
    currentHandle.parent().ifPresent { parent ->
        val parentCmd = parent.info().command().orElse(null)
        if (!parentCmd.isNullOrBlank()) {
            val normalizedParent = normalizeWindowsPathForCompare(parentCmd)
            if (normalizedParent.startsWith("$normalizedAppDir\\")) {
                pids += parent.pid()
            }
        }
    }
    return pids.toList()
}

internal fun buildWindowsPortableUpdateScript(
    targetDir: String,
    stagingPayloadDir: String,
    stagingRootDir: String,
    zipPath: String,
    relaunchExePath: String,
    logPath: String,
    waitPids: List<Long>,
): String {
    val psTargetDir = escapePowerShellSingleQuoted(targetDir)
    val psPayloadDir = escapePowerShellSingleQuoted(stagingPayloadDir)
    val psStagingRoot = escapePowerShellSingleQuoted(stagingRootDir)
    val psZipPath = escapePowerShellSingleQuoted(zipPath)
    val psRelaunchExe = escapePowerShellSingleQuoted(relaunchExePath)
    val psLogPath = escapePowerShellSingleQuoted(logPath)
    val pidArrayLiteral = if (waitPids.isEmpty()) "@()" else "@(${waitPids.joinToString(", ")})"

    return buildString {
        appendLine("\$ErrorActionPreference = 'Continue'")
        appendLine("\$TargetDir = '$psTargetDir'")
        appendLine("\$StagingPayloadDir = '$psPayloadDir'")
        appendLine("\$StagingRootDir = '$psStagingRoot'")
        appendLine("\$ZipPath = '$psZipPath'")
        appendLine("\$RelaunchExe = '$psRelaunchExe'")
        appendLine("\$LogPath = '$psLogPath'")
        appendLine("\$WaitPids = $pidArrayLiteral")
        appendLine()
        appendLine("function Write-UpdateLog([string]\$Message) {")
        appendLine("    try {")
        appendLine("        \$ts = (Get-Date).ToString('yyyy-MM-dd HH:mm:ss')")
        appendLine("        Add-Content -LiteralPath \$LogPath -Value \"[\$ts] \$Message\" -Encoding UTF8")
        appendLine("    } catch {}")
        appendLine("}")
        appendLine()
        appendLine("Write-UpdateLog \"Starting Nuvio portable update -> \$TargetDir\"")
        appendLine()
        appendLine("# Wait up to 30s for running Nuvio JVM + launcher stub processes to exit cleanly.")
        appendLine("\$TargetDirPrefix = \$TargetDir.TrimEnd('\\') + '\\'")
        appendLine("\$deadline = (Get-Date).AddSeconds(30)")
        appendLine("while ((Get-Date) -lt \$deadline) {")
        appendLine("    \$stillRunning = \$false")
        appendLine("    foreach (\$pidToWait in \$WaitPids) {")
        appendLine("        if (Get-Process -Id \$pidToWait -ErrorAction SilentlyContinue) {")
        appendLine("            \$stillRunning = \$true")
        appendLine("        }")
        appendLine("    }")
        appendLine("    \$dirProcs = Get-Process -Name 'Nuvio', 'NuvioApp' -ErrorAction SilentlyContinue | Where-Object {")
        appendLine("        \$_.Path -and \$_.Path.StartsWith(\$TargetDirPrefix, [System.StringComparison]::OrdinalIgnoreCase)")
        appendLine("    }")
        appendLine("    if (\$dirProcs) {")
        appendLine("        \$stillRunning = \$true")
        appendLine("    }")
        appendLine("    if (-not \$stillRunning) {")
        appendLine("        break")
        appendLine("    }")
        appendLine("    Start-Sleep -Milliseconds 250")
        appendLine("}")
        appendLine("Start-Sleep -Milliseconds 500")
        appendLine()
        appendLine("# Mirror new Nuvio files over the portable directory while keeping user data in %AppData%\\Nuvio untouched.")
        appendLine("\$robocopyArgs = @(")
        appendLine("    \$StagingPayloadDir.TrimEnd('\\'),")
        appendLine("    \$TargetDir.TrimEnd('\\'),")
        appendLine("    '/MIR', '/R:10', '/W:1', '/NFL', '/NDL', '/NP',")
        appendLine("    '/XF', 'portable.marker', '.portable', 'nuvio-portable.txt', 'updater-repo.txt'")
        appendLine(")")
        appendLine("& robocopy.exe @robocopyArgs | Out-Null")
        appendLine("\$copyExit = \$LASTEXITCODE")
        appendLine("if (\$copyExit -ge 8) {")
        appendLine("    Write-UpdateLog \"Initial robocopy returned \$copyExit; retrying after 2s...\"")
        appendLine("    Start-Sleep -Seconds 2")
        appendLine("    & robocopy.exe @robocopyArgs | Out-Null")
        appendLine("    \$copyExit = \$LASTEXITCODE")
        appendLine("}")
        appendLine()
        appendLine("if (\$copyExit -ge 8) {")
        appendLine("    Write-UpdateLog \"Portable update failed with robocopy exit code \$copyExit.\"")
        appendLine("    exit \$copyExit")
        appendLine("}")
        appendLine("Write-UpdateLog \"Robocopy mirror succeeded (exit code \$copyExit).\"")
        appendLine()
        appendLine("# Clean up staging directory and downloaded ZIP archive.")
        appendLine("if (Test-Path -LiteralPath \$StagingRootDir) {")
        appendLine("    Remove-Item -LiteralPath \$StagingRootDir -Recurse -Force -ErrorAction SilentlyContinue")
        appendLine("}")
        appendLine("if (Test-Path -LiteralPath \$ZipPath) {")
        appendLine("    Remove-Item -LiteralPath \$ZipPath -Force -ErrorAction SilentlyContinue")
        appendLine("}")
        appendLine()
        appendLine("# Relaunch updated Nuvio portable executable.")
        appendLine("if (Test-Path -LiteralPath \$RelaunchExe) {")
        appendLine("    Write-UpdateLog \"Relaunching \$RelaunchExe\"")
        appendLine("    Start-Process -FilePath \$RelaunchExe -WorkingDirectory \$TargetDir")
        appendLine("} else {")
        appendLine("    Write-UpdateLog \"Relaunch executable not found at \$RelaunchExe\"")
        appendLine("}")
        appendLine()
        appendLine("# Remove temporary updater script.")
        appendLine("if (\$MyInvocation.MyCommand.Path -and (Test-Path -LiteralPath \$MyInvocation.MyCommand.Path)) {")
        appendLine("    Remove-Item -LiteralPath \$MyInvocation.MyCommand.Path -Force -ErrorAction SilentlyContinue")
        appendLine("}")
    }
}

internal fun writeUtf8BomScript(scriptFile: File, scriptContent: String) {
    scriptFile.parentFile?.mkdirs()
    val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    val bodyBytes = scriptContent.toByteArray(StandardCharsets.UTF_8)
    FileOutputStream(scriptFile).use { output ->
        output.write(bom)
        output.write(bodyBytes)
        output.flush()
    }
}

internal fun windowsPortableUpdaterCommand(scriptFile: File): List<String> = listOf(
    "powershell.exe",
    "-NoProfile",
    "-NonInteractive",
    "-ExecutionPolicy",
    "Bypass",
    "-WindowStyle",
    "Hidden",
    "-File",
    scriptFile.absolutePath,
)

internal fun prepareWindowsPortableUpdate(
    zipFile: File,
    portableAppDir: File,
    updatesDir: File,
    waitPids: List<Long>,
): PreparedPortableUpdate {
    val stagingRoot = File(updatesDir, "staging")
    extractZipSafely(zipFile = zipFile, destinationDir = stagingRoot)

    val payloadDir = resolveExtractedPortableRoot(stagingRoot)
        ?: error("Downloaded portable archive does not contain Nuvio.exe and app/ directory.")

    val relaunchExeName = if (File(payloadDir, "Nuvio.exe").isFile) "Nuvio.exe" else "NuvioApp.exe"
    val relaunchExe = File(portableAppDir, relaunchExeName)
    val scriptFile = File(updatesDir, PORTABLE_UPDATE_SCRIPT_NAME)
    val logFile = File(updatesDir, "portable-update.log")

    val scriptContent = buildWindowsPortableUpdateScript(
        targetDir = portableAppDir.absolutePath,
        stagingPayloadDir = payloadDir.absolutePath,
        stagingRootDir = stagingRoot.absolutePath,
        zipPath = zipFile.absolutePath,
        relaunchExePath = relaunchExe.absolutePath,
        logPath = logFile.absolutePath,
        waitPids = waitPids,
    )
    writeUtf8BomScript(scriptFile, scriptContent)

    return PreparedPortableUpdate(
        stagingRootDir = stagingRoot,
        payloadDir = payloadDir,
        scriptFile = scriptFile,
        command = windowsPortableUpdaterCommand(scriptFile),
        workingDir = updatesDir,
    )
}
