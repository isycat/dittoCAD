package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.bendHeld
import dittocad.kernel.geometry.hessian
import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The bound a nearly flush walk proves its steps with: a surface's distance Hessian at a point, and how far it can move
 * over a reach along the surface. The Hessian is the one the surface reports there, and every point a path of that
 * reach comes to has its Hessian within the bound, on a curved B-spline and on its offset.
 */
class BendHeldTest {
    /** A bicubic bump over [SIDE] square, two pieces each way, its heights rising and falling across it. */
    private fun bump(): BSplineSurface {
        val heights = listOf(0.0, 0.4, -0.3, 0.5, 0.1)
        val height = { i: Int, j: Int -> heights[i] * heights[(j + 2) % heights.size] + heights[j] / 2 }
        val net = heights.indices.map { i -> heights.indices.map { j -> Vec3(SIDE * i / 4, SIDE * j / 4, height(i, j)) } }
        return BSplineSurface(3, 3, cubicKnots(2), cubicKnots(2), net)
    }

    private fun Matrix3.frobenius(): Double = sqrt((row0 dot row0) + (row1 dot row1) + (row2 dot row2))

    private fun holds(surface: Surface, uv: Vec2, heading: Vec3) {
        val p = surface.point(uv)
        val normal = surface.normal(uv).normalized()
        val tangent = (heading - normal * (heading dot normal)).normalized()
        val held = assertNotNull(surface.bendHeld(p, uv), "a bound at $uv")
        val reported = surface.hessian(p)
        val off = (held.at + reported * -1.0).frobenius()
        assertTrue(off <= reported.frobenius() * AGREE + AGREE, "the Hessian held at $uv is the surface's: off by $off")
        val spread = assertNotNull(held.spread(REACH, tangent), "a spread over $REACH at $uv")
        (1..PARTS).forEach { k ->
            // A straight step laid onto the surface: its path along the surface is a little longer, kept within the reach.
            val there = surface.point(surface.parameters(p + tangent * (REACH * k / (PARTS + 1))))
            val moved = (surface.hessian(there) + reported * -1.0).frobenius()
            assertTrue(moved <= spread, "the Hessian moves $moved over ${(there - p).length} from $uv, past the bound $spread")
        }
    }

    @Test
    fun aBumpsHessianMovesWithinItsBound() {
        val bump = bump()
        listOf(Vec2(0.7, 0.6), Vec2(1.3, 1.5), Vec2(0.4, 1.2)).forEach { uv ->
            listOf(Vec3.X, Vec3.Y, Vec3(1.0, 1.0, 0.0)).forEach { holds(bump, uv, it) }
        }
    }

    @Test
    fun anOffsetsHessianMovesWithinItsBound() {
        val offset = OffsetSurface(bump(), OFFSET)
        listOf(Vec2(0.7, 0.6), Vec2(1.3, 1.5)).forEach { uv ->
            listOf(Vec3.X, Vec3(1.0, -1.0, 0.0)).forEach { holds(offset, uv, it) }
        }
    }

    private companion object {
        const val SIDE = 4.0
        const val REACH = 0.05
        const val PARTS = 6
        const val OFFSET = -0.3

        // The Hessian is read two ways, each to rounding of its few hundred operations.
        const val AGREE = 1e-9
    }
}
