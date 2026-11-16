package dittocad.ui

import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Vec2
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.viewport.Annotation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A size shows only where what it measures is drawn (report 319): an extrusion of one of a sketch's regions shows the
 * sizes of that region's outline, which its volume's edges draw, and none of the sketch's other curves, which nothing
 * draws once the sketch is closed: not an open line's, not another rectangle's, and not a dimension between them.
 */
class DrawnSizesTest {
    private val session = Session(Part(), "drawn")

    /** Points 1 to 4 a rectangle from (0, 0) to (20, 10), 5 to 8 one from (40, 0) to (60, 10), 9 and 10 an open line. */
    private val places = listOf(
        0.0 to 0.0, 20.0 to 0.0, 20.0 to 10.0, 0.0 to 10.0,
        40.0 to 0.0, 60.0 to 0.0, 60.0 to 10.0, 40.0 to 10.0,
        0.0 to 30.0, 50.83 to 30.0,
    )
    private val ids = places.indices.map { SketchPointId("P${it + 1}") }

    private fun loop(from: Int) = (0..3).map {
        SketchCurve.Line(SketchCurveId("C${from + it + 1}"), ids[from + it], ids[from + (it + 1) % 4])
    }

    private val first = loop(0)
    private val second = loop(4)
    private val open = SketchCurve.Line(SketchCurveId("C9"), ids[8], ids[9])

    private val definition = SketchDefinition(
        SketchPlane.XY,
        listOf("0 mm", "0 mm", "0 mm"),
        points = places.mapIndexed { i, (x, y) -> SketchPoint(ids[i], x, y) },
        curves = first + second + open,
        constraints = listOf(
            SketchConstraint.HorizontalDistance(ids[0], ids[1], "20 mm"),
            SketchConstraint.HorizontalDistance(ids[4], ids[5], "20 mm"),
            SketchConstraint.Distance(ids[1], ids[4], "20 mm"),
        ),
        nextId = 20,
    )

    /** What a size's annotation measures, on the sketch's plane: a span's ends, a radius's point on its arc. */
    private fun measured(annotation: Annotation): List<Vec2> = when (annotation) {
        is Annotation.Span -> listOf(annotation.from, annotation.to)
        is Annotation.Radius -> listOf(annotation.to)
        else -> emptyList()
    }.map { Vec2(it.x, it.y) }

    @Test
    fun anExtrusionOfOneRegionShowsOnlyThatRegionsSizes() {
        val (withSketch, sketch) = session.part.adding("profile", SketchFeature(definition))
        session.change(withSketch)
        val regions = (session.evaluation.sketches.getValue(sketch).regions as Outcome.Done).value
        val inFirst = regions.single { ((it.profile.outer as ProfileLoop.Path).start.x) < 30.0 }
        val (withExtrusion, extrusion) = session.part.adding(
            "extrusion",
            ExtrudeFeature(ProfileDefinition.Sketched(sketch, listOf(inFirst.name)), "10 mm"),
        )
        session.change(withExtrusion)
        session.view.sketch.open(null)
        val sizes = checkNotNull(session.sweptSketchSizes(session.part.feature(extrusion), session.view.camera, 800 to 600)).map {
            it.first
        }
        val sketched = sizes.filter { it.label != SizeField.DISTANCE.label }
        assertTrue(sketched.isNotEmpty(), "the extruded rectangle's sizes show")
        assertTrue(sketched.filter { !it.measured }.all { it.move != null }, "its dimensions drag as in the sketch (report 506)")
        sketched.forEach { size ->
            measured(size.annotation).forEach { point ->
                assertTrue(
                    point.x <= 20.0 + 1e-9 && point.y <= 10.0 + 1e-9,
                    "${size.label} ${size.expression} measures $point, which nothing draws",
                )
            }
        }
        assertEquals(
            listOf("20 mm"),
            sketched.filter {
                !it.measured
            }.map { it.expression },
            "the dimension on the extruded rectangle alone",
        )
        assertTrue(sizes.none { it.annotation.text.contains("50.83") }, "the open line's length floats nowhere")
        assertTrue(sizes.any { it.label == SizeField.DISTANCE.label }, "the extrusion's own distance shows")
    }
}
