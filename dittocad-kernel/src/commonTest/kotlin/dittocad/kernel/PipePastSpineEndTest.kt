package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.MovedSeedWork
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.OnSheets
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.hessian
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val WIDE = 20.0
private const val UPRIGHT = 8.0
private const val ROUND = 1.0
private const val SPINE_LENGTH = 10.0
private const val ROOM = 4.0

/** The most steps the walk past the spine's end may take: a fifth above the 205 it takes. It ran to 200,000 and failed before. */
private const val MOST_STEPS = 250L

/** A step a point is moved by to measure how the distance changes, against which its gradient is checked. */
private const val NUDGE = 1e-6

private const val HILL_PIECES = 6
private const val HILLS_WIDE = 12.0
private const val HILLS_HIGH = 0.6
private const val SET_OFF = 0.5
private const val PAST_SIDE_V = 2.7
private const val PAST_SIDE_ALONG = 0.4
private const val PAST_SIDE_UP = 0.3

/** How nearly a walk's Newton steps settle on where two surfaces meet, for each unit of a point's largest coordinate. */
private const val SETTLED_AS_A_WALK = 1e-12

/** Points asked for along each piece of a trace: its knot's parameters are searched for at most once among them all. */
private const val POINTS_ASKED = 8

/** Low hills over a square, cubic each way. */
private fun hills(): BSplineSurface {
    val along = (0 until HILL_PIECES + 3).map { HILLS_WIDE * it / (HILL_PIECES + 2) }
    val net = along.map { x -> along.map { y -> Vec3(x, y, HILLS_HIGH * sin(x) * cos(0.7 * y)) } }
    return BSplineSurface(3, 3, cubicKnots(HILL_PIECES), cubicKnots(HILL_PIECES), net)
}

/**
 * A fillet's pipe round a traced edge ends where its edge's trace ends. Past that end it runs on straight, as its normals
 * there already said, and a point out there lies past its border: its distance was to a ball about the end, which its
 * normal did not follow, and a walk along where it meets another surface was proven only ever shorter steps out there
 * (Wabeco's Excentrique fillets ran on for minutes). A walk onto a surface set off from a B-spline follows that
 * surface's sheet from where it stands, and how it bends past a side is measured from its known nearest point: each was
 * a search of the base's whole spread, at every step. Past a side, its foot is found as nearly as a walk settles, and
 * the knots of a curve on it are searched for once, not at every point asked between them.
 */
class PipePastSpineEndTest {
    private val wide = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Z), WIDE)

    /** A pipe round a piece of where a wide cylinder and an upright one cross, and the end of that piece with its way out. */
    private fun pipe(): Triple<Pipe, Vec3, Vec3> {
        val upright = Cylinder(Frame(Vec3.ZERO, Vec3.X, Vec3.Y), UPRIGHT)
        val region = Aabb(Vec3(-ROOM, -WIDE, WIDE - ROOM), Vec3(ROOM, WIDE, WIDE + ROOM))
        val crossing = assertIs<SurfaceIntersection.Curves>(intersect(wide, upright, Tolerance.DEFAULT, region)).curves
        val spine = assertIs<IntersectionCurve>(crossing.first()).between(0.0, SPINE_LENGTH)
        val end = spine.knots.last()
        return Triple(Pipe(spine, ROUND, wide, 0.0), spine.point(end), spine.derivative(end).normalized())
    }

    @Test
    fun pastItsSpinesEndAPipeRunsOnStraightAndItsDistanceFollowsItsNormal() {
        val (pipe, end, way) = pipe()
        val out = (end - Vec3(0.0, end.y, 0.0)).normalized()
        val p = end + way * ROUND + (out cross way).normalized() * (ROUND * 2)
        assertEquals(ROUND, pipe.signedDistance(p), Tolerance.DEFAULT.linear, "as far from the straight run on as across it")
        assertEquals(ROUND, pipe.beyond(p), Tolerance.DEFAULT.linear, "past its border by how far it lies past the end")
        val normal = pipe.gradient(p)
        val measured = listOf(Vec3.X, Vec3.Y, Vec3.Z).map {
            (pipe.signedDistance(p + it * NUDGE) - pipe.signedDistance(p - it * NUDGE)) /
                (2 * NUDGE)
        }
        assertTrue(
            abs(measured[0] - normal.x) + abs(measured[1] - normal.y) + abs(measured[2] - normal.z) < NUDGE * 2,
            "the distance changes as its normal says: $measured against $normal",
        )
    }

    @Test
    fun aWalkAlongAPipeRunsPastItsSpinesEndInStepsItsBendProves() {
        val (pipe, end, way) = pipe()
        val out = (end - Vec3(0.0, end.y, 0.0)).normalized()
        val cut = Plane(Frame.fromZ(end, out cross way))
        val before = TracingWork.walkSteps
        val met = intersect(pipe, cut, Tolerance.DEFAULT, Aabb(end - Vec3(ROOM, ROOM, ROOM), end + Vec3(ROOM, ROOM, ROOM)))
        val steps = TracingWork.walkSteps - before
        assertIs<SurfaceIntersection.Curves>(met, "the walk past the end finishes: $met")
        assertTrue(steps <= MOST_STEPS, "$steps steps")
    }

    @Test
    fun aStepOntoASurfaceSetOffFollowsItsSheetWithNoSearchOfItsBase() {
        val hills = hills()
        val offset = OffsetSurface(hills, SET_OFF)
        val pipe = Pipe(Line(Vec3(-2.0, HILLS_WIDE / 2, SET_OFF), Vec3(1.0, 0.1, 0.0).normalized()), ROUND * 2, Plane(Frame.WORLD), 0.0)
        val curve = assertIs<SurfaceIntersection.Curves>(intersect(pipe, offset, Tolerance.DEFAULT, hills.box)).curves
            .filterIsInstance<IntersectionCurve>().first()
        val inside = curve.knots.map(curve::point).filter { offset.beyond(it) == 0.0 }
        val (from, to) = inside[inside.size / 2] to inside[inside.size / 2 + 1]
        val uv = offset.parameters(from)
        val before = hills.searches
        val read = MovedSeedWork.piecesRead
        val next = Meeting(pipe, offset).projectionOnSheets(to, (to - from).normalized(), OnSheets(from, null, uv))
        assertTrue(next != null && next.point.distanceTo(to) < Tolerance.DEFAULT.linear, "the step lands on the curve: ${next?.point}")
        assertEquals(0L, hills.searches - before, "searches of the base's whole spread")
        assertEquals(0L, MovedSeedWork.piecesRead - read, "pieces of its spread read for a seed")
    }

    @Test
    fun howASurfaceSetOffBendsPastItsSideIsMeasuredFromItsKnownNearest() {
        val hills = hills()
        val offset = OffsetSurface(hills, SET_OFF)
        val side = offset.point(Vec2(HILL_PIECES.toDouble(), HILL_PIECES / 2.0))
        val p = side + Vec3(1.0, 0.0, 0.0)
        assertTrue(offset.beyond(p) > 0.0, "the point lies past the side")
        val before = hills.searches
        offset.hessian(p)
        assertEquals(0L, hills.searches - before, "searches of the base's whole spread")
    }

    @Test
    fun theFootOfAPointPastASurfaceSetOffsSideIsOnItCarriedOnStraight() {
        val offset = OffsetSurface(hills(), SET_OFF)
        val side = HILL_PIECES.toDouble()
        val (du, dv) = offset.derivatives(Vec2(side, PAST_SIDE_V))
        val p = offset.point(Vec2(side, PAST_SIDE_V)) + du.normalized() + dv.normalized() * PAST_SIDE_ALONG + Vec3.Z * PAST_SIDE_UP
        val foot = offset.followed(p, Vec2(side, PAST_SIDE_V))
        assertEquals(side, foot.x, 0.0, "the foot stays on the side")
        // Carried on straight past the side, the offset there runs along its derivative across the side: the miss lies
        // in the plane of that derivative and the normal, square to the rest of the derivative along the side.
        val (across, along) = offset.derivatives(foot)
        val square = (along - across * ((along dot across) / (across dot across))).normalized()
        val miss = (p - offset.point(foot)) dot square
        // Past the side the distance moves with the foot along the side at first order, so the foot is found as nearly
        // as a walk settles where two surfaces meet, not to the linear tolerance only: off by that, the walk's Newton steps
        // never settled past the side, and each point was searched for again over the whole spread.
        assertTrue(abs(miss) <= SETTLED_AS_A_WALK * (1.0 + p.largestComponent), "the miss off the offset carried on straight: $miss")
    }

    @Test
    fun pointsAlongACurveOnASurfaceSetOffAreSteppedToFromTheirKnotsOnce() {
        val hills = hills()
        val offset = OffsetSurface(hills, SET_OFF)
        val pipe = Pipe(Line(Vec3(-2.0, HILLS_WIDE / 2, SET_OFF), Vec3(1.0, 0.1, 0.0).normalized()), ROUND * 2, Plane(Frame.WORLD), 0.0)
        val curve = assertIs<SurfaceIntersection.Curves>(intersect(pipe, offset, Tolerance.DEFAULT, hills.box)).curves
            .filterIsInstance<IntersectionCurve>().first()
        val inside = curve.knots.indices.filter { offset.beyond(curve.point(curve.knots[it])) == 0.0 }.dropLast(1)
        // Points asked across the pieces by turns, as cells along a fillet ask: each piece's knot is searched for once.
        // What one search for a point's nearest reads, measured on a point no search has asked of before.
        val readBefore = MovedSeedWork.piecesRead
        offset.parameters(curve.point((curve.knots[inside.first()] + curve.knots[inside.first() + 1]) / 2) + Vec3.Z * NUDGE)
        val perSearch = MovedSeedWork.piecesRead - readBefore
        val (before, read) = hills.searches to MovedSeedWork.piecesRead
        (1 until POINTS_ASKED).forEach { step ->
            inside.forEach { curve.point(curve.knots[it] + (curve.knots[it + 1] - curve.knots[it]) * step / POINTS_ASKED) }
        }
        val (searched, seeds) = (hills.searches - before) to (MovedSeedWork.piecesRead - read)
        assertTrue(searched <= inside.size, "searches of the base's whole spread: $searched for ${inside.size} pieces")
        assertTrue(seeds <= inside.size * perSearch, "pieces read for a seed: $seeds for ${inside.size} pieces, $perSearch a search")
    }
}
