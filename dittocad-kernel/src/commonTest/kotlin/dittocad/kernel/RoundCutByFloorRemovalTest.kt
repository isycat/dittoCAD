package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A round along the edge between a side wall and a floor a degree off the flat bottom the solid was cut to after: the
 * bottom cuts the round away along most of its length, leaving it on the floor only near its far end. Taken off, the
 * side wall meets the floor and the bottom again in sharp edges, and where the floor's edge with the side wall runs
 * under the bottom, the bottom meets the side wall instead.
 */
class RoundCutByFloorRemovalTest {
    /** A degree, the floor's rise and the top's fall towards the jaw's round end. */
    private val degree = PI / 180.0

    /** The jaw's round end: about x 25, z -15 in the x-z plane, of radius 10, touching the floor and the top. */
    private val centre = Vec2(25.0, -15.0)

    private val bottomTouch = Vec2(centre.x + 10.0 * sin(degree), centre.y - 10.0 * cos(degree))
    private val topTouch = Vec2(centre.x + 10.0 * sin(degree), centre.y + 10.0 * cos(degree))

    /**
     * A jaw from x 20, 30 wide, its floor rising a degree and its top falling a degree towards its round end, a full round
     * from the floor to the top; its edges with its -y side rounded at 1 mm where [rounded], along the floor, round the
     * end and along the top; joined to a round boss of radius 25 standing on z -25 about the z axis; all cut flat at
     * z -25.
     */
    private fun jaw(rounded: Boolean): Body {
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(20.0, bottomTouch.y - (bottomTouch.x - 20.0) * tan(degree)),
                listOf(
                    Segment.LineTo(bottomTouch),
                    Segment.ArcTo(topTouch, centre, true),
                    Segment.LineTo(Vec2(20.0, topTouch.y + (topTouch.x - 20.0) * tan(degree))),
                    Segment.LineTo(Vec2(20.0, bottomTouch.y - (bottomTouch.x - 20.0) * tan(degree))),
                ),
            ),
        )
        // The profile in the x-z plane, carried along -y from y 15 to y -15.
        val plain = Solids.extrude(profile, Frame(Vec3(0.0, 15.0, 0.0), Vec3.X, Vec3.Z), 30.0, "jaw").orThrow()
        val side = plain.edges.filter { edge ->
            listOf(edge.startVertex.position, edge.endVertex.position, edge.midpoint).all { abs(it.y + 15.0) < 1e-9 } &&
                edge.midpoint.x > 20.5
        }
        assertEquals(3, side.size, "the -y side's edges along the floor, round the end and along the top")
        val jaw = if (rounded) Blends.fillet(plain, side, 1.0, "round").orThrow() else plain
        val boss = cylinder(25.0, 25.0, Frame(Vec3(0.0, 0.0, -25.0), Vec3.X, Vec3.Y), "boss")
        val joined = Booleans.union(jaw, boss).orThrow()
        return Booleans.subtract(joined, box(45.0, 60.0, 10.0, Vec3(-15.0, -30.0, -35.0), "bottom")).orThrow()
    }

    @Test
    fun aRoundTheBottomCutAlongMostOfItsLengthComesOffSharp() {
        val body = jaw(rounded = true)
        // The round along the floor, which the bottom cuts away along most of its length.
        val round = body.faces.single { face ->
            (face.surface as? Cylinder)?.radius?.let { r -> abs(r - 1.0) < 1e-9 } == true && face.edges.all { it.midpoint.z < -20.0 }
        }
        val made = Rounds.remove(body, setOf(round.name)).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT.over(body)), "sound")
        assertTrue(made.faces.none { it.name == round.name }, "the round is gone")
        assertNear(checkedProperties(jaw(rounded = false)).volume, checkedProperties(made).volume, 1e-9, "the volume, as built sharp:")
    }
}
