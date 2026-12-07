package com.nuvio.app.features.settings

import com.nuvio.app.core.nativeopt.WindowsRustCore
import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.features.player.desktop.DesktopHostOs
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

internal object WindowsAppShortcutIconUpdater {
    private const val NonElevatedTimeoutSeconds = 20L
    private const val ElevatedTimeoutSeconds = 60L

    fun updateAsync(icon: AppIconOption, onComplete: () -> Unit) {
        Thread({
            try {
                update(icon)
            } finally {
                onComplete()
            }
        }, "Nuvio Windows app icon updater").apply { isDaemon = false }.start()
    }

    fun update(icon: AppIconOption, extraShortcuts: List<Path> = emptyList()): Path? {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return null
        return runCatching {
            val iconFile = extractIconFile(icon) ?: return@runCatching null
            val shortcuts = (shortcutPaths() + extraShortcuts.asSequence())
                .map { it.toAbsolutePath().normalize() }
                .distinct()
                .filter(Files::isRegularFile)
                .toList()
            if (shortcuts.isEmpty()) {
                WindowsRustCore.notifyShellIconChange()
                return@runCatching iconFile
            }
            val elevatedRoots = listOfNotNull(
                envPath("PUBLIC")?.resolve("Desktop"),
                envPath("ProgramData")?.resolve("Microsoft/Windows/Start Menu"),
                envPath("ALLUSERSPROFILE")?.resolve("Microsoft/Windows/Start Menu"),
            ).map { it.toAbsolutePath().normalize() }.distinct()
            val elevated = shortcuts.filter { shortcut ->
                elevatedRoots.any { root -> shortcut.startsWith(root) }
            }
            val userShortcuts = shortcuts.filterNot(elevated::contains)
            if (userShortcuts.isNotEmpty()) {
                setShortcutIconsBatch(userShortcuts, iconFile, elevated = false)
            }
            if (elevated.isNotEmpty()) {
                setShortcutIconsBatch(elevated, iconFile, elevated = true)
            }
            WindowsRustCore.notifyShellIconChange()
            iconFile
        }.getOrNull()
    }

    fun extractIconFile(
        icon: AppIconOption,
        iconDirectory: Path? = defaultIconDirectory(),
    ): Path? {
        val dir = iconDirectory ?: return null
        val resourceName = "icons/app-icon-${icon.key}-transparent.ico"
        return runCatching {
            Files.createDirectories(dir)
            val iconFile = dir.resolve("app-icon-${icon.key}-transparent.ico")
            openResourceStream(resourceName)?.use { input ->
                val tmp = dir.resolve("app-icon-${icon.key}-transparent.ico.tmp")
                Files.copy(input, tmp, StandardCopyOption.REPLACE_EXISTING)
                runCatching {
                    Files.move(tmp, iconFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                }.getOrElse {
                    Files.move(tmp, iconFile, StandardCopyOption.REPLACE_EXISTING)
                }
            } ?: return@runCatching null
            iconFile
        }.getOrNull()
    }

    fun defaultIconDirectory(): Path? {
        val localAppData = envPath("LOCALAPPDATA")
            ?: envPath("USERPROFILE")?.resolve("AppData/Local")
            ?: DesktopStorage.rootDir
        return localAppData.resolve("Nuvio/icons")
    }

    fun openResourceStream(resourceName: String): InputStream? {
        val trimmed = resourceName.removePrefix("/")
        return WindowsAppShortcutIconUpdater::class.java.getResourceAsStream("/$trimmed")
            ?: WindowsAppShortcutIconUpdater::class.java.classLoader?.getResourceAsStream(trimmed)
            ?: Thread.currentThread().contextClassLoader?.getResourceAsStream(trimmed)
    }

    private fun shortcutPaths(): Sequence<Path> = sequence {
        val userProfile = envPath("USERPROFILE")
        val appData = envPath("APPDATA") ?: userProfile?.resolve("AppData/Roaming")
        val publicDir = envPath("PUBLIC")
        val programData = envPath("ProgramData") ?: envPath("ALLUSERSPROFILE")

        val searchDirs = listOfNotNull(
            userProfile?.resolve("Desktop"),
            appData?.resolve("Microsoft/Windows/Start Menu/Programs"),
            appData?.resolve("Microsoft/Windows/Start Menu/Programs/Nuvio"),
            appData?.resolve("Microsoft/Internet Explorer/Quick Launch/User Pinned/TaskBar"),
            appData?.resolve("Microsoft/Internet Explorer/Quick Launch"),
            publicDir?.resolve("Desktop"),
            programData?.resolve("Microsoft/Windows/Start Menu/Programs"),
            programData?.resolve("Microsoft/Windows/Start Menu/Programs/Nuvio"),
        )

        searchDirs.forEach { dir ->
            yield(dir.resolve("Nuvio.lnk"))
            if (Files.isDirectory(dir)) {
                runCatching {
                    Files.list(dir).use { entries ->
                        entries
                            .filter { p ->
                                Files.isRegularFile(p) &&
                                    p.fileName.toString().endsWith(".lnk", ignoreCase = true) &&
                                    p.fileName.toString().contains("Nuvio", ignoreCase = true)
                            }
                            .toList()
                    }
                }.getOrNull()?.forEach { yield(it) }
            }
        }
    }

    private fun envPath(name: String): Path? =
        System.getenv(name)
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let(Path::of)

    private fun setShortcutIconsBatch(
        shortcuts: List<Path>,
        iconFile: Path,
        elevated: Boolean,
    ) {
        if (shortcuts.isEmpty()) return
        runCatching {
            val dollar = '$'
            val iconPath = iconFile.toAbsolutePath().toString().replace("'", "''")
            val paths = shortcuts.joinToString(",") { "'${it.toAbsolutePath().toString().replace("'", "''")}'" }
            val script = listOf(
                "${dollar}icon = '${iconPath},0'",
                "${dollar}shell = New-Object -ComObject WScript.Shell",
                "${dollar}shortcuts = @(${paths})",
                "${dollar}shortcuts | ForEach-Object {",
                "    if (Test-Path -LiteralPath ${dollar}_) {",
                "        ${dollar}shortcut = ${dollar}shell.CreateShortcut(${dollar}_)",
                "        ${dollar}shortcut.IconLocation = ${dollar}icon",
                "        ${dollar}shortcut.Save()",
                "    }",
                "}",
            ).joinToString("\n")
            val scriptFile = Files.createTempFile("nuvio-icon-update-", ".ps1")
            try {
                Files.writeString(scriptFile, script)
                val escapedScriptPath = scriptFile.toAbsolutePath().toString().replace("'", "''")
                if (elevated) {
                    val launcher = "Start-Process powershell.exe -Verb RunAs -WindowStyle Hidden -Wait -ArgumentList " +
                        "@('-WindowStyle','Hidden','-NoProfile','-NonInteractive','-ExecutionPolicy','Bypass','-File','${escapedScriptPath}')"
                    runPowerShell(
                        ProcessBuilder(
                            "powershell.exe", "-WindowStyle", "Hidden", "-NoProfile", "-NonInteractive",
                            "-ExecutionPolicy", "Bypass", "-Command", launcher,
                        ).start(),
                        ElevatedTimeoutSeconds,
                    )
                } else {
                    runPowerShell(
                        ProcessBuilder(
                            "powershell.exe", "-WindowStyle", "Hidden", "-NoProfile", "-NonInteractive",
                            "-ExecutionPolicy", "Bypass", "-File", scriptFile.toAbsolutePath().toString(),
                        ).start(),
                        NonElevatedTimeoutSeconds,
                    )
                }
            } finally {
                Files.deleteIfExists(scriptFile)
            }
        }
    }

    private fun runPowerShell(process: Process, timeoutSeconds: Long) {
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
        }
    }
}
