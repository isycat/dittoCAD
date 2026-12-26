package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val RADIUS = 2.0
private const val TALL = 5.0
private const val STEPS = 8
private const val OFF = 0.2
private const val EXACT = 1e-9
private const val SLOPE_STEP = 1e-6
private const val SLOPE_EXACT = 1e-5
private const val MIDDLE = 0.5
private const val BOUND_MARGIN = 1.6
private const val LEAN = 0.3
private const val REGION = 1.2

/** The most a B-spline is asked for the curve a plane cuts its offset in, a quarter above what it takes. */
private const val CUT_ASKS = 24_700L

/**
 * A quarter of a cylinder as a rational B-spline, moved along its normal: outwards it is a wider cylinder, and moved
 * further inwards than its radius it runs round the far side of the axis, as a thick wall's inner side round a tight
 * fillet does. Six files of a public parts library, bottles, a cup and ducts, held faces on such offsets. Each offset is
 * a cylinder of the radius the distance makes, its normal points away from the axis, and a point off it is found at its
 * foot, the distance off along that normal: on the far side its nearest point is not its base's nearest.
 */
class OffsetSurfaceTest {
    private val half = sqrt(2.0) / 2
    private val quarter = BSplineSurface(
        2,
        1,
        listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
        listOf(0.0, 0.0, TALL, TALL),
        listOf(Vec3(RADIUS, 0.0, 0.0), Vec3(RADIUS, RADIUS, 0.0), Vec3(0.0, RADIUS, 0.0)).map { listOf(it, it + Vec3.Z * TALL) },
        listOf(listOf(1.0, 1.0), listOf(half, half), listOf(1.0, 1.0)),
    )

    private val grid = (0..STEPS).flatMap { i -> (0..STEPS).map { j -> Vec2(i.toDouble() / STEPS, TALL * j / STEPS) } }

    private fun assertCylinder(distance: Double) {
        val offset = OffsetSurface(quarter, distance)
        grid.forEach { uv ->
            val p = offset.point(uv)
            val across = Vec3(p.x, p.y, 0.0)
            assertTrue(abs(across.length - abs(RADIUS + distance)) <= EXACT, "offset $distance: $p at $uv is off the cylinder")
            val away = across.normalized()
            assertTrue(offset.normal(uv).distanceTo(away) <= EXACT, "offset $distance: the normal at $uv does not point away from the axis")
            listOf(-OFF, OFF).forEach { off ->
                val q = p + away * off
                val found = offset.parameters(q)
                assertTrue(offset.point(found).distanceTo(p) <= EXACT, "offset $distance: $q is found at ${offset.point(found)}, not $p")
                assertTrue(
                    abs(offset.signedDistance(q) - off) <= EXACT,
                    "offset $distance: $q lies ${offset.signedDistance(q)} off, not $off",
                )
            }
        }
    }

    @Test
    fun anOffsetOutwardsIsTheWiderCylinder() = assertCylinder(1.0)

    @Test
    fun anOffsetPastTheAxisIsTheCylinderOnItsFarSide() = assertCylinder(-RADIUS - 1.0)

    @Test
    fun itsDerivativesAreItsPointsRates() {
        listOf(1.0, -RADIUS - 1.0).forEach { distance ->
            val offset = OffsetSurface(quarter, distance)
            grid.filter { it.x > SLOPE_STEP && it.x < 1.0 - SLOPE_STEP && it.y > SLOPE_STEP && it.y < TALL - SLOPE_STEP }.forEach { uv ->
                val (du, dv) = offset.derivatives(uv)
                val alongU = (offset.point(uv + Vec2(SLOPE_STEP, 0.0)) - offset.point(uv - Vec2(SLOPE_STEP, 0.0))) / (2 * SLOPE_STEP)
                val alongV = (offset.point(uv + Vec2(0.0, SLOPE_STEP)) - offset.point(uv - Vec2(0.0, SLOPE_STEP))) / (2 * SLOPE_STEP)
                val scale = hypot(alongU.length, alongV.length)
                assertTrue(du.distanceTo(alongU) <= SLOPE_EXACT * scale, "offset $distance: du at $uv is $du, the points run $alongU")
                assertTrue(dv.distanceTo(alongV) <= SLOPE_EXACT * scale, "offset $distance: dv at $uv is $dv, the points run $alongV")
            }
        }
    }

    @Test
    fun itBendsRoundTheCentreItsDistanceMakes() {
        listOf(1.0, -RADIUS - 1.0).forEach { distance ->
            val offset = OffsetSurface(quarter, distance)
            val bend = 1.0 / abs(RADIUS + distance)
            val bound = offset.curvatureBound(offset.point(Vec2(MIDDLE, TALL / 2)), OFF)
            val holds = bound >= bend - EXACT && bound <= bend * BOUND_MARGIN
            assertTrue(holds, "offset $distance: its bend is bounded by $bound, and is $bend")
        }
    }

    @Test
    fun theBendTowardTheBaseKeepsTheWholeBoundPastAFold() {
        for (distance in listOf(1.0, -RADIUS - 1.0)) {
            val offset = OffsetSurface(quarter, distance)
            val p = offset.point(Vec2(MIDDLE, TALL / 2))
            val toward = offset.bends.bound(p, OFF, towardBase = true)
            assertTrue(toward >= 1.0 / abs(RADIUS + distance) - EXACT)
            assertTrue(toward <= offset.curvatureBound(p, OFF) + EXACT)
        }
    }

    @Test
    fun aPlaneCutsAnOffsetPastTheAxisInOneCurve() {
        val offset = OffsetSurface(quarter, -RADIUS - 1.0)
        val plane = Plane(Frame(offset.point(Vec2(MIDDLE, TALL / 2)), Vec3.X, Vec3(0.0, 1.0, -LEAN).normalized()))
        val region = Aabb(Vec3(-REGION, -REGION, TALL / 2 - 1.0), Vec3(REGION - 1.0, REGION - 1.0, TALL / 2 + 1.0))
        val cut = assertIs<SurfaceIntersection.Curves>(intersect(plane, offset, Tolerance.DEFAULT, region))
        assertEquals(1, cut.curves.size, "the curves the plane cuts the offset in:")
    }

    /**
     * A plane across the offset is looked for over the offset's own parameters, where a patch's middle is a point of
     * the surface, and each point of the curve is stepped to over them from the one before: no cell and no step asks
     * for the point of the B-spline nearest a point off it, which was most of a cut's work.
     */
    @Test
    fun aPlaneAcrossAnOffsetAsksNoNearestPointOfEachCell() {
        val offset = OffsetSurface(quarter, -RADIUS - 1.0)
        val plane = Plane(Frame(offset.point(Vec2(MIDDLE, TALL / 2)), Vec3.X, Vec3(0.0, 1.0, -LEAN).normalized()))
        val region = Aabb(Vec3(-REGION, -REGION, -1.0), Vec3(REGION - 1.0, REGION - 1.0, TALL + 1.0))
        // The first search spreads the surface's points to start from and measures how it bends, once.
        intersect(plane, offset, Tolerance.DEFAULT, region)
        val before = quarter.evaluations
        val cut = assertIs<SurfaceIntersection.Curves>(intersect(plane, offset, Tolerance.DEFAULT, region))
        assertEquals(1, cut.curves.size, "the curves the plane cuts the offset in:")
        val asked = quarter.evaluations - before
        assertTrue(asked <= CUT_ASKS, "the cut took $asked evaluations of the offset's B-spline")
    }
}
