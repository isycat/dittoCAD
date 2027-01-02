package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.ShownAt
import dittocad.model.document.SketchConstraint
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPoint
import dittocad.model.document.SketchPointId
import dittocad.model.evaluation.SketchFreedom
import dittocad.model.evaluation.SketchGeometry
import dittocad.model.evaluation.SolvedSketch
import dittocad.viewport.Annotation
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SketchRadiusTest {
    private val centre = SketchPointId("P1")
    private val first = SketchPointId("P2")
    private val last = SketchPointId("P3")
    private val id = SketchCurveId("C4")
    private val arc = SketchCurve.Arc(id, centre, first, last, 5.0)
    private val right = Vec2(5.0, 0.0)
    private val up = Vec2(0.0, 5.0)
    private val left = Vec2(-5.0, 0.0)
    private val down = Vec2(0.0, -5.0)

    private fun points(start: Vec2, end: Vec2) = mapOf(centre to Vec2(0.0, 0.0), first to start, last to end)

    private fun solved(points: Map<SketchPointId, Vec2>) = SolvedSketch(
        Frame(Vec3.ZERO, Vec3.X, Vec3.Y),
        SketchGeometry(points, mapOf(id to arc.radius)),
        SketchFreedom(0, emptySet(), emptySet()),
        emptySet(),
        emptySet(),
        Outcome.Done(emptyList()),
    )

    @Test
    fun measuredAndSetRadiiMeetEachOfTheFourRoundedCorners() {
        listOf(right, up, left, down, right).zipWithNext().forEach { (start, end) ->
            val points = points(start, end)
            val solved = solved(points)
            val drawn = SketchDefinition(points = points.map { (key, at) -> SketchPoint(key, at.x, at.y) }, curves = listOf(arc))
            val set = drawn.copy(constraints = listOf(SketchConstraint.Radius(id, "5 mm")))
            val middle = (start + end) * (1.0 / sqrt(2.0))
            listOf(drawn, set).forEach { sketch ->
                val shown = sketchSizesShown(sketch, solved, emptyMap()).single().shown
                val radius = assertIs<Annotation.Radius>(shown.annotation)
                assertEquals(middle.x, radius.to.x, 1e-12)
                assertEquals(middle.y, radius.to.y, 1e-12)
            }
        }
    }

    @Test
    fun draggingAcrossZeroFollowsTheArcAndStopsAtEitherEnd() {
        val solved = solved(points(down, up))
        fun at(x: Double, y: Double) = assertIs<Annotation.Radius>(radiusOf(arc, solved, "R 5", ShownAt(x, y)))
        assertEquals(Vec3(5.0, 0.0, 0.0), at(8.0, 0.0).to)
        assertEquals(Vec3(0.0, -5.0, 0.0), at(-4.0, -3.0).to)
        val above = at(-4.0, 3.0)
        assertEquals(Vec3(0.0, 5.0, 0.0), above.to)
        assertEquals(Vec3(-4.0, 3.0, 0.0), above.label)
    }

    @Test
    fun aTinyArcKeepsTextClearOfItsTipAndCentre() {
        val radius = assertIs<Annotation.Radius>(radiusOf(arc, solved(points(right, up)), "R 5"))
        val tip = Offset(1f, 1f)
        val ends = arcEnds(radius, { if (it == radius.centre) Offset.Zero else tip }, Density(1f))
        assertTrue(ends.any { it.contains(Offset.Zero) })
        assertTrue(ends.any { it.contains(tip) })
    }

    @Test
    fun onlyTheCentreAndItsTwoEndsAreRead() {
        listOf(10, 1_000).forEach { count ->
            val all = points(left, down) + (1..count).associate { SketchPointId("other$it") to up }
            var reads = 0
            val indexed = object : Map<SketchPointId, Vec2> by all {
                override fun get(key: SketchPointId): Vec2? = all[key].also { reads++ }
            }
            val solved = solved(indexed)
            val before = reads
            assertIs<Annotation.Radius>(radiusOf(arc, solved, "R 5"))
            assertEquals(3, reads - before)
        }
    }
}
