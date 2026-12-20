package dittocad.kernel

import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.WiderRing
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WiderRingTest {
    private val outer = 6.0
    private val bore = 5.0
    private val height = 4.0
    private val small = 0.25
    private val radius = 1.5
    private val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
    private val start = Vec2(outer, 0.0)
    private val end = Vec2(outer - small, height)
    private val centre = Vec2(end.x, height - small)
    private val path = listOf(
        Segment.LineTo(Vec2(outer, centre.y)),
        Segment.ArcTo(end, centre, true),
        Segment.LineTo(Vec2(bore, height)),
        Segment.LineTo(Vec2(bore, 0.0)),
        Segment.LineTo(start),
    )
    private val profile = Profile(ProfileLoop.Path(start, path))
    private val stock = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "rim").orThrow()
    private val picked = stock.faces.single { it.surface is Torus }

    @Test
    fun aLargerRoundReachesTheBoreBeyondTheFlat() {
        val by = (small - radius) * (sqrt(2.0) - 1)
        val made = Shells.moveFace(stock, picked.name, by).orThrow()
        val arc = made.faces.single { it.surface is Torus }.surface as Torus
        assertNear(radius, arc.minor)
        assertNear(outer - radius, arc.major)
        val r = outer - radius
        val x = bore - r
        val h = sqrt(radius * radius - x * x)
        val tube = (outer * outer - bore * bore) * (height - radius)
        val wall = h * (r * r - bore * bore + radius * radius - h * h / 3)
        val turn = r * (x * h + radius * radius * asin(h / radius))
        assertNear(PI * (tube + wall + turn), checkedProperties(made).volume)
    }

    @Test
    fun theSearchEndsAtTheFirstSurvivingWall() {
        fun cost(count: Int): Int {
            val far = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (outer * it * 2), "far$it").faces }
            val body = Body(stock.faces + far)
            var seen = 0
            val change = WiderRing(body, picked, Tolerance.DEFAULT) { body.facesOn(it).also { seen++ } }
            val made = assertNotNull(change.grown(radius))
            assertSame(far.last(), made.faceCalled(far.last().name))
            return seen
        }
        assertEquals(3, cost(10))
        assertEquals(3, cost(1000))
    }

    @Test
    fun aRoundOnTheBoreEndsOnTheOutsideRound() {
        val top = Vec2(outer, height - small)
        val inner = Vec2(bore, top.y)
        val edges = listOf(
            Segment.LineTo(top),
            Segment.ArcTo(end, centre, true),
            Segment.LineTo(Vec2(bore + small, height)),
            Segment.ArcTo(inner, Vec2(bore + small, top.y), true),
            Segment.LineTo(Vec2(bore, 0.0)),
            Segment.LineTo(start),
        )
        val tube = Profile(ProfileLoop.Path(start, edges))
        val solid = Solids.revolve(tube, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "tube").orThrow()
        val roll = solid.faces.single { (it.surface as? Torus)?.major == bore + small }
        val wanted = outer - bore
        val made = Shells.moveFace(solid, roll.name, (small - wanted) * (sqrt(2.0) - 1)).orThrow()
        val enlarged = assertNotNull(made.faceCalled(roll.name))
        val arc = enlarged.surface as Torus
        assertNear(wanted, arc.minor)
        assertNear(outer, arc.major)
        val rim = enlarged.edges.single { edge -> made.facesOn(edge).all { it.surface is Torus } }
        val p = rim.midpoint
        assertNear(0.0, arc.signedDistance(p))
        assertNear(0.0, (made.facesOn(rim).single { it !== enlarged }.surface as Torus).signedDistance(p))
        assertEquals(solid.faces.size - 1, made.faces.size)
        assertTrue(checkedProperties(made).volume < checkedProperties(solid).volume)
    }
}
