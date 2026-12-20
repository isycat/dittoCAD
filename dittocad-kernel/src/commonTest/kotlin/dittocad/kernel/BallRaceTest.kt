package dittocad.kernel

import dittocad.kernel.blend.BallRace
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.area
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesMeeting
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BallRaceTest {
    private val major = 6.0
    private val tube = 1.25
    private val sphere = 1.26
    private val radius = 0.5
    private val offset = 1.0
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

    private fun race(side: Double): Body {
        val rim = major + side * offset
        val far = major + side * 2.0
        val depth = sqrt(tube * tube - offset * offset)
        val start = Vec2(rim, -2.0)
        val parts = listOf(
            Segment.LineTo(Vec2(rim, -depth)),
            Segment.ArcTo(Vec2(rim, depth), Vec2(major, 0.0), side > 0),
            Segment.LineTo(Vec2(rim, 2.0)),
            Segment.LineTo(Vec2(far, 2.0)),
            Segment.LineTo(Vec2(far, -2.0)),
            Segment.LineTo(start),
        )
        val profile = Profile(ProfileLoop.Path(start, parts))
        val ring = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2.0 * PI, "groove").orThrow()
        val shape = Sphere(Frame(Vec3.Y * major, Vec3.X, Vec3.Y), sphere)
        val ball = Body(listOf(Face(shape, true, emptyList(), FaceName("ball"))))
        return Booleans.union(ring, ball).orThrow()
    }

    private fun fill(side: Double, volume: Double, area: Double, removed: Double) {
        val body = race(side)
        val before = checkedProperties(body).volume
        val original = body.faces.single { it.surface is Torus }
        val chosen = original.edges.first { edge -> body.facesOn(edge).any { it.surface is Sphere } }
        val made = assertNotNull(BallRace(body, chosen, radius, Tolerance.DEFAULT).made("fillet"))
        val patch = made.faces.single { it.surface is Pipe }
        val groove = made.faces.single { it.surface is Torus }
        assertEquals(2, patch.edges.size)
        val seat = patch.edges.single { edge -> made.facesOn(edge).any { it.surface is Cylinder } }
        val rail = patch.edges.single { it !== seat }
        assertNear(1.0, patch.normalAt(rail.midpoint) dot groove.normalAt(rail.midpoint))
        val radial = seat.midpoint
        assertNear(major + side * offset, sqrt(radial.x * radial.x + radial.y * radial.y))
        assertNear(removed, original.area() - groove.area())
        assertNear(area, patch.area())
        assertNear(volume, checkedProperties(made).volume - before)
    }

    @Test
    fun aBallInARaceFillsToTheCylinderBeyondTheGroove() {
        // Integrate the radial field (rho squared minus rim squared) / (2 rho) over torus, sphere and rolling arc.
        fill(1.0, 0.251166519671904, 0.653274101841020, 2.624037765039299)
        fill(-1.0, 0.176792170593935, 0.608830068357850, 1.974305495628978)
    }

    @Test
    fun aRaceChecksOnlyTheSectorTouchedByTheBall() {
        val part = race(1.0)
        val groove = part.faces.single { it.surface is Torus }
        val chosen = groove.edges.first { edge -> part.facesOn(edge).any { it.surface is Sphere } }
        fun checks(count: Int): Int {
            val others = (1..count).flatMap {
                Solids.box(Vec3(1.0, 1.0, 1.0), "far$it", Frame.WORLD.copy(origin = Vec3.X * (10.0 * it))).orThrow().faces
            }
            val model = Body(part.faces + others)
            var seen = 0
            val change = BallRace(model, chosen, radius, Tolerance.DEFAULT) { box, margin ->
                model.facesMeeting(box, margin).also { seen += it.size }
            }
            val made = assertNotNull(change.made("fillet"))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        val small = checks(10)
        assertTrue(small > 0)
        assertEquals(small, checks(1000))
    }
}
