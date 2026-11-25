package dittocad.kernel

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * A search for where two surfaces meet asks each cell the curve may cross for a seed on its arc there, a Newton search
 * onto both surfaces; on a fillet whose spine is itself a traced curve, each of its steps is a search along that curve
 * too. A cell is not asked where it is shown to hold no point of both, nor where a curve followed already runs through
 * it, one the surfaces touch along included. Two tubes' spines are proven apart along their stretches cheaply wherever
 * they stay further apart than the arc between. The work counted stays within what the curves need, whatever the machine.
 */
class CrossingCellWorkTest {
    private val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)

    /**
     * A plane square to the floor touching a torus at its inner equator, where the torus is a saddle: they meet in
     * two curves crossing where they touch. Cells about the touch, down to the smallest, crossed near the curves
     * and were each asked for a seed: 3,860 before, 64 measured.
     */
    @Test
    fun aPlaneTouchingATorusAtASaddleAsksFewCellsForSeeds() {
        val torus = Pipe(Circle(frame, MAJOR), MINOR, Plane(frame), 0.0)
        val side = Plane(Frame(Vec3(MAJOR - MINOR, 0.0, 0.0), Vec3.Y, Vec3.Z))
        val region = Aabb(Vec3(MAJOR - MINOR - 1.0, -4.0, -2.5), Vec3(MAJOR - MINOR + 1.0, 4.0, 2.5))
        val (curves, work) = met(side, torus, region)
        assertEquals(4, curves.size, "four branches leave the touch")
        assertTrue(work.seeds <= SADDLE_SEEDS, "${work.seeds} cells were asked for a seed")
    }

    /**
     * A straight fillet along a wall's outer rim against one round the inner rim's corner, an ellipse, both of
     * 1.01 mm on a 2 mm wall, where the spines come within the two radii together at the corner's end. The straight
     * spine's distance from the ellipse is not bent within bounds past the ellipse's centres of curvature, and its
     * spans were halved to the most allowed: 32,968 spans before, 288 measured. Cells along the curves the fillets
     * touch along were asked for seeds: 3,680 before, 130 measured.
     */
    @Test
    fun aStraightRimFilletAgainstACornerFilletProvesItsSpinesApartCheaply() {
        val wall = Cylinder(Frame(Vec3(OUTER, 0.0, 0.0), Vec3.Y, Vec3.Z), FILLET)
        val corner = Pipe(Ellipse(frame, CORNER_MAJOR, CORNER_MINOR), FILLET, Plane(Frame(Vec3(0.0, 0.0, FILLET), Vec3.X, Vec3.Y)), 0.0)
        val region = Aabb(Vec3(7.0, -6.0, -1.2), Vec3(13.0, 6.0, 1.2))
        val (curves, work) = met(wall, corner, region)
        assertEquals(4, curves.size, "the fillets meet in four branches")
        assertTrue(work.spans <= RIM_SPANS, "${work.spans} spans of the spines were asked")
        assertTrue(work.seeds <= RIM_SEEDS, "${work.seeds} cells were asked for a seed")
    }

    private class Work(val seeds: Long, val spans: Long)

    /** Where [a] and [b] meet in [region], each curve's points checked on both, with the work it took. */
    private fun met(a: Surface, b: Surface, region: Aabb): Pair<List<Curve>, Work> {
        val (seeds, spans) = TracingWork.seeds to TracingWork.spacingSpans
        val met = intersect(a, b, Tolerance.DEFAULT, region)
        val work = Work(TracingWork.seeds - seeds, TracingWork.spacingSpans - spans)
        val found = assertIs<SurfaceIntersection.Curves>(met, "the surfaces meet: $met")
        found.curves.forEach { curve ->
            val span = when (curve) {
                is IntersectionCurve -> curve.knots.last()
                else -> assertIs<TouchingBranch>(curve).span
            }
            (0..SAMPLES).map { curve.point(span * it / SAMPLES) }.forEach { p ->
                val off = maxOf(abs(a.signedDistance(p)), abs(b.signedDistance(p)))
                assertTrue(off <= Tolerance.DEFAULT.linear, "a curve's point at $p lies $off off a surface")
            }
        }
        return found.curves to work
    }

    private companion object {
        const val SAMPLES = 32
        const val MAJOR = 6.0
        const val MINOR = 2.0
        const val SADDLE_SEEDS = 150L

        const val FILLET = 1.01
        const val OUTER = 11.4
        const val CORNER_MAJOR = 9.4
        const val CORNER_MINOR = 9.0
        const val RIM_SPANS = 1_000L
        const val RIM_SEEDS = 300L
    }
}
