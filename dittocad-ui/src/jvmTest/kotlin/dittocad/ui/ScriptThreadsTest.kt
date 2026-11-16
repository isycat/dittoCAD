package dittocad.ui

import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The window and the engine each run scripts on their own runner, which runs one script at a time: the window asking
 * whether a script converts, at every step of a drag, while the engine runs the document's scripts on its own thread,
 * failed both with "a script started while another was running" (owner reports 481, 486).
 */
class ScriptThreadsTest {
    private val session = Session(Part().adding("block", CodeFeature(BLOCK)).first, "block")

    @Test
    fun theWindowsScriptQuestionsNeverRunOnTheEnginesRunner() {
        val engine = session.engineScripts.compilations
        assertTrue(engine > 0, "the engine ran the block's script")
        session.view.select(Selection.Feature(FeatureId("F1")))
        session.selectedConverts()
        assertTrue(session.conversions.scripts.compilations > 0, "it was asked beside the window, on a runner of its own")
        assertEquals(engine, session.engineScripts.compilations, "and never on the engine's")
    }

    private companion object {
        const val BLOCK = "val block by volume(box(10.mm, 10.mm, 10.mm))\n"
    }
}
