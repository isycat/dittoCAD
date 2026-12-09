package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import java.util.concurrent.Executor
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * An edge picked, Fillet, then Enter, pressed as the window hands keys over, to whatever has the keyboard: the fillet
 * is kept and its tool and its radius are closed, whether the fillet is evaluated yet or still being made. The engine's
 * work is stepped through here, so an evaluation can be held open while the key is pressed.
 */
@OptIn(ExperimentalTestApi::class)
class FilletEnterTest {
    private val waiting = ArrayDeque<Runnable>()
    private val handed = ArrayDeque<() -> Unit>()
    private val engine = EngineThread(deliver = handed::addLast, engine = Executor(waiting::addLast))

    @AfterTest
    fun closeEngine() = engine.close()

    private fun runEngine() {
        while (waiting.isNotEmpty() || handed.isNotEmpty()) {
            while (waiting.isNotEmpty()) waiting.removeFirst().run()
            while (handed.isNotEmpty()) handed.removeFirst()()
        }
    }

    private val block = BodyId("F1")

    /** A block on the stepped engine, evaluated, one of its top edges picked, shown in the window. */
    private fun ComposeUiTest.picked(): Pair<Session, Workspace> {
        val session =
            Session(
                Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first,
                "block",
                evaluations = engine,
            )
        runEngine()
        val (top, side) = FaceName("F1.top") to FaceName("F1.side0")
        val edge = Blends.edgesBetween(session.evaluation.solids.getValue(block), top, side).first()
        session.view.select(Selection.Edges(listOf(EdgeKey(block.value, edge, setOf(top, side)))))
        val workspace = Workspace(session)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        return session to workspace
    }

    /** Enter pressed and let go where the keyboard is, as the window hands it over: the window itself where nothing has it. */
    private fun ComposeUiTest.enter() {
        val focused = onAllNodes(isFocused())
        val at = if (focused.fetchSemanticsNodes().isEmpty()) onAllNodes(hasTestTag(APP_ROOT)).onFirst() else focused.onFirst()
        at.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
    }

    private fun assertClosedAndKept(session: Session) {
        assertNull(session.view.operation, "the fillet's tool is closed")
        assertNull(session.view.editingSize, "its radius is closed")
        assertNull(session.view.opening, "nothing waits to open")
        assertEquals(1, session.part.features.count { it.definition is BlendFeature }, "the fillet is kept")
    }

    @Test
    fun enterInTheRadiusOpenedClosesTheFillet() = uiTest {
        val (session, workspace) = picked()
        assertTrue(workspace.runCommand(Commands.FILLET))
        waitForIdle()
        runEngine()
        waitForIdle()
        assertEquals(SizeField.RADIUS.label, session.view.editingSize ?: session.view.opening?.field?.label, "its radius opens")
        enter()
        runEngine()
        waitForIdle()
        assertClosedAndKept(session)
    }

    /** Enter reaching the keymap while the radius is open on the model, the keyboard not in its box, closes both. */
    @Test
    fun enterOnTheWindowWithTheRadiusOpenClosesTheFilletAndItsRadius() = uiTest {
        val (session, workspace) = picked()
        assertTrue(workspace.runCommand(Commands.FILLET))
        waitForIdle()
        runEngine()
        waitForIdle()
        assertEquals(SizeField.RADIUS.label, session.view.editingSize, "its radius opens on the model")
        assertTrue(workspace.runKeys("Enter"))
        waitForIdle()
        assertClosedAndKept(session)
    }

    @Test
    fun enterPressedWhileTheFilletIsStillBeingMadeClosesIt() = uiTest {
        val (session, workspace) = picked()
        assertTrue(workspace.runCommand(Commands.FILLET))
        waitForIdle()
        assertTrue(session.evaluating, "the fillet is still being made")
        enter()
        runEngine()
        waitForIdle()
        assertClosedAndKept(session)
    }
}
