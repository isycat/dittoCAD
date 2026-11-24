package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A flat top whose one edge leaves it smoothly into a bend written as two B-spline faces, side by side along the edge,
 * that share an edge running away from the top: the first an extruded cubic, the second the same cubic twisted down
 * along the edge, so the two meet at a crease that grows from nothing at the top to a hair at the foot. Moved, the top
 * carries both, and the second goes with the first along the edge they share, so the two still meet along it (a 3D
 * printer toolhead's B-spline network, whose neighbouring rounds, carried apart, parted by up to 34 µm).
 */
class BentNeighboursAgreeTest {
    @Test
    fun twoBendsCarriedBesideEachOtherStillMeetAlongTheEdgeTheyShare() {
        listOf(NEAR_TANGENT, TANGENT).forEach { twist ->
            val body = network(twist)
            assertEquals(emptyList(), BodyCheck.findings(body).map { it.message }, "twist $twist: the network is sound")
            val top = body.faces.single { it.name == TOP }
            listOf(MOVE, -MOVE).forEach { by ->
                val what = "twist $twist, moved $by:"
                val moved = Shells.moveFace(body, TOP, by).orThrow()
                assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "$what the body is sound")
                val grown = checkedProperties(moved).volume - checkedProperties(body).volume
                val share = top.boundedArea() * by
                val most = body.faces.filter { it.name in BENDS }.sumOf { it.boundedArea() } * abs(by) + abs(share)
                assertTrue(grown * by > 0.0 && abs(grown) >= abs(share) * SHARE && abs(grown) <= most, "$what volume grew by $grown")
                val named = moved.faces.associateBy { it.name }
                val shared = named.getValue(FIRST).edges.filter { it in named.getValue(SECOND).edges }
                assertEquals(1, shared.size, "$what the two bends still share one edge")
                val ends = shared.single().let { listOf(it.startVertex.position, it.endVertex.position) }
                assertTrue(ends.any { it.distanceTo(Vec3(SIDE, HALF, HIGH + by)) <= NEAR }, "$what it starts on the top, gone with it")
                assertTrue(ends.any { it.distanceTo(Vec3(SIDE + BEND, HALF, HIGH - BEND)) <= NEAR }, "$what its foot stays")
            }
        }
    }

    /**
     * The network: a top [SIDE] square at [HIGH], written as a flat B-spline, its edge at x = [SIDE] bent down by a cubic
     * that leaves it level and arrives [BEND] out and [BEND] down, leaning [LEAN] out; for y up to [HALF] as it is, past
     * it twisted down by [twist] at its foot at y = [SIDE], as the square of the way along the cubic. The bends' feet lie
     * on an upright wall at x = [SIDE] + [BEND]; the other walls and the floor are flat.
     */
    private fun network(twist: Double): Body {
        val low = HIGH - BEND
        val out = SIDE + BEND
        val v = { x: Double, y: Double, z: Double -> Vertex(Vec3(x, y, z)) }
        val o = v(0.0, 0.0, HIGH)
        val a = v(SIDE, 0.0, HIGH)
        val m = v(SIDE, HALF, HIGH)
        val c = v(SIDE, SIDE, HIGH)
        val b = v(0.0, SIDE, HIGH)
        val a2 = v(out, 0.0, low)
        val m2 = v(out, HALF, low)
        val c2 = v(out, SIDE, low - twist)
        val og = v(0.0, 0.0, 0.0)
        val a2g = v(out, 0.0, 0.0)
        val c2g = v(out, SIDE, 0.0)
        val bg = v(0.0, SIDE, 0.0)
        val profile = listOf(Vec2(0.0, HIGH), Vec2(PULL, HIGH), Vec2(BEND - PULL * LEAN, low + PULL), Vec2(BEND, low))
        // The twist as the square of the way along the cubic: 0, 0, a third and all of it at its control points.
        val down = listOf(0.0, 0.0, THIRD, 1.0).map { it * twist }
        val bendAt = { y: Double, by: Double -> profile.zip(down) { p, d -> Vec3(SIDE + p.x, y, p.y - d * by) } }
        val edges = listOf(
            line(o, a), line(a, m), line(m, c), line(c, b), line(b, o),
            edge(cubic(bendAt(0.0, 0.0)), a, a2), edge(cubic(bendAt(HALF, 0.0)), m, m2), edge(cubic(bendAt(SIDE, 1.0)), c, c2),
            line(a2, m2), line(m2, c2),
            line(og, o), line(bg, b), line(a2g, a2), line(c2g, c2),
            line(og, a2g), line(a2g, c2g), line(c2g, bg), line(bg, og),
        )
        val loop = { at: List<Vertex> -> loopOf(edges, at) }
        val ends = listOf(0.0, SIDE)
        val lineKnots = listOf(0.0, 0.0, 1.0, 1.0)
        val cubicKnots = List(4) { 0.0 } + List(4) { 1.0 }
        val flatTop = BSplineSurface(1, 1, lineKnots, lineKnots, ends.map { x -> ends.map { y -> Vec3(x, y, HIGH) } })
        val first = BSplineSurface(3, 1, cubicKnots, lineKnots, bendAt(0.0, 0.0).zip(bendAt(HALF, 0.0)) { p, q -> listOf(p, q) })
        val second = BSplineSurface(3, 1, cubicKnots, lineKnots, bendAt(HALF, 0.0).zip(bendAt(SIDE, 1.0)) { p, q -> listOf(p, q) })
        val face = { surface: Surface, outward: Vec3, name: FaceName, at: List<Vertex> ->
            Face(surface, surface.normal(Vec2(MIDDLE, MIDDLE)) dot outward > 0.0, listOf(loop(at)), name)
        }
        return Body(
            listOf(
                face(flatTop, Vec3.Z, TOP, listOf(o, a, m, c, b)),
                face(first, Vec3(1.0, 0.0, 1.0), FIRST, listOf(a, a2, m2, m)),
                face(second, Vec3(1.0, 0.0, 1.0), SECOND, listOf(m, m2, c2, c)),
                face(Plane(Frame(Vec3(out, 0.0, 0.0), Vec3.Y, Vec3.Z)), Vec3.X, FaceName("wall +x"), listOf(a2g, c2g, c2, m2, a2)),
                face(Plane(Frame(Vec3(0.0, SIDE, 0.0), Vec3.X, Vec3.Z)), Vec3.Y, FaceName("wall +y"), listOf(bg, b, c, c2, c2g)),
                face(Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z)), -Vec3.X, FaceName("wall -x"), listOf(og, o, b, bg)),
                face(Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), -Vec3.Y, FaceName("wall -y"), listOf(og, a2g, a2, a, o)),
                face(Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y)), -Vec3.Z, FaceName("floor"), listOf(og, bg, c2g, a2g)),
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

    private fun cubic(points: List<Vec3>): Curve = BSplineCurve(3, List(4) { 0.0 } + List(4) { 1.0 }, points)

    private fun edge(curve: Curve, from: Vertex, to: Vertex): Edge = Edge(curve, 0.0, 1.0, from, to)

    private fun line(from: Vertex, to: Vertex): Edge {
        val chord = to.position - from.position
        return Edge(Line(from.position, chord.normalized()), 0.0, chord.length, from, to)
    }

    private companion object {
        const val SIDE = 10.0
        const val HALF = 5.0
        const val HIGH = 8.0
        const val BEND = 2.0

        /** How far the bend's cubic leaves the top and arrives at its foot: not a circle's (0.55 of [BEND]). */
        const val PULL = 0.8

        /** How far out the bend's foot leans for each unit down: at a crease with the upright wall below. */
        const val LEAN = 0.5
        const val THIRD = 1.0 / 3.0
        const val MIDDLE = 0.5
        const val MOVE = 0.05

        /** How far the second bend's foot is twisted down: its crease with the first a few microradians, as a file's. */
        const val NEAR_TANGENT = 1e-4

        /** The second bend untwisted: the two meet smoothly. */
        const val TANGENT = 0.0

        /** How much of the top's own share of the volume a move at least makes: the bends only add to it. */
        const val SHARE = 0.99
        const val NEAR = 1e-6

        val TOP = FaceName("top")
        val FIRST = FaceName("bend near")
        val SECOND = FaceName("bend far")
        val BENDS = setOf(FIRST, SECOND)
    }
}
