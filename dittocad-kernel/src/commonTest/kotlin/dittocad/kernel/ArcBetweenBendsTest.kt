package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Two bends beside a flat top, rational B-spline faces side by side along its edge, meet along an arc the file writes
 * as a circle. Moved, the top carries both, and the arc between them goes with the first: drawn as a cubic to be
 * carried, it is drawn so near the circle that it lies on both bends as near as the fit it is carried within, not the
 * whole resolution off them besides (the Voron toolhead's circle between faces 341 and 342, refused at ±0.01 mm by
 * face 439).
 */
class ArcBetweenBendsTest {
    @Test
    fun theArcBetweenTwoBendsCarriedLiesOnBoth() {
        listOf(TANGENT, NEAR_TANGENT).forEach { twist ->
            val body = network(twist)
            assertEquals(emptyList(), BodyCheck.findings(body).map { it.message }, "twist $twist: the network is sound")
            listOf(MOVE, -MOVE, SMALL, -SMALL).forEach { by ->
                val what = "twist $twist, moved $by:"
                val moved = Shells.moveFace(body, TOP, by).orThrow()
                assertEquals(emptyList(), BodyCheck.findings(moved).map { it.message }, "$what the body is sound")
                val named = moved.faces.associateBy { it.name }
                val arc = named.getValue(FIRST).edges.single { it in named.getValue(SECOND).edges }
                val off = (0..CHECKS).map { arc.curve.point(arc.start + (arc.end - arc.start) * it / CHECKS) }
                    .maxOf { p -> BENDS.maxOf { abs(named.getValue(it).surface.signedDistance(p)) } }
                assertTrue(off <= Tolerance.DEFAULT.linear * HALF_RESOLUTION, "$what the arc lies $off off the bends")
            }
        }
    }

    /**
     * A top [SIDE] square at [HIGH], written as a flat B-spline, its edge at x = [SIDE] bent down along an arc of
     * [RADIUS] through [ARC] that leaves it level: two rational B-spline faces side by side, the second twisted down at
     * its far end by [twist], meeting along the arc at y = [HALF], which the file writes as a circle.
     */
    private fun network(twist: Double): Body {
        val low = HIGH - RADIUS * (1 - cos(ARC))
        val out = SIDE + RADIUS * sin(ARC)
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
        val weights = listOf(1.0, cos(ARC / 2), 1.0)
        val profile = { y: Double, by: Double ->
            listOf(Vec3(SIDE, y, HIGH), Vec3(SIDE + RADIUS * tan(ARC / 2), y, HIGH), Vec3(out, y, low - by))
        }
        val arc = Circle(Frame(Vec3(SIDE, HALF, HIGH - RADIUS), Vec3.Z, Vec3.X), RADIUS)
        val quadratic = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val rim = { points: List<Vec3> -> BSplineCurve(2, quadratic, points, weights) }
        val edges = listOf(
            line(o, a), line(a, m), line(m, c), line(c, b), line(b, o),
            Edge(rim(profile(0.0, 0.0)), 0.0, 1.0, a, a2), Edge(arc, 0.0, ARC, m, m2), Edge(rim(profile(SIDE, twist)), 0.0, 1.0, c, c2),
            line(a2, m2), line(m2, c2),
            line(og, o), line(bg, b), line(a2g, a2), line(c2g, c2),
            line(og, a2g), line(a2g, c2g), line(c2g, bg), line(bg, og),
        )
        val loop = { at: List<Vertex> -> loopOf(edges, at) }
        val ends = listOf(0.0, SIDE)
        val lineKnots = listOf(0.0, 0.0, 1.0, 1.0)
        val flatTop = BSplineSurface(1, 1, lineKnots, lineKnots, ends.map { x -> ends.map { y -> Vec3(x, y, HIGH) } })
        val bend = { from: List<Vec3>, to: List<Vec3> ->
            BSplineSurface(2, 1, quadratic, lineKnots, from.zip(to) { p, q -> listOf(p, q) }, weights.map { listOf(it, it) })
        }
        val first = bend(profile(0.0, 0.0), profile(HALF, 0.0))
        val second = bend(profile(HALF, 0.0), profile(SIDE, twist))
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

    private fun line(from: Vertex, to: Vertex): Edge {
        val chord = to.position - from.position
        return Edge(Line(from.position, chord.normalized()), 0.0, chord.length, from, to)
    }

    private companion object {
        const val SIDE = 10.0
        const val HALF = 5.0
        const val HIGH = 8.0

        /** The arc's radius: one its cubic, drawn as near as the resolution, misses by nearly all of it. */
        const val RADIUS = 2.5

        /** The arc's angle, in radians. */
        const val ARC = 1.0
        const val MIDDLE = 0.5
        const val MOVE = 0.05
        const val SMALL = 0.01
        const val CHECKS = 2000

        /** How far off its faces an edge carried with them may lie: the share of the resolution its fit is given. */
        const val HALF_RESOLUTION = 0.5

        /** How far the second bend's far end is twisted down: its crease with the first a few microradians, as a file's. */
        const val NEAR_TANGENT = 1e-4

        /** The second bend untwisted: the two lie on one surface. */
        const val TANGENT = 0.0
        val TOP = FaceName("top")
        val FIRST = FaceName("bend near")
        val SECOND = FaceName("bend far")
        val BENDS = listOf(FIRST, SECOND)
    }
}
