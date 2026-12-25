package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/** The end of a flat strip between two rounds, narrower than the chamfer of its inside edge against a round wall. */
class ChamferPassingOverANarrowStripTest {
    /** A round pocket whose floor comes down a round to a strip and goes on down another, cut off aslant at the strip's far corner. */
    private fun pocket(): Body {
        val floor = ProfileLoop.Path(
            Vec2(NEAR - 1.0, 3.0),
            listOf(
                Segment.LineTo(Vec2(NEAR - 1.0, 1.0)),
                Segment.ArcTo(Vec2(NEAR, 0.0), Vec2(NEAR, 1.0), true),
                Segment.LineTo(Vec2(FAR, 0.0)),
                Segment.ArcTo(Vec2(FAR + RUN, -DROP), Vec2(FAR, -1.0), false),
                Segment.LineTo(Vec2(3.0, -DROP)),
                Segment.LineTo(Vec2(3.0, 3.0)),
                Segment.LineTo(Vec2(NEAR - 1.0, 3.0)),
            ),
        )
        val over = Solids.extrude(Profile(floor), Frame(Vec3(-3.0, 0.0, 0.0), Vec3.Y, Vec3.Z), 6.0, "floor").orThrow()
        val round = Solids.cylinder(ROUND, 4.0, "wall", Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y)).orThrow()
        val kept = Frame.fromZ(CORNER, -SLANT)
        val side = Solids.box(Vec3(10.0, 10.0, 10.0), "slant", Frame(CORNER - (kept.x + kept.y) * 5.0, kept.x, kept.y)).orThrow()
        val hollow = Booleans.intersect(Booleans.intersect(round, over).orThrow(), side).orThrow()
        val block = Solids.box(Vec3(8.0, 8.0, 4.0), "block", Frame(Vec3(-4.0, -4.0, -2.0), Vec3.X, Vec3.Y)).orThrow()
        return Booleans.subtract(block, hollow).orThrow()
    }

    private fun floorAt(y: Double): Double = when {
        y < NEAR -> 1.0 - sqrt(max(0.0, 1.0 - (y - NEAR) * (y - NEAR)))
        y < FAR -> 0.0
        y < FAR + RUN -> sqrt(1.0 - (y - FAR) * (y - FAR)) - 1.0
        else -> -DROP
    }

    /** How high the bevel lies [off] the wall at [at], its foot the chamfer's size from there on the floor. */
    private fun bevelAt(at: Vec3, off: Double): Double {
        val into = -at / ROUND
        val foot = generateSequence(SIZE) { sqrt(SIZE * SIZE - floorAt(at.y + into.y * it).let { low -> low * low }) }.take(20).last()
        return SIZE + (floorAt(at.y + into.y * foot) - SIZE) * off / foot
    }

    /** What lies under the bevel and over the floor, the bevel going straight on past both ends of the edge. */
    private fun underBevel(): Double {
        val step = 2 * ROUND / STEPS
        return (0 until STEPS).sumOf { i ->
            (0 until STEPS).sumOf { j ->
                val p = Vec3((i + 0.5) * step, (j + 0.5) * step - ROUND, 0.0)
                val inside = hypot(p.x, p.y) < ROUND && ((p - CORNER) dot SLANT) < 0.0
                val at = when {
                    ((p - CORNER) dot (Vec3.Z cross CORNER)) > 0.0 -> CORNER
                    ((p - START) dot (Vec3.Z cross START)) < 0.0 -> START
                    else -> p * (ROUND / hypot(p.x, p.y))
                }
                if (inside) max(0.0, bevelAt(at, ((at - p) dot at) / ROUND) - floorAt(p.y)) else 0.0
            }
        } * step * step
    }

    @Test
    fun theBevelPassesOverOntoTheRoundAndGoesStraightOnIntoTheWalls() {
        val before = pocket()
        val picked = before.edges.minBy { it.midpoint.distanceTo((START + CORNER).normalized() * ROUND) }
        val after = Blends.chamfer(before, listOf(picked), SIZE, "chamfer").orThrow()
        assertEquals(underBevel(), MassProperties.of(after).volume - MassProperties.of(before).volume, 1e-4)
        assertEquals(emptyList(), BodyCheck.findingsSince(after, listOf(before), Tolerance.DEFAULT))
        assertEquals(before.faces.size + 1, after.faces.size, "the bevel, and no other face")
    }

    private companion object {
        const val SIZE = 0.5
        const val ROUND = 2.0
        const val NEAR = -1.13
        const val FAR = -0.867
        const val RUN = 0.6
        const val DROP = 0.2
        const val STEPS = 2000
        val START = onWall(NEAR)
        val CORNER = onWall(-0.945)

        /** The way out of the pocket through its slanting side, leaning from the way the edge runs there. */
        val SLANT = (Vec3.Z cross CORNER).normalized() * 0.7 + CORNER.normalized() * sqrt(1.0 - 0.7 * 0.7)

        fun onWall(y: Double) = Vec3(sqrt(ROUND * ROUND - y * y), y, 0.0)
    }
}
