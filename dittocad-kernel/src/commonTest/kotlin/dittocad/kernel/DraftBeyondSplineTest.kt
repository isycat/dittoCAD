package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.draftSection
import dittocad.kernel.construct.draftSpans
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.geometry.transposed
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.atan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DraftBeyondSplineTest {
    private val radius = 10.0
    private val height = 4.0
    private val below = 100.0
    private val slope = 0.02
    private val neutral = Frame(-Vec3.Z * below, Vec3.X, Vec3.Y)
    private val fit = Tolerance.DEFAULT
    private val knots = listOf(0.0, 0.0, 1.0, 1.0)

    private fun quarter(): Pair<Body, Face> {
        val x = Vec2(radius, 0.0)
        val y = Vec2(0.0, radius)
        val centre = Vec2(0.0, 0.0)
        val path = ProfileLoop.Path(centre, listOf(Segment.LineTo(x), Segment.ArcTo(y, centre, true), Segment.LineTo(centre)))
        val stock = Solids.extrude(Profile(path), Frame.WORLD, height, "sector").orThrow()
        val arc = Circle(Frame.WORLD, radius).asSpline(0.0, PI / 2, fit.linear)
        val poles = arc.points.map { listOf(it, it + Vec3.Z * height) }
        val weights = checkNotNull(arc.weights).map { listOf(it, it) }
        val surface = BSplineSurface(arc.degree, 1, arc.knots, knots, poles, weights)
        val old = stock.faces.single { it.surface is Cylinder }
        val wall = Face(surface, true, old.loops, old.name)
        return Body(stock.faces.map { if (it === old) wall else it }) to wall
    }

    @Test
    fun aRoundSplineDraftedAboutADistantPlaneGivesAQuarterFrustum() {
        val (body, wall) = quarter()
        val made = Shells.draft(body, setOf(wall.name), atan(slope), neutral).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertIs<Cone>(checkNotNull(made.faceNamed(wall.name)).surface)
        val wide = radius - below * slope
        val slim = wide - height * slope
        val volume = PI * height * (wide * wide + wide * slim + slim * slim) / 12
        assertNear(volume, MassProperties.of(made).volume)
    }

    @Test
    fun onlyTheDraftedWallSuppliesSpans() {
        val counts = listOf(10, 1000).map { size ->
            val (body, wall) = quarter()
            val others = (1..size).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (radius + it * 2.0), "box$it").faces }
            val stock = Body(body.faces + others)
            val before = draftSpans.count
            val made = Shells.draft(stock, setOf(wall.name), atan(slope), neutral).orThrow()
            assertIs<Cone>(checkNotNull(made.faceNamed(wall.name)).surface)
            draftSpans.count - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aTwistedWallMeetsThePlaneOnEachStraightGeneratorInEitherOrder() {
        val a = listOf(Vec3(0.0, 1.0, 1.0), Vec3(1.0, 2.0, 2.0), Vec3(2.0, 1.0, 1.0))
        val b = listOf(Vec3(0.0, 2.0, 4.0), Vec3(1.0, 3.0, 4.0), Vec3(2.0, 3.0, 5.0))
        val profile = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = a.zip(b) { low, high -> listOf(low, high) }
        val weights = listOf(listOf(1.0, 2.0), listOf(0.5, 1.0), listOf(1.0, 1.0))
        val wall = BSplineSurface(2, 1, profile, knots, net, weights)
        for (skin in listOf(wall, wall.transposed())) {
            val section = assertIs<BSplineCurve>(skin.draftSection(Frame.WORLD, fit))
            for (s in listOf(0.0, 0.25, 0.5, 0.75, 1.0)) {
                val low = wall.point(Vec2(s, 0.0))
                val high = wall.point(Vec2(s, 1.0))
                assertNear(low - (high - low) * (low.z / (high.z - low.z)), section.point(s))
            }
        }
        val parallel = wall.copy(net = a.map { listOf(it, it + Vec3.Y) }, weights = null)
        assertNull(parallel.draftSection(Frame.WORLD, fit))
    }
}
