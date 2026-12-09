package dittocad.ui

import java.io.File
import java.nio.file.Path

/**
 * The files [DesktopFiles] has the system watch now, and how many times the system has said each was written: what a
 * check that writes a file the window watches waits on, the watch first and then the system's word, never a time.
 */
class FileWatch {
    private val lock = Object()

    /** Each file watched, by how many watches hold it. Guarded by [lock]. */
    private val watched = HashMap<Path, Int>()

    /** How many times the system has said each file watched was written. Guarded by [lock]. */
    private val heard = HashMap<Path, Int>()

    internal fun watching(files: Collection<Path>) = synchronized(lock) {
        files.forEach { watched.merge(it, 1, Int::plus) }
        lock.notifyAll()
    }

    internal fun unwatched(files: Collection<Path>) = synchronized(lock) {
        files.forEach { file -> watched.computeIfPresent(file) { _, holds -> (holds - 1).takeIf { it > 0 } } }
    }

    internal fun heard(file: Path) = synchronized(lock) {
        heard.merge(file, 1, Int::plus)
        lock.notifyAll()
    }

    /** How many times the system has said [file] was written. */
    fun heardOf(file: File): Int = synchronized(lock) { heard[file.absoluteFile.toPath()] ?: 0 }

    /** Waits until [file] is watched. */
    fun awaitWatched(file: File) = synchronized(lock) {
        while (file.absoluteFile.toPath() !in watched) lock.wait()
    }

    /** Waits until the system has said [file] was written more than [times] times. */
    fun awaitHeard(file: File, times: Int) = synchronized(lock) {
        while ((heard[file.absoluteFile.toPath()] ?: 0) <= times) lock.wait()
    }
}
