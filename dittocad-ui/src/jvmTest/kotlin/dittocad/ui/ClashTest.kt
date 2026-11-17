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
import dittocad.viewport.Annotation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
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

    // A third cube placed half into the first the other way: three pairs clash.
    private val three = document.addingPart("Third").let { (more, third) ->
        more.updatingPart(third) { it.adding("cube", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm")).first }
            .let { Joining.placing(it, mapOf(third to Transform.translation(Vec3(0.0, 5.0, 0.0)))) }
    }

    /**
     * The search runs once for each change of the model, then stops: a pair of two parts unchanged, standing where they
     * stood, keeps its answer. Moving one part of three asks its two pairs and not the third; moving it clear asks none;
     * turning the view asks none. On Wabeco the search began again whole at every edit and kept most of a core busy
     * for minutes, the view turning meanwhile.
     */
    @Test
    fun onlyThePairsOfWhatChangedAreAskedAgainAndTurningTheViewAsksNone() {
        val crowded = Session(three, "crowded").also {
            it.view.enterPart(null)
            it.searchClashes()
        }
        val third = crowded.document.parts.last().id
        assertEquals(3, crowded.clashes().size)
        val found = crowded.clashing
        val settled = Booleans.runs

        crowded.view.turning = Vec3(1.0, 1.0, 0.0)
        crowded.view.shown
        assertNull(crowded.clashSearch, "no search left by a view turned")
        assertEquals(settled, Booleans.runs, "turning the view runs no Boolean")
        assertSame(found, crowded.clashing)

        crowded.changeDocument(Joining.placing(crowded.document, mapOf(third to Transform.translation(Vec3(0.0, 6.0, 0.0)))))
        crowded.searchClashes()
        assertEquals(settled + 2, Booleans.runs, "the moved part's two pairs, and not the pair that stood")
        assertEquals(3, crowded.clashes().size)

        crowded.changeDocument(Joining.placing(crowded.document, mapOf(third to Transform.translation(Vec3(0.0, 60.0, 0.0)))))
        assertNull(crowded.clashSearch, "moved clear, no pair is left to ask")
        assertEquals(settled + 2, Booleans.runs)
        assertEquals(listOf("Part 1 and Other overlap by ${Units.written.length(500.0)}\u00b3"), crowded.clashesOf(null))
    }

    /**
     * A pair the kernel needs long for does not hold up the pairs after it: each is given a budget of the kernel's
     * work first, counted, and what it does not suffice for is asked to its end once every other pair has its answer,
     * said meanwhile to be still compared, never to be clear.
     */
    @Test
    fun aPairOverItsBudgetIsAskedLastAndSaidToBeStillCompared() {
        val opened = Session(three, "budgeted")
        val search = Clashing.Search(opened.document, {
            opened.resultOf(it).evaluation
        }, assertNotNull(opened.placing), before = null, budget = 0)
        repeat(3) { search.step() }
        assertTrue(search.settling && !search.done, "every pair asked once, none to its end")
        val meanwhile = search.found()
        assertEquals(emptyList(), meanwhile.clashes)
        assertEquals(3, meanwhile.uncompared.count { it.failure == null }, "still to be compared, not clear")
        while (!search.done) search.step()
        assertEquals(6, search.asked)
        assertEquals(3, search.found().clashes.size)
        assertEquals(emptyList(), search.found().uncompared)
    }

    /** A search dropped stops, the pair it is in the middle of included, and a later one stands for it. */
    @Test
    fun aSearchDroppedAsksNoMore() {
        val opened = Session(three, "dropped")
        val search = Clashing.Search(opened.document, { opened.resultOf(it).evaluation }, assertNotNull(opened.placing), before = null)
        search.step()
        search.drop()
        assertTrue(search.done)
        val before = Booleans.runs
        search.step()
        assertEquals(before, Booleans.runs, "no pair asked once dropped")
        assertEquals(1, search.found().clashes.size, "what was found before it was dropped")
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

    @Test
    fun aClashIsSaidOnTheModelOverItsOverlapWithNothingPickedWithItsPartAndWithItsPair() {
        // Nothing picked: the clash said over the middle of the overlap, 5 to 10 along X.
        session.view.select(null)
        val said = annotationsOf(session).filterIsInstance<Annotation.Note>().single()
        assertEquals(session.clashInWords(session.clashes().single()), said.text)
        assertTrue((said.at - Vec3(7.5, 5.0, 5.0)).length < 1e-6, "over the overlap: ${said.at}")
        // The second part picked whole: its clash said with how it can move.
        session.view.select(Selection.Part(p2))
        assertTrue(said in annotationsOf(session))
        // The two picked: their clash said, and no clearance, as they touch.
        session.view.select(Selection.Rows(listOf(Selection.Part(PartId("P1")), Selection.Part(p2))))
        assertEquals(listOf(said), annotationsOf(session))
    }
}
