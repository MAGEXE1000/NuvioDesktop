package com.nuvio.app.features.settings

import com.nuvio.app.features.player.desktop.DesktopHostOs
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WindowsAppShortcutIconUpdaterTest {
    @Test
    fun allAppIconOptionsProvideDesktopIcoAndPngResources() {
        AppIconOption.entries.forEach { option ->
            val ico = WindowsAppShortcutIconUpdater.openResourceStream("icons/app-icon-${option.key}-transparent.ico")
            val png = WindowsAppShortcutIconUpdater.openResourceStream("icons/app-icon-${option.key}-transparent.png")
            assertNotNull(ico, "Missing desktop .ico resource for ${option.key}")
            assertNotNull(png, "Missing desktop .png resource for ${option.key}")
            ico.use { stream ->
                val header = stream.readNBytes(4)
                assertEquals(4, header.size, "ICO header too short for ${option.key}")
                assertEquals(0, header[0].toInt())
                assertEquals(0, header[1].toInt())
                assertEquals(1, header[2].toInt())
            }
            png.use { stream ->
                val header = stream.readNBytes(4)
                assertEquals(4, header.size, "PNG header too short for ${option.key}")
                assertEquals(0x89.toByte(), header[0])
                assertEquals('P'.code.toByte(), header[1])
                assertEquals('N'.code.toByte(), header[2])
                assertEquals('G'.code.toByte(), header[3])
            }
        }
    }

    @Test
    fun extractsIcoAndUpdatesWindowsShortcutIconLocation() {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return

        val tempDir = Files.createTempDirectory("nuvio-shortcut-icon-test-")
        try {
            val icoFile = WindowsAppShortcutIconUpdater.extractIconFile(AppIconOption.GOLD, tempDir)
            assertNotNull(icoFile)
            assertTrue(Files.isRegularFile(icoFile))
            assertTrue(Files.size(icoFile) > 1000L)

            val shortcutPath = tempDir.resolve("Nuvio.lnk")
            val targetExe = tempDir.resolve("Nuvio.exe")
            Files.writeString(targetExe, "stub")

            val escapedLnk = shortcutPath.toAbsolutePath().toString().replace("'", "''")
            val escapedTarget = targetExe.toAbsolutePath().toString().replace("'", "''")
            val createScript = listOf(
                "\$s = New-Object -ComObject WScript.Shell",
                "\$l = \$s.CreateShortcut('$escapedLnk')",
                "\$l.TargetPath = '$escapedTarget'",
                "\$l.Save()",
            ).joinToString("; ")
            val createProc = ProcessBuilder(
                "powershell.exe", "-WindowStyle", "Hidden", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-Command", createScript,
            ).start()
            assertTrue(createProc.waitFor(15, TimeUnit.SECONDS))

            val updated = WindowsAppShortcutIconUpdater.update(
                icon = AppIconOption.GRAPHITE,
                extraShortcuts = listOf(shortcutPath),
            )
            assertNotNull(updated)
            assertTrue(Files.isRegularFile(updated))

            val verifyScript = "\$s = New-Object -ComObject WScript.Shell; (\$s.CreateShortcut('$escapedLnk')).IconLocation"
            val verifyProc = ProcessBuilder(
                "powershell.exe", "-WindowStyle", "Hidden", "-NoProfile", "-NonInteractive",
                "-ExecutionPolicy", "Bypass", "-Command", verifyScript,
            ).redirectErrorStream(true).start()
            val iconLocation = verifyProc.inputStream.bufferedReader().use { it.readText().trim() }
            assertTrue(verifyProc.waitFor(15, TimeUnit.SECONDS))
            assertEquals("${updated.toAbsolutePath()},0", iconLocation)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun instantIconSwitchDoesNotRequireRestartOnWindows() {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return
        assertFalse(AppIconPlatform.requiresCloseConfirmation)
    }

    @Test
    fun extractIconFileIsIdempotentAndLeavesNoTempFiles() {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return

        val tempDir = Files.createTempDirectory("nuvio-icon-idempotent-test-")
        try {
            val first = WindowsAppShortcutIconUpdater.extractIconFile(AppIconOption.EMERALD, tempDir)
            val second = WindowsAppShortcutIconUpdater.extractIconFile(AppIconOption.EMERALD, tempDir)
            assertNotNull(first)
            assertNotNull(second)
            assertEquals(first.toAbsolutePath().normalize(), second.toAbsolutePath().normalize())
            assertTrue(Files.isRegularFile(second))
            val leftoverTmp = Files.list(tempDir).use { entries ->
                entries.filter { it.fileName.toString().endsWith(".tmp") }.count()
            }
            assertEquals(0L, leftoverTmp)
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
