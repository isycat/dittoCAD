package dittocad.ui

import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.Ray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Report 578: looked at whole, a part picked is grabbed and dragged where it is pressed on one of its faces; the drag is one undo step, and Escape while it goes on takes it back. A press on anything not picked is the
 * view's: it orbits.
 */
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class PartGrabTest {
    @Test
    fun pressedAndDraggedInTheViewThePartMoves() = uiTest {
        session.view.camera = session.view.camera.turnedTo(Vec3(0.3, -1.0, 1.0).normalized())
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        val middle = Vec3(45.0, 5.0, 10.0)
        val at = assertNotNull(session.view.camera.project(middle, size.width, size.height)).pixel
        val from = androidx.compose.ui.geometry.Offset(at.x.toFloat(), at.y.toFloat())
        session.view.select(Selection.Part(right))
        waitForIdle()
        val before = session.document
        view.performMouseInput {
            moveTo(from)
            press()
            repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(10f, 0f)) }
            release()
        }
        waitForIdle()
        assertTrue(session.document != before, "moved: ${session.view.selection}")
        assertEquals(Selection.Part(right), session.view.selection)
    }

    @Test
    fun aClickOnAPartPickedMakesNothingAnew() = uiTest {
        // A press let go where it went down is a click: no drag begins, so the drawing and what the pointer looks things
        // up in stay as they are (the RC buggy's clicks took up to 108 ms, each making them twice).
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        session.view.select(Selection.Part(right))
        waitForIdle()
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        val at = assertNotNull(session.view.camera.project(Vec3(45.0, 5.0, 10.0), size.width, size.height)).pixel
        val made = session.view.picks.made
        val drawing = session.view.drawing
        repeat(3) {
            mainClock.advanceTimeBy(1_000)
            view.performMouseInput { click(androidx.compose.ui.geometry.Offset(at.x.toFloat(), at.y.toFloat())) }
            waitForIdle()
        }
        assertEquals(made, session.view.picks.made, "nothing made anew to pick in")
        assertTrue(drawing === session.view.drawing, "the drawing as it was")
        assertEquals(Selection.Part(right), session.view.selection)
    }

    @Test
    fun aDragOnAPartNotPickedOrbitsTheViewAndMovesNothing() = uiTest {
        Workspace(session).let { made -> setContent { DittoScreen(made) } }
        waitForIdle()
        val view = onNodeWithContentDescription("model view")
        val size = view.fetchSemanticsNode().size
        val at = assertNotNull(session.view.camera.project(Vec3(45.0, 5.0, 10.0), size.width, size.height)).pixel
        val before = session.document
        val camera = session.view.camera
        view.performMouseInput {
            moveTo(androidx.compose.ui.geometry.Offset(at.x.toFloat(), at.y.toFloat()))
            press()
            repeat(8) { moveBy(androidx.compose.ui.geometry.Offset(10f, 0f)) }
            release()
        }
        waitForIdle()
        assertEquals(before, session.document, "nothing moved")
        assertTrue(session.view.camera != camera, "the view turned")
    }

    private val session = Session(Part(), "doc").apply {
        add("left", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm"))
        addPart()
        add("right", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("40 mm", "0 mm", "0 mm")))
        view.enterPart(null)
        view.select(Selection.Empty)
    }
    private val right = session.document.parts.last().id
    private val top = session.view.shown.faces.first { session.view.drawing.partOf(it.body) == right && it.face.name.value.endsWith("top") }
    private val down = Vec3(0.0, 0.0, -1.0)

    private fun grab(): PartDrag {
        session.view.select(Selection.Part(right))
        return assertNotNull(session.partDragAt(Pick.OnFace(top), Ray(Vec3(45.0, 5.0, 100.0), down), Vec3.Z), "grabbed picked")
    }

    // Where the right part's top is drawn.
    private fun rightX() = session.view.shown.faces.first {
        session.view.drawing.partOf(it.body) == right &&
            it.name.value.endsWith("top")
    }
        .bounds.minX

    @Test
    fun aPartPickedIsGrabbedAndTheDragIsOneUndo() {
        val history = session.historyLength
        val drag = grab()
        session.dragPart(drag, Ray(Vec3(65.0, 5.0, 100.0), down))
        session.endGesture()
        assertEquals(60.0, rightX(), 1e-6, "moved 20 along x")
        assertEquals(Selection.Part(right), session.view.selection, "picked as it moved")
        assertEquals(history + 1, session.historyLength, "one step")
        session.undo()
        assertEquals(40.0, rightX(), 1e-6, "one undo puts it back")
    }

    @Test
    fun escapeWhileDraggingTakesItBackAndTheRestOfTheDragDoesNothing() {
        val workspace = Workspace(session)
        val before = session.document
        val history = session.historyLength
        val drag = grab()
        session.dragPart(drag, Ray(Vec3(65.0, 5.0, 100.0), down))
        assertTrue(workspace.runCommand(Commands.BACK), "Escape")
        assertEquals(before, session.document, "taken back")
        session.dragPart(drag, Ray(Vec3(80.0, 5.0, 100.0), down))
        session.endGesture()
        assertEquals(before, session.document, "the rest of the drag moves nothing")
        assertEquals(history, session.historyLength, "and leaves nothing to undo")
    }

    @Test
    fun anEdgeOrAVertexOfThePartPickedGrabsNothingSoAPressBesideItOrbits() {
        // An edge or a vertex is picked a few pixels off the part: a press there is beside it, and the view's.
        val edge = Pickables(session.view.shown).edges.map { it.key }.first { session.view.drawing.partOf(it.body) == right }
        val vertex = Pickables(session.view.shown).vertices.keys.first { session.view.drawing.partOf(it.body) == right }
        session.view.select(Selection.Part(right))
        listOf(Pick.OnEdge(edge), Pick.OnVertex(vertex)).forEach { pick ->
            assertNull(session.partDragAt(pick, Ray(Vec3(45.0, 5.0, 100.0), down), Vec3.Z), "nothing grabbed by $pick")
        }
    }

    @Test
    fun aPressOnAPartNotPickedGrabsNothingSoTheViewOrbits() {
        assertNull(session.partDragAt(Pick.OnFace(top), Ray(Vec3(45.0, 5.0, 100.0), down), Vec3.Z))
        session.view.select(Selection.Part(session.document.parts.first().id))
        assertNull(session.partDragAt(Pick.OnFace(top), Ray(Vec3(45.0, 5.0, 100.0), down), Vec3.Z), "nor with another part picked")
    }

    @Test
    fun withinAPartNothingIsGrabbed() {
        session.view.enterPart(right)
        assertNull(session.partDragAt(Pick.OnFace(top), Ray(Vec3(45.0, 5.0, 100.0), down), Vec3.Z))
    }
}
