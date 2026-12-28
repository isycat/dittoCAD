package dittocad.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import dittocad.kernel.topology.FaceName
import dittocad.model.document.Document
import dittocad.model.document.Part
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Rounded edges of an imported file that are nearly Fillets are asked about once for them all, in a notice that waits
 * while the model is worked on: made Fillets in one step to undo, highlighted, or left as they are.
 */
@OptIn(ExperimentalTestApi::class)
class NearFilletsTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)

    // Stands for a true recognition: two of the plate's sides, and an edit that is seen.
    private val plate = session.document.parts.first().id
    private val sides = session.view.shown.facesOf("F1").map { it.name }.take(2)
    private val edges = sides.mapIndexed { at, face -> RoundedEdge(plate, "F1", setOf(face), DEVIATION / (at + 1)) }
    private var left = 0
    private val asked = NearFillets(edges) { document ->
        RoundedEdgesMade(document.updatingPart(document.parts.first().id) { it.copy(name = MADE) }, left)
    }

    private fun asking(test: suspend androidx.compose.ui.test.ComposeUiTest.() -> Unit) = uiTest {
        session.nearFillets = asked
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        test()
    }

    private fun link(name: String) = hasText(name) and hasAnyAncestor(hasTestTag(NEAR_FILLETS))

    @Test
    fun itSaysHowManyAndHowFarOffAtMost() {
        assertEquals("2 rounded edges are up to 0.03 mm off a true fillet. Make them Fillets?", asked.question)
        val one = NearFillets(listOf(RoundedEdge(plate, "F1", setOf(FaceName("a")), 0.0071))) { RoundedEdgesMade(it, 0) }
        assertEquals("One rounded edge is up to 0.008 mm off a true fillet. Make it a Fillet?", one.question)
        assertEquals("0.007 mm", Units.shown.length(toOneDigitUp(0.007)), "never more than it is where it is said exactly")
        assertEquals("0.1 mm", Units.shown.length(toOneDigitUp(0.096)))
    }

    @Test
    fun madeFilletsTheyAreOneStepToUndoAndAskedNoMore() = asking {
        assertTrue(onNode(hasTestTag(NEAR_FILLETS)).getBoundsInRoot().let { it.bottom - it.top } <= ONE_LINE, "one compact line")
        val steps = session.undoSteps.size
        onNode(link("Make them Fillets")).performClick()
        waitForIdle()
        assertEquals(MADE, session.document.parts.first().name)
        assertEquals(steps + 1, session.undoSteps.size)
        onNode(hasTestTag(NEAR_FILLETS)).assertDoesNotExist()
        session.undo()
        waitForIdle()
        assertEquals(SampleModel.document(), session.part)
        onNode(hasTestTag(NEAR_FILLETS)).assertDoesNotExist()
    }

    @Test
    fun highlightedTheyArePickedAndTheQuestionStands() = asking {
        onNode(link("Highlight them")).performClick()
        waitForIdle()
        assertEquals(sides, (session.view.selection as Selection.Faces).faces.map { it.name })
        assertNotNull(session.nearFillets)
        assertEquals(SampleModel.document(), session.part, "nothing changed")
    }

    @Test
    fun leftTheyStayAsTheyAreBesideAnyOtherNotice() = uiTest {
        session.nearFillets = asked
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        workspace.notices.notify(workspace.shown, Notice("2 sketches left out", failed = false))
        waitForIdle()
        onNode(hasTestTag(NOTICE)).assertExists()
        onNode(link("Leave them")).performClick()
        waitForIdle()
        assertNull(session.nearFillets)
        assertEquals(SampleModel.document(), session.part)
        onNode(hasTestTag(NOTICE)).assertExists("the other notice is its own")
    }

    @Test
    fun whatCannotBeMadeAFilletIsSaid() = asking {
        left = 1
        onNode(link("Make them Fillets")).performClick()
        waitForIdle()
        onNode(hasText("1 of 2 rounded edges could not be made Fillets. They stay as they are in the file.")).assertExists()
    }

    /** Asked for while the document is changed, they are made of it as it then is, and the change is kept. */
    @Test
    fun anEditMadeMeanwhileIsKept() {
        val waiting = ArrayDeque<() -> Unit>()
        val slowly = object : Evaluations by EvaluateNow {
            override fun <T : Any> runOpeningBehind(work: () -> T, done: (T) -> Unit) {
                waiting += { done(work()) }
            }
        }
        val slow = Session(Document.of(SampleModel.document()), SampleModel.TITLE, evaluations = slowly)
        uiTest {
            slow.nearFillets = asked
            val workspace = Workspace(slow)
            setContent { DittoScreen(workspace) }
            waitForIdle()
            onNode(link("Make them Fillets")).performClick()
            waitForIdle()
            onNode(hasText("Making Fillets…")).assertExists()
            slow.setParameter("hole", "6 mm")
            waitForIdle()
            repeat(2) {
                waiting.removeFirst()()
                waitForIdle()
            }
            assertEquals(MADE, slow.document.parts.first().name)
            assertEquals("6 mm", slow.part.parameters.first { it.name == "hole" }.expression)
            assertNull(slow.nearFillets)
        }
    }

    private companion object {
        const val DEVIATION = 0.03
        const val MADE = "made"
        val ONE_LINE = 40.dp
    }
}
