package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.RadialStep
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SteppedPlane
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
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
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CarriedOutlineTest {
    private val radius = 5.0
    private val bore = 1.0
    private val fillet = 0.5
    private val height = 3.0
    private val fit = Tolerance.DEFAULT
    private val centre = Vec2(0.0, 0.0)
    private val profile = Profile(ProfileLoop.Round(centre, radius), listOf(ProfileLoop.Round(centre, bore)))
    private val stock = Solids.extrude(profile, Frame.WORLD, height, "blank").orThrow()
    private val rim = stock.edges.single { (it.curve as? Circle)?.radius == radius && it.midpoint.z == height }
    private val blank = Blends.fillet(stock, listOf(rim), fillet, "rim").orThrow()
    private val cap = blank.faces.single { it.surface is Plane && it.edges.first().midpoint.z == height }

    @Test
    fun aStepKeepsTheBoreAndTheRound() {
        val step = SteppedPlane(blank, cap, fit)
        val outer = radius - fillet
        val area = PI * (outer * outer - bore * bore)
        val base = checkedProperties(blank).volume
        val round = blank.faces.single { it.surface is Torus }
        for (distance in listOf(fillet, -fillet)) {
            val result = assertNotNull(step.carried(Vec3.Z * distance))
            assertNear(base + area * distance, checkedProperties(result).volume)
            assertSame(round, result.faceCalled(round.name))
            val top = assertNotNull(result.faceCalled(cap.name))
            assertEquals(2, top.loops.size)
            assertTrue(top.edges.all { it.midpoint.z == height + distance })
        }
        assertNull(step.carried(Vec3.X))
    }

    @Test
    fun onlyTheRimAndTheBoreAreVisited() {
        fun visits(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (radius * it * 2), "extra$it").faces }
            val group = Body(blank.faces + far)
            var seen = 0
            val step = SteppedPlane(group, cap, fit) { edge -> group.facesOn(edge).also { seen++ } }
            val result = assertNotNull(step.carried(Vec3.Z))
            assertSame(far.last(), result.faceCalled(far.last().name))
            return seen
        }
        assertEquals(2, visits(10))
        assertEquals(2, visits(1000))
    }

    @Test
    fun aCarriedCylindricalArcContinuesBothEndPlanes() {
        val start = Vec2(radius, 0.0)
        val arc = Segment.ArcTo(Vec2(0.0, radius), centre, true)
        val path = ProfileLoop.Path(start, listOf(arc, Segment.LineTo(start)))
        val stock = Solids.extrude(Profile(path), Frame.WORLD, height, "sector").orThrow()
        val picked = stock.faces.single { it.surface is Cylinder }
        val outer = radius + fillet
        val expected = height * PI * (outer * outer - radius * radius) / 4
        fun raised(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (radius * it * 2), "extra$it").faces }
            val group = Body(stock.faces + far)
            var seen = 0
            val step = RadialStep(group, picked, fit) { edge -> group.facesOn(edge).also { seen++ } }
            val result = assertNotNull(step.carried(fillet))
            assertSame(far.last(), result.faceCalled(far.last().name))
            val apart = far.toSet()
            val local = Body(result.faces.filterNot { it in apart })
            assertNear(expected, checkedProperties(local).volume - checkedProperties(stock).volume)
            return seen
        }
        assertEquals(4, raised(10))
        assertEquals(4, raised(1000))
    }
}
