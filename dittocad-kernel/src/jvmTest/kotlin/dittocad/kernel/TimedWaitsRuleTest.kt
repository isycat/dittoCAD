package dittocad.kernel

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * No test or check waits for a time. A test waits for the thing it needs to happen, on the signal that says it has (a latch, a
 * queue taken from, a future got, an executor's queue run, the work off the window's thread handed back), never by
 * sleeping, polling a clock, or giving up after a while: a wait for a time passes on a fast machine and fails on a slow
 * or busy one, and the result then says something about the machine, not the code. A test that never ends is stopped
 * by the build's one hang guard, which fails it by name and never decides a pass. A test may read a clock to report a
 * time; never to decide when to stop waiting or whether it passed.
 */
class TimedWaitsRuleTest {
    @Test
    fun noTestWaitsForATime() {
        val root = File("..").canonicalFile
        val files = root.listFiles().orEmpty().filter { it.isDirectory && it.name.startsWith("dittocad-") }.sortedBy { it.name }
            .flatMap { module -> File(module, "src").listFiles().orEmpty().filter { it.name.endsWith("Test") || it.name == "test" } }
            .flatMap { tests -> tests.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != SELF }.sortedBy { it.path } } +
            File(root, CHECKS).listFiles().orEmpty().filter { CHECK.matches(it.name) }.sortedBy { it.name }
        // The kernel's own tests are among them: a rule that read nothing would pass whatever the tests did.
        assertTrue(files.any { it.name == "${ArbitraryNumbersRuleTest::class.simpleName}.kt" }, "no tests read from $root")
        assertTrue(files.any { it.name == "UiCheck.kt" }, "no checks read from $root/$CHECKS")
        val found = files.flatMap { file ->
            val lines = file.readLines()
            lines.indices.filter { index ->
                val line = lines[index]
                // A wait's arguments may run onto the next line: each line is read with the one after it, and a wait
                // counts against the line it begins on.
                val read = line + " " + lines.getOrElse(index + 1) { "" }.trim()
                !line.trimStart().startsWith("//") && !line.trimStart().startsWith("*") && !line.startsWith("import ") &&
                    WAITS.any { wait -> wait.findAll(read).any { it.range.first < line.length } }
            }.map { index -> "${file.relativeTo(root).invariantSeparatorsPath}:${index + 1}: ${lines[index].trim()}" }
        }
        assertEquals(emptyList(), found, "wait for what happens, on its signal, never for a time")
    }

    private companion object {
        val SELF = "${TimedWaitsRuleTest::class.simpleName}.kt"

        /**
         * The checks the exe is installed on wait as tests do: the off-screen window's (`--ui-check`, `--ui-edit`), the real
         * window's and the orbit check's (`--orbit-check`) here. The hang guard alone waits for a time. The pointer-rate
         * check is left out: it spaces the mouse's events over a second because that spacing is the rate it measures,
         * which is the input it makes, not a wait for an answer; the orbit check's drags are spaced by it.
         */
        const val CHECKS = "dittocad-desktop/src/main/kotlin/dittocad/desktop"
        val CHECK = Regex("""(Ui|Window)\w*\.kt|OwnerLook\.kt|FrameTime\.kt|PaceCheck\.kt""")
        private const val UNITS =
            """(TimeUnit|NANOSECONDS|MICROSECONDS|MILLISECONDS|SECONDS|MINUTES|HOURS|Duration|\.(nano|micro|milli)?seconds|""" +
                """\.minutes|\.hours|_MILLIS|_SECONDS|_NANOS|millis|nanos|Millis|Nanos)"""
        val WAITS = listOf(
            // Sleeping, spinning, or a coroutine's delay.
            Regex("""(?<![\w])sleep\("""),
            Regex("""\bonSpinWait\("""),
            Regex("""\bparkNanos\(|\bparkUntil\("""),
            Regex("""(?<![\w.])delay\("""),
            // A wait that gives up after a while.
            Regex("""\bwithTimeout(OrNull)?\b"""),
            Regex("""\.(await|acquire|tryAcquire|poll|offer|take|put|get|join|waitFor|wait)\([^)]*$UNITS"""),
            Regex("""\.(join|wait)\(\s*\w"""),
            Regex("""\bawaitTermination\("""),
            // A test's own time limit, which fails it for being slow: the build's hang guard is the only one.
            Regex("""\btestTimeout\s*=(?!\s*Duration\.INFINITE)"""),
            Regex("""@Timeout\b|\bassertTimeout(Preemptively)?\("""),
            Regex("""\brunComposeUiTest\b(?!.*testTimeout\s*=\s*Duration\.INFINITE)"""),
            // Compose's waitUntil looks again on a clock and gives up after one: settleUntil waits on the work itself.
            Regex("""\bwaitUntil\w*\("""),
            Regex("""\badvanceTimeUntil\("""),
            // A deadline: now plus a while, or now compared with one.
            Regex("""(nanoTime|currentTimeMillis)\(\)\s*\+"""),
            Regex("""(nanoTime|currentTimeMillis)\(\)\s*[<>]"""),
            Regex("""(nanoTime|currentTimeMillis)\(\)\s*-\s*\w+\s*[<>]"""),
            Regex("""(hasPassedNow|hasNotPassedNow)\("""),
            Regex("""elapsedNow\(\)\s*[<>]|(?<!-)[<>]=?\s*(System\.)?(nanoTime|currentTimeMillis)\(\)"""),
        )
    }
}
