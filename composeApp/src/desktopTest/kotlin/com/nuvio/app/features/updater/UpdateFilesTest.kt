package com.nuvio.app.features.updater

import org.junit.Assume.assumeTrue
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse

class UpdateFilesTest {
    @Test
    fun `cleanup preserves unrelated files and never descends into directories`() = inTempDirectory { root ->
        val cache = updateDirectory(root)
        val old = cache.resolve("Nuvio-Windows-x64-0.1.44-beta.msi")
        val partial = cache.resolve("Nuvio-Windows-x64-0.1.43-beta.msi.part")
        val pending = Files.createTempFile(cache, "Nuvio-update-", ".part")
        val nested = Files.createDirectory(cache.resolve("Nuvio-shared.msi")).resolve("appinfo_log.txt")
        val keep = listOf(nested, cache.resolve("Other.msi"), cache.resolve("Nuvio-notes.part"), pending)
        (keep + listOf(old, partial)).forEach { it.writeText("preserve") }

        clearOldUpdates(cache, listOf(".msi"), pending)

        assertFalse(old.exists())
        assertFalse(partial.exists())
        keep.forEach { assertEquals("preserve", it.readText()) }
    }

    @Test
    fun `a redirected update directory is rejected`() = inTempDirectory { root ->
        val outside = Files.createDirectory(root.resolve("other"))
        val link = root.resolve("updates")
        val created = createDirectoryLink(link, outside)
        assumeTrue("Host does not allow creating symlinks or NTFS junctions", created)
        try {
            assertFails { updateDirectory(root) }
        } finally {
            removeLinkOnly(link)
        }
    }

    @Test
    fun `cleanup skips links to other files and folders`() = inTempDirectory { root ->
        val cache = updateDirectory(root)
        val file = root.resolve("personal.txt")
        file.writeText("preserve")
        val dirLink = cache.resolve("Nuvio-other.msi")
        val dirLinkCreated = createDirectoryLink(dirLink, root)
        val fileLink = cache.resolve("Nuvio-old.msi")
        val fileLinkCreated = createFileSymlink(fileLink, file)
        assumeTrue("Host does not allow creating symlinks or NTFS junctions", dirLinkCreated || fileLinkCreated)
        try {
            clearOldUpdates(cache, listOf(".msi"), cache.resolve("pending.part"))

            if (fileLinkCreated) assertEquals("preserve", fileLink.readText())
            if (dirLinkCreated) assertEquals("preserve", dirLink.resolve("personal.txt").readText())
        } finally {
            if (fileLinkCreated) removeLinkOnly(fileLink)
            if (dirLinkCreated) removeLinkOnly(dirLink)
        }
    }

    private fun removeLinkOnly(link: Path) {
        runCatching { Files.deleteIfExists(link) }
        if (Files.exists(link, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            runCatching {
                ProcessBuilder("cmd.exe", "/c", "rmdir", link.toAbsolutePath().toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start()
                    .waitFor()
            }
        }
    }

    private fun createFileSymlink(link: Path, target: Path): Boolean = try {
        Files.createSymbolicLink(link, target)
        true
    } catch (_: FileSystemException) {
        false
    } catch (_: UnsupportedOperationException) {
        false
    }

    private fun createDirectoryLink(link: Path, target: Path): Boolean {
        if (createFileSymlink(link, target)) return true
        val isWindows = System.getProperty("os.name").orEmpty().contains("win", ignoreCase = true)
        if (!isWindows) return false
        return runCatching {
            val process = ProcessBuilder(
                "cmd.exe",
                "/c",
                "mklink",
                "/J",
                link.toAbsolutePath().toString(),
                target.toAbsolutePath().toString(),
            )
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            process.waitFor() == 0 && Files.exists(link)
        }.getOrDefault(false)
    }

    @OptIn(ExperimentalPathApi::class)
    private fun inTempDirectory(test: (Path) -> Unit) {
        val root = Files.createTempDirectory("update-test")
        try {
            test(root)
        } finally {
            root.deleteRecursively()
        }
    }
}
