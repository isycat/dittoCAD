package dittocad.model

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Part
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Circles drawn on one centre once shared its point for good; read again, each has its own, held by a constraint. */
class SharedCentresTest {
    private val shared = SketchDefinition().addingPoint(0.0, 0.0).let { (sketch, centre) ->
        sketch.addingCurve { SketchCurve.Circle(it, centre, 10.0) }.first
            .addingCurve { SketchCurve.Arc(it, centre, centre, centre, 5.0) }.first
            .let { it.copy(curves = it.curves.take(1)) }
            .addingCurve { SketchCurve.Circle(it, centre, 6.0) }.first
    }

    @Test
    fun roundsThatSharedACentreAreReadWithTheirOwnHeldConcentric() {
        val part = Part().adding("sketch", SketchFeature(shared)).first
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single()
        val sketch = (read.features.single().definition as SketchFeature).sketch
        val (outer, inner) = sketch.curves.map { it as SketchCurve.Round }
        assertTrue(outer.centre != inner.centre, "each has a centre of its own")
        assertEquals(listOf(SketchConstraint.Concentric(inner.id, outer.id)), sketch.constraints, "held concentric, to take away")
        val solved = Evaluator().evaluate(read).sketches.values.single().geometry.points
        assertEquals(solved[outer.centre], solved[inner.centre], "still round one centre")
        assertEquals(read, DocumentFormat.decode(DocumentFormat.encode(Document.of(read))).parts.single(), "read again, as it is")
    }

    @Test
    fun anOffsetsRoundsKeepTheCentreItIsMadeRound() {
        val (outer, inner) = shared.curves
        val offset = shared.constrained(SketchConstraint.Offset(inner.id, outer.id, "4 mm"))
        val part = Part().adding("sketch", SketchFeature(offset)).first
        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single()
        assertEquals(part, read)
    }
}
