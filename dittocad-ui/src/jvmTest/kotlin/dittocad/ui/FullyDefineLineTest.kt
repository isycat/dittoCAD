package dittocad.ui

import dittocad.model.document.Document
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A sketch of one sloping line that nothing sweeps, opened: Fully define leaves it fully defined, however late the engine
 * hands over what it evaluates, as the exe's engine does on a thread of its own (the sketch-freedom window check).
 */
class FullyDefineLineTest {
    // Evaluations that run at once, but never hand over a drag's steps: the engine busy elsewhere.
    private class Late : Evaluations {
        override fun <T : Any> run(work: () -> T, done: (Result<T>) -> Unit) = EvaluateNow.run(work, done)

        override fun <T : Any> runApart(work: () -> T, done: (Result<T>) -> Unit) = Unit
    }

    @Test
    fun fullyDefineTakesEveryFreedomOfASketchNothingSweeps() {
        val (pointed, start) = SketchDefinition().addingPoint(0.0, 0.0)
        val (ended, end) = pointed.addingPoint(30.0, 10.0)
        val session = Session(Document(), "slope", evaluations = Late())
        val (part, sketch) = session.part.adding("slope", SketchFeature(ended.addingCurve { SketchCurve.Line(it, start, end) }.first))
        session.change(part)
        session.openSketch(sketch)
        assertEquals(4, session.evaluation.sketches[sketch]?.freedom?.count)
        session.fullyDefine(sketch)
        assertEquals(0, session.evaluation.sketches[sketch]?.freedom?.count, "fully defined at once")
    }

    @Test
    fun aStepInASketchNothingSweepsIsSolvedAtOnce() {
        val (pointed, start) = SketchDefinition().addingPoint(0.0, 0.0)
        val (ended, end) = pointed.addingPoint(30.0, 10.0)
        val session = Session(Document(), "slope", evaluations = Late())
        val (part, sketch) = session.part.adding("slope", SketchFeature(ended.addingCurve { SketchCurve.Line(it, start, end) }.first))
        session.change(part)
        session.openSketch(sketch)
        session.beginGesture()
        session.editSketch(sketch) { it.addingPoint(5.0, 5.0).first }
        assertEquals(6, session.evaluation.sketches[sketch]?.freedom?.count, "a point more, found as the step is made")
        session.endGesture()
    }
}
