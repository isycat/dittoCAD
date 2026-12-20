package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RadialStep
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

class GroovedBoreTest {
    private val radius = 2.25
    private val by = 0.5
    private val height = 4.0
    private val depth = 1.0
    private val half = 0.25
    private val start = Vec2(radius, 0.0)
    private val trace = listOf(
        Segment.LineTo(Vec2(4.0, 0.0)),
        Segment.LineTo(Vec2(4.0, height)),
        Segment.LineTo(Vec2(radius, height)),
        Segment.LineTo(Vec2(radius, depth + half)),
        Segment.ArcTo(Vec2(radius, depth - half), Vec2(radius, depth), false),
        Segment.LineTo(start),
    )
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val profile = Profile(ProfileLoop.Path(start, trace))
    private val stock = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "hub").orThrow()
    private val bore = stock.faces.single { it.surface is Cylinder && !it.forward && it.edges.any { edge -> edge.midpoint.z == height } }
    private val groove = stock.faces.single { it.surface is Torus }

    private fun check(made: Body) {
        val added = PI * by * (2 * radius - by) * (height - depth - half)
        assertNear(added, checkedProperties(made).volume - checkedProperties(stock).volume)
        assertSame(groove, made.faceCalled(groove.name))
        val top = assertNotNull(made.faceCalled(bore.name))
        assertNear(radius - by, (top.surface as Cylinder).radius)
    }

    @Test
    fun aBoreEndsOnTheTangentPlaneOfTheGroove() {
        check(Shells.moveFace(stock, bore.name, by).orThrow())
    }

    @Test
    fun onlyTheTwoRimsLocateTheShoulder() {
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 * it), "far$it").faces }
            val body = Body(stock.faces + far)
            var seen = 0
            val change = RadialStep(body, bore, Tolerance.DEFAULT) { body.facesOn(it).also { seen++ } }
            val made = assertNotNull(change.carried(by))
            assertSame(far.last(), made.faceCalled(far.last().name))
            assertSame(groove, made.faceCalled(groove.name))
            return seen
        }
        assertEquals(2, visits(10))
        assertEquals(2, visits(1000))
    }
}
