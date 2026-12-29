package dittocad.ui

import dittocad.kernel.diagnostics.whileStillWanted
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.PreviewEdit
import dittocad.model.evaluation.PreviewRefits
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a drag previews is only drawn: no full result takes anything from it, and no step reads where things stand in it. */
class PreviewStaysApartTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")
    private val base = Part().adding("plate", plate)
    private val face = FaceReference("${base.second.value}.top")
    private val waiting = ArrayDeque<() -> Unit>()
    private val stepped = object : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = done(ended(work))

        override fun <T : Any> runApart(work: () -> T, done: (Result<T>) -> Unit) {
            waiting.addLast { done(ended(work)) }
        }
    }

    // Each step shows the plate as it stood before the drag, so a preview is told from a full result by its height.
    private val unmoved = object : PreviewRefits {
        override fun refit(edit: PreviewEdit): Body = edit.from

        override fun made(edit: PreviewEdit, result: Body) = Unit

        override fun endGesture() = Unit
    }

    private fun raised(by: Int) = base.first.adding("move", FaceMoveFeature(face, "$by mm")).first

    // A hole through the plate as raised: cut anew at each height, work that asks whether it is still wanted.
    private fun bored(by: Int): Part {
        val hole = ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "60 mm", operation = Operation.Cut())
        return (if (by == 0) base.first else raised(by)).adding("hole", hole).first
    }

    private fun session(evaluations: Evaluations, document: Document = Document.of(base.first)) =
        Session(document, "plate", evaluations = evaluations, refits = unmoved)

    private fun height(session: Session) = session.evaluation.solids.values.single().properties.volume / 1200.0

    @Test
    fun aFullResultOvertakenByANewStepTakesNothingFromThePreview() {
        val session = session(stepped)
        session.beginGesture()
        session.change(raised(2))
        waiting.removeFirst()()
        assertTrue(session.evaluation.provisional)
        // The pointer moves on while the full result of the pause is still to come.
        session.change(raised(3))
        while (waiting.isNotEmpty()) {
            waiting.removeFirst()()
            if (height(session) > 21.0) assertFalse(session.evaluation.provisional, "a full solid is marked as a preview")
        }
        assertEquals(23.0, height(session), 1e-9)
        assertFalse(session.evaluation.provisional)
    }

    @Test
    fun aStepReadsWhereThingsStandInTheLastFullResult() {
        val session = session(stepped)
        session.beginGesture()
        session.change(raised(2))
        waiting.removeFirst()()
        assertTrue(session.evaluation.provisional)
        assertFalse(session.madeFrom.evaluation.provisional, "the next step's numbers would be read from a preview")
    }

    /** A pause's full evaluation is stopped by the next step, which would otherwise wait for all of it. */
    @Test
    fun aNewStepStopsThePausesFullEvaluation() {
        val engineWork = ArrayDeque<Runnable>()
        val handed = ArrayDeque<() -> Unit>()
        var asked: (() -> Unit)? = null
        var asks = 0
        var runs = 0
        var completed = 0
        EngineThread(deliver = handed::addLast, engine = Executor(engineWork::addLast)).use { engine ->
            // The engine's own runs, told each time the work asks whether it is still wanted.
            val own = engine.ofOneDocument()
            val told = object : Evaluations by own {
                override fun ofOneDocument(): Evaluations = this

                override fun <T : Any> runApart(work: () -> T, done: (Result<T>) -> Unit) = own.runApart({
                    runs++
                    val going = {
                        asks++
                        asked?.also { asked = null }?.invoke()
                        true
                    }
                    whileStillWanted(going, work).also { completed++ }
                }, done)
            }
            val session = session(told, Document.of(bored(0)))
            fun settle() {
                while (engineWork.isNotEmpty()) engineWork.removeFirst().run()
            }
            settle()
            while (handed.isNotEmpty()) handed.removeFirst()()
            session.beginGesture()
            session.change(bored(2))
            settle()
            while (handed.isNotEmpty()) handed.removeFirst()()
            assertTrue(session.evaluation.provisional)
            val before = completed
            var asksThen = 0
            // The pointer moves on once the full evaluation is under way.
            asked = {
                asksThen = asks
                session.change(bored(3))
            }
            engineWork.removeFirst().run()
            assertTrue(asksThen > 0, "the full evaluation of the pause never came under way")
            assertEquals(before, completed, "the full evaluation ran to its end, asking ${asks - asksThen} times more ($runs runs)")
        }
    }
}
