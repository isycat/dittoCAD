package dittocad.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import kotlin.io.path.deleteRecursively
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * A folder of a check's own for one run, named [prefix] and a number, in [parent] (the system's temporary folder): it
 * goes, with all in it, when the run is [close]d, and as the JVM shuts down where it was not. A run killed at a time
 * limit runs neither, so each run made removes first the folders of earlier runs left over [STALE_DAYS] or more ago,
 * never a younger one, which may belong to a run still going.
 */
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
internal class RunFolder(prefix: String, parent: Path = Path.of(System.getProperty("java.io.tmpdir"))) : AutoCloseable {
    val path: Path

    init {
        sweep(parent, prefix)
        path = Files.createTempDirectory(parent, prefix)
    }

    private val hook = Thread({ remove() }, "remove $prefix").also { runCatching { Runtime.getRuntime().addShutdownHook(it) } }

    override fun close() {
        remove()
        runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
    }

    private fun remove() {
        runCatching { path.deleteRecursively() }
    }

    companion object {
        private const val STALE_DAYS = 1L
        private const val SECONDS_PER_DAY = 86_400L

        /** Removes [parent]'s folders named [prefix] and a number, last changed [STALE_DAYS] or more ago. */
        private fun sweep(parent: Path, prefix: String) {
            val before = Instant.now().minusSeconds(STALE_DAYS * SECONDS_PER_DAY)
            runCatching { parent.listDirectoryEntries("$prefix*") }.getOrDefault(emptyList())
                .filter { it.name.removePrefix(prefix).all(Char::isDigit) && Files.isDirectory(it) }
                .filter { runCatching { lastChange(it) < before }.getOrDefault(false) }
                .forEach { runCatching { it.deleteRecursively() } }
        }

        /** When anything in [folder], or the folder itself, last changed. */
        fun lastChange(folder: Path): Instant = Files.walk(folder).use { files ->
            files.map { it.getLastModifiedTime().toInstant() }.reduce { a, b -> maxOf(a, b) }.orElse(Instant.EPOCH)
        }
    }
}
