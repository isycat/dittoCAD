package dittocad.ui

import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.PreviewEdit
import dittocad.model.evaluation.PreviewRefits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Let go, a dragged part stays drawn where it was dragged to until its full result comes: it never jumps back first. */
class PreviewOnReleaseTest {
    private val base = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm"))
    private val face = FaceReference("${base.second.value}.top")
    private val waiting = ArrayDeque<() -> Unit>()
    private val stepped = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }
    }

    // Moves the face as a refit would: what is drawn during the drag stands where the pointer took it.
    private val moved = object : PreviewRefits {
        override fun refit(edit: PreviewEdit): Body? = (edit as? PreviewEdit.Move)
            ?.let { (Shells.moveFace(it.from, it.face, it.distance, it.tolerance) as? Outcome.Done)?.value }

        override fun made(edit: PreviewEdit, result: Body) = Unit

        override fun endGesture() = Unit
    }

    private fun drawnHeight(session: Session) = session.view.shown.faces.maxOf { shown ->
        shown.face.edges.maxOf { it.startVertex.position.z }
    }

    @Test
    fun releaseUsesTheFullEvaluationAlreadyStartedForThisValue() = countRelease(inTool = false)

    @Test
    fun releaseInsideAToolAlsoUsesTheRunningEvaluation() = countRelease(inTool = true)

    private fun countRelease(inTool: Boolean) {
        var runs = 0
        var release: (() -> Unit)? = null
        val counted = object : Evaluations {
            override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
                waiting.addLast {
                    runs++
                    val made = ended(work)
                    release?.also { release = null }?.invoke()
                    done(made)
                }
            }
        }
        val session = Session(Document.of(base.first), "plate", evaluations = counted, refits = moved)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        if (inTool) session.toolEdit.open()
        session.beginGesture()
        session.change(base.first.adding("move", FaceMoveFeature(face, "2 mm")).first)
        waiting.removeFirst()()
        assertTrue(session.evaluation.provisional)
        val before = runs
        release = {
            session.endGesture()
            assertFalse(session.evaluation.provisional)
            assertEquals(22.0, drawnHeight(session), 1e-9)
        }
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        assertEquals(1, runs - before)
        assertFalse(session.evaluating)
        assertEquals(26_400.0, session.evaluation.solids.values.single().properties.volume, 1e-6)
    }

    @Test
    fun undoDiscardsTheReleasedDrawingBeforeTheEngineAnswers() {
        val session = Session(Document.of(base.first), "plate", evaluations = stepped, refits = moved)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        session.beginGesture()
        session.change(base.first.adding("move", FaceMoveFeature(face, "2 mm")).first)
        waiting.removeFirst()()
        session.endGesture()
        assertEquals(22.0, drawnHeight(session), 1e-9)
        assertEquals(24_000.0, session.evaluation.solids.values.single().properties.volume, 1e-6)
        session.undo()
        assertEquals(20.0, drawnHeight(session), 1e-9)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        assertEquals(20.0, drawnHeight(session), 1e-9)
    }

    @Test
    fun whatWasDraggedStaysDrawnUntilTheFullResultComes() {
        val session = Session(Document.of(base.first), "plate", evaluations = stepped, refits = moved)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        session.beginGesture()
        session.change(base.first.adding("move", FaceMoveFeature(face, "2 mm")).first)
        waiting.removeFirst()()
        assertEquals(22.0, drawnHeight(session), 1e-9)
        session.endGesture()
        assertEquals(22.0, drawnHeight(session), 1e-9, "the part jumps back as it is let go")
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        assertEquals(22.0, drawnHeight(session), 1e-9)
        assertFalse(session.evaluation.provisional)
    }

    private val post = ExtrudeFeature(ProfileDefinition.Rectangle("4 mm", "4 mm"), "5 mm", origin = listOf("60 mm", "0 mm", "0 mm"))

    private fun raised(by: Int, part: Part = base.first) = part.adding("move", FaceMoveFeature(face, "$by mm")).first

    // A session on [part] whose top was just dragged up 2 mm and let go, its full result still to come.
    private fun letGo(part: Part = base.first): Session {
        val session = Session(Document.of(part), "plate", evaluations = stepped, refits = moved)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        session.beginGesture()
        session.change(raised(2, part))
        waiting.removeFirst()()
        session.endGesture()
        assertEquals(22.0, drawnHeight(session), 1e-9)
        return session
    }

    @Test
    fun releaseAndAnotherGrabPlaceNoOtherPartsAgain() {
        for (count in listOf(10, 1_000)) {
            val others = (2..count + 1).map { Part(id = PartId("P$it"), name = "Part $it") }
            val document = Document(parts = listOf(base.first) + others, nextPart = count + 2)
            val session = Session(document, "plate", evaluations = stepped, refits = moved)
            while (waiting.isNotEmpty()) waiting.removeFirst()()
            session.beginGesture()
            session.change(raised(2))
            waiting.removeFirst()()
            assertTrue(session.evaluation.provisional)
            assertEquals(22.0, drawnHeight(session), 1e-9)
            val placed = session.view.placesWorked
            assertTrue(placed >= count)
            session.endGesture()
            assertEquals(22.0, drawnHeight(session), 1e-9)
            session.beginGesture()
            session.change(raised(3))
            assertEquals(22.0, drawnHeight(session), 1e-9)
            assertEquals(placed, session.view.placesWorked)
            session.endGesture()
            while (waiting.isNotEmpty()) waiting.removeFirst()()
            assertEquals(23.0, drawnHeight(session), 1e-9)
        }
    }

    @Test
    fun takingTheHandleBackBeforeReleaseDropsItsPreviewAtOnce() {
        val session = Session(Document.of(base.first), "plate", evaluations = stepped, refits = moved)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        session.beginGesture()
        session.change(raised(2))
        waiting.removeFirst()()
        assertTrue(session.evaluation.provisional)
        assertEquals(22.0, drawnHeight(session), 1e-9)
        session.backToGestureStart()
        session.endGesture()
        assertFalse(session.evaluation.provisional)
        assertEquals(20.0, drawnHeight(session), 1e-9)
        while (waiting.isNotEmpty()) {
            waiting.removeFirst()()
            assertEquals(20.0, drawnHeight(session), 1e-9)
        }
    }

    @Test
    fun cancellingAToolDropsItsReleasedPreviewImmediately() {
        val session = Session(Document.of(base.first), "plate", evaluations = stepped, refits = moved)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        session.toolEdit.open()
        session.beginGesture()
        session.change(raised(2))
        waiting.removeFirst()()
        session.endGesture()
        assertEquals(22.0, drawnHeight(session), 1e-9)
        session.toolEdit.cancel()
        assertEquals(20.0, drawnHeight(session), 1e-9)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        assertEquals(20.0, drawnHeight(session), 1e-9)
    }

    @Test
    fun aDragBegunAgainAtOnceStartsFromWhatIsDrawn() {
        val session = letGo()
        session.beginGesture()
        assertEquals(22.0, drawnHeight(session), 1e-9, "the part jumps back as it is taken again")
        session.change(raised(3))
        assertEquals(22.0, drawnHeight(session), 1e-9, "the part jumps back at the first step")
        assertFalse(session.madeFrom.evaluation.provisional)
        assertFalse(session.evaluation.provisional)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        assertEquals(23.0, drawnHeight(session), 1e-9)
    }

    @Test
    fun anEditMadeBeforeTheFullResultLeavesWhatWasDraggedDrawn() {
        val session = letGo()
        // As a link made by snapping is written once the drag has ended.
        session.amended = Document.of(raised(2).adding("post", post).first)
        assertEquals(22.0, drawnHeight(session), 1e-9, "the part jumps back as the link is made")
    }

    @Test
    fun aBodyHiddenBeforeTheFullResultIsHiddenAtOnce() {
        val session = letGo(base.first.adding("post", post).first)
        val drawn = session.view.shown.faces.size
        val other = session.evaluation.bodies.keys.single { it.creator != base.second }
        session.hiding = session.hiding.copy(bodies = session.hiding.bodies + other)
        assertEquals(drawn / 2, session.view.shown.faces.size, "the body hidden is still drawn")
        assertEquals(22.0, drawnHeight(session), 1e-9)
        assertEquals(22.0, session.view.painted.faces.maxOf { it.face.edges.maxOf { edge -> edge.startVertex.position.z } }, 1e-9)
    }
}
