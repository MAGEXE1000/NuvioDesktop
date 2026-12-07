package com.nuvio.app

import com.nuvio.app.features.player.desktop.DesktopHostOs
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import java.io.File

private const val NUVIO_PROTOCOL_SCHEME = "nuvio"
private const val STREMIO_PROTOCOL_SCHEME = "stremio"
private const val HKEY_CURRENT_USER: Long = 0x8000_0001L
private const val KEY_READ: Int = 0x20019
private const val KEY_WRITE: Int = 0x20006
private const val REG_SZ: Int = 1
private const val ERROR_SUCCESS: Int = 0

private interface WindowsAdvapiRegistryLibrary : Library {
    fun RegOpenKeyExW(
        hKey: Pointer?,
        lpSubKey: WString,
        ulOptions: Int,
        samDesired: Int,
        phkResult: PointerByReference,
    ): Int

    fun RegCreateKeyExW(
        hKey: Pointer?,
        lpSubKey: WString,
        reserved: Int,
        lpClass: Pointer?,
        dwOptions: Int,
        samDesired: Int,
        lpSecurityAttributes: Pointer?,
        phkResult: PointerByReference,
        lpdwDisposition: IntByReference?,
    ): Int

    fun RegQueryValueExW(
        hKey: Pointer?,
        lpValueName: WString?,
        lpReserved: Pointer?,
        lpType: IntByReference?,
        lpData: Pointer?,
        lpcbData: IntByReference?,
    ): Int

    fun RegSetValueExW(
        hKey: Pointer?,
        lpValueName: WString?,
        reserved: Int,
        dwType: Int,
        lpData: ByteArray,
        cbData: Int,
    ): Int

    fun RegDeleteTreeW(
        hKey: Pointer?,
        lpSubKey: WString?,
    ): Int

    fun RegCloseKey(hKey: Pointer?): Int
}

private object WindowsRegistryBridge {
    val advapi32: WindowsAdvapiRegistryLibrary? by lazy {
        if (DesktopHostOs.current != DesktopHostOs.WINDOWS) {
            null
        } else {
            runCatching { Native.load("advapi32", WindowsAdvapiRegistryLibrary::class.java) }.getOrNull()
        }
    }

    private fun hkcuPointer(): Pointer = Pointer.createConstant(HKEY_CURRENT_USER)

    fun readHkcuString(subKey: String, valueName: String? = null): String? {
        val lib = advapi32 ?: return null
        val keyRef = PointerByReference()
        val openRc = lib.RegOpenKeyExW(hkcuPointer(), WString(subKey), 0, KEY_READ, keyRef)
        if (openRc != ERROR_SUCCESS) return null
        val hKey = keyRef.value ?: return null
        try {
            val typeRef = IntByReference()
            val sizeRef = IntByReference(0)
            val wName = valueName?.let(::WString)
            val sizeRc = lib.RegQueryValueExW(hKey, wName, null, typeRef, null, sizeRef)
            if (sizeRc != ERROR_SUCCESS || sizeRef.value <= 0) return null
            val byteCount = sizeRef.value
            val buffer = Memory(byteCount.toLong())
            val readRc = lib.RegQueryValueExW(hKey, wName, null, typeRef, buffer, sizeRef)
            if (readRc != ERROR_SUCCESS || typeRef.value != REG_SZ) return null
            val rawBytes = buffer.getByteArray(0L, sizeRef.value.coerceAtMost(byteCount))
            val decoded = String(rawBytes, Charsets.UTF_16LE)
            return decoded.substringBefore('\u0000')
        } finally {
            lib.RegCloseKey(hKey)
        }
    }

    fun writeHkcuString(subKey: String, valueName: String?, value: String): Boolean {
        val lib = advapi32 ?: return false
        val keyRef = PointerByReference()
        val createRc = lib.RegCreateKeyExW(
            hKey = hkcuPointer(),
            lpSubKey = WString(subKey),
            reserved = 0,
            lpClass = null,
            dwOptions = 0,
            samDesired = KEY_WRITE,
            lpSecurityAttributes = null,
            phkResult = keyRef,
            lpdwDisposition = null,
        )
        if (createRc != ERROR_SUCCESS) return false
        val hKey = keyRef.value ?: return false
        return try {
            val encoded = (value + '\u0000').toByteArray(Charsets.UTF_16LE)
            val wName = valueName?.let(::WString)
            lib.RegSetValueExW(hKey, wName, 0, REG_SZ, encoded, encoded.size) == ERROR_SUCCESS
        } finally {
            lib.RegCloseKey(hKey)
        }
    }

    fun deleteHkcuTree(subKey: String): Boolean {
        val lib = advapi32 ?: return false
        return lib.RegDeleteTreeW(hkcuPointer(), WString(subKey)) == ERROR_SUCCESS
    }
}

internal fun isNuvioDesktopExecutable(exePath: String): Boolean {
    val trimmed = exePath.trim().trim('"')
    if (trimmed.isBlank()) return false
    if (!trimmed.endsWith(".exe", ignoreCase = true)) return false
    val fileName = trimmed.substringAfterLast('\\').substringAfterLast('/')
    return !fileName.equals("java.exe", ignoreCase = true) &&
        !fileName.equals("javaw.exe", ignoreCase = true)
}

internal fun formatWindowsProtocolLaunchCommand(exePath: String): String {
    val normalized = exePath.trim().trim('"')
    return "\"$normalized\" \"%1\""
}

internal fun extractCommandExecutablePath(command: String?): String? {
    val trimmed = command?.trim()?.takeIf(String::isNotEmpty) ?: return null
    if (trimmed.startsWith('"')) {
        val endQuote = trimmed.indexOf('"', startIndex = 1)
        if (endQuote > 1) {
            return trimmed.substring(1, endQuote).trim().takeIf(String::isNotEmpty)
        }
    }
    val exeMatch = Regex("""([A-Za-z]:\\[^\r\n"]*?\.exe)""", RegexOption.IGNORE_CASE).find(trimmed)
    if (exeMatch != null) {
        return exeMatch.groupValues[1]
    }
    return trimmed.substringBefore(' ').trim().takeIf(String::isNotEmpty)
}

internal fun shouldRegisterStremioHandler(
    existingCommand: String?,
    exeExists: (String) -> Boolean = { path -> File(path).isFile },
): Boolean {
    val trimmed = existingCommand?.trim()
    if (trimmed.isNullOrEmpty()) return true
    if (trimmed.contains("Nuvio.exe", ignoreCase = true)) return true
    val existingExe = extractCommandExecutablePath(trimmed) ?: return true
    return !exeExists(existingExe)
}

internal fun registerWindowsProtocolHandlers(
    hostOs: DesktopHostOs = DesktopHostOs.current,
    currentExePath: String? = ProcessHandle.current().info().command().orElse(null),
) {
    if (hostOs != DesktopHostOs.WINDOWS) return
    val exePath = currentExePath?.trim()?.trim('"') ?: return
    if (!isNuvioDesktopExecutable(exePath)) return
    if (!File(exePath).isFile) return

    registerHkcuUriScheme(
        scheme = NUVIO_PROTOCOL_SCHEME,
        description = "URL:Nuvio Protocol",
        exePath = exePath,
    )

    val existingStremioCommand = queryHkcuSchemeCommand(STREMIO_PROTOCOL_SCHEME)
    if (shouldRegisterStremioHandler(existingStremioCommand)) {
        registerHkcuUriScheme(
            scheme = STREMIO_PROTOCOL_SCHEME,
            description = "URL:Stremio Addon Protocol",
            exePath = exePath,
        )
    }
}

internal fun queryHkcuSchemeCommand(scheme: String, classesRoot: String = """Software\Classes"""): String? =
    WindowsRegistryBridge.readHkcuString("""$classesRoot\$scheme\shell\open\command""", null)

internal fun registerHkcuUriScheme(
    scheme: String,
    description: String,
    exePath: String,
    classesRoot: String = """Software\Classes""",
): Boolean {
    val baseKey = """$classesRoot\$scheme"""
    val commandKey = """$baseKey\shell\open\command"""
    val launchCommand = formatWindowsProtocolLaunchCommand(exePath)

    val descOk = WindowsRegistryBridge.writeHkcuString(baseKey, null, description)
    val protoOk = WindowsRegistryBridge.writeHkcuString(baseKey, "URL Protocol", "")
    val cmdOk = WindowsRegistryBridge.writeHkcuString(commandKey, null, launchCommand)
    return descOk && protoOk && cmdOk
}

internal fun deleteHkcuUriSchemeTree(scheme: String, classesRoot: String): Boolean =
    WindowsRegistryBridge.deleteHkcuTree("""$classesRoot\$scheme""")
