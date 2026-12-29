package dittocad.kernel

import dittocad.kernel.boolean.runOnReach
import dittocad.kernel.boolean.withWallsRunOnBeside
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.Finding
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.MoveWork
import dittocad.kernel.construct.OffsetMove
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.SmoothNeighbours
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.numbers.Message
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A network of tangent patches as a file writes it: a flat top, two bends that leave it smoothly along two of its edges
 * and turn down to a crease with upright walls, and between the bends a corner patch smooth with both that touches the
 * top only at its corner. Moved, the top carries the two bends, and they carry the corner patch from the corner where
 * all four meet, as far as each bend went along the edge it shares with it; its far edges stay (a 3D printer toolhead's
 * B-spline network, whose small rounds touch a moved face only at a corner, tangent to the faces carried either side).
 */
class PointTouchingRoundMoveTest {
    @Test
    fun aCornerPatchTouchingAMovedFaceAtAPointGoesWithTheBendsBesideIt() = movesWithTheBends(CUBIC)

    /** The bends and the corner patch written as quadratic pieces across, as a file's rounds may be. */
    @Test
    fun aCornerPatchOfQuadraticPiecesGoesWithTheBendsBesideIt() = movesWithTheBends(QUADRATIC)

    /**
     * A bend written a little off the edge it shares with the corner patch, which lies on that edge, as a file's round
     * may be: moved, the edge stays on the corner patch, and lies no further off the bend than it did.
     */
    @Test
    fun anEdgeOnTheCornerPatchAndLooseOffTheBendStaysOnThePatch() = movesWithTheBends(QUADRATIC, loose = LOOSE)

    @Test
    fun aStepFindsTheSameBendsHoweverManyFacesLieElsewhere() {
        val small = stepWork(10)
        assertTrue(small.all { it > 0L }, "both rings must move: $small")
        assertEquals(small, stepWork(1_000))
    }

    private fun stepWork(otherFaces: Int): List<Long> {
        val profile = Profile.regularPolygon(BEND, otherFaces - 2, centre = Vec2(2 * SIDE, HALF * SIDE))
        val other = Solids.extrude(profile, Frame.WORLD, HIGH, "other").orThrow()
        assertEquals(otherFaces, other.faces.size)
        val body = Body(network(CUBIC, 0.0).faces + other.faces)
        Shells.moveFace(body, TOP, MOVE / 2).orThrow()
        fun work() = listOf(MoveWork.smoothCandidates, MoveWork.neighboursCarried, MoveWork.secondRingsAsked)
        val before = work()
        val moved = Shells.moveFace(body, TOP, MOVE).orThrow()
        val step = work().zip(before, Long::minus)
        val tolerance = Tolerance.DEFAULT
        val laid = body.withWallsRunOnBeside(TOP, tolerance, body.runOnReach(MOVE))
        val offset = OffsetMove({ if (it.name == TOP) MOVE else 0.0 }, tolerance, flips = true, merges = true)
        val start = MoveWork.smoothCandidates
        val all = SmoothNeighbours.around(laid, offset, offset, SmoothNeighbours.Selection(laid.faces), tolerance.over(laid))
        val unscoped = MoveWork.smoothCandidates - start
        assertEquals(laid.faces.size.toLong(), unscoped)
        assertTrue(step.first() < unscoped)
        val expected = Resurfacing(laid, all, tolerance).result()
        assertEquals(expected.vertices.map { it.position }, moved.vertices.map { it.position })
        assertEquals(expected.properties.volume, moved.properties.volume)
        assertTrue(other.faces.all { moved.faceCalled(it.name) === it })
        return step
    }

    private fun movesWithTheBends(shape: Shape, loose: Double = 0.0) {
        val body = network(shape, loose)
        val was = BodyCheck.findings(body)
        assertEquals(if (loose == 0.0) emptyList() else listOf(BEND_X), was.flatMap { it.faces }.distinct(), "the network is sound")
        val top = body.faces.single { it.name == TOP }
        listOf(MOVE, -MOVE).forEach { by ->
            val what = "moved $by:"
            val moved = Shells.moveFace(body, TOP, by).orThrow()
            val found = BodyCheck.findings(moved)
            val lengths = { finding: Finding -> finding.said.sizes.mapNotNull { (it as? Message.Size.Length)?.millimetres } }
            found.zip(was).forEach { (now, before) ->
                assertTrue(lengths(now).zip(lengths(before)).all { (a, b) -> a <= b * 2 }, "$what no looser: ${now.message}")
            }
            // A loose body's check finds its loose edge, and only its volume is read.
            val volume = { b: Body -> if (loose == 0.0) checkedProperties(b).volume else b.properties.volume }
            val grown = volume(moved) - volume(body)
            val share = top.boundedArea() * by
            val most = body.faces.filter { it.name in CARRIED }.sumOf { it.boundedArea() } * abs(by) + abs(share)
            assertTrue(grown * by > 0.0 && abs(grown) >= abs(share) * SHARE && abs(grown) <= most, "$what volume grew by $grown")
            val named = moved.faces.associateBy { it.name }
            val corner = named.getValue(CORNER)
            val touch = Vec3(SIDE, SIDE, HIGH + by)
            assertTrue(
                corner.edges.any { edge -> listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(touch) <= NEAR } },
                "$what the corner patch still touches the top at its corner, gone with it",
            )
            listOf(BEND_X, BEND_Y).forEach { bend ->
                val edges = corner.edges.filter { it in named.getValue(bend).edges }
                assertTrue(edges.isNotEmpty(), "$what the corner patch still meets $bend")
                edges.forEach { edge ->
                    assertTrue(smoothAlong(edge, corner, named.getValue(bend), Tolerance.DEFAULT), "$what smooth with $bend")
                }
            }
            val far = Vec3(SIDE + BEND, SIDE + BEND, HIGH - 2 * BEND)
            assertTrue(
                corner.edges.any { edge -> listOf(edge.startVertex, edge.endVertex).any { it.position.distanceTo(far) <= NEAR } },
                "$what the corner patch's far corner stays where it was",
            )
        }
    }

    /**
     * The network: a top [SIDE] square at [HIGH], written as a flat B-spline, its two edges at x = [SIDE] and y = [SIDE]
     * bent down by a cubic that leaves it level and arrives [BEND] out and [BEND] down, leaning [LEAN] out, not an arc of
     * a circle, written as [shape] says. The corner patch is the sum of the two bends' edges at the corner, so it runs along each smoothly and
     * touches the top only there; its far edges lie on the upright walls at x and y = [SIDE] + [BEND], which meet the
     * bends at a crease. Its walls at x = 0 and y = 0 and its floor are flat.
     */
    private fun network(shape: Shape, loose: Double): Body {
        val low = HIGH - BEND
        val out = SIDE + BEND
        val v = { x: Double, y: Double, z: Double -> Vertex(Vec3(x, y, z)) }
        val o = v(0.0, 0.0, HIGH)
        val a = v(SIDE, 0.0, HIGH)
        val c = v(SIDE, SIDE, HIGH)
        val b = v(0.0, SIDE, HIGH)
        val a2 = v(out, 0.0, low)
        val b1 = v(0.0, out, low)
        val c1 = v(SIDE, out, low)
        val c2 = v(out, SIDE, low)
        val k = v(out, out, low - BEND)
        val og = v(0.0, 0.0, 0.0)
        val a2g = v(out, 0.0, 0.0)
        val b1g = v(0.0, out, 0.0)
        val kg = v(out, out, 0.0)
        // The bend's profile, from the top's edge out and down: how far out and how high, as a cubic's points.
        val profile = listOf(Vec2(0.0, HIGH), Vec2(PULL, HIGH), Vec2(BEND - PULL * LEAN, low + PULL), Vec2(BEND, low))
        val bendOut = { at: Vec3, way: Vec3 -> shape.curve(profile.map { at + way * it.x + Vec3.Z * (it.y - at.z) }) }
        val edges = listOf(
            line(o, a), line(a, c), line(c, b), line(b, o),
            shape.edge(bendOut(b.position, Vec3.Y), b, b1), shape.edge(bendOut(c.position, Vec3.Y), c, c1), line(b1, c1),
            shape.edge(bendOut(a.position, Vec3.X), a, a2), shape.edge(bendOut(c.position, Vec3.X), c, c2), line(a2, c2),
            shape.edge(shape.curve(profile.map { Vec3(out, SIDE + it.x, it.y - BEND) }), c2, k),
            shape.edge(shape.curve(profile.map { Vec3(SIDE + it.x, out, it.y - BEND) }), c1, k),
            line(k, kg), line(kg, a2g), line(a2g, a2), line(kg, b1g), line(b1g, b1),
            line(og, o), line(b1g, og), line(a2g, og),
        )
        val loop = { at: List<Vertex> -> loopOf(edges, at) }
        val (flatTop, bendX, bendY, corner) = patches(profile, shape, loose)
        val face = { surface: Surface, outward: Vec3, name: FaceName, at: List<Vertex> ->
            Face(surface, surface.normal(Vec2(HALF, HALF)) dot outward > 0.0, listOf(loop(at)), name)
        }
        return Body(
            listOf(
                face(flatTop, Vec3.Z, TOP, listOf(o, a, c, b)),
                face(bendY, Vec3(0.0, 1.0, 1.0), BEND_Y, listOf(b, c, c1, b1)),
                face(bendX, Vec3(1.0, 0.0, 1.0), BEND_X, listOf(a, a2, c2, c)),
                face(corner, Vec3(1.0, 1.0, 1.0), CORNER, listOf(c, c2, k, c1)),
                face(Plane(Frame(Vec3(out, 0.0, 0.0), Vec3.Y, Vec3.Z)), Vec3.X, FaceName("wall +x"), listOf(a2g, kg, k, c2, a2)),
                face(Plane(Frame(Vec3(0.0, out, 0.0), Vec3.X, Vec3.Z)), Vec3.Y, FaceName("wall +y"), listOf(b1g, b1, c1, k, kg)),
                face(Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z)), -Vec3.X, FaceName("wall -x"), listOf(og, o, b, b1, b1g)),
                face(Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), -Vec3.Y, FaceName("wall -y"), listOf(og, a2g, a2, a, o)),
                face(Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y)), -Vec3.Z, FaceName("floor"), listOf(og, b1g, kg, a2g)),
            ),
        )
    }

    /**
     * The top, the bends along x and y = [SIDE] and the corner patch, as B-splines: the bends extruded from [profile], the
     * corner patch the sum of their profiles, each across as [shape] says.
     */
    private fun patches(profile: List<Vec2>, shape: Shape, loose: Double): List<BSplineSurface> {
        val (degree, cubicKnots) = shape.degree to shape.knots
        val lineKnots = listOf(0.0, 0.0, 1.0, 1.0)
        val ends = listOf(0.0, SIDE)
        return listOf(
            BSplineSurface(1, 1, lineKnots, lineKnots, ends.map { x -> ends.map { y -> Vec3(x, y, HIGH) } }),
            // [loose] pushes the bend's inner point at the corner's end out along its slope: its edges at the top and the
            // foot stay on it, the one with the corner patch lies off it.
            BSplineSurface(
                degree,
                1,
                cubicKnots,
                lineKnots,
                profile.mapIndexed { i, p ->
                    ends.map { y -> Vec3(SIDE + p.x, y, p.y) + if (i == 2 && y == SIDE) Vec3(loose, 0.0, loose) else Vec3.ZERO }
                },
            ),
            BSplineSurface(1, degree, lineKnots, cubicKnots, ends.map { x -> profile.map { p -> Vec3(x, SIDE + p.x, p.y) } }),
            BSplineSurface(
                degree,
                degree,
                cubicKnots,
                cubicKnots,
                profile.map { p ->
                    profile.map { q -> Vec3(SIDE + p.x, SIDE + q.x, p.y + q.y - HIGH) }
                },
            ),
        )
    }

    /** The loop through [at] in turn, along the [edges] between each two. */
    private fun loopOf(edges: List<Edge>, at: List<Vertex>): Loop = Loop(
        at.indices.map { i ->
            val (from, to) = at[i] to at[(i + 1) % at.size]
            val e = edges.single { (it.startVertex === from && it.endVertex === to) || (it.startVertex === to && it.endVertex === from) }
            Coedge(e, e.startVertex === from)
        },
    )

    /** How a bend is written across: a B-spline of [degree] over [knots], each piece's curve and edge so too. */
    private class Shape(val degree: Int, val knots: List<Double>) {
        fun curve(points: List<Vec3>): Curve = BSplineCurve(degree, knots, points)

        fun edge(curve: Curve, from: Vertex, to: Vertex): Edge = Edge(curve, knots.first(), knots.last(), from, to)
    }

    private fun line(from: Vertex, to: Vertex): Edge {
        val chord = to.position - from.position
        return Edge(Line(from.position, chord.normalized()), 0.0, chord.length, from, to)
    }

    private companion object {
        const val SIDE = 10.0
        const val HIGH = 8.0
        const val BEND = 2.0

        /** How far the bend's cubic leaves the top and arrives at its foot: not a circle's (0.55 of [BEND]). */
        const val PULL = 0.8

        /** How far out the bend's foot leans for each unit down: at a crease with the upright walls below. */
        const val LEAN = 0.5
        const val HALF = 0.5
        const val MOVE = 0.05

        /** How much of the top's own share of the volume a move at least makes: the faces carried only add to it. */
        const val SHARE = 0.99
        const val NEAR = 1e-6

        /** How far a bend's control point is put off the edge it shares with the corner patch: a few times the resolution. */
        const val LOOSE = 5e-7

        /** One cubic across. */
        val CUBIC = Shape(3, List(4) { 0.0 } + List(4) { 1.0 })

        /** Two quadratic pieces across, the same four control points. */
        val QUADRATIC = Shape(2, listOf(0.0, 0.0, 0.0, HALF, 1.0, 1.0, 1.0))

        val TOP = FaceName("top")
        val BEND_X = FaceName("bend +x")
        val BEND_Y = FaceName("bend +y")
        val CORNER = FaceName("corner")
        val CARRIED = setOf(BEND_X, BEND_Y, CORNER)
    }
}
