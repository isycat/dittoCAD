package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.boundedArea
import dittocad.kernel.construct.Shells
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
    fun aCornerPatchTouchingAMovedFaceAtAPointGoesWithTheBendsBesideIt() {
        val body = network()
        assertEquals(emptyList(), BodyCheck.findings(body).map { it.message }, "the network is sound")
        val top = body.faces.single { it.name == TOP }
        listOf(MOVE, -MOVE).forEach { by ->
            val what = "moved $by:"
            val moved = Shells.moveFace(body, TOP, by).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "$what the body is sound")
            val grown = checkedProperties(moved).volume - checkedProperties(body).volume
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
     * a circle. The corner patch is the sum of the two bends' edges at the corner, so it runs along each smoothly and
     * touches the top only there; its far edges lie on the upright walls at x and y = [SIDE] + [BEND], which meet the
     * bends at a crease. Its walls at x = 0 and y = 0 and its floor are flat.
     */
    private fun network(): Body {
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
        val bendOut = { at: Vec3, way: Vec3 -> cubic(profile.map { at + way * it.x + Vec3.Z * (it.y - at.z) }) }
        val edges = listOf(
            line(o, a), line(a, c), line(c, b), line(b, o),
            edge(bendOut(b.position, Vec3.Y), b, b1), edge(bendOut(c.position, Vec3.Y), c, c1), line(b1, c1),
            edge(bendOut(a.position, Vec3.X), a, a2), edge(bendOut(c.position, Vec3.X), c, c2), line(a2, c2),
            edge(cubic(profile.map { Vec3(out, SIDE + it.x, it.y - BEND) }), c2, k),
            edge(cubic(profile.map { Vec3(SIDE + it.x, out, it.y - BEND) }), c1, k),
            line(k, kg), line(kg, a2g), line(a2g, a2), line(kg, b1g), line(b1g, b1),
            line(og, o), line(b1g, og), line(a2g, og),
        )
        val loop = { at: List<Vertex> -> loopOf(edges, at) }
        val (flatTop, bendX, bendY, corner) = patches(profile)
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
     * corner patch the sum of their profiles.
     */
    private fun patches(profile: List<Vec2>): List<BSplineSurface> {
        val cubicKnots = List(4) { 0.0 } + List(4) { 1.0 }
        val lineKnots = listOf(0.0, 0.0, 1.0, 1.0)
        val ends = listOf(0.0, SIDE)
        return listOf(
            BSplineSurface(1, 1, lineKnots, lineKnots, ends.map { x -> ends.map { y -> Vec3(x, y, HIGH) } }),
            BSplineSurface(3, 1, cubicKnots, lineKnots, profile.map { p -> ends.map { y -> Vec3(SIDE + p.x, y, p.y) } }),
            BSplineSurface(1, 3, lineKnots, cubicKnots, ends.map { x -> profile.map { p -> Vec3(x, SIDE + p.x, p.y) } }),
            BSplineSurface(
                3,
                3,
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

    private fun cubic(points: List<Vec3>): Curve = BSplineCurve(3, List(4) { 0.0 } + List(4) { 1.0 }, points)

    private fun edge(curve: Curve, from: Vertex, to: Vertex): Edge = Edge(curve, 0.0, 1.0, from, to)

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

        val TOP = FaceName("top")
        val BEND_X = FaceName("bend +x")
        val BEND_Y = FaceName("bend +y")
        val CORNER = FaceName("corner")
        val CARRIED = setOf(BEND_X, BEND_Y, CORNER)
    }
}
