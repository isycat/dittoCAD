package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val DEGREE = 3
private const val PITCH = 2.0

/**
 * A B-spline sheet moved, as a solid is placed or a copy of it set against it in a Boolean: how sharply it bends about
 * each point is read of the pieces made for the sheet where it was, each point taken back, and none is made again. A
 * key ring cut by a moved copy of itself made every piece twice, and every edit of a moved solid made them all anew.
 * The work is counted.
 */
class MovedSplineBendsTest {
    private val knots = List(DEGREE + 1) { 0.0 } + listOf(0.25, 0.5, 0.75) + List(DEGREE + 1) { 1.0 }
    private val along = knots.size - DEGREE - 1

    private val hills = BSplineSurface(
        DEGREE,
        DEGREE,
        knots,
        knots,
        List(along) { i -> List(along) { j -> Vec3(i * PITCH, j * PITCH, sin(i * 0.9) * cos(j * 0.7)) } },
    )

    private val asked = List(along * along) { k -> hills.point(Vec2((k / along + 0.5) / along, (k % along + 0.5) / along)) }

    @Test
    fun aMovedSheetBendsAsItDidWithNoPieceMadeAgain() {
        val here = asked.map { hills.curvatureBound(it, REACH) }
        val move = Transform.rotation(Vec3(1.0, 2.0, 3.0), 0.7, Vec3(4.0, -1.0, 2.0)).let {
            it.copy(
                translation =
                it.translation + Vec3(5.0, 6.0, -7.0),
            )
        }
        val moved = hills.transformed(move)
        val again = moved.transformed(Transform.translation(Vec3(-3.0, 0.0, 1.0)))
        val before = TracingWork.pieces
        val there = asked.map { moved.curvatureBound(move.point(it), REACH) }
        val further = asked.map { again.curvatureBound(Vec3(-3.0, 0.0, 1.0) + move.point(it), REACH) }
        assertEquals(0L, TracingWork.pieces - before, "pieces made again for the moved sheet")
        here.indices.forEach { k ->
            assertTrue(here[k] > 0.0, "the hills bend at ${asked[k]}")
            assertEquals(here[k], there[k], here[k] * CLOSE, "bend about ${asked[k]} moved")
            assertEquals(here[k], further[k], here[k] * CLOSE, "bend about ${asked[k]} moved twice")
        }
    }

    private companion object {
        const val REACH = 0.5

        /** As near as a point moved and taken back comes to itself, against the bend. */
        const val CLOSE = 1e-9
    }
}
