package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A B-spline's bend, bounded piece by piece of its spans, is proven: at every point of the surface the bound within any
 * reach of it is at least the sharper principal curvature there, on a free-form surface, a rational one, and a sphere
 * whose net closes to a point at each pole. And it is not far above it: within a small factor of the sharpest bend
 * near.
 */
class ProvenBendsTest {
    private val random = Random(7)

    private fun freeForm(rational: Boolean): BSplineSurface {
        val knots = listOf(0.0, 0.0, 0.0, 0.0, 0.3, 0.55, 1.0, 1.0, 1.0, 1.0)
        val net =
            List(6) { i ->
                List(6) { j ->
                    Vec3(i * 10.0 + random.nextDouble(-2.0, 2.0), j * 10.0 + random.nextDouble(-2.0, 2.0), random.nextDouble(-6.0, 6.0))
                }
            }
        val weights = if (rational) List(6) { List(6) { random.nextDouble(0.6, 1.6) } } else null
        return BSplineSurface(3, 3, knots, knots, net, weights)
    }

    /** A sphere of [RADIUS], quadratic and rational: a full circle of nine points round, a half circle of five from pole to pole. */
    private fun sphere(): BSplineSurface {
        val h = sqrt(0.5)
        val round = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        val roundWeights = List(9) { if (it % 2 == 0) 1.0 else h }
        val meridian = listOf(0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0)
        val meridianWeights = List(5) { if (it % 2 == 0) 1.0 else h }
        val net = round.map { (x, y) -> meridian.map { (r, z) -> Vec3(x * r * RADIUS, y * r * RADIUS, z * RADIUS) } }
        val weights = roundWeights.map { a -> meridianWeights.map { a * it } }
        val ku = listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0)
        val kv = listOf(0.0, 0.0, 0.0, 0.5, 0.5, 1.0, 1.0, 1.0)
        return BSplineSurface(2, 2, ku, kv, net, weights)
    }

    @Test
    fun theBoundIsAtLeastTheBendEverywhere() {
        listOf(freeForm(false), freeForm(true), sphere()).forEach { surface ->
            repeat(POINTS) {
                val uv = Vec2(random.nextDouble(), random.nextDouble())
                val bend = surface.curvature(uv)
                val reach = random.nextDouble(1e-3, 5.0)
                val bound = surface.bends.bound(surface.point(uv), reach)
                assertTrue(bound >= bend * (1 - 1e-9), "at $uv within $reach: $bound under $bend")
            }
        }
    }

    @Test
    fun theSpheresBendIsNearItsOwnUpToItsPoles() {
        val surface = sphere()
        val bends = surface.bends
        repeat(POINTS) {
            val uv = Vec2(random.nextDouble(), random.nextDouble(0.002, 0.998))
            val bound = bends.bound(surface.point(uv), 1e-3)
            assertTrue(bound <= LOOSE / RADIUS, "at $uv: $bound for ${1 / RADIUS}")
        }
        assertTrue(bends.closings.size == 2, "both poles found: ${bends.closings}")
    }

    /** A round tube of [RADIUS], quadratic and rational round, straight along [LENGTH]. */
    private fun tube(): BSplineSurface {
        val h = sqrt(0.5)
        val round = listOf(1.0 to 0.0, 1.0 to 1.0, 0.0 to 1.0, -1.0 to 1.0, -1.0 to 0.0, -1.0 to -1.0, 0.0 to -1.0, 1.0 to -1.0, 1.0 to 0.0)
        val net = round.map { (x, y) -> listOf(Vec3(x * RADIUS, y * RADIUS, 0.0), Vec3(x * RADIUS, y * RADIUS, LENGTH)) }
        val weights = List(9) { i -> List(2) { if (i % 2 == 0) 1.0 else h } }
        val ku = listOf(0.0, 0.0, 0.0, 0.25, 0.25, 0.5, 0.5, 0.75, 0.75, 1.0, 1.0, 1.0)
        return BSplineSurface(2, 1, ku, listOf(0.0, 0.0, 1.0, 1.0), net, weights)
    }

    /**
     * The tube offset towards its axis to within less than the precision of it, and away from it as far: the bound
     * about a point of the offset is at least its bend, and all the bounds are found of a few hundred pieces. Offset
     * to within the precision of its centres, a 3 mm round of a cup was halved on until memory gave out, 2.4 million
     * pieces in one face move: there it bends within the precision however finely it is halved.
     */
    @Test
    fun anOffsetNearItsCentresIsBoundedOfFewPieces() {
        listOf(RADIUS - NEAR_AXIS, NEAR_AXIS - RADIUS).forEach { by ->
            val surface = tube()
            val bends = surface.bends.offset(by)
            val before = TracingWork.pieces
            repeat(OFFSET_POINTS) {
                val uv = Vec2(random.nextDouble(), random.nextDouble())
                val at = surface.point(uv) + surface.normal(uv) * by
                val own = 1.0 / hypot(at.x, at.y)
                val bound = bends.bound(at, NEAR_AXIS)
                assertTrue(bound >= own * (1 - 1e-9), "offset $by at $uv: $bound under $own")
                bends.fits(at, NEAR_AXIS) { it * NEAR_AXIS <= 1.0 }
            }
            val pieces = TracingWork.pieces - before
            assertTrue(pieces <= OFFSET_PIECES, "offset $by: $pieces pieces")
        }
    }

    @Test
    fun theFreeFormBoundIsNearTheSharpestBendNear() {
        listOf(freeForm(false), freeForm(true)).forEach { surface ->
            repeat(POINTS) {
                val uv = Vec2(random.nextDouble(), random.nextDouble())
                // The pieces about a point are at most a tenth of the parameters wide each way: the sharpest within that.
                val sharpest = (0 until 121).maxOf { k ->
                    surface.curvature(
                        Vec2((uv.x + (k % 11 - 5) * 0.02).coerceIn(0.0, 1.0), (uv.y + (k / 11 - 5) * 0.02).coerceIn(0.0, 1.0)),
                    )
                }
                val bound = surface.bends.bound(surface.point(uv), 1e-3)
                assertTrue(bound <= LOOSE * sharpest + 1.0 / surface.hull.size.length, "at $uv: $bound for $sharpest")
            }
        }
    }

    private companion object {
        const val POINTS = 300
        const val RADIUS = 10.0
        const val OFFSET_POINTS = 20
        const val OFFSET_PIECES = 1000
        const val NEAR_AXIS = 3e-4
        const val LENGTH = 20.0
        const val LOOSE = 2.5
    }
}
