package com.nuvio.app

import com.nuvio.app.features.addons.addonHttpRetryDelayMs
import com.nuvio.app.features.addons.isRetryableAddonHttpStatus
import com.nuvio.app.features.addons.shouldUseBrowserFallbackOnRetry
import com.nuvio.app.features.player.desktop.DesktopHostOs
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WindowsProtocolHandlerRegistrarTest {
    @Test
    fun `formats quoted launch command with exact placeholder`() {
        assertEquals(
            """"C:\Users\Mauren\AppData\Local\Nuvio\Nuvio.exe" "%1"""",
            formatWindowsProtocolLaunchCommand("""C:\Users\Mauren\AppData\Local\Nuvio\Nuvio.exe"""),
        )
        assertEquals(
            """"C:\Program Files\Nuvio\Nuvio.exe" "%1"""",
            formatWindowsProtocolLaunchCommand(""""C:\Program Files\Nuvio\Nuvio.exe""""),
        )
    }

    @Test
    fun `round trips hkcu scheme registration via advapi32`() {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) return
        val testRoot = """Software\NuvioTestProtocol_${UUID.randomUUID()}"""
        val fakeExe = """C:\Temp\Nuvio\Nuvio.exe"""
        try {
            val registered = registerHkcuUriScheme(
                scheme = "stremio",
                description = "URL:Stremio Addon Protocol",
                exePath = fakeExe,
                classesRoot = testRoot,
            )
            assertTrue(registered, "Advapi32 HKCU protocol registration should succeed without UAC")
            assertEquals(
                """"C:\Temp\Nuvio\Nuvio.exe" "%1"""",
                queryHkcuSchemeCommand("stremio", classesRoot = testRoot),
            )
        } finally {
            deleteHkcuUriSchemeTree("stremio", classesRoot = testRoot)
            deleteHkcuUriSchemeTree("", classesRoot = testRoot)
        }
    }
    @Test
    fun `accepts packaged exe and rejects java launchers`() {
        assertTrue(isNuvioDesktopExecutable("""C:\Users\Mauren\Documents\nuvio\releases\Nuvio\Nuvio.exe"""))
        assertTrue(isNuvioDesktopExecutable(""""C:\Program Files\Nuvio\Nuvio.exe""""))
        assertFalse(isNuvioDesktopExecutable("""C:\Program Files\Java\jdk-25\bin\java.exe"""))
        assertFalse(isNuvioDesktopExecutable("""C:\Program Files\Java\jdk-25\bin\javaw.exe"""))
        assertFalse(isNuvioDesktopExecutable(""))
    }

    @Test
    fun `extracts quoted and unquoted command paths cleanly`() {
        assertEquals(
            """C:\Program Files\Nuvio\Nuvio.exe""",
            extractCommandExecutablePath(""""C:\Program Files\Nuvio\Nuvio.exe" "%1""""),
        )
        assertEquals(
            """C:\Users\Mauren\AppData\Local\Programs\Stremio\stremio.exe""",
            extractCommandExecutablePath("""C:\Users\Mauren\AppData\Local\Programs\Stremio\stremio.exe %1"""),
        )
    }

    @Test
    fun `registers stremio scheme only when unset owned by nuvio or orphaned`() {
        assertTrue(shouldRegisterStremioHandler(null) { true })
        assertTrue(shouldRegisterStremioHandler("") { true })
        assertTrue(shouldRegisterStremioHandler(""""C:\Nuvio\Nuvio.exe" "%1"""") { true })
        assertTrue(shouldRegisterStremioHandler(""""C:\Missing\stremio.exe" "%1"""") { false })
        assertFalse(shouldRegisterStremioHandler(""""C:\Program Files\Stremio\stremio.exe" "%1"""") { true })
    }

    @Test
    fun `retries transient addon http errors including 504 with browser fallback`() {
        assertTrue(isRetryableAddonHttpStatus(504))
        assertTrue(isRetryableAddonHttpStatus(502))
        assertTrue(isRetryableAddonHttpStatus(503))
        assertTrue(isRetryableAddonHttpStatus(429))
        assertTrue(isRetryableAddonHttpStatus(408))
        assertFalse(isRetryableAddonHttpStatus(404))

        assertTrue(shouldUseBrowserFallbackOnRetry(504))
        assertTrue(shouldUseBrowserFallbackOnRetry(403))
        assertFalse(shouldUseBrowserFallbackOnRetry(404))

        assertEquals(750L, addonHttpRetryDelayMs(0))
        assertEquals(1500L, addonHttpRetryDelayMs(1))
    }
}
