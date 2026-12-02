package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.over
import dittocad.kernel.topology.transformed
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A plateau with a trench along its edge at y 0, whose wall leans back 7°, that edge rounded at 1; a wall standing across
 * the plateau's end on a floor a little under 1 down, its foot coved at 2, the floor running out under the plateau's edge
 * as a ledge whose top meets the round where it meets the trench's wall; and the ledge cut off slantwise from the round's corner with that wall towards the
 * cove, where the trench ends. Over the ledge the round takes the whole height of the trench's wall above it, and meets
 * the ledge along its own edge with the wall; it ends on the cove, which touches the ledge. Taken off, the wall comes back
 * above the ledge, as it stood before the round.
 */
class RoundOverALedgeRemovalTest {
    private fun built(radius: Double?): Body {
        // The trench's wall leans back from the plateau's edge going down, as a cast wall is drafted.
        val across = Vec3(0.0, cos(DRAFT), -sin(DRAFT))
        val from = Vec3(-1.0, 0.0, 0.0) - across * 10.0 - (Vec3.X cross across) * 7.0
        val trench = Solids.box(Vec3(43.0, 10.0, 9.0), "trench", Frame(from, Vec3.X, across)).orThrow()
        val plateau = Booleans.subtract(box(41.0, 35.0, 10.0, Vec3(0.0, -15.0, -10.0), "plateau"), trench).orThrow()
        val edge = plateau.edges.single { abs(it.midpoint.y) < 1e-9 && abs(it.midpoint.z) < 1e-9 }
        val rounded = radius?.let { Blends.fillet(plateau, listOf(edge), it, "round").orThrow() } ?: plateau
        val walled = Booleans.union(
            box(10.0, 35.0, 20.0, Vec3(-10.0, -15.0, -10.0), "wall"),
            box(24.0, 12.5, 10.0 - LEDGE, Vec3(-10.0, -10.5, -10.0), "ledge"),
        ).orThrow()
        val foot = walled.edges.single { abs(it.midpoint.x) < 1e-9 && abs(it.midpoint.z + LEDGE) < 1e-9 }
        // The trench's end, slantwise from where the round meets the wall at the ledge's height towards the cove.
        val corner = Vec2(14.0, -LEDGE * tan(DRAFT))
        val end = Solids.extrude(
            Profile.polygon(listOf(corner, Vec2(0.0, -2.2), Vec2(0.0, -10.0), Vec2(corner.x, -10.0))),
            Frame(Vec3(0.0, 0.0, -11.0), Vec3.X, Vec3.Y),
            22.0,
            "end",
        ).orThrow()
        val coved = Booleans.subtract(Blends.fillet(walled, listOf(foot), 2.0, "cove").orThrow(), end).orThrow()
        return Booleans.union(rounded, coved).orThrow()
    }

    private fun aRoundOverALedgeComesOff(body: Body, mirror: Transform? = null) {
        val rounds = Rounds.withSwept(body).filter { abs(it.radius - 1.0) < 1e-9 }
        assertEquals(1, rounds.size, "the plateau's round")
        val made = Rounds.remove(body, setOf(rounds.single().face)).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound")
        assertTrue(made.faces.none { it.name == rounds.single().face }, "the round is gone")
        assertNear(
            checkedProperties(
                built(null).let { sharp ->
                    mirror?.let(sharp::transformed) ?: sharp
                },
            ).volume,
            checkedProperties(made).volume,
            1e-9,
            "the volume, as never rounded:",
        )
    }

    @Test
    fun aRoundOverALedgeComesOff() = aRoundOverALedgeComesOff(built(1.0))

    /** The round as a file writes it, a B-spline: filled in, its wedge is no prism. */
    @Test
    fun aSplineRoundOverALedgeComesOff() = aRoundOverALedgeComesOff(
        built(1.0).let { body ->
            Body(
                body.faces.map {
                    if (it.surface is Cylinder &&
                        it.name.value.startsWith("round")
                    ) {
                        splinedArc(it)
                    } else {
                        it
                    }
                },
            )
        },
    )

    /** The same mirrored, its faces' loops run the other way round: the round's corners gathered on the wall's side. */
    @Test
    fun aMirroredRoundOverALedgeComesOff() = aRoundOverALedgeComesOff(built(1.0).transformed(MIRROR), MIRROR)

    private companion object {
        val MIRROR = Transform.reflection(Vec3.ZERO, Vec3.Y)

        /** How far the trench's wall leans back. */
        val DRAFT = 7.0 * PI / 180.0

        /** How far below the plateau the ledge's top lies: where the round at 1 meets the trench's wall. */
        val LEDGE = 1.0 - sin(DRAFT)
    }
}
