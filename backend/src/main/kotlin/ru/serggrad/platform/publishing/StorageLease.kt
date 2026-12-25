package ru.serggrad.platform.publishing

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE

class StorageLease(directory: Path) : AutoCloseable {
    private val root = Files.createDirectories(directory.toAbsolutePath().normalize()).toRealPath()
    private val channel = FileChannel.open(root.resolve(".landlord.lock"), CREATE, WRITE, NOFOLLOW_LINKS)
    private val lock = try {
        checkNotNull(channel.tryLock()) { "DATA_DIR is already used by another LandLord process" }
    } catch (failure: Exception) {
        channel.close()
        throw IllegalStateException("Cannot exclusively lock DATA_DIR; stop the other LandLord process", failure)
    }

    override fun close() {
        try {
            lock.release()
        } finally {
            channel.close()
        }
    }
}
