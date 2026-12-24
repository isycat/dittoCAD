package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.BoreEnds
import dittocad.kernel.construct.BoreLands
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TaperedRims
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BoreLandsTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5

    private fun among(part: Body, count: Int): Body {
        val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (20.0 + it * 2.0), "box$it").faces }
        return Body(part.faces + others)
    }

    private fun toothed(): Body {
        val start = Vec2(3.0, -0.3)
        val far = Vec2(-3.0, 0.3)
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        fun flank(p: Vec2, q: Vec2, x: Double): Segment {
            val points = listOf(Vec3(p.x, p.y, 0.0), Vec3(x, 0.0, 0.0), Vec3(q.x, q.y, 0.0))
            return Segment.CurveTo(q, BSplineCurve(2, knots, points))
        }
        val centre = Vec2(0.0, 0.0)
        val a = Vec2(3.0, 0.3)
        val b = Vec2(-3.0, -0.3)
        val pieces = listOf(
            flank(start, a, 2.8),
            Segment.ArcTo(far, centre, true),
            flank(far, b, -2.8),
            Segment.ArcTo(start, centre, true),
        )
        val base = Frame.fromZ(Vec3.Z * 2.0, Vec3.Z)
        val tool = Solids.extrude(Profile(ProfileLoop.Path(start, pieces)), base, 4.0, "bore").orThrow()
        val stock = box(12.0, 12.0, 5.0, Vec3(-6.0, -6.0, 0.0))
        return Booleans.subtract(stock, tool).orThrow()
    }

    @Test
    fun onlyNarrowSplineTeethAllowTheBoreToContinueToItsSharedFloor() {
        val part = toothed()
        val lands = part.faces.filter { it.surface is Cylinder }
        assertEquals(2, lands.size)
        val bore = lands.first().surface as Cylinder
        val short = BoreLands(emptySet(), fit, part::facesOn)
        assertNull(short.floor(lands, bore, wall / 2))
        val counts = listOf(10, 1000).map { count ->
            val body = among(part, count)
            var seen = 0
            val tool = BoreLands(emptySet(), fit) { body.facesOn(it).also { seen++ } }
            val level = assertNotNull(tool.floor(lands, bore, wall))
            assertNear(2.0, bore.frame.origin.z + level * bore.frame.z.z)
            seen
        }
        assertEquals(listOf(4, 4), counts)
    }

    @Test
    fun aShortCountersinkCanMeetTheTubeOnlyAfterItsFloorMoves() {
        val profile = listOf(
            Vec2(1.0, 0.0),
            Vec2(6.0, 0.0),
            Vec2(6.0, 5.0),
            Vec2(3.0, 5.0),
            Vec2(3.0, 3.0),
            Vec2(2.9, 2.9),
            Vec2(1.0, 2.9),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val frame = Frame(Vec3.ZERO, Vec3.X, Vec3.Z)
        val part = Solids.revolve(Profile.polygon(profile), frame, axis, TWO_PI, "seat").orThrow()
        val face = part.faces.single { it.surface is Cone }
        val cone = face.surface as Cone
        val (low, high) = listOf(2.9, 3.0).map { (it - cone.frame.origin.z) * cone.frame.z.z }.sorted()
        fun end(y: Double): List<Vec2> {
            val r = cone.radius + cone.slope * y
            return listOf(Vec2(r, y), Vec2(r + wall * sqrt(2.0), y))
        }
        val outline = end(low) + end(high).asReversed()
        val bare = BoreEnds(emptySet(), fit, part::facesOn)
        assertNull(bare.taper(face, cone, wall, outline))
        val counts = listOf(10, 1000).map { count ->
            val body = among(part, count)
            var seen = 0
            val rims = TaperedRims(emptySet(), fit) { body.facesOn(it).also { seen++ } }
            val cut = rims.joined(face, low..high, outline, wall)
            val crossing = cut[2]
            assertNear(3.0 + wall, crossing.x)
            assertNear(3.0 - wall * (sqrt(2.0) - 1.0), cone.frame.origin.z + crossing.y * cone.frame.z.z)
            seen
        }
        assertEquals(listOf(2, 2), counts)
    }
}
