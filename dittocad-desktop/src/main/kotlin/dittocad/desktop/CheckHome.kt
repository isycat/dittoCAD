package dittocad.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import kotlin.io.path.deleteRecursively
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * Where a check's run keeps everything it writes: a folder of its own in the user's dittoCAD folder,
 * `~/.dittocad/checks/<process>`, never among the user's own files and never in a hidden system folder such as the
 * temporary one (everything dittoCAD keeps lives in `.dittocad`). Its errors, reports, preferences
 * and timings go there, and so does every temporary file its steps make: the JVM's temporary folder points into it.
 */
internal fun checkHome(userHome: String, process: Long): Path = Path.of(userHome, ".dittocad", CHECKS, process.toString())

/**
 * Makes this process's check home, with its temporary folder, and points the JVM's temporary folder at it, before any
 * check or library asks for one. The folders of check runs that have ended go first, so only this run's and those of
 * runs still going stay: what a run wrote can be looked at until the next check starts, and nothing piles up.
 */
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
internal fun startCheckHome(
    userHome: String = System.getProperty("user.home"),
    process: Long = ProcessHandle.current().pid(),
    running: (Long) -> Boolean = { ProcessHandle.of(it).map(ProcessHandle::isAlive).orElse(false) },
): Path {
    val home = checkHome(userHome, process)
    runCatching { home.parent.listDirectoryEntries() }.getOrDefault(emptyList())
        .filter { it != home && it.name.toLongOrNull()?.let(running) != true }
        .forEach { runCatching { it.deleteRecursively() } }
    val temporary = Files.createDirectories(home.resolve(TEMPORARY))
    System.setProperty("java.io.tmpdir", temporary.toString())
    return home
}

/**
 * Points the JVM's temporary folder, where libraries unpack their native parts, at `~/.dittocad/temporary`, before any of
 * them asks for one, so no run of a person's writes in the system's. What is in it unused for [STALE_DAYS] goes first; a
 * file in use, Windows keeps.
 */
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
internal fun startTemporary(userHome: String = System.getProperty("user.home"), now: Instant = Instant.now()): Path {
    val temporary = Files.createDirectories(appHome(false, userHome).resolve(TEMPORARY))
    val before = now.minus(Duration.ofDays(STALE_DAYS))
    runCatching { temporary.listDirectoryEntries() }.getOrDefault(emptyList())
        .filter { runCatching { RunFolder.lastChange(it) < before }.getOrDefault(false) }
        .forEach { runCatching { it.deleteRecursively() } }
    System.setProperty("java.io.tmpdir", temporary.toString())
    return temporary
}

private const val STALE_DAYS = 7L
private const val CHECKS = "checks"
private const val TEMPORARY = "temporary"

/**
 * A new folder named [prefix] and a number in the check's temporary folder. The JVM fixes the temporary folder its own
 * `createTempDirectory` uses as it starts, so a check asks here, where it is read as [startCheckHome] set it.
 */
internal fun checkFolder(prefix: String): Path = Files.createTempDirectory(Path.of(System.getProperty("java.io.tmpdir")), prefix)
