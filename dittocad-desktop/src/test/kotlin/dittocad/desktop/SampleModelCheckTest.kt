package dittocad.desktop

import org.junit.jupiter.api.Tag
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNull

/**
 * The off-screen UI check on the sample model with no edits named, as the exe's deploy runs it: the model shown, clicked,
 * orbited and chamfered, and a sketch on it opened, renamed and drawn in. In a process of its own, as the edits' windows
 * hold most of a small machine's memory (OwnModelEditsTest).
 */
@Tag("alone")
class SampleModelCheckTest {
    @Test
    fun theSampleModelIsPickedChamferedAndSketchedOn() {
        val folder = File("build/tmp/test-files/sample-model-check").apply {
            deleteRecursively()
            mkdirs()
        }
        val model = File("../samples/sample-model.dittocad").canonicalFile.copyTo(folder.resolve("smoke.dittocad"), overwrite = true)
        assertNull(uiChecked(folder.resolve("model.png").path, listOf(model.path)))
    }
}
