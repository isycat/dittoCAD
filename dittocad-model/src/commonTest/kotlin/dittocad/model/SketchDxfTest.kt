package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.SketchDxf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Sketches written as DXF and read back as sketches: the same regions, swept into the same volume. */
class SketchDxfTest {
    /** A D: a 40 by 20 rectangle capped by a half circle of radius 20, with a hole of radius 5 and a construction line. */
    private val outline: SketchDefinition = run {
        var sketch = SketchDefinition()
        fun point(x: Double, y: Double) = sketch.addingPoint(x, y).let { (next, id) ->
            sketch = next
            id
        }
        fun curve(make: (dittocad.model.document.SketchCurveId) -> SketchCurve) {
            sketch = sketch.addingCurve(make).first
        }
        val corners = listOf(point(0.0, 0.0), point(40.0, 0.0), point(40.0, 20.0), point(0.0, 20.0))
        val top = point(20.0, 20.0)
        val hole = point(20.0, 10.0)
        curve { SketchCurve.Line(it, corners[0], corners[1]) }
        curve { SketchCurve.Line(it, corners[1], corners[2]) }
        curve { SketchCurve.Arc(it, top, corners[2], corners[3], 20.0) }
        curve { SketchCurve.Line(it, corners[3], corners[0]) }
        curve { SketchCurve.Circle(it, hole, 5.0) }
        curve { SketchCurve.Line(it, corners[0], top, construction = true) }
        sketch
    }

    private fun volume(sketch: SketchDefinition): Double {
        val (drawn, id) = Part().adding("outline", SketchFeature(sketch))
        val part = drawn.adding("plate", ExtrudeFeature(ProfileDefinition.Sketched(id), "5 mm")).first
        val evaluation = Evaluator().evaluate(part)
        assertEquals(emptyList(), evaluation.problems)
        return evaluation.solids.values.sumOf { MassProperties.of(it).volume }
    }

    @Test
    fun aSketchReadBackFromItsDxfSweepsTheSameVolume() {
        val text = SketchDxf.write(outline, geometry = null, name = "D")
        val read = SketchDxf.read(text, SketchDefinition())
        assertEquals(null, read.notice)
        val sketch = read.sketch
        val kinds = { curves: List<SketchCurve> -> curves.groupingBy { it::class.simpleName to it.construction }.eachCount() }
        assertEquals(kinds(outline.curves), kinds(sketch.curves))
        assertEquals(outline.points.size, sketch.points.size, "ends that meet are one point: the arc's ends are the lines'")
        val expected = (40.0 * 20.0 + PI * 20.0 * 20.0 / 2 - PI * 25.0) * 5.0
        assertTrue(abs(volume(outline) - expected) <= 1e-9 * expected)
        assertTrue(abs(volume(sketch) - expected) <= 1e-9 * expected, "${volume(sketch)} mm³ against $expected mm³")
    }

    @Test
    fun aDrawingIsAddedToTheSketchItIsReadInto() {
        val (base, origin) = SketchDefinition().addingPoint(-10.0, -10.0)
        val read = SketchDxf.read(SketchDxf.write(outline, null, "D"), base)
        assertEquals(origin, read.sketch.points.first().id, "what the sketch had stays")
        assertEquals(outline.curves.size, read.sketch.curves.size)
        assertFailsWith<IllegalArgumentException> { SketchDxf.read("0\nSECTION\n2\nENTITIES\n0\nENDSEC\n0\nEOF\n", base) }
    }
}
