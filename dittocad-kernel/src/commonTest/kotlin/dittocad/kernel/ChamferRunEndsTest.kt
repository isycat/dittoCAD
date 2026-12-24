package dittocad.kernel

import dittocad.kernel.blend.Blends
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
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer along some edges of a smooth run, a straight one and the hollow bend it runs into, over the lower edge of a
 * chamfer already there. Past each end of the picked ones it goes on the way the last of them does, straight or round the
 * same bend, until it leaves the part beside the edge that turns away from it, and adds no flat face across its end.
 */
class ChamferRunEndsTest {
    /** A plate whose wall goes round a corner, straight on, and round a hollow bend, its top edge all along cut off by [CUT]. */
    private fun plate(): Body {
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(-LENGTH, 0.0)),
                Segment.ArcTo(Vec2(-LENGTH - OUT, -OUT), Vec2(-LENGTH, -OUT), true),
                Segment.LineTo(Vec2(-LENGTH - OUT, -12.0)),
                Segment.LineTo(Vec2(12.0, -12.0)),
                Segment.LineTo(Vec2(12.0, 15.0)),
                Segment.LineTo(Vec2(IN, 15.0)),
                Segment.LineTo(Vec2(IN, IN)),
                Segment.ArcTo(Vec2(0.0, 0.0), Vec2(0.0, IN), false),
            ),
        )
        val block = Solids.extrude(Profile(outline), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), HEIGHT, "plate").orThrow()
        val first = block.edges.single { it.at(-LENGTH / 2, 0.0, HEIGHT) }
        return Blends.chamfer(block, listOf(first), CUT, "first", chain = true).orThrow()
    }

    private fun Edge.at(x: Double, y: Double, z: Double): Boolean = midpoint.distanceTo(Vec3(x, y, z)) < 1e-6

    @Test
    fun aChamferAlongPartOfARunLeavesThePartPastEachEnd() {
        val body = plate()
        val low = HEIGHT - CUT
        val bend = IN * (1 - 1 / sqrt(2.0))
        val straight = body.edges.single { it.at(-LENGTH / 2, 0.0, low) }
        val hollow = body.edges.single { it.at(IN - bend, bend, low) }
        val made = Blends.chamfer(body, listOf(straight, hollow), SIZE, "bevel").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        val added = made.faces.filter { it.name.value.startsWith("bevel.chamfer.") }
        assertEquals(2, added.size, "one face along each edge: ${added.map { it.name }}")
        assertEquals(-taken(), MassProperties.of(made).volume - MassProperties.of(body).volume, 1e-5)
    }

    /** What lies outside the bevel, summed over levels: beside the edges, and past them to where the wall turns away. */
    private fun taken(): Double {
        val down = SIZE
        val up = SIZE / sqrt(2.0)
        val levels = 200_000
        val step = (down + up) / levels
        return (0 until levels).sumOf { i ->
            val z = -down + (i + 0.5) * step
            // How far the bevel, and the cut already there, lie in from the wall at this level.
            val bevel = (z + down) / (down + up) * up
            val wall = if (z > 0) z else 0.0
            val beside = LENGTH * (bevel - wall) + PI / 4 * (sq(IN + bevel) - sq(IN + wall))
            (beside + pastBend(OUT - wall, OUT - bevel) + pastBend(IN + bevel, IN + wall)) * step
        }
    }

    /** Half of what a line [apart] from its centre cuts off a circle of [radius]. */
    private fun pastBend(radius: Double, apart: Double): Double =
        (sq(radius) * acos(apart / radius) - apart * sqrt(sq(radius) - sq(apart))) / 2

    private fun sq(x: Double) = x * x

    private companion object {
        const val LENGTH = 10.0
        const val HEIGHT = 5.0
        const val OUT = 3.5
        const val IN = 3.0
        const val CUT = 1.0
        const val SIZE = 0.5
    }
}
