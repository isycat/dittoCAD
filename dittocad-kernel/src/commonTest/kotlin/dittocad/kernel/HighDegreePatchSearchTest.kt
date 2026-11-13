package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

private const val DEGREE = 10
private const val SIZE = 50.0
private const val OFF = 0.5

/**
 * A single piece of a tenth-degree patch, as a file fits a free-form face in one: it has five of its spread of points
 * each way to start a search from, and a step across a wide piece taken as flat overshoots. A search for a point's
 * parameters ran away to a corner of the patch, and the face's mesh, its area and its hits followed the wrong point.
 */
class HighDegreePatchSearchTest {
    private val knots = List(DEGREE + 1) { 0.0 } + List(DEGREE + 1) { 1.0 }

    /** Rolling hills: each control point lifted by a wave, the net sheared and drawn in towards one side, where u runs slowly. */
    private val patch = BSplineSurface(
        DEGREE,
        DEGREE,
        knots,
        knots,
        (0..DEGREE).map { i ->
            (0..DEGREE).map { j ->
                val (s, t) = i.toDouble() / DEGREE to j.toDouble() / DEGREE
                Vec3(SIZE * s * s * s + 8.0 * t * t, SIZE * t, 14.0 * sin(2.0 * PI * 2.0 * s) * cos(2.0 * PI * 1.5 * t))
            }
        },
    )

    @Test
    fun aPointOnATenthDegreePatchIsFoundWhereItIs() {
        val misses = grid().mapNotNull { uv ->
            val at = patch.point(uv)
            val found = patch.parameters(at)
            patch.point(found).distanceTo(at).takeIf { it > 1e-6 }?.let { "$uv -> $found off by $it" }
        }
        assertTrue(misses.isEmpty(), "${misses.size} points not found: ${misses.take(5)}")
    }

    @Test
    fun aPointOffATenthDegreePatchIsFoundNoFurtherThanItIs() {
        val misses = grid().mapNotNull { uv ->
            val p = patch.point(uv) + patch.normal(uv) * OFF
            val distance = patch.point(patch.parameters(p)).distanceTo(p)
            distance.takeIf { it > OFF + 1e-6 }?.let { "$uv off by $it" }
        }
        assertTrue(misses.isEmpty(), "${misses.size} points found further than they lie: ${misses.take(5)}")
    }

    private fun grid(): List<Vec2> = (0..12).flatMap { i -> (0..12).map { j -> Vec2(0.02 + 0.96 * i / 12, 0.02 + 0.96 * j / 12) } }
}
