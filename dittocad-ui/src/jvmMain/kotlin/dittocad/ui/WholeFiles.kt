package dittocad.ui

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** What a file being written is called beside the one it replaces: git is told to pass over it in a project. */
internal const val WRITING = ".writing"

/** [file] made [bytes], whole and on the disk: written beside it first, so it holds what it held or all of [bytes]. */
internal fun writeWhole(file: Path, bytes: ByteArray) {
    val writing = file.resolveSibling("${file.fileName}$WRITING")
    try {
        writeFlushed(writing, bytes)
        moveOver(writing, file)
        file.toAbsolutePath().parent?.let(::flushDirectory)
    } finally {
        Files.deleteIfExists(writing)
    }
}

/** [bytes] written to [file] and on the disk when this returns. */
internal fun writeFlushed(file: Path, bytes: ByteArray) {
    FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING).use { channel ->
        val left = java.nio.ByteBuffer.wrap(bytes)
        while (left.hasRemaining()) channel.write(left)
        channel.force(true)
    }
}

/** [from] in the place of [to], in one step. */
internal fun moveOver(from: Path, to: Path) {
    Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

/** The names in [directory] on the disk, where its system flushes a directory: Windows opens none, and keeps a journal of names. */
internal fun flushDirectory(directory: Path) {
    try {
        FileChannel.open(directory, StandardOpenOption.READ).use { it.force(true) }
    } catch (_: IOException) {
        return
    }
}

/**
 * One reading or writing of a project at a time, in this run and, through the lock the system holds on [file], in every
 * other: a project is never read, or its cut-off save settled, in the middle of another window's save. The system lets go
 * of the lock of a run that is killed. Without a [file], this run's alone.
 */
internal class ProjectTurn(private val file: Path?) {
    @Throws(IOException::class)
    fun <T> taken(work: () -> T): T = turn.withLock {
        if (file == null) return work()
        Files.createDirectories(file.toAbsolutePath().parent)
        FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel -> channel.lock().use { work() } }
    }

    private companion object {
        val turn = ReentrantLock()
    }
}
