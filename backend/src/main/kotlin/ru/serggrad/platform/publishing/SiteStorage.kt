package ru.serggrad.platform.publishing

import ru.serggrad.platform.api.Deployment
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipException
import java.util.zip.ZipFile

class PublishingException(val status: Int, val code: String, message: String) : RuntimeException(message)

data class UploadLimits(
    val archiveBytes: Long = 10L * 1024 * 1024,
    val expandedBytes: Long = 50L * 1024 * 1024,
    val entries: Int = 1000,
)

class SiteStorage(directory: Path, val limits: UploadLimits = UploadLimits()) {
    private val root = Files.createDirectories(directory.toAbsolutePath().normalize()).toRealPath()
    private val staging = Files.createDirectories(root.resolve("staging"))
    private val deployments = Files.createDirectories(root.resolve("deployments"))

    init {
        require(!Files.isSymbolicLink(staging) && !Files.isSymbolicLink(deployments)) {
            "Storage subdirectories must not be symbolic links"
        }
    }

    fun importZip(projectId: String, input: InputStream): Deployment {
        val work = Files.createTempDirectory(staging, "upload-")
        try {
            val archive = work.resolve("upload.zip")
            Files.newOutputStream(archive, CREATE_NEW).use { output ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    total += count
                    if (total > limits.archiveBytes) tooLarge()
                    output.write(buffer, 0, count)
                }
            }
            val unpacked = Files.createDirectory(work.resolve("site"))
            val stats = extract(archive, unpacked)
            val hasIndex = Files.list(unpacked).use { paths ->
                paths.anyMatch { it.fileName.toString() == "index.html" && Files.isRegularFile(it, NOFOLLOW_LINKS) }
            }
            if (!hasIndex) {
                invalid("ZIP must contain index.html at its root")
            }
            val deployment = Deployment(
                UUID.randomUUID().toString(),
                projectId,
                Instant.now().truncatedTo(ChronoUnit.MICROS).toString(),
                stats.first,
                stats.second,
            )
            Files.move(unpacked, deployments.resolve(deployment.id))
            return deployment
        } finally {
            removeStagingDirectory(work)
        }
    }

    private fun extract(archive: Path, directory: Path): Pair<Int, Long> {
        var files = 0
        var bytes = 0L
        var entries = 0
        val seen = hashSetOf<String>()

        val spelling = hashMapOf<String, String>()
        try {
            ZipFile(archive.toFile()).use { zip ->
                val iterator = zip.entries()
                while (iterator.hasMoreElements()) {
                    val entry = iterator.nextElement()
                    if (++entries > limits.entries) tooLarge()
                    val entryName = entry.name.replace('\\', '/')
                    val relative = safeRelative(entryName.removeSuffix("/"))
                        ?: invalid("ZIP contains an unsafe filename")
                    val parts = relative.split('/')
                    for (size in 1..parts.size) {
                        val prefix = parts.take(size).joinToString("/")
                        val key = prefix.lowercase(Locale.ROOT)
                        val previous = spelling.putIfAbsent(key, prefix)
                        if (previous != null && previous != prefix) invalid("ZIP contains case-conflicting paths")
                    }
                    if (!seen.add(relative.lowercase(Locale.ROOT))) invalid("ZIP contains duplicate paths")
                    val target = directory.resolve(relative).normalize()
                    if (!target.startsWith(directory)) invalid("ZIP path escapes the site directory")
                    if (entryName.endsWith('/')) {
                        Files.createDirectories(target)
                    } else {
                        if (entry.size > limits.expandedBytes - bytes) tooLarge()
                        Files.createDirectories(target.parent)
                        val crc = CRC32()
                        var entryBytes = 0L
                        zip.getInputStream(entry).use { source ->
                            Files.newOutputStream(target, CREATE_NEW).use { output ->
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val count = source.read(buffer)
                                    if (count == -1) break
                                    bytes += count
                                    entryBytes += count
                                    if (bytes > limits.expandedBytes) tooLarge()
                                    crc.update(buffer, 0, count)
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        if (entryBytes != entry.size || crc.value != entry.crc) invalid("ZIP entry is corrupted")
                        files++
                    }
                }
            }
        } catch (_: ZipException) {
            invalid("Invalid, encrypted or unsupported ZIP archive")
        } catch (_: IllegalArgumentException) {
            invalid("Invalid ZIP archive")
        } catch (_: java.nio.file.FileAlreadyExistsException) {
            invalid("ZIP contains conflicting file and directory paths")
        } catch (_: java.nio.file.NotDirectoryException) {
            invalid("ZIP contains conflicting file and directory paths")
        }
        return files to bytes
    }

    fun file(deploymentId: String, requestedPath: String): Path? {
        if (canonicalUuid(deploymentId) == null) return null
        val base = deployments.resolve(deploymentId)
        if (!Files.isDirectory(base, NOFOLLOW_LINKS)) return null
        val relative = if (requestedPath.isEmpty()) "index.html" else safeRelative(requestedPath) ?: return null
        var candidate = base.resolve(relative).normalize()
        if (!candidate.startsWith(base)) return null
        if (Files.isDirectory(candidate, NOFOLLOW_LINKS)) candidate = candidate.resolve("index.html")
        if (!Files.isRegularFile(candidate, NOFOLLOW_LINKS)) return null
        val real = candidate.toRealPath()
        return real.takeIf { it.startsWith(base.toRealPath()) }
    }

    fun isAvailable(deployment: Deployment): Boolean {
        if (canonicalUuid(deployment.id) == null) return false
        val base = deployments.resolve(deployment.id)
        try {
            if (file(deployment.id, "index.html") == null) return false
            var fileCount = 0
            var totalBytes = 0L
            Files.walk(base).use { paths ->
                val iterator = paths.iterator()
                while (iterator.hasNext()) {
                    val path = iterator.next()
                    if (Files.isSymbolicLink(path)) return false
                    if (Files.isDirectory(path, NOFOLLOW_LINKS)) continue
                    if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || !Files.isReadable(path)) return false
                    fileCount++
                    totalBytes += Files.size(path)
                    if (fileCount > deployment.fileCount || totalBytes > deployment.totalBytes) return false
                }
            }
            return fileCount == deployment.fileCount && totalBytes == deployment.totalBytes
        } catch (_: java.io.IOException) {
            return false
        } catch (_: java.io.UncheckedIOException) {
            return false
        }
    }

    fun deploymentIds(): Set<String> {
        checkManagedParent(deployments)
        return Files.list(deployments).use { paths ->
            paths.map { it.fileName.toString() }.filter { canonicalUuid(it) == it }.toList().toSet()
        }
    }

    fun removeDeployment(id: String) {
        require(canonicalUuid(id) == id) { "Deployment ID must be a canonical UUID" }
        removeTree(deployments, deployments.resolve(id))
    }

    fun clearStaging() {
        checkManagedParent(staging)
        val abandoned = Files.list(staging).use { paths ->
            paths.filter { it.fileName.toString().startsWith("upload-") }.toList()
        }
        abandoned.forEach(::removeStagingDirectory)
    }

    private fun checkManagedParent(parent: Path) {
        check(Files.isDirectory(parent, NOFOLLOW_LINKS) && parent.toRealPath() == parent) {
            "Storage directory was replaced or redirected"
        }
    }

    private fun removeStagingDirectory(directory: Path) = removeTree(staging, directory)

    private fun removeTree(parent: Path, directory: Path) {
        checkManagedParent(parent)
        val checked = directory.toAbsolutePath().normalize()
        check(checked.parent == parent && checked != root)
        if (!Files.exists(checked, NOFOLLOW_LINKS)) return
        Files.walk(checked).use { paths ->
            paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
        }
    }

    companion object {
        fun safeRelative(value: String): String? {
            if (value.isEmpty() || value.length > 1000 || value.startsWith('/') || '\\' in value) return null
            val parts = value.split('/')
            if (parts.size > 20) return null
            val reserved = Regex("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?")
            if (parts.any { part ->
                    part.isEmpty() || part == "." || part == ".." || part.length > 100 ||
                        part.endsWith('.') || part.endsWith(' ') || reserved.matches(part) ||
                        part.any { it.code < 32 || it in ":*?\"<>|" }
                }
            ) {
                return null
            }
            return value
        }
        private fun invalid(message: String): Nothing = throw PublishingException(400, "INVALID_ZIP", message)
        private fun tooLarge(): Nothing = throw PublishingException(413, "UPLOAD_LIMIT_EXCEEDED", "Archive exceeds upload limits")
    }
}

internal fun canonicalUuid(value: String): String? = try {
    UUID.fromString(value).toString().takeIf { it.equals(value, ignoreCase = true) }
} catch (_: IllegalArgumentException) {
    null
}
