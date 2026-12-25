package ru.serggrad.platform.publishing

import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

internal fun zipBytes(vararg files: Pair<String, String>): ByteArray {
    val output = ByteArrayOutputStream()
    ZipOutputStream(output).use { zip ->
        files.forEach { (name, text) ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
    }
    return output.toByteArray()
}

class SiteStorageTest {
    @TempDir lateinit var root: Path
    private val projectId = UUID.randomUUID().toString()

    @Test
    fun `extracts assets and reopening storage finds immutable deployment`() {
        val storage = SiteStorage(root)
        val deployment = storage.importZip(projectId, zipBytes("index.html" to "Hello", "assets/app.js" to "alert(1)").inputStream())
        assertEquals(2, deployment.fileCount)
        assertEquals(13L, deployment.totalBytes)
        val reopened = SiteStorage(root)
        assertEquals("Hello", Files.readString(reopened.file(deployment.id, "")!!))
        assertEquals("alert(1)", Files.readString(reopened.file(deployment.id, "assets/app.js")!!))
        assertNull(reopened.file(deployment.id, "../upload.zip"))
        assertNull(reopened.file(deployment.id, "missing.css"))
        assertEquals(0L, Files.list(root.resolve("staging")).use { it.count() })
    }

    @Test
    fun `rejects unsafe portable paths and cleans failed uploads`() {
        val storage = SiteStorage(root)
        val names = listOf(
            "../escape.txt", "/absolute.txt", "C:/escape.txt", "a\\..\\b.txt", "a/../b.txt",
            "\\absolute.txt", "C:\\escape.txt", "\\\\server\\share\\file.txt",
            "a//b", "CON", "nul.txt", "file:stream", "name.", "name ", "./index.html",
        )
        names.forEach { name ->
            val error = assertFailsWith<PublishingException>(name) {
                storage.importZip(projectId, zipBytes("index.html" to "valid", name to "bad").inputStream())
            }
            assertEquals(400, error.status, name)
        }
        assertEquals(0L, Files.list(root.resolve("staging")).use { it.count() })
        assertEquals(0L, Files.list(root.resolve("deployments")).use { it.count() })
        assertFalse(Files.exists(root.resolve("escape.txt")))
    }

    @Test
    fun `rejects malformed missing-index and case-conflicting archives`() {
        val storage = SiteStorage(root)
        val valid = zipBytes("index.html" to "valid")
        val invalid = listOf(
            "not a zip".toByteArray(), valid.copyOf(valid.size / 2), zipBytes(),
            zipBytes("folder/index.html" to "nested"),
            zipBytes("INDEX.HTML" to "wrong case"),
            zipBytes("index.html" to "one", "INDEX.html" to "two"),
            zipBytes("index.html" to "one", "assets/a.css" to "a", "ASSETS/b.css" to "b"),
            zipBytes("index.html" to "one", "asset" to "file", "asset/a.css" to "conflict"),
            zipBytes("index.html" to "one", "assets/a.js" to "a", "assets\\a.js" to "b"),
        )
        invalid.forEach { archive ->
            assertEquals(
                400,
                assertFailsWith<PublishingException> {
                    storage.importZip(projectId, archive.inputStream())
                }.status,
            )
        }
    }

    @Test
    fun `imports Windows ZIP paths and serves assets with URL separators`() {
        val storage = SiteStorage(root)
        val deployment = storage.importZip(
            projectId,
            zipBytes(
                "index.html" to "Hello",
                "assets\\" to "",
                "assets\\app.js" to "alert(1)",
            ).inputStream(),
        )
        assertEquals(2, deployment.fileCount)
        assertEquals(13L, deployment.totalBytes)
        assertEquals("alert(1)", Files.readString(storage.file(deployment.id, "assets/app.js")!!))
        assertNull(storage.file(deployment.id, "assets\\app.js"))
    }

    @Test
    fun `enforces compressed expanded and entry count limits`() {
        val cases = listOf(
            UploadLimits(archiveBytes = 32) to zipBytes("index.html" to "hello"),
            UploadLimits(expandedBytes = 8) to zipBytes("index.html" to "x".repeat(10000)),
            UploadLimits(entries = 1) to zipBytes("index.html" to "ok", "app.js" to "ok"),
        )
        cases.forEachIndexed { index, (limits, zip) ->
            val storage = SiteStorage(root.resolve("case$index"), limits)
            assertEquals(
                413,
                assertFailsWith<PublishingException> {
                    storage.importZip(projectId, zip.inputStream())
                }.status,
            )
        }
    }

    @Test
    fun `availability detects missing index and truncated assets`() {
        val storage = SiteStorage(root)
        val deployment = storage.importZip(projectId, zipBytes("index.html" to "Hello", "style.css" to "body{}").inputStream())
        assertTrue(storage.isAvailable(deployment))
        Files.writeString(storage.file(deployment.id, "style.css")!!, "")
        assertFalse(storage.isAvailable(deployment))
        Files.writeString(storage.file(deployment.id, "style.css")!!, "body{}")
        assertTrue(storage.isAvailable(deployment))
        Files.delete(storage.file(deployment.id, "index.html")!!)
        assertFalse(storage.isAvailable(deployment))
    }
}
