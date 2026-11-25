package dittocad.model

import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.Sizes
import dittocad.model.evaluation.sized
import dittocad.model.evaluation.solveSketch
import kotlin.test.Test
import kotlin.test.assertEquals

/** Sizes found on a solid are written as a person would give them, and hold a sketch fully, none repeating another. */
class SizesTest {
    @Test
    fun aSizeIsWrittenInTheFewestPlacesThatKeepItWhereItWasFound() {
        val rounding = Sizes(1e-7)
        assertEquals("10", rounding.of(9.99999998))
        assertEquals("2.5", rounding.of(2.5000000000004))
        assertEquals("3.1415927", rounding.of(3.14159265358979))
        assertEquals("9.99999998", Sizes(null).of(9.99999998), "as found where no rounding is asked")
    }

    @Test
    fun aRectangleWithAPocketIsHeldByItsSidesAndWhereItsCornersLie() {
        val corners = listOf(0.0 to 0.0, 40.0 to 0.0, 40.0 to 10.0, 0.0 to 10.0, 26.0 to 2.0, 34.0 to 2.0, 34.0 to 8.0, 26.0 to 8.0)
        val (pointed, ids) = corners.fold(SketchDefinition() to emptyList<SketchPointId>()) { (sketch, ids), (x, y) ->
            sketch.addingPoint(x, y).let { (next, id) -> next to ids + id }
        }
        val drawn = listOf(0, 4).fold(pointed) { sketch, first ->
            (0 until 4).fold(sketch) { inner, i ->
                val (a, b) = ids[first + i] to ids[first + (i + 1) % 4]
                val (lined, line) = inner.addingCurve { SketchCurve.Line(it, a, b) }
                lined.constrained(if (i % 2 == 0) SketchConstraint.Horizontal(line) else SketchConstraint.Vertical(line))
            }
        }
        val sized = drawn.sized(Sizes(1e-7), 40.0)
        val sizes = sized.constraints.drop(drawn.constraints.size)
        assertEquals(0, solveSketch(sized, emptyMap()).freedom.count, "fully held")
        assertEquals(
            listOf(
                SketchConstraint.HorizontalDistance(ids[0], ids[1], "40 mm"),
                SketchConstraint.VerticalDistance(ids[1], ids[2], "10 mm"),
                SketchConstraint.HorizontalDistance(ids[4], ids[5], "8 mm"),
                SketchConstraint.VerticalDistance(ids[5], ids[6], "6 mm"),
                SketchConstraint.Coincident(SketchPointId.ORIGIN, ids[0]),
                SketchConstraint.HorizontalDistance(SketchPointId.ORIGIN, ids[4], "26 mm"),
                SketchConstraint.VerticalDistance(SketchPointId.ORIGIN, ids[4], "2 mm"),
            ),
            sizes,
        )
    }
}
