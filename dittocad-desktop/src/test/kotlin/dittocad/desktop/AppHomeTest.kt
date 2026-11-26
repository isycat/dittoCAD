package dittocad.desktop

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A check never keeps its files among the user's: every way of running one has a home of its own. */
class AppHomeTest {
    private val user = "C:/Users/someone"
    private val temporary = "C:/Temp"

    @Test
    fun aPersonsRunKeepsItsFilesInTheirHomeAndACheckInOneOfItsOwn() {
        assertEquals(Path.of(user, ".dittocad"), appHome(false, user, temporary))
        assertEquals(Path.of(temporary, "dittocad-check-home"), appHome(true, user, temporary))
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
