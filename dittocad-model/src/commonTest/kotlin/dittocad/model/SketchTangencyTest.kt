package dittocad.model

import dittocad.kernel.geometry.Tolerance
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SketchPartSolves
import dittocad.model.evaluation.SketchSolve
import dittocad.model.evaluation.solveSketch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class SketchTangencyTest {
    private val ends = listOf(
        3.0 to 0.0,
        101.5 to 0.0,
        104.5 to 3.0,
        104.5 to 78.0,
        101.5 to 81.0,
        3.0 to 81.0,
        0.0 to 78.0,
        0.0 to 3.0,
    ).mapIndexed { i, (x, y) -> SketchPoint(SketchPointId("end$i"), x, y) }
    private val centres = listOf(101.5 to 3.0, 101.5 to 78.0, 3.0 to 78.0, 3.0 to 3.0).mapIndexed { i, (x, y) ->
        SketchPoint(SketchPointId("centre$i"), x, y)
    }
    private val lines = ends.chunked(2).mapIndexed { i, (a, b) -> SketchCurve.Line(SketchCurveId("line$i"), a.id, b.id) }
    private val arcs = centres.mapIndexed { i, centre ->
        SketchCurve.Arc(SketchCurveId("arc$i"), centre.id, lines[i].end, lines[(i + 1) % lines.size].start, 3.0)
    }
    private val rectangle = SketchDefinition(
        points = ends + centres,
        curves = lines + arcs,
        constraints = lines.mapIndexed { i, line ->
            if (i % 2 == 0) SketchConstraint.Horizontal(line.id) else SketchConstraint.Vertical(line.id)
        } + arcs.flatMapIndexed { i, arc ->
            listOf(
                SketchConstraint.Tangent(lines[i].id, arc.id),
                SketchConstraint.Tangent(lines[(i + 1) % lines.size].id, arc.id),
                SketchConstraint.Radius(arc.id, "3 mm"),
            )
        },
    )

    @Test
    fun roundingEveryCornerLeavesThePositionWidthAndHeightFree() {
        val solved = solveSketch(rectangle, emptyMap())
        assertEquals(4, solved.freedom.count)
        assertContacts(solved)
        val repeated = rectangle.constrained(SketchConstraint.Tangent(lines.first().id, arcs.first().id, arcs.first().start))
        val again = solveSketch(repeated, emptyMap())
        assertEquals(4, again.freedom.count)
        assertEquals(setOf(repeated.constraints.lastIndex), again.redundant)
    }

    @Test
    fun aCircleCanSlideUntilTheContactIsHeldAtAnEnd() {
        val line = lines.first()
        val centre = SketchPoint(SketchPointId("below"), 90.0, -3.0)
        val circle = SketchCurve.Circle(SketchCurveId("circle"), centre.id, 3.0)
        val sketch = SketchDefinition(
            points = ends.take(2) + centre,
            curves = listOf(line, circle),
            constraints = listOf(
                SketchConstraint.Fixed(line.start),
                SketchConstraint.Fixed(line.end),
                SketchConstraint.Radius(circle.id, "3 mm"),
            ),
        )
        val tangent = SketchConstraint.Tangent(line.id, circle.id)
        assertEquals(1, solveSketch(sketch.constrained(tangent), emptyMap()).freedom.count)
        val held = solveSketch(sketch.constrained(tangent.copy(at = line.end)), emptyMap())
        assertFalse(held.unsettled)
        assertEquals(emptySet(), held.conflicting)
        assertEquals(emptySet(), held.redundant)
        assertEquals(0, held.freedom.count)
        val at = held.geometry.points.getValue(centre.id)
        assertEquals(ends[1].x, at.x, Tolerance.DEFAULT.linear)
        assertEquals(centre.y, at.y, Tolerance.DEFAULT.linear)
    }

    @Test
    fun draggingAnEndKeepsAllEightContactsAndSolvesOnlyTheRoundedRectangle() {
        for (count in listOf(10, 1_000)) {
            val others = List(count) { SketchPoint(SketchPointId("other$it"), it * 10.0, -10.0) }
            val sketch = rectangle.copy(
                points = rectangle.points + others,
                curves = rectangle.curves + others.map { SketchCurve.Circle(SketchCurveId("circle${it.id}"), it.id, 3.0) },
            )
            val parts = SketchPartSolves()
            solveSketch(sketch, emptyMap(), parts = parts)
            val before = parts.solved
            val moved = sketch.copy(points = listOf(ends.first().copy(x = 4.0)) + sketch.points.drop(1))
            val solved = solveSketch(moved, emptyMap(), parts = parts)
            assertEquals(1L, parts.solved - before)
            assertEquals(4 + 3 * count, solved.freedom.count)
            assertContacts(solved)
        }
    }

    private fun assertContacts(solve: SketchSolve) {
        assertFalse(solve.unsettled)
        assertEquals(emptySet(), solve.conflicting)
        assertEquals(emptySet(), solve.redundant)
        val points = solve.geometry.points
        arcs.forEachIndexed { i, arc ->
            listOf(lines[i] to arc.start, lines[(i + 1) % lines.size] to arc.end).forEach { (line, end) ->
                val way = points.getValue(line.end) - points.getValue(line.start)
                val toCentre = points.getValue(arc.centre) - points.getValue(end)
                assertEquals(0.0, (way dot toCentre) / way.length, Tolerance.DEFAULT.linear)
                assertEquals(3.0, (way cross toCentre) / way.length, Tolerance.DEFAULT.linear)
            }
        }
    }
}
