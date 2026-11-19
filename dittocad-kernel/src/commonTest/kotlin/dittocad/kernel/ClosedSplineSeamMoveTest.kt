package dittocad.kernel

import dittocad.kernel.construct.carriedRunOn
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * An edge a file wrote as a B-spline, carried with a face moved, is run on past its ends so its corners can slide past
 * them. A closed one, as the seam round a bottle's wall (cut bench bottle, faces 1, 2, 6, 33 and 34), has no ends: it
 * is carried whole and still closes, where run on it was refused as "a closed edge moved onto a curve that does not
 * close on itself".
 */
class ClosedSplineSeamMoveTest {
    private val lifted = { curve: BSplineCurve -> curve.transformed(Transform.translation(Vec3(0.0, 0.0, BY))) as BSplineCurve }

    @Test
    fun aClosedSeamIsCarriedWholeAndStillCloses() {
        val seam = arc(2 * PI)
        val carried = assertNotNull(seam.carriedRunOn(BY, Tolerance.DEFAULT, lifted))
        val (start, end) = carried.point(carried.from) to carried.point(carried.to)
        assertTrue(start.distanceTo(end) <= Tolerance.DEFAULT.linear, "the carried seam closes: $start, $end")
        assertTrue(start.distanceTo(seam.point(seam.from) + Vec3(0.0, 0.0, BY)) <= Tolerance.DEFAULT.linear, "it goes as the move takes it")
    }

    @Test
    fun anOpenEdgeIsRunOnPastItsEnds() {
        val edge = arc(PI / 2)
        val carried = assertNotNull(edge.carriedRunOn(BY, Tolerance.DEFAULT, lifted))
        // Its own ends, carried, lie on it and inside it: it runs on past each.
        listOf(edge.from, edge.to).map { edge.point(it) + Vec3(0.0, 0.0, BY) }.forEach { end ->
            val at = carried.parameter(end)
            assertTrue(carried.point(at).distanceTo(end) <= Tolerance.DEFAULT.linear, "the carried edge runs through $end")
            assertTrue(at > carried.from && at < carried.to, "and on past it")
        }
    }

    /** A circle's arc of [sweep] round the z axis at [RADIUS], as cubic pieces through its points with its slope there. */
    private fun arc(sweep: Double): BSplineCurve {
        val point = { a: Double -> Vec3(RADIUS * cos(a), RADIUS * sin(a), 0.0) }
        val slope = { a: Double -> Vec3(-RADIUS * sin(a), RADIUS * cos(a), 0.0) }
        val cuts = (0..PIECES).map { sweep * it / PIECES }
        val points = listOf(point(0.0)) + cuts.zipWithNext().flatMap { (a, b) ->
            val third = (b - a) / 3
            listOf(point(a) + slope(a) * third, point(b) - slope(b) * third, point(b))
        }
        val inner = cuts.drop(1).dropLast(1).flatMap { listOf(it, it, it) }
        return BSplineCurve(3, List(4) { cuts.first() } + inner + List(4) { cuts.last() }, points)
    }

    private companion object {
        const val RADIUS = 30.0
        const val PIECES = 64
        const val BY = 0.05
    }
}
