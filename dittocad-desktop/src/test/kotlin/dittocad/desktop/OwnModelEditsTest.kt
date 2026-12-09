package dittocad.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The edits the off-screen UI check makes on the sample model, each building what it needs, run before every push as
 * the exe's deploy runs them: all of them one after another on one window, and those that need a window of their own
 * alone. Their names are in tools/deploy/own-model-edits.txt.
 */
class OwnModelEditsTest {
    private val root = File("..").canonicalFile
    private val folder = File("build/tmp/test-files/own-model-edits").apply {
        deleteRecursively()
        mkdirs()
    }
    private val model = root.resolve("samples/sample-model.dittocad").copyTo(folder.resolve("smoke.dittocad"), overwrite = true).path

    @Test
    fun everyEditOnTheSampleModelStands() {
        val edits = root.resolve("tools/deploy/own-model-edits.txt").readLines().map(String::trim).filter(String::isNotEmpty)
        assertTrue(edits.isNotEmpty(), "edits named")
        assertNull(uiChecked(folder.resolve("together.png").path, listOf(model), edits))
    }

    @Test
    fun theHoldMenusStandInAWindowOfTheirOwn() {
        assertNull(uiChecked(folder.resolve("hold.png").path, listOf(model), listOf(HOLD_MENUS)))
    }
}
