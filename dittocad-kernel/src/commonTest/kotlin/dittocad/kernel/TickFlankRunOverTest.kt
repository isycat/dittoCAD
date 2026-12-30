package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.FaceMoves
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Wabeco "Anneau gradué" tick mark (KB-35): a groove up a ring's round wall from the chamfer round its foot to a
 * ceiling, its flanks 0.054 mm wide at 45° and a 0.3 mm round at its back between them. A flank moved out into the
 * groove narrows it: past 0.054 mm the round, put back after the move, is wider than both flanks. As a fillet too wide
 * for its faces does, it rolls on the edges where they meet the ring's wall, and the flanks are gone: the groove's
 * section is the round alone, from wall to wall.
 */
class TickFlankRunOverTest {
    private fun ring(): Body {
        val disc = Solids.revolve(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(RADIUS - FOOT, 0.0), Vec2(RADIUS, FOOT), Vec2(RADIUS, HIGH), Vec2(0.0, HIGH))),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            "ring",
        ).orThrow()
        return Booleans.subtract(disc, groove(0.0, "tick")).orThrow()
    }

    /**
     * The groove with its +x flank moved [by] out into it, as a solid from under the ring's foot up to the ceiling. While
     * the round touches both flanks it is tangent to them; wider than they are, it rests on the edges where they meet the
     * ring's wall, as a fillet run over a face too narrow for it does.
     */
    private fun groove(by: Double, name: String): Body {
        val n1 = Vec2(-1.0, 1.0) * (1 / sqrt(2.0))
        val n2 = Vec2(1.0, 1.0) * (1 / sqrt(2.0))
        val p1 = SIDE + n1 * by
        val p2 = Vec2(-SIDE.x, SIDE.y)
        // The round's centre lies its radius from both flanks, on the groove's side of each.
        val a = n1.dot(p1) + BACK
        val b = n2.dot(p2) + BACK
        val det = n1.x * n2.y - n1.y * n2.x
        val tangent = Vec2((a * n2.y - n1.y * b) / det, (n1.x * b - a * n2.x) / det)
        val (t1, t2) = (tangent - n1 * BACK) to (tangent - n2 * BACK)
        val way = Vec2(n1.y, -n1.x)
        val back = Vec2(-n2.y, n2.x)
        val (from, to, centre) = if (t1.length <= RADIUS && t2.length <= RADIUS) {
            Triple(t1, t2, tangent)
        } else {
            // Where the moved flank's line, running out along it, meets the wall; the other flank is where it was.
            val along = -p1.dot(way) + sqrt(p1.dot(way) * p1.dot(way) - (p1.dot(p1) - RADIUS * RADIUS))
            val e1 = p1 + way * along
            val middle = (e1 + p2) * 0.5
            val half = (e1 - p2).length / 2
            val up = Vec2(-(e1 - p2).y, (e1 - p2).x) * (1 / (2 * half))
            Triple(e1, p2, middle + up * sqrt(BACK * BACK - half * half))
        }
        val profile = Profile(
            ProfileLoop.Path(
                from + way * OUT,
                listOf(
                    Segment.LineTo(from),
                    Segment.ArcTo(to, centre, false),
                    Segment.LineTo(to + back * OUT),
                    Segment.LineTo(from + way * OUT),
                ),
            ),
        )
        return Solids.extrude(profile, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), CEILING + 1.0, name).orThrow()
    }

    /** The flank towards +x, facing back into the groove. */
    private fun flank(body: Body): Face = body.faces.single { face ->
        face.surface is Plane && face.bounds.center.x in 0.2..0.3 &&
            face.normalAt(face.edges.first().midpoint).let { it.x < -0.5 && it.y > 0.5 }
    }

    @Test
    fun aFlankMovedPastItsWidthLetsTheRoundRunOverBothFlanksToTheWall() = listOf(0.04, 0.1, 0.2).forEach { by ->
        val body = ring()
        val face = flank(body)
        val normal = face.normalAt(face.edges.first().midpoint)
        val expected = Booleans.subtract(
            Solids.revolve(
                Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(RADIUS - FOOT, 0.0), Vec2(RADIUS, FOOT), Vec2(RADIUS, HIGH), Vec2(0.0, HIGH))),
                Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
                Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
                TWO_PI,
                "ring",
            ).orThrow(),
            groove(by, "tick"),
        ).orThrow().properties.volume
        val ways = listOf(
            "shifted" to Shells.shiftFace(body, face.name, normal * by, Tolerance.DEFAULT).orThrow(),
            "moved" to FaceMoves.moved(body, face.name, by, Tolerance.DEFAULT) { true },
        )
        ways.forEach { (how, moved) ->
            assertEquals(emptyList(), BodyCheck.findingsSince(moved, listOf(body), Tolerance.DEFAULT).map { it.message }, "$how $by sound")
            assertNear(expected, moved.properties.volume, 1e-9, "$how $by:")
            val round = body.faces.single { it.surface is dittocad.kernel.geometry.Cylinder && it.bounds.center.y in 14.8..15.0 }
            assertTrue(moved.faces.any { it.name == round.name }, "$how $by: the round keeps its name")
            val flanks = moved.faces.count { it.surface is Plane && it.bounds.center.y in 14.9..15.1 && it.bounds.center.z in 0.6..2.5 }
            assertEquals(if (by > WIDTH) 0 else 2, flanks, "$how $by: flanks left")
        }
    }

    private companion object {
        const val RADIUS = 15.0
        const val FOOT = 0.5
        const val HIGH = 10.0
        const val CEILING = 2.6
        const val BACK = 0.3
        const val OUT = 1.0

        /** How wide each flank is. */
        const val WIDTH = 0.0535
        val SIDE = Vec2(0.24998842608667585, 14.997916714891527)
    }
}
