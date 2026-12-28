package dittocad.model

import dittocad.kernel.math.Vec2
import dittocad.model.document.ShownAt
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchCut
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.document.splitLine
import dittocad.model.document.withPieces
import dittocad.model.evaluation.solveSketch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SketchPiecesTest {
    private val start = SketchPoint(SketchPointId("start"), 0.0, 0.0)
    private val end = SketchPoint(SketchPointId("end"), 12.0, 0.0)
    private val middle = SketchPoint(SketchPointId("middle"), 6.0, 0.0)
    private val above = SketchPoint(SketchPointId("above"), 9.0, 4.0)
    private val far = SketchPoint(SketchPointId("far"), 21.0, 4.0)
    private val line = SketchCurve.Line(SketchCurveId("line"), start.id, end.id)
    private val other = SketchCurve.Line(SketchCurveId("other"), above.id, far.id)
    private val drawn = SketchDefinition(points = listOf(start, end, middle, above, far), curves = listOf(line, other))
    private val halfway = SketchConstraint.Midpoint(middle.id, line.id)

    private fun SketchDefinition.solved() = solveSketch(this, emptyMap()).also {
        assertFalse(it.unsettled)
        assertTrue(it.conflicting.isEmpty(), "Conflicting constraints: ${it.conflicting}")
    }

    private fun SketchDefinition.splitAt(x: Double): SketchDefinition {
        val before = solved()
        val split = splitLine(line, Vec2(x, start.y), x / end.x) { before.geometry.points.getValue(it).x / end.x }
        assertEquals(before.redundant, split.solved().redundant)
        return split
    }

    @Test
    fun anUnevenSplitKeepsTheWholeLengthAndMidpointEditable() {
        val equal = SketchConstraint.Equal(other.id, line.id)
        val split = drawn.constrained(halfway).constrained(equal).splitAt(3.0)
        assertEquals(line.copy(construction = true), split.curvesById[line.id])
        assertEquals(listOf(equal), split.constraints.filterIsInstance<SketchConstraint.Equal>())
        assertTrue(halfway in split.constraints)
        val points = split.constrained(SketchConstraint.Distance(above.id, far.id, "16 mm")).solved().geometry.points
        val a = points.getValue(start.id)
        val b = points.getValue(end.id)
        assertEquals(16.0, a.distanceTo(b), 1e-6)
        assertEquals(0.0, points.getValue(middle.id).distanceTo((a + b) * 0.5), 1e-6)
    }

    @Test
    fun onlyAnExistingMidpointMakesThePiecesEqual() {
        val split = drawn.constrained(halfway).splitAt(middle.x)
        val (a, b) = split.curves.filterIsInstance<SketchCurve.Line>().filter { it.id != other.id }
        assertEquals(middle.id, a.end)
        assertEquals(middle.id, b.start)
        assertEquals(SketchConstraint.Equal(a.id, b.id), split.constraints.filterIsInstance<SketchConstraint.Equal>().single())
        val free = drawn.splitAt(middle.x)
        assertTrue(free.constraints.none { it is SketchConstraint.Equal })
    }

    @Test
    fun gapsFollowTheSupportOnceAndDistancesKeepTheirEndpoints() {
        val shown = ShownAt(10.0, 2.0)
        val pointGap = SketchConstraint.PointGap(above.id, line.id, "2 mm + 2 mm", shown)
        val distance = SketchConstraint.Distance(start.id, end.id, "12 mm", shown)
        val split = drawn.constrained(pointGap).constrained(distance).splitAt(3.0)
        val last = split.curves.filterIsInstance<SketchCurve.Line>().single { it.end == end.id }
        assertEquals(pointGap.copy(curve = last.id), split.constraints.filterIsInstance<SketchConstraint.PointGap>().single())
        assertTrue(distance in split.constraints)

        val gap = SketchConstraint.CurveGap(other.id, line.id, "4 mm", shown)
        val horizontal = SketchConstraint.HorizontalDistance(start.id, end.id, "12 mm")
        val vertical = SketchConstraint.VerticalDistance(start.id, end.id, "0 mm")
        val parallel = drawn.constrained(gap).constrained(horizontal).constrained(vertical).splitAt(3.0)
        val first = parallel.curves.filterIsInstance<SketchCurve.Line>().single { it.start == start.id }
        assertEquals(gap.copy(b = first.id), parallel.constraints.filterIsInstance<SketchConstraint.CurveGap>().single())
        assertTrue(horizontal in parallel.constraints && vertical in parallel.constraints)
    }

    @Test
    fun onlyPointsHeldToTheSplitLineNeedLocating() {
        fun lookups(count: Int): List<SketchPointId> {
            val others = List(count) { other.copy(id = SketchCurveId("parallel$it")) }
            val sketch = drawn.copy(
                curves = drawn.curves + others,
                constraints = others.map { SketchConstraint.PointGap(start.id, it.id, "4 mm") },
            ).constrained(SketchConstraint.PointGap(above.id, line.id, "4 mm"))
            val located = mutableListOf<SketchPointId>()
            sketch.splitLine(line, Vec2(3.0, 0.0), 3.0 / end.x) {
                located += it
                sketch.pointsById.getValue(it).x / end.x
            }
            return located
        }
        assertEquals(listOf(above.id), lookups(10))
        assertEquals(listOf(above.id), lookups(1_000))
    }

    @Test
    fun aTangentStaysAtTheLineEndAndARoundKeepsOneEqualRadiusAndGap() {
        val centre = SketchPoint(SketchPointId("centre"), end.x, 4.0)
        val circle = SketchCurve.Circle(SketchCurveId("circle"), centre.id, 4.0)
        val peer = SketchCurve.Circle(SketchCurveId("peer"), far.id, 4.0)
        val tangent = SketchConstraint.Tangent(line.id, circle.id, end.id)
        val equal = SketchConstraint.Equal(circle.id, peer.id)
        val gap = SketchConstraint.CurveGap(circle.id, peer.id, "1 mm")
        val sketch = drawn.copy(
            points = drawn.points + centre,
            curves = drawn.curves + circle + peer,
            constraints = listOf(tangent, equal, gap),
        )
        val split = sketch.splitAt(3.0)
        val last = split.curves.filterIsInstance<SketchCurve.Line>().single { it.end == end.id }
        assertEquals(tangent.copy(line = last.id), split.constraints.filterIsInstance<SketchConstraint.Tangent>().single())
        val (right, a) = split.addingPoint(16.0, 4.0)
        val (left, b) = right.addingPoint(8.0, 4.0)
        val (half, first) = left.addingCurve { SketchCurve.Arc(it, centre.id, a, b, circle.radius) }
        val (both, second) = half.addingCurve { SketchCurve.Arc(it, centre.id, b, a, circle.radius) }
        val arcs = both.withPieces(circle, listOf(first, second), SketchCut.SPLIT) { second }
        assertEquals(tangent.copy(line = last.id, curve = second), arcs.constraints.filterIsInstance<SketchConstraint.Tangent>().single())
        assertEquals(equal.copy(a = first), arcs.constraints.filterIsInstance<SketchConstraint.Equal>().single())
        assertEquals(gap.copy(a = first), arcs.constraints.filterIsInstance<SketchConstraint.CurveGap>().single())
        assertEquals(split.solved().redundant, arcs.solved().redundant)
    }
}
