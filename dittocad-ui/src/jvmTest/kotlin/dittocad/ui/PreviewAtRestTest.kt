package dittocad.ui

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.PreviewEdit
import dittocad.model.evaluation.PreviewRefits
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PreviewAtRestTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val base = Part().adding("plate", plate)
    private val face = FaceReference("${base.second.value}.top")
    private val waiting = ArrayDeque<() -> Unit>()
    private var holdRelease = false
    private val queue = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) {
            if (holdRelease) runApart(work, done) else done(ended(work))
        }

        override fun <T : Any> runApart(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }
    }

    private val previous = object : PreviewRefits {
        var ended = 0

        override fun refit(edit: PreviewEdit): Body = edit.from

        override fun made(edit: PreviewEdit, result: Body) = Unit

        override fun endGesture() {
            ended++
        }
    }

    private fun raised(by: Int) = base.first.adding("move", FaceMoveFeature(face, "$by mm")).first

    private fun start() = Session(Document.of(base.first), "plate", evaluations = queue, refits = previous).apply {
        beginGesture()
        change(raised(2))
        waiting.removeFirst()()
        assertTrue(evaluation.provisional)
        assertEquals(24_000.0, evaluation.solids.values.single().properties.volume, 1e-6)
    }

    private fun Session.checkHeight(height: Int) {
        assertFalse(evaluation.provisional)
        assertEquals(1200.0 * height, evaluation.solids.values.single().properties.volume, 1e-6)
    }

    @Test
    fun stillPointerGetsTheFullSolidWithoutRelease() {
        val session = start()
        waiting.removeFirst()()
        session.checkHeight(22)
        assertTrue(waiting.isEmpty())
        assertEquals(0, previous.ended)
        session.endGesture()
        session.checkHeight(22)
        assertEquals(1, previous.ended)
    }

    @Test
    fun releaseSupersedesTheQueuedPreviewAndItsFullEvaluation() {
        val session = start()
        session.change(raised(3))
        session.endGesture()
        session.checkHeight(23)
        while (waiting.isNotEmpty()) waiting.removeFirst()()
        session.checkHeight(23)
        session.undo()
        session.checkHeight(20)
    }

    @Test
    fun releaseRestoresTheFullSolidBeforeTheEngineAnswers() {
        val session = start()
        holdRelease = true
        session.endGesture()
        assertTrue(session.evaluating)
        session.checkHeight(20)
        assertFalse(session.madeFrom.evaluation.provisional)
        waiting.removeFirst()()
        session.checkHeight(20)
        waiting.removeFirst()()
        session.checkHeight(22)
    }

    @Test
    fun aPickMissingFromThePreviewStillBelongsToTheFullSolid() {
        val renamed = object : PreviewRefits by previous {
            override fun refit(edit: PreviewEdit): Body = edit.from.renamed { FaceName("other.${it.value}") }
        }
        val session = Session(Document.of(base.first), "plate", evaluations = queue, refits = renamed)
        val top = session.view.shown.faces.single { it.face.name.value == face.value }
        session.view.select(top)
        val selected = session.view.selection
        assertTrue(selected is Selection.Faces)
        session.beginGesture()
        session.change(raised(2))
        waiting.removeFirst()()
        assertTrue(session.evaluation.provisional)
        assertEquals(selected, session.view.selection)
        waiting.removeFirst()()
        session.checkHeight(22)
        assertTrue(session.view.selection is Selection.Faces)
    }

    @Test
    fun undoDuringTheDragRestoresTheLastFullResult() {
        val session = start()
        session.undo()
        session.checkHeight(20)
        waiting.removeFirst()()
        session.checkHeight(20)
    }
}
