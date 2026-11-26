package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val WIDE = 24.0
private const val UPRIGHT = 4.0
private const val ROUND = 4.0
private const val REGION = 40.0

/**
 * A fillet where a wide round runs into an upright one: its middle line is where the two, each moved in by the
 * fillet's radius, cross, a curve traced with a bound on how each of its pieces bends. Bounded by how each round bends
 * along the curve, not across it, the curve is proven to bend less sharply than the fillet's own radius all along, so
 * the fillet's bend is bounded everywhere, and never under its own. Bounded by the sharpest piece of its whole middle
 * line, as it once was, the fillet's bend had no bound anywhere: a curve across it was lost wherever it was followed,
 * which refused laying a door stop's fillets back at the mitre between two of them.
 */
class PipeRoundTracedEdgeTest {
    private val wide = Frame(Vec3(11.25, -25.963574456115, 30.0717788340833), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, -1.0))
    private val upright = Frame(Vec3(24.7693713461892, -4.0, 17.0), Vec3.X, Vec3.Y)

    @Test
    fun aFilletRoundATracedEdgeIsBoundedAllAlongItsEdge() {
        val centre = Vec3(24.7693713461892, -4.0, 30.0)
        val region = Aabb(centre - Vec3(REGION, REGION, REGION), centre + Vec3(REGION, REGION, REGION))
        val middles = intersect(Cylinder(wide, WIDE - ROUND), Cylinder(upright, UPRIGHT + ROUND), Tolerance.DEFAULT, region)
        val spine = assertIs<SurfaceIntersection.Curves>(middles).curves.map { assertIs<IntersectionCurve>(it) }.maxBy { it.leastRadius }
        val pipe = Pipe(spine, ROUND, Cylinder(wide, WIDE), 0.0)
        val bends = spine.knots.map { t -> pipe.curvatureBound(pipe.point(Vec2(t, 1.0)), SHORT) }
        val whole = pipe.curvatureBound(centre, REGION)
        assertTrue(whole.isFinite() && whole >= 1.0 / ROUND, "over the whole fillet: $whole")
        val bounded = bends.count { it.isFinite() }
        assertTrue(bounded == bends.size, "the fillet's bend is bounded all along its edge: at $bounded of ${bends.size}")
        assertTrue(bends.filter { it.isFinite() }.all { it >= 1.0 / ROUND }, "no bound is under the fillet's own bend")
    }

    private companion object {
        const val SHORT = 0.1
    }
}
