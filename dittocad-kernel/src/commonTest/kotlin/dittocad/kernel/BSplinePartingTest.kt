package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.partedAlongV
import dittocad.kernel.geometry.sideAlongU
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A rational surface parted along v at a parameter inside its domain, at a knot or between two: each part is the same
 * surface over its share of the parameters, and the side the two share is the curve both pass through there. A whole
 * ring closed both ways round is held as two bands so (report 405).
 */
class BSplinePartingTest {
    private val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 2.0, 2.0, 3.0, 3.0, 4.0, 4.0, 4.0)
    private val weights = (0..8).map { if (it % 2 == 0) 1.0 else sqrt(0.5) }

    /** A torus-like ring as a rational quadratic both ways: a circle of radius 2 about one of radius 6. */
    private val ring = BSplineSurface(
        2,
        2,
        knots,
        knots,
        (0..8).map { i ->
            (0..8).map { j ->
                val (round, tube) = corner(i) to corner(j)
                Vec3((6.0 + 2.0 * tube.x) * round.x, (6.0 + 2.0 * tube.x) * round.y, 2.0 * tube.y)
            }
        },
        (0..8).map { i -> (0..8).map { j -> weights[i] * weights[j] } },
    )

    /** The i-th control point of a unit circle drawn in four rational quarters, its corners at √2. */
    private fun corner(i: Int): Vec2 = listOf(
        Vec2(1.0, 0.0), Vec2(1.0, 1.0), Vec2(0.0, 1.0), Vec2(-1.0, 1.0), Vec2(-1.0, 0.0),
        Vec2(-1.0, -1.0), Vec2(0.0, -1.0), Vec2(1.0, -1.0), Vec2(1.0, 0.0),
    )[i]

    @Test
    fun eachPartIsTheSurfaceOverItsShare() = listOf(2.0, 1.5).forEach { at ->
        val (first, second) = ring.partedAlongV(at)
        val us = listOf(0.0, 0.7, 2.3, 4.0)
        us.flatMap { u -> listOf(0.0, 0.4, at, 3.1, 4.0).map { v -> Vec2(u, v) } }.forEach { uv ->
            val part = if (uv.y <= at) first else second
            assertTrue(part.point(uv).distanceTo(ring.point(uv)) <= 1e-12, "parted at $at, $uv")
        }
        us.forEach { u ->
            val side = ring.point(Vec2(u, at))
            assertTrue(first.sideAlongU(atStart = false).point(u).distanceTo(side) <= 1e-12, "the side before $at, $u")
            assertTrue(second.sideAlongU(atStart = true).point(u).distanceTo(side) <= 1e-12, "the side after $at, $u")
        }
    }
}
