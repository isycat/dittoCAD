package dittocad.ui

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.Properties
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Choices kept in a properties file at [file], written whole after every change, through a temporary file beside it.
 * A change is kept at once and written on a thread of its own, never on the caller's: a file opened wrote its place in
 * the recent files on the window's thread, which stood in creating and moving the file (PC, 2026-11-26). Changes made
 * faster than they are written are written once, as they then stand. What is written is written before the app ends,
 * and before the file is read again.
 */
class FilePreferences(private val file: Path) : Preferences {
    private val values = Properties().apply {
        settle()
        if (Files.exists(file)) Files.newBufferedReader(file).use(::load)
    }

    override fun get(key: String): String? = synchronized(values) { values.getProperty(key) }

    override fun set(key: String, value: String?) {
        val now = synchronized(values) {
            if (value == null) values.remove(key) else values.setProperty(key, value)
            Properties().also { it.putAll(values) }
        }
        write(file, now)
    }

    internal companion object {
        // What each file is yet to be written as, and the writes asked for and not yet ended.
        private val pending = HashMap<Path, Properties>()
        private val lock = ReentrantLock()
        private val ended = lock.newCondition()
        private var writing = 0

        /** Run on the writing thread before each write: a test's hold on it. */
        @Volatile internal var beforeWrite: () -> Unit = {}

        private val writer = Executors.newSingleThreadExecutor { Thread(it, "dittoCAD preferences").apply { isDaemon = true } }

        init {
            Runtime.getRuntime().addShutdownHook(Thread({ settle() }, "dittoCAD preferences at exit"))
        }

        private fun write(file: Path, values: Properties) {
            lock.withLock {
                val asked = pending.put(file, values) == null
                if (!asked) return
                writing++
            }
            writer.execute {
                try {
                    beforeWrite()
                    val now = lock.withLock { pending.remove(file) } ?: return@execute
                    Files.createDirectories(file.toAbsolutePath().parent)
                    val written = file.resolveSibling("${file.fileName}.writing")
                    Files.newBufferedWriter(written).use { now.store(it, null) }
                    Files.move(written, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (failed: java.io.IOException) {
                    System.err.println("The preferences were not written to $file: $failed")
                } finally {
                    lock.withLock {
                        writing--
                        ended.signalAll()
                    }
                }
            }
        }

        /** Waits for every write asked for to end: a file read is read as last written. */
        internal fun settle() = lock.withLock {
            while (writing > 0) ended.await()
        }
    }
}
