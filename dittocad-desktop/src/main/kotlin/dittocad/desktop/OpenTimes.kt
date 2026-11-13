package dittocad.desktop

import dittocad.ui.OpenTime
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * How long the files opened took, newest last, kept in [file] as one line each with when it opened and how long the
 * JVM had run by then (cold opens come soon after launch); the last [KEPT] only, so the record never grows.
 */
class OpenTimes(private val file: Path) {
    fun record(time: OpenTime) {
        val line = "${LocalDateTime.now().format(STAMP)} ${uptime()} ms after launch: $time"
        println(line)
        runCatching {
            val before = if (Files.exists(file)) Files.readAllLines(file) else emptyList()
            Files.createDirectories(file.parent)
            Files.write(file, (before + line).takeLast(KEPT))
        }
    }

    // How long the process has run: java.lang.management is left out of the exe's runtime.
    private fun uptime() = ProcessHandle.current().info().startInstant()
        .map { java.time.Duration.between(it, java.time.Instant.now()).toMillis() }.orElse(-1L)

    private companion object {
        const val KEPT = 100
        val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    }
}
