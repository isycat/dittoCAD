package dittocad.kernel

import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

private const val R = 10.0
private const val SMALL = 3.0
private const val HIGH = 20.0
private const val BACK = 40.0
private const val LEAN = 20.0 * PI / 180.0
private const val BY = 0.5
private const val FAR_MOVE = 9.0

/** As a wall moved [FAR_MOVE] came out before its bridges were tried, and the meetings it asks: 216 when each was searched for. */
private const val FAR_MOVED_VOLUME = 32839.469178774205
private const val MOST_MEETINGS = 208L

/**
 * A small round that runs up an upright corner and on along the edge between the large rounds its two walls run up
 * into, and on along the ridge between the tops those run into, as a cup's corner under its rim: the ball rolled along
 * it leaves each wall for its large round at one place, and each large round for its top at one more. A top moved
 * rolls its large round anew, and the ball then leaves the one wall a way before or after it leaves the other: between
 * the two places it rolls between one wall and the other's large round, a face of its own (cut bench cup "solid
 * 15.face16", refused at the corner where the rounds met).
 */
class SmallRoundBridgeTest {
    @Test
    fun aTopMovedOutBridgesTheSmallRoundWhereItsWallsPartFromTheirRounds() = assertBridged(BY)

    @Test
    fun aTopMovedInBridgesTheSmallRoundTheOtherWay() = assertBridged(-BY)

    /** A top moved again where it made its stretches runs them on to where one move as far makes them. */
    @Test
    fun aTopMovedFurtherRunsItsStretchesOnAsOneMoveDoes() {
        val further = moved(moved(corner(), "TA", BY), "TA", BY)
        assertEquals(2, further.faces.count { '[' in it.name.value }, "the stretches run on: ${further.faces.map { it.name }}")
        assertNear(
            checkedProperties(moved(corner(), "TA", 2 * BY)).volume,
            checkedProperties(further).volume,
            relative = 1e-9,
            what = "moved twice:",
        )
    }

    /** A top moved back to where it was rolls its stretches shut: the corner is as it was. */
    @Test
    fun aTopMovedBackRollsItsStretchesShut() {
        val back = moved(moved(corner(), "TA", BY), "TA", -BY)
        assertEquals(corner().faces.map { it.name }.toSet(), back.faces.map { it.name }.toSet())
        assertNear(checkedProperties(corner()).volume, checkedProperties(back).volume, relative = 1e-9, what = "moved back:")
    }

    /** The other top moved as far leaves the corner its own mirror again, with no stretch, whichever top goes first. */
    @Test
    fun bothTopsMovedLeaveNoStretchWhicheverGoesFirst() {
        val (one, other) = listOf("TA" to "TB", "TB" to "TA").map { (first, then) -> moved(moved(corner(), first, BY), then, BY) }
        listOf(one, other).forEach { body ->
            assertTrue(body.faces.none { '[' in it.name.value }, "no stretch: ${body.faces.map { it.name }}")
        }
        assertNear(checkedProperties(one).volume, checkedProperties(other).volume, relative = 1e-9, what = "both tops moved:")
    }

    /**
     * A wall moved so far that its large round is rolled away from where the small round's ends now lie: a bridge between
     * the rounds whose ball centres lie off a wall has no spine, and no meeting of the walls is asked for to find one. Each
     * was searched for over the region, and on a cup's walls offset from its B-spline rounds every one was covered cell
     * by cell for nothing (575 thousand bend searches in one top's move).
     */
    @Test
    fun aBridgeWhoseCentresLieOffAWallAsksNoMeeting() {
        val asked = TracingWork.meetings
        val moved = moved(corner(), "A", FAR_MOVE)
        assertTrue(TracingWork.meetings - asked <= MOST_MEETINGS, "${TracingWork.meetings - asked} meetings asked")
        assertNear(FAR_MOVED_VOLUME, checkedProperties(moved).volume, relative = 1e-9, what = "wall moved $FAR_MOVE:")
    }

    /** [body] with the face named [top] moved [by]. */
    private fun moved(body: Body, top: String, by: Double): Body = when (val made = Shells.moveFace(body, FaceName(top), by)) {
        is Outcome.Done -> made.value
        is Outcome.Failed -> fail("$top moved $by: ${made.failure.message}")
    }

    /**
     * Each top moved [by] makes a stretch at each end of the round along the large rounds' edge, and the corner is its
     * own mirror across its diagonal: either top moved leaves the same volume.
     */
    private fun assertBridged(by: Double) {
        val (one, other) = listOf("TA", "TB").map { top -> moved(corner(), top, by) }
        val stretches = one.faces.filter { it.surface is Pipe && '[' in it.name.value }
        assertTrue(stretches.size == 2, "a stretch at each end of the round along the large rounds: ${one.faces.map { it.name }}")
        stretches.forEach { stretch ->
            val pipe = stretch.surface as Pipe
            val sides = stretch.name.value.substringAfter('[').removeSuffix("]").split('|').map { side ->
                one.faces.single {
                    it.name.value ==
                        side
                }
            }
            stretch.edges.map { it.midpoint }.forEach { p ->
                val centre = pipe.spine.point(pipe.spine.parameter(p))
                sides.forEach { side ->
                    assertNear(
                        SMALL,
                        abs(side.surface.signedDistance(centre)),
                        relative = 1e-9,
                        what = "${stretch.name}'s ball off ${side.name}:",
                    )
                }
            }
        }
        assertNear(checkedProperties(one).volume, checkedProperties(other).volume, relative = 1e-9, what = "either top moved $by:")
    }

    /**
     * The corner: walls x = 0 (A) and y = 0 (B) upright from the floor, rounded [R] up into tops leaning [LEAN] each
     * over its wall, the round of [SMALL] up the corner, along the large rounds' edge and the tops' ridge, the far side
     * cut off square to the corner's diagonal.
     */
    private fun corner(): Body {
        with(Shape()) {
            val edges = mapOf(
                "D|A" to edge(Line(Vec3.ZERO, Vec3.Y), d0, d1),
                "D|X" to edge(Circle(Frame(Vec3(-SMALL, -SMALL, 0.0), Vec3.X, Vec3.Y), SMALL), d1, d2),
                "D|B" to edge(Line(Vec3.ZERO, Vec3.X), d2, d3),
                "D|C" to edge(Line(d0.position, (d3.position - d0.position).normalized()), d0, d3),
                "A|X" to edge(Line(d1.position, Vec3.Z), d1, v1),
                "B|X" to edge(Line(d2.position, Vec3.Z), d2, v2),
                "A|C" to edge(Line(d0.position, Vec3.Z), d0, a0),
                "B|C" to edge(Line(d3.position, Vec3.Z), d3, b0),
                "A|RA" to edge(Line(v1.position, Vec3.Y), a0, v1),
                "B|RB" to edge(Line(v2.position, Vec3.X), b0, v2),
                "X|Y" to edge(Circle(Frame(Vec3(-SMALL, -SMALL, HIGH), Vec3.X, Vec3.Y), SMALL), v1, v2),
                "RA|Y" to edge(ContactCurve(spine, roundA), v1, w1),
                "RB|Y" to edge(ContactCurve(spine, roundB), v2, w2),
                "RA|C" to edge(cutOf(roundA, a0.position), a0, ta),
                "RB|C" to edge(cutOf(roundB, b0.position), b0, tb),
                "RA|TA" to edge(Line(w1.position, Vec3.Y), ta, w1),
                "RB|TB" to edge(Line(w2.position, Vec3.X), tb, w2),
                "Y|Z" to
                    edge(
                        Circle(
                            Frame(top, (nA - ridge * (nA dot ridge)).normalized(), ridge cross (nA - ridge * (nA dot ridge)).normalized()),
                            SMALL,
                        ),
                        w1,
                        w2,
                    ),
                "TA|Z" to edge(onTopA, w1, za),
                "TB|Z" to edge(onTopB, w2, zb),
                "TA|C" to edge(Line(ta.position, (za.position - ta.position).normalized()), ta, za),
                "TB|C" to edge(Line(tb.position, (zb.position - tb.position).normalized()), tb, zb),
                "Z|C" to edge(cutOf(ridgeRound, atCut), za, zb),
            )
            val faces = mapOf(
                "D" to (bottom to listOf("D|A", "D|X", "D|B", "D|C")),
                "A" to (wallA to listOf("D|A", "A|X", "A|RA", "A|C")),
                "B" to (wallB to listOf("D|B", "B|X", "B|RB", "B|C")),
                "X" to (upright to listOf("D|X", "B|X", "X|Y", "A|X")),
                "RA" to (roundA to listOf("A|RA", "RA|Y", "RA|TA", "RA|C")),
                "RB" to (roundB to listOf("B|RB", "RB|Y", "RB|TB", "RB|C")),
                "Y" to (along to listOf("X|Y", "RB|Y", "Y|Z", "RA|Y")),
                "TA" to (topA to listOf("RA|TA", "TA|Z", "TA|C")),
                "TB" to (topB to listOf("RB|TB", "TB|Z", "TB|C")),
                "Z" to (ridgeRound to listOf("Y|Z", "TB|Z", "Z|C", "TA|Z")),
                "C" to (cut to listOf("D|C", "B|C", "RB|C", "TB|C", "Z|C", "TA|C", "RA|C", "A|C")),
            )
            val inside = Vec3(-BACK / 4, -BACK / 4, HIGH / 2)
            return Body(faces.map { (name, made) -> faceOf(name, made.first, made.second.map(edges::getValue), inside) })
        }
    }

    /** [curve] from [from] to [to], its start below its end. */
    private fun edge(curve: Curve, from: Vertex, to: Vertex): Edge {
        val (a, b) = curve.parameter(from.position) to curve.parameter(to.position)
        val period = curve.period
        return when {
            period != null && wrapped(b - a, 0.0, period) < period / 2 -> Edge(curve, a, a + wrapped(b - a, 0.0, period), from, to)
            period != null -> Edge(curve, b, b + wrapped(a - b, 0.0, period), to, from)
            b > a -> Edge(curve, a, b, from, to)
            else -> Edge(curve, b, a, to, from)
        }.also { made ->
            listOf(made.startVertex to made.start, made.endVertex to made.end).forEach { (v, t) ->
                assertTrue(
                    curve.point(t).distanceTo(v.position) < 1e-9,
                    "corner ${v.position} off its edge's curve by ${curve.point(t).distanceTo(v.position)}",
                )
            }
        }
    }

    /** A face of the convex corner, outward away from [inside], its loop round [edges] in turn, run the way round its outward normal. */
    private fun faceOf(name: String, surface: Surface, edges: List<Edge>, inside: Vec3): Face {
        val chained = generateSequence(Coedge(edges.first(), true) to edges.drop(1)) { (last, left) ->
            left.firstOrNull { it.startVertex === last.endVertex || it.endVertex === last.endVertex }
                ?.let { next -> Coedge(next, next.startVertex === last.endVertex) to left.filter { it !== next } }
        }.map { it.first }.toList()
        assertTrue(chained.size == edges.size && chained.last().endVertex === chained.first().startVertex, "face $name's loop closes")
        val points = chained.flatMap { use ->
            (0 until SAMPLES).map { use.edge.curve.point(use.startParameter + (use.endParameter - use.startParameter) * it / SAMPLES) }
        }
        val centre = points.reduce(Vec3::plus) / points.size.toDouble()
        val turning = points.indices.fold(Vec3.ZERO) { sum, i ->
            sum + ((points[i] - centre) cross (points[(i + 1) % points.size] - centre))
        }
        val on = points.first()
        val natural = surface.normal(surface.parameters(on))
        val forward = (natural dot (on - inside)) > 0.0
        val out = if (forward) natural else natural * -1.0
        val loop = Loop(chained).let { if ((turning dot out) > 0.0) it else it.reversed() }
        return Face(surface, forward, listOf(loop), FaceName(name))
    }
}

/** How many points of each edge the loop's way round is read at. */
private const val SAMPLES = 16

/** The corner's surfaces, the points it is built round and its corners. */
private class Shape {
    val s = sin(LEAN)
    val c = cos(LEAN)
    val nA = Vec3(s, 0.0, c)
    val nB = Vec3(0.0, s, c)
    val diagonal = Vec3(1.0, 1.0, 0.0).normalized()
    val ridge = Vec3(-c, -c, s).normalized()
    val bottom = Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.X))
    val wallA = Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z))
    val wallB = Plane(Frame(Vec3.ZERO, Vec3.Z, Vec3.X))
    val cut = Plane(Frame(Vec3(-BACK / 2, -BACK / 2, 0.0), Vec3.Z, Vec3(1.0, -1.0, 0.0).normalized()))
    val roundA = Cylinder(Frame(Vec3(-R, 0.0, HIGH), Vec3.Z, Vec3.X), R)
    val roundB = Cylinder(Frame(Vec3(0.0, -R, HIGH), Vec3.Z, Vec3.Y * -1.0), R)
    val topA = Plane(Frame(Vec3(-R, 0.0, HIGH) + nA * R, Vec3.Y, (Vec3.Y cross nA) * -1.0))
    val topB = Plane(Frame(Vec3(0.0, -R, HIGH) + nB * R, (nB cross Vec3.X), Vec3.X))
    val upright = Cylinder(Frame(Vec3(-SMALL, -SMALL, 0.0), Vec3.X, Vec3.Y), SMALL)
    val inner = R - SMALL
    val spine = Ellipse(Frame(Vec3(-R, -R, HIGH), diagonal, Vec3.Z), inner * sqrt(2.0), inner)
    val along = Pipe(spine, SMALL, roundA, -PI)
    val end = PI / 2 - LEAN
    val top = spine.point(end)
    val ridgeRound = Cylinder(Frame(top, diagonal cross Vec3.Z, ridge cross (diagonal cross Vec3.Z)), SMALL)
    val ridgeAxis = Line(top, ridge)
    val atCut = ridgeAxis.point(-(BACK + top.x + top.y) / (ridge.x + ridge.y))

    val onTopA = Line(top + nA * SMALL, ridge)
    val onTopB = Line(top + nB * SMALL, ridge)

    // The corners.
    val d0 = Vertex(Vec3(0.0, -BACK, 0.0))
    val d1 = Vertex(Vec3(0.0, -SMALL, 0.0))
    val d2 = Vertex(Vec3(-SMALL, 0.0, 0.0))
    val d3 = Vertex(Vec3(-BACK, 0.0, 0.0))
    val a0 = Vertex(Vec3(0.0, -BACK, HIGH))
    val v1 = Vertex(Vec3(0.0, -SMALL, HIGH))
    val v2 = Vertex(Vec3(-SMALL, 0.0, HIGH))
    val b0 = Vertex(Vec3(-BACK, 0.0, HIGH))
    val w1 = Vertex(top + nA * SMALL)
    val w2 = Vertex(top + nB * SMALL)
    val x1 = -R + R * s
    val z1 = HIGH + R * c
    val ta = Vertex(Vec3(x1, -BACK - x1, z1))
    val tb = Vertex(Vec3(-BACK - x1, x1, z1))
    val za = Vertex(onTopA.point(-(BACK + onTopA.origin.x + onTopA.origin.y) / (ridge.x + ridge.y)))
    val zb = Vertex(onTopB.point(-(BACK + onTopB.origin.x + onTopB.origin.y) / (ridge.x + ridge.y)))

    /** Where [surface] meets the cut, the curve passing nearest [near]. */
    fun cutOf(surface: Surface, near: Vec3): Curve = (intersect(cut, surface, Tolerance.DEFAULT) as SurfaceIntersection.Curves).curves
        .minBy { it.point(it.parameter(near)).distanceTo(near) }
}
