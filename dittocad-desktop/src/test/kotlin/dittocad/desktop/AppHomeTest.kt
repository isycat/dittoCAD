package dittocad.desktop

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A check never keeps its files among the user's: every way of running one has a home of its own. */
class AppHomeTest {
    private val user = "C:/Users/someone"

    @Test
    fun aPersonsRunKeepsItsFilesInTheirHomeAndACheckInOneOfItsOwnRun() {
        assertEquals(Path.of(user, ".dittocad"), appHome(false, user, 7))
        assertEquals(Path.of(user, ".dittocad", "checks", "7"), appHome(true, user, 7))
    }

    /** A check writes nothing in the system's temporary folder, and the runs before it leave nothing behind. */
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    @Test
    fun aCheckStartingTakesAwayEndedRunsAndKeepsItsTemporaryFilesInItsOwn() {
        val home = Files.createTempDirectory("app-home")
        val before = System.getProperty("java.io.tmpdir")
        try {
            val checks = home.resolve(".dittocad/checks")
            listOf("3", "5").forEach { Files.createDirectories(checks.resolve(it)).resolve("errors.log").writeText("x") }
            val own = startCheckHome(home.toString(), 7) { it == 5L }
            assertEquals(checkHome(home.toString(), 7), own)
            assertEquals(own.resolve("temporary").toString(), System.getProperty("java.io.tmpdir"))
            assertFalse(checks.resolve("3").exists(), "a run that ended is gone")
            assertTrue(checks.resolve("5").exists(), "a run still going stays")
            assertTrue(checkFolder("step").startsWith(own), "a step's temporary folder is the run's")
        } finally {
            System.setProperty("java.io.tmpdir", before)
            home.deleteRecursively()
        }
    }

    @Test
    fun everyCheckTheAppCanBeStartedWithIsChecking() {
        val checks = listOf(
            arrayOf("--window-check", "model.dittocad"),
            arrayOf("--ui-check", "out.png"),
            arrayOf("--ui-check", "out.png", "--ui-edit", "move-face"),
            arrayOf("--window-check", "--ui-edit", "move-face"),
            arrayOf("--orbit-check", "5", "model.dittocad"),
            arrayOf("--mcp-check", "model.dittocad"),
        )
        checks.forEach { args -> assertTrue(Launch.of(args).checking, "${args.toList()} is a check") }
        assertFalse(Launch.of(arrayOf("model.dittocad")).checking, "a file opened is not a check")
        assertFalse(Launch.of(emptyArray()).checking)
    }
}
