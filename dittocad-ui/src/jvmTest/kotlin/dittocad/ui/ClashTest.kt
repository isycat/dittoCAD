package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Joining
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Parts placed into each other's space: said in the inspector and drawn in red where they overlap, out of the pointer's reach. */
class ClashTest {
    private val p2 = PartId("P2")

    // Two 10 mm cubes, the second placed half into the first.
    private val document = Document().updatingPart(PartId("P1")) {
        it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first
    }.addingPart("Other").let { (two, other) ->
        two.updatingPart(other) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
    }.let { Joining.placing(it, mapOf(p2 to Transform.translation(Vec3(5.0, 0.0, 0.0)))) }

    // Tests evaluate on their own thread, with nothing beside it: the clashes are searched for when asked.
    private val session = Session(document, "clashing").also {
        it.view.enterPart(null)
        it.searchClashes()
    }

    /**
     * Opening a document waits for no clash: where nothing runs beside the engine, as in the browser or a check that
     * evaluates as it asks, the search is left until asked, and the opening runs no intersection of two parts. Wabeco,
     * opened as 58 parts, waited minutes on its touching parts' intersections, one of them 65 s.
     */
    @Test
    fun anOpeningRunsNoIntersectionOfItsParts() {
        val before = Booleans.runs
        val opened = Session(document, "opened")
        assertEquals(before, Booleans.runs, "no Boolean run to open the document")
        assertEquals(emptyList(), opened.clashes(), "none found yet")
        opened.searchClashes()
        assertEquals(1, opened.clashes().size, "found when asked")
    }

    @Test
    fun aClashPickedFromTheListPicksItsTwoPartsAndIsDrawnAloneInFull() {
        // A third cube placed half into the first the other way: three pairs clash.
        val three = document.addingPart("Third").let { (more, third) ->
            more.updatingPart(third) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
                .let { Joining.placing(it, mapOf(third to Transform.translation(Vec3(0.0, 5.0, 0.0)))) }
        }
        val crowded = Session(three, "crowded").also {
            it.view.enterPart(null)
            it.searchClashes()
        }
        assertEquals(3, crowded.clashes().size)
        val first = crowded.clashes().single { setOf(it.a, it.b) == setOf(PartId("P1"), p2) }
        crowded.showClash(first)
        assertEquals(first, crowded.pickedClash())
        assertEquals(crowded.clashInWords(first), "Part 1 and Other overlap by ${Units.written.length(500.0)}\u00b3")
        val (full, faded) = crowded.clashBodies().partition { it.id.startsWith("$CLASH${crowded.clashes().indexOf(first)}.") }
        assertTrue(full.isNotEmpty() && faded.isNotEmpty())
        assertTrue(faded.all { it.color != full.first().color }, "the other clashes faded")
    }

    @Test
    fun cubesPlacedHalfIntoEachOtherClashAndTheOverlapIsDrawnButNotPicked() {
        assertEquals(listOf("Part 1 and Other overlap by ${Units.written.length(500.0)}\u00b3"), session.clashesOf(p2))
        val overlap = session.view.shown.faces.filter { clashing(it.body) }
        assertTrue(overlap.isNotEmpty(), "drawn")
        assertTrue(overlap.none { session.view.reaches(it) }, "not picked")
        assertFalse(session.view.inPart)
    }

    /**
     * The kernel's intersections run on the evaluation's worker alone: drawing the parts whole, their clashes said and
     * drawn, hovering and asking what can move run no Boolean (Wabeco, opened as parts, froze the window in them).
     */
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun noBooleanRunsOnTheInterfaceThread() = uiTest {
        val before = Booleans.runs
        setContent { App(Workspace(session)) }
        waitForIdle()
        val view = onNodeWithContentDescription("model view")
        val centre = view.fetchSemanticsNode().size.let { Offset(it.width / 2f, it.height / 2f) }
        repeat(FRAMES) {
            view.performMouseInput { moveTo(centre + Offset(it * STEP, 0f)) }
            mainClock.advanceTimeByFrame()
            session.view.shown
            session.clashesOf(null)
        }
        waitForIdle()
        assertEquals(1, session.clashes().size, "the clash found as the parts were made")
        assertEquals(before, Booleans.runs, "no Boolean run as the window drew, hovered and asked")
    }

    /** The clashes a drag keeps while it goes on are found again once it ends: parts dragged apart clash no longer. */
    @Test
    fun clashesAreFoundAgainOnceADragEnds() {
        val drag = { to: Double ->
            session.beginGesture()
            session.changeDocument(Joining.placing(session.document, mapOf(p2 to Transform.translation(Vec3(to, 0.0, 0.0)))))
            assertEquals(emptyList(), session.clashes(), "none said while the drag goes on")
            session.endGesture()
            session.searchClashes()
        }
        drag(20.0)
        assertEquals(emptyList(), session.clashes(), "dragged clear")
        drag(5.0)
        assertEquals(listOf("Part 1 and Other overlap by ${Units.written.length(500.0)}\u00b3"), session.clashesOf(p2), "dragged back")
    }

    private companion object {
        const val FRAMES = 8
        const val STEP = 9f
    }
}
