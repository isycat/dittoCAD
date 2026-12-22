package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CurvedRoot
import dittocad.kernel.blend.QuadraticRound
import dittocad.kernel.check.area
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.withLoops
import kotlin.math.asin
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CurvedRootTest {
    private val radius = 0.5
    private val height = 0.1
    private val a = 0.25
    private val tolerance = Tolerance.DEFAULT
    private val size = Vec3(6.0, 6.0, 1.0)

    private fun hole(x: Double = 0.94): ProfileLoop {
        val gap = 0.18
        val low = a * (x * x - 1.0) + gap
        val p = Vec2(-x, low)
        val q = Vec2(x, low)
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val middle = low - 2.0 * a * x * x
        val curve = BSplineCurve(2, knots, listOf(Vec3(-x, low, 0.0), Vec3(0.0, middle, 0.0), Vec3(x, low, 0.0)))
        val path = listOf(
            Segment.CurveTo(q, curve),
            Segment.LineTo(Vec2(x, 0.75)),
            Segment.LineTo(Vec2(-x, 0.75)),
            Segment.LineTo(p),
        )
        return ProfileLoop.Path(p, path)
    }

    private fun solid(holes: List<ProfileLoop> = emptyList(), oblique: Boolean = false, endX: Double = 1.1): Pair<Body, Edge> {
        val frame = Frame.WORLD.copy(origin = Vec3(-3.0, -3.0, -1.0))
        val block = Solids.box(size, "block", frame).orThrow()
        val p = Vec2(-1.0, 0.0)
        val q = Vec2(1.0, 0.0)
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val curve = BSplineCurve(2, knots, listOf(-Vec3.X, -Vec3.Y * (2 * a), Vec3.X))
        val path = buildList {
            add(Segment.CurveTo(q, curve))
            if (oblique) {
                add(Segment.LineTo(Vec2(endX, -0.45)))
                add(Segment.LineTo(Vec2(1.5, -0.45)))
                add(Segment.LineTo(Vec2(1.5, 1.0)))
            } else {
                add(Segment.LineTo(Vec2(1.0, 1.0)))
            }
            add(Segment.LineTo(Vec2(-1.0, 1.0)))
            add(Segment.LineTo(p))
        }
        val profile = Profile(ProfileLoop.Path(p, path), holes)
        val rib = Solids.extrude(profile, Frame.WORLD, height, "rib").orThrow()
        val upper = checkNotNull(block.faceCalled(FaceName("block.top")))
        val lower = checkNotNull(rib.faceCalled(FaceName("rib.bottom")))
        val base = upper.withLoops(upper.loops + lower.loops.first())
        val floors = lower.loops.drop(1).map { Face(upper.surface, upper.forward, listOf(it), FaceName("island")) }
        val model = Body((block.faces - upper) + (rib.faces - lower) + base + floors)
        return model to base.edges.single { it.curve is BSplineCurve }
    }

    private fun rounded(sign: Double) {
        val (body, lowerRim) = solid()
        val base = FaceName(if (sign > 0) "block.top" else "rib.top")
        val edge = if (sign > 0.0) lowerRim else checkNotNull(body.faceCalled(base)).edges.single { it.curve is BSplineCurve }
        val before = checkedProperties(body).volume
        val made = assertNotNull(CurvedRoot(body, edge, radius, tolerance).made("fillet"))
        val patch = made.faces.single { it.surface is BSplineSurface }
        val floor = checkNotNull(made.faceCalled(base))
        val foot = patch.edges.single { floor in made.facesOn(it) }
        assertNear(1.0, patch.normalAt(foot.midpoint) dot floor.normalAt(foot.midpoint))
        val slope = 2.0 * a
        val length = sqrt(1.0 + slope * slope) + asinh(slope) / slope
        val turn = sign * 2.0 * atan(slope)
        val reach = sqrt(height * (2 * radius - height))
        val angle = asin(reach / radius)
        val low = radius - height
        val section = radius * reach - (low * reach + radius * radius * angle) / 2.0
        val first = reach * section - radius * reach * reach / 2.0 + (radius * radius * radius - low * low * low) / 3.0
        assertNear(radius * (angle * length + (reach * angle - height) * turn), patch.area())
        assertNear(sign * (section * length + first * turn), checkedProperties(made).volume - before)
    }

    @Test
    fun aParabolicRibRollsAtConstantRadiusAlongItsTopEdge() {
        rounded(1.0)
        rounded(-1.0)
    }

    @Test
    fun twoParabolicSpansShareOneRollingCircleWhereTheyJoin() {
        val knots = listOf(0.0, 0.0, 0.0, 0.5, 1.0, 1.0, 1.0)
        val points = listOf(-Vec3.X, Vec3(-0.5, -a, 0.0), Vec3(0.5, -a, 0.0), Vec3.X)
        val curve = BSplineCurve(2, knots, points)
        val outside = QuadraticRound(Vec3.Z, radius, height, -1.0, tolerance)
        val patch = assertNotNull(outside.surface(curve))
        val reach = sqrt(height * (2 * radius - height))
        for (u in listOf(0.0, 0.5, 1.0, 1.5, 2.0)) {
            val foot = patch.point(Vec2(u, 0.0))
            val p = patch.point(Vec2(u, 1.0)) - Vec3.Z * height
            val n = Vec3(2.0 * a * p.x, -1.0, 0.0).normalized()
            assertNear(a * (p.x * p.x - 1.0), p.y)
            assertNear(p + n * reach, foot)
            val centre = foot + Vec3.Z * radius
            assertNear(radius, patch.point(Vec2(u, 0.5)).distanceTo(centre))
        }
        val inside = QuadraticRound(Vec3.Z, radius, height, 1.0, tolerance)
        val tight = curve.copy(points = points.map { Vec3(it.x * a, it.y, it.z) })
        assertNull(inside.surface(tight))
    }

    @Test
    fun aRoundStopsOnTheOpposingParabolaWhenItsRadiusExceedsTheWidth() {
        val (body, _) = solid(listOf(hole()))
        val top = checkNotNull(body.faceCalled(FaceName("rib.top")))
        val edge = top.loops.first().coedges.single { it.edge.curve is BSplineCurve }.edge
        val before = checkedProperties(body).volume
        val made = assertNotNull(CurvedRoot(body, edge, radius, tolerance).made("fillet"))
        val patch = made.facesAnswering(FaceName("fillet[rib.side0|rib.top]")).single()
        val rim = top.loops.last().coedges.single { it.edge.curve is BSplineCurve }.edge
        val farWall = body.facesOn(rim).single { it !== top }
        val posts = farWall.edges.filter { it.curve is Line }
        assertEquals(2, posts.size)
        for (post in posts) {
            val after = made.facesOn(post)
            assertEquals(2, after.size)
            for (face in body.facesOn(post)) {
                val match = after.single { it.surface === face.surface }
                assertEquals(face.forward, match.forward)
                assertEquals(face.normalAtMiddleOf(post), match.normalAtMiddleOf(post))
            }
        }
        // At each normal distance t, the parallel arc length factor is one minus curvature times t.
        assertNear(0.38816910827782, patch.area())
        assertNear(0.01794701799590, before - checkedProperties(made).volume)
    }

    @Test
    fun theEndCircleRunsOnToTheObliquePlaneWithoutAKink() {
        val (body, _) = solid(listOf(hole(0.99)), oblique = true)
        val top = checkNotNull(body.faceCalled(FaceName("rib.top")))
        val edge = top.loops.first().coedges.single { it.edge.curve is BSplineCurve }.edge
        val before = checkedProperties(body).volume
        val made = assertNotNull(CurvedRoot(body, edge, radius, tolerance).made("fillet"))
        val patch = made.facesAnswering(FaceName("fillet[rib.side0|rib.top]")).single()
        val end = made.faces.single { it.surface is Cylinder }
        val seam = end.edges.single { patch in made.facesOn(it) }
        assertNear(1.0, end.normalAtMiddleOf(seam) dot patch.normalAtMiddleOf(seam))
        assertNear(radius, (end.surface as Cylinder).radius)
        // The extra arc at normal distance t runs one quarter of t before the oblique plane.
        assertNear(0.003559336601339, end.area())
        assertNear(0.018078765581006, before - checkedProperties(made).volume)
    }

    @Test
    fun aLooseCubicOnTheOpposingWallSplitsOnTheTruePlaneSection() {
        val (body, _) = solid(listOf(hole(0.99)), oblique = true)
        val top = checkNotNull(body.faceCalled(FaceName("rib.top")))
        val edge = top.loops.first().coedges.single { it.edge.curve is BSplineCurve }.edge
        val old = top.loops.last().coedges.single { it.edge.curve is BSplineCurve }.edge
        val wall = body.facesOn(old).single { it !== top }
        val points = (old.curve as BSplineCurve).points
        val p = points.first()
        val q = points.last()
        val middle = points[1]
        val gap = sqrt(LOOSEST_FIT * tolerance.linear)
        val controls = listOf(p, (p + middle * 2.0) / 3.0 + Vec3.Y * gap, (q + middle * 2.0) / 3.0, q)
        val degree = 3
        val knots = List(degree + 1) { 0.0 } + List(degree + 1) { 1.0 }
        val loose = Edge(BSplineCurve(degree, knots, controls), 0.0, 1.0, old.startVertex, old.endVertex)
        val faces = body.faces.map { face ->
            if (face !== wall && face !== top) {
                face
            } else {
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(loop.coedges.map { if (it.edge === old) it.copy(edge = loose) else it })
                    },
                )
            }
        }
        val model = Body(faces)
        val made = assertNotNull(CurvedRoot(model, edge, radius, tolerance).made("fillet"))
        val patch = made.facesAnswering(FaceName("fillet[rib.side0|rib.top]")).single()
        assertNear(0.38816910827782, patch.area())
        assertNear(0.018078765581006, checkedProperties(body).volume - checkedProperties(made).volume)
    }

    @Test
    fun aPlaneCrossingTheGapRejoinsItselfWithoutACrease() {
        val slope = 7.0 / 6.0
        val gap = 0.18
        val left = -0.99
        val right = (sqrt(slope * slope + 4 * a * (a + slope - gap)) - slope) / (2 * a)
        val p = Vec2(left, a * (left * left - 1.0) + gap)
        val q = Vec2(right, a * (right * right - 1.0) + gap)
        val mid = Vec3((left + right) / 2.0, a * (left * right - 1.0) + gap, 0.0)
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val curve = BSplineCurve(2, knots, listOf(Vec3(p.x, p.y, 0.0), mid, Vec3(q.x, q.y, 0.0)))
        val boundary = listOf(
            Segment.CurveTo(q, curve),
            Segment.LineTo(Vec2(1.0 - 0.75 / slope, 0.75)),
            Segment.LineTo(Vec2(left, 0.75)),
            Segment.LineTo(p),
        )
        val hole = ProfileLoop.Path(p, boundary)
        val (body, _) = solid(listOf(hole), oblique = true, endX = 1.0 + 0.45 / slope)
        val top = checkNotNull(body.faceCalled(FaceName("rib.top")))
        val edge = top.loops.first().coedges.single { it.edge.curve is BSplineCurve }.edge
        val before = checkedProperties(body).volume
        val made = Blends.filletMade(body, listOf(edge), radius, "fillet", chain = true).orThrow()
        val patch = made.facesAnswering(FaceName("fillet[rib.side0|rib.top]")).single()
        assertNear(0.384559050621406, patch.area())
        assertNear(0.017814267655709, before - checkedProperties(made).volume)
    }

    @Test
    fun aRoundNeedsARealPositiveRadiusAndAnEdgeOnItsBody() {
        val (body, edge) = solid()
        val (_, foreign) = solid()
        fun rejects(edges: List<Edge>, size: Double) {
            val result = Blends.filletMade(body, edges, size, "fillet", chain = true)
            assertTrue(result is Outcome.Failed)
            assertEquals(FailureKind.INVALID_INPUT, result.failure.kind)
        }
        assertSame(body, Blends.filletMade(body, listOf(edge), 0.0, "fillet", chain = true).orThrow(), "a radius of 0 rounds nothing")
        listOf(-radius, Double.NaN, Double.POSITIVE_INFINITY).forEach { rejects(listOf(edge), it) }
        rejects(emptyList(), radius)
        rejects(listOf(foreign), radius)
    }

    @Test
    fun onlyWallsInTheFootprintCanStopTheRound() {
        val (body, edge) = solid()
        val at = Frame.WORLD.copy(origin = Vec3(0.0, -0.5, 0.0))
        val near = Solids.box(Vec3(0.1, 0.1, 0.1), "near", at).orThrow()
        assertNull(CurvedRoot(Body(body.faces + near.faces), edge, radius, tolerance).made("fillet"))
        val (rib, _) = solid(listOf(hole()))
        val top = checkNotNull(rib.faceCalled(FaceName("rib.top")))
        val upper = top.loops.first().coedges.single { it.edge.curve is BSplineCurve }.edge
        fun checks(part: Body, rim: Edge, count: Int): Int {
            val others = (1..count).flatMap {
                Solids.box(size, "far$it", Frame.WORLD.copy(origin = Vec3.X * (10.0 * it))).orThrow().faces
            }
            val model = Body(part.faces + others)
            var seen = 0
            val change = CurvedRoot(model, rim, radius, tolerance) { box, margin ->
                model.facesMeeting(box, margin).also { seen += it.size }
            }
            val made = assertNotNull(change.made("fillet"))
            assertSame(others.last(), made.faceCalled(others.last().name))
            return seen
        }
        for ((part, rim) in listOf(body to edge, rib to upper)) {
            val small = checks(part, rim, 10)
            assertTrue(small > 0)
            assertEquals(small, checks(part, rim, 1000))
        }
    }
}
