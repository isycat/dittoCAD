package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.ConeMitre
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RolledRim
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RolledRimTest {
    private val radius = 15.0
    private val round = 0.2
    private val cone = Cone(Frame.WORLD, radius, sqrt(3.0))
    private val fit = Tolerance.DEFAULT

    private fun contact(wall: Double, at: Double, slope: Double): Vec3 {
        val x = at * (wall - round) / (at - round / hypot(1.0, slope))
        return Vec3(x, sqrt(at * at - x * x), (at - radius) / cone.slope)
    }

    private fun mitre(from: Vec3, to: Vec3) = ConeMitre(Circle(Frame.WORLD, radius), cone.slope, Vec3.X, round, from, to).patch(fit)

    @Test
    fun theConeAndWallMeetTheEndSmoothlyUpToTheMitre() {
        val wall = 1.5
        val from = contact(wall, radius - 0.25, cone.slope)
        val to = contact(wall, radius, 0.0)
        val made = assertNotNull(mitre(from, to))
        val axis = to * ((radius - round) / radius)
        listOf(0.0, 0.25, 0.5, 0.75, 1.0).forEach { t ->
            val flank = Vec2(t, 0.0)
            val root = Vec2(t, 1.0)
            val p = made.point(root)
            assertEquals(wall, made.point(flank).x, fit.linear)
            assertTrue(abs(made.normal(flank) dot Vec3.X) > 1.0 - fit.angular)
            assertEquals(0.0, cone.signedDistance(p), fit.linear)
            assertTrue(abs(made.normal(root) dot cone.normal(cone.parameters(p))) > 1.0 - fit.angular)
            val seam = made.point(Vec2(1.0, t)) - axis
            assertEquals(round, hypot(seam.x, seam.y), fit.linear)
        }
        assertNull(mitre(from, contact(wall + round, radius, 0.0)))
    }

    private fun plainEnd(): Body {
        val touch = sqrt(0.5)
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(1.0, -3.0),
                listOf(
                    Segment.LineTo(Vec2(6.0 + 2.0 * touch - 3.0, -3.0)),
                    Segment.LineTo(Vec2(6.0 + touch, -touch)),
                    Segment.ArcTo(Vec2(7.0, 0.0), Vec2(6.0, 0.0), true),
                    Segment.LineTo(Vec2(7.0, 4.0)),
                    Segment.LineTo(Vec2(1.0, 4.0)),
                    Segment.LineTo(Vec2(1.0, -3.0)),
                ),
            ),
        )
        return Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), PI / 2, "rim").orThrow()
    }

    @Test
    fun aPlaneAtTheEndLeavesTheRimToOrdinaryRemovalWithOnlyItsOwnEdgesRead() {
        val piece = plainEnd()
        val pick = piece.faces.single { it.surface is Torus }
        fun reads(count: Int): Int {
            val balls = List(count) { i ->
                val origin = Vec3.X * (radius + 3.0 * i)
                Face(Sphere(Frame.fromZ(origin, Vec3.Z), 1.0), true, emptyList(), FaceName("ball $i"))
            }
            val body = Body(piece.faces + balls)
            var seen = 0
            val rim = RolledRim(body, fit) { edge ->
                seen++
                body.facesOn(edge)
            }
            assertNull(rim.removed(pick))
            assertTrue(seen > 0)
            return seen
        }
        assertEquals(reads(10), reads(1_000))
    }
}
