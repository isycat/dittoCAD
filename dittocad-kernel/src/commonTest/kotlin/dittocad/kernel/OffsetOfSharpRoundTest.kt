package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** A sharp edge's round, as a file's 0.002 mm one between a bearing housing's faces. */
private const val ROUND = 0.002
private const val LONG = 10.0

/** A fillet's ball of 0.3 mm rolled over it: its centre runs on the round's offset by that much. */
private const val BALL = 0.3

/** How near a point of the offset its bend is asked: a walk's step along where a plane cuts it. */
private const val NEAR = 5e-4

/** How much more than the offset's own bend, one over its radius, its bound may be: [LOOSEST] of a piece's. */
private const val LOOSEST = 1.25

/**
 * The offset of a sharp round, bent 500 per mm about its axis and not at all along it, by a ball's radius: a cylinder of
 * the radius and the round's, bent by one over that. Each piece of the round bounded its gentle bend, nought, by as much
 * as the whole form changes over it (Weyl), which reached one over the ball's radius and left the offset no bound
 * within half a micron of a point, and a walk along where a plane cut it was held to steps as short as pieces halved under
 * that. Each bend bounded by its own entry's change, and the entry between over how far the two keep apart, the gentle
 * bend is nought and the offset's bound its own. Unbounded on the old bounds.
 */
class OffsetOfSharpRoundTest {
    private val half = sqrt(2.0) / 2
    private val round = BSplineSurface(
        2,
        1,
        listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0),
        listOf(0.0, 0.0, LONG, LONG),
        listOf(Vec3(ROUND, 0.0, 0.0), Vec3(ROUND, ROUND, 0.0), Vec3(0.0, ROUND, 0.0)).map { listOf(it, it + Vec3.Z * LONG) },
        listOf(listOf(1.0, 1.0), listOf(half, half), listOf(1.0, 1.0)),
    )

    @Test
    fun theOffsetOfASharpRoundIsBoundedByItsOwnBend() {
        val offset = OffsetSurface(round, BALL)
        val p = offset.point(Vec2(0.5, LONG / 2))
        val bound = offset.curvatureBound(p, NEAR)
        val own = 1.0 / (ROUND + BALL)
        assertTrue(bound <= own * LOOSEST, "the offset's bend within $NEAR of a point is bounded by $bound, its own is $own")
    }
}
