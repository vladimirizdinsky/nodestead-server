package io.github.vladimirizdinsky.nodestead.server.users

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions

/** Durable, owner-only file writes: fsync'd temp file + atomic move + fsync of the directory. */
internal object DurableFile {
    /** Replaces [file] with [content] so that a crash or power cut leaves either the old or the new content. */
    fun write(file: Path, content: ByteArray) {
        val dir = file.toAbsolutePath().parent
        Files.createDirectories(dir)
        val temp = Files.createTempFile(dir, "${file.fileName}.", ".tmp")
        try {
            restrictToOwner(temp)
            FileChannel.open(temp, WRITE).use { channel ->
                val buffer = ByteBuffer.wrap(content)
                while (buffer.hasRemaining()) channel.write(buffer)
                // Content on disk before the move, so a power cut never leaves an empty or truncated file.
                channel.force(true)
            }
            try {
                Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file, REPLACE_EXISTING)
            }
            syncDirectory(dir)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    /** Makes the rename durable. Not every platform can open a directory (e.g. Windows); there it is skipped. */
    private fun syncDirectory(dir: Path) {
        val channel = try {
            FileChannel.open(dir, READ)
        } catch (_: IOException) {
            return
        }
        channel.use { it.force(true) }
    }

    private fun restrictToOwner(path: Path) {
        if ("posix" in path.fileSystem.supportedFileAttributeViews()) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
        }
    }
}
