package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A chamfer at the foot of a ridge's round end alone, where the foot runs on smoothly along the ridge's straight sides:
 * past its ends the chamfer keeps bending the way the round end does, and its one face narrows to nothing where the
 * sides cut it off. It adds no flat face across its ends.
 */
class ChamferRunningOutTest {
    /** A plate with half a bar lying on it, one end of the bar half a ball of the bar's own radius. */
    private fun ridged(): Body {
        val plate = Solids.box(Vec3(40.0, 40.0, 5.0), "plate", Frame(Vec3(-20.0, -20.0, -5.0), Vec3.X, Vec3.Y)).orThrow()
        val outline = ProfileLoop.Path(
            Vec2(0.0, -RADIUS),
            listOf(
                Segment.ArcTo(Vec2(RADIUS, 0.0), Vec2(0.0, 0.0), true),
                Segment.LineTo(Vec2(RADIUS, 10.0)),
                Segment.LineTo(Vec2(0.0, 10.0)),
                Segment.LineTo(Vec2(0.0, -RADIUS)),
            ),
        )
        val along = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val bar = Solids.revolve(Profile(outline), Frame(Vec3.ZERO, Vec3.Z, Vec3.X), along, 2 * PI, "bar").orThrow()
        return Booleans.union(plate, bar).orThrow()
    }

    /** What the cone round the ball's upright axis fills: of each ring about it, the part outside the bar, half a turn and on. */
    private fun filled(): Double {
        val turn = 2 * asin(SIZE / 2 / RADIUS)
        val (top, inner) = RADIUS * sin(turn) to RADIUS * cos(turn)
        val layer = top / STEPS
        return (0 until STEPS).sumOf { i ->
            val z = (i + 0.5) * layer
            val ball = sqrt(RADIUS * RADIUS - z * z)
            val outer = RADIUS + SIZE + (inner - RADIUS - SIZE) * z / top
            val ring = (outer - ball) / STEPS
            (0 until STEPS).sumOf { k ->
                val out = ball + (k + 0.5) * ring
                // Beside the bar the ring lies outside it until it comes within the bar's half width at this height.
                val past = PI / 2 - asin(ball / out)
                out * ring * (PI + 2 * past)
            } * layer
        }
    }

    @Test
    fun aRoundEndsFootChamferNarrowsToNothingOnTheSidesBesideIt() {
        val body = ridged()
        val foot = body.edges.single { it.curve is Circle && abs(it.midpoint.z) < NEAR && it.midpoint.x < -NEAR }
        val made = Blends.chamfer(body, listOf(foot), SIZE, "bevel").orThrow()
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
        assertEquals(body.faces.size + 1, made.faces.size, "one face more: ${made.faces.map { it.name }}")
        assertEquals(filled(), MassProperties.of(made).volume - MassProperties.of(body).volume, 1e-4)
    }

    private companion object {
        const val RADIUS = 3.0
        const val SIZE = 0.5
        const val STEPS = 1000
        const val NEAR = 1e-6
    }
}
