package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet of the rim of a pocket's round corner alone, where the rim runs on smoothly along the flat walls beside it:
 * the ball rolls on round the corner's circle past its ends, and its one face narrows to nothing where the walls and
 * the corners past them cut it off. It adds no flat face across its ends.
 */
class FilletRunningOutTest {
    /** A block with a pocket [width] wide, open upwards, its two uprights at y = 0 rounded by [CORNER]. */
    private fun pocketed(width: Double): Body {
        val block = Solids.box(Vec3(40.0, 40.0, 10.0), "block", Frame(Vec3(-20.0, -20.0, -10.0), Vec3.X, Vec3.Y)).orThrow()
        val pocket = Solids.box(Vec3(width, 10.0, 6.0), "pocket", Frame(Vec3(0.0, 0.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val cut = Booleans.subtract(block, pocket).orThrow()
        val uprights = cut.edges.filter { edge ->
            edge.curve is Line && abs(edge.midpoint.y) < NEAR && abs(edge.startVertex.position.z - edge.endVertex.position.z) > 1.0 &&
                edge.midpoint.x in -NEAR..width + NEAR
        }
        assertEquals(2, uprights.size)
        return Blends.fillet(cut, uprights, CORNER, "corner").orThrow()
    }

    /** What the ball takes past the rim round the corner at ([CORNER], [CORNER]): the part of each ring about it that is in the block. */
    private fun taken(width: Double): Double {
        val solid = { x: Double, y: Double ->
            val nearest = x.coerceIn(CORNER, width - CORNER)
            y < 0.0 || x < 0.0 || x > width || (y < CORNER && (x - nearest) * (x - nearest) + (y - CORNER) * (y - CORNER) > CORNER * CORNER)
        }
        val ring = SIZE / RINGS
        val step = 2 * PI / TURNS
        return (0 until RINGS).sumOf { i ->
            val out = (i + 0.5) * ring
            val depth = SIZE - sqrt(SIZE * SIZE - (SIZE - out) * (SIZE - out))
            // Past the walls the ring goes on until it leaves the block: from the corner's middle each way, no further.
            val inBlock = { way: Int ->
                generateSequence(0.5) { it + 1.0 }
                    .takeWhile { k ->
                        val angle = 1.25 * PI + way * k * step
                        solid(CORNER + (CORNER + out) * cos(angle), CORNER + (CORNER + out) * sin(angle))
                    }.count()
            }
            depth * (CORNER + out) * ring * step * (inBlock(1) + inBlock(-1))
        }
    }

    private fun assertRunsOut(width: Double, changed: Int) {
        val body = pocketed(width)
        val rim = body.edges.single { it.curve is Circle && abs(it.midpoint.z) < NEAR && it.midpoint.x < CORNER }
        val made = Blends.fillet(body, listOf(rim), SIZE, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(body.faces.size + 1, made.faces.size, "one face more: ${made.faces.map { it.name }}")
        val round = made.faces.single { it.name.value.startsWith("round") }
        assertEquals(changed, round.edges.size, "the faces the fillet meets")
        assertEdgesLieOn(round)
        assertEquals(taken(width), MassProperties.of(body).volume - MassProperties.of(made).volume, 1e-4)
    }

    /** The [round]'s edges lie on it all along, up to where the faces beyond cut it down to nothing at a flat angle. */
    private fun assertEdgesLieOn(round: Face) = round.edges.forEach { edge ->
        val off = (0..ALONG).maxOf { k ->
            abs(round.surface.signedDistance(edge.curve.point(edge.start + (edge.end - edge.start) * k / ALONG)))
        }
        assertTrue(off <= 1e-9, "an edge runs $off mm off the fillet")
    }

    /** The corner's walls are longer than the ball rolls: it comes out on each. */
    @Test
    fun aPocketCornersFilletNarrowsToNothingOnTheWallsBesideIt() = assertRunsOut(12.0, 4)

    /** The end wall is shorter: the ball rolls on over it and over the round past it, and comes out on the far wall. */
    @Test
    fun aFilletRollsOnOverAShortWallAndTheRoundPastIt() = assertRunsOut(2 * CORNER + 0.3, 6)

    /**
     * A block with a round-ended slot down it, its top flat round the end and falling away in a round, along the slot's
     * straight walls, from where those begin: past the ends of the round end's rim both its faces run on smoothly, and
     * the rim runs on between the two beyond.
     */
    private fun slotted(): Body {
        val block = box(10.0, 7.0, 8.0, at = Vec3(-5.0, -4.0, -8.0))
        val slot = Booleans.union(
            box(2 * END, 5.0, 6.0, at = Vec3(-END, 0.0, -5.0)),
            cylinder(END, 6.0, Frame.WORLD.copy(origin = Vec3(0.0, 0.0, -5.0))),
        ).orThrow()
        val over = Booleans.subtract(
            box(12.0, 4.0, 4.0, at = Vec3(-6.0, 0.0, -3.0)),
            cylinder(FALL, 14.0, Frame(Vec3(-7.0, 0.0, -FALL), Vec3.Y, Vec3.Z)),
        ).orThrow()
        return Booleans.subtract(Booleans.subtract(block, slot).orThrow(), over).orThrow()
    }

    /** The ball rolls on over both faces' surfaces, and comes out through the edge the two faces beyond meet along. */
    @Test
    fun aFilletRollsOnPastItsRimsEndsOverTheFacesBothItsFacesRunOnInto() {
        val body = slotted()
        val rim = body.edges.single { it.curve is Circle && abs(it.midpoint.z) < NEAR && abs(it.midpoint.y + END) < NEAR }
        val made = Blends.fillet(body, listOf(rim), SIZE, "round").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(body.faces.size + 1, made.faces.size, "one face more: ${made.faces.map { it.name }}")
        assertEdgesLieOn(made.faces.single { it.name.value.startsWith("round") })
        // What lies above the ball's surface, a ring at a time about the round end: all of it round the end itself, and
        // past that what is outside the slot and under the falling top.
        val ring = SIZE / RINGS
        val step = PI / PAST_TURNS
        val taken = (0 until RINGS).sumOf { i ->
            val at = END + (i + 0.5) * ring
            val ball = sqrt(SIZE * SIZE - (END + SIZE - at) * (END + SIZE - at)) - SIZE
            val past = (0 until PAST_TURNS).sumOf { k ->
                val (x, y) = at * cos((k + 0.5) * step) to at * sin((k + 0.5) * step)
                if (abs(x) <= END) 0.0 else maxOf(0.0, sqrt(FALL * FALL - y * y) - FALL - ball)
            }
            at * ring * (-ball * PI + past * step)
        }
        assertEquals(taken, MassProperties.of(body).volume - MassProperties.of(made).volume, 1e-4)
    }

    private companion object {
        const val CORNER = 1.0
        const val SIZE = 0.5
        const val NEAR = 1e-9
        const val ALONG = 200
        const val RINGS = 400
        const val TURNS = 200_000
        const val END = 2.0
        const val FALL = 5.0
        const val PAST_TURNS = 20_000
    }
}
