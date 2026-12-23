package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.MovedEdges
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SteppedPlane
import dittocad.kernel.geometry.Circle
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
import kotlin.test.assertTrue

class MovedEdgesTest {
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
    fun aFilletFollowsTheOuterEdgeOfTheStep() {
        val depth = 1.0
        val raised = assertNotNull(SteppedPlane(blank, cap, fit).carried(Vec3.Z * depth))
        val moved = assertNotNull(raised.faceCalled(cap.name))
        val old = blank.faces.single { it.surface is Torus }
        val rim = MovedEdges(blank, raised).paths(cap, moved)
        val edge = rim.getValue(old.name).single().top
        assertTrue(moved in raised.facesOn(edge))
        val rounded = Blends.fillet(raised, listOf(edge), fillet, "upper").orThrow()
        val major = radius - 2 * fillet
        val area = fillet * fillet * (1 - PI / 4)
        val removed = 2 * PI * (major * area + fillet * fillet * fillet / 6)
        assertNear(removed, checkedProperties(raised).volume - checkedProperties(rounded).volume)
    }

    @Test
    fun onlyOldAndNewEdgesAreRead() {
        val raised = assertNotNull(SteppedPlane(blank, cap, fit).carried(Vec3.Z))
        val moved = assertNotNull(raised.faceCalled(cap.name))
        val expected = MovedEdges(blank, raised).paths(cap, moved)
        assertTrue(expected.isNotEmpty())
        fun reads(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (radius * it * 2), "extra$it").faces }
            val group = Body(blank.faces + far)
            val result = Body(raised.faces + far)
            var seen = 0
            val links = MovedEdges(group, result) { body, edge -> body.facesOn(edge).also { seen++ } }
            assertEquals(expected, links.paths(cap, moved))
            assertTrue(links.paths(cap, cap).isEmpty())
            return seen
        }
        assertEquals(reads(10), reads(1000))
    }
}
