package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer along the bottom of a V groove whose walls are rounded at both its mouths, where the bottom runs on smoothly
 * between the rounds: the chamfer follows it there, narrowing to a point halfway, and leaves no face across its ends.
 */
class ChamferNarrowingInAGrooveTest {
    /** A block [LONG] long with a groove [DEEP] deep and as wide along its top, its walls rounded by [ROUND] at both ends. */
    private fun grooved(): Body = Booleans.union(besideWall(-1.0), besideWall(1.0)).orThrow()

    /** The half of the block on one [side] of the groove's bottom, its wall swept straight up along its slant with its rounds. */
    private fun besideWall(side: Double): Body {
        val across = Vec3(-side * DEEP, HALF, 0.0).normalized()
        val up = across cross Vec3.Z
        val rounded = ProfileLoop.Path(
            Vec2(-FAR, 0.0),
            listOf(
                Segment.LineTo(Vec2(-ROUND, 0.0)),
                Segment.ArcTo(Vec2(0.0, ROUND), Vec2(-ROUND, ROUND), true),
                Segment.LineTo(Vec2(0.0, LONG - ROUND)),
                Segment.ArcTo(Vec2(-ROUND, LONG), Vec2(-ROUND, LONG - ROUND), true),
                Segment.LineTo(Vec2(-FAR, LONG)),
                Segment.LineTo(Vec2(-FAR, 0.0)),
            ),
        )
        val under = Frame(Vec3(0.0, HIGH - DEEP, 0.0) - up * FAR, across, Vec3.Z)
        val wall = Solids.extrude(Profile(rounded), under, 2 * FAR, "wall$side").orThrow()
        val corner = Frame(Vec3(min(0.0, side * WIDE), 0.0, 0.0), Vec3.X, Vec3.Y)
        val half = Solids.box(Vec3(WIDE, HIGH, LONG), "half$side", corner).orThrow()
        return Booleans.intersect(half, wall).orThrow()
    }

    private fun bottomOf(body: Body): Edge = body.edges.single { edge ->
        val ends = listOf(edge.startVertex, edge.endVertex).map { it.position }
        edge.curve is Line && ends.all { abs(it.y - (HIGH - DEEP)) < CLOSE && abs(it.x) < CLOSE }
    }

    /** What lies under a chamfer that shrinks by the square of the way to halfway along the groove's bottom, past one end of it. */
    private fun pastAnEnd(section: Double): Double {
        val turn = PI / 4 / STEPS
        return (0 until STEPS).sumOf { i ->
            val share = (i + 0.5) / STEPS
            val left = 1 - share * share
            section * left * left * ROUND * cos(share * PI / 4) * turn
        }
    }

    @Test
    fun aGroovesBottomChamferNarrowsToAPointBetweenTheRoundsAtItsMouths() {
        val body = grooved()
        val made = Blends.chamfer(body, listOf(bottomOf(body)), SIZE, "bevel").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        val half = atan(HALF / DEEP)
        val section = SIZE * SIZE * sin(half) * cos(half)
        val filled = section * (LONG - 2 * ROUND) + 2 * pastAnEnd(section)
        assertEquals(filled, MassProperties.of(made).volume - MassProperties.of(body).volume, filled * CLOSE)
        assertEquals(body.faces.size + 1, made.faces.size)
    }

    private companion object {
        const val FAR = 40.0
        const val WIDE = 10.0
        const val HIGH = 12.0
        const val HALF = 2.0
        const val DEEP = 8.0
        const val LONG = 20.0
        const val ROUND = 1.0
        const val SIZE = 2.0
        const val STEPS = 1000
        const val CLOSE = 1e-3
    }
}
