package dittocad.kernel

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

/**
 * A block whose flat top, a [SIDE] square of B-spline at [HIGH], leaves its edge at x = [SIDE] smoothly into a bend
 * down to an upright wall, as a file writes a round: the bend a cubic out and down from the top's edge ([CUBIC]), so the
 * two meet smoothly all along it. [edgeWith] writes the curve of the edge between the top and the bend, from its start
 * to its end.
 */
internal class BendNetwork(private val edgeWith: ((Vec3, Vec3) -> Pair<Curve, Pair<Double, Double>>)? = null) {
    private val degree = 3
    private val knots = List(4) { 0.0 } + List(4) { 1.0 }

    /** The bend's control points across at y: from the top's edge out and down. */
    private fun bendAt(y: Double): List<Vec3> = CUBIC.map { p -> Vec3(SIDE + p.x, y, HIGH - p.y) }

    val body: Body by lazy {
        val v = { x: Double, y: Double, z: Double -> Vertex(Vec3(x, y, z)) }
        val o = v(0.0, 0.0, HIGH)
        val a = v(SIDE, 0.0, HIGH)
        val c = v(SIDE, SIDE, HIGH)
        val b = v(0.0, SIDE, HIGH)
        val a2 = Vertex(bendAt(0.0).last())
        val c2 = Vertex(bendAt(SIDE).last())
        val out = a2.position.x
        val og = v(0.0, 0.0, 0.0)
        val a2g = v(out, 0.0, 0.0)
        val c2g = v(out, SIDE, 0.0)
        val bg = v(0.0, SIDE, 0.0)
        val joint =
            edgeWith?.invoke(a.position, c.position)?.let { (curve, span) -> Edge(curve, span.first, span.second, a, c) } ?: line(a, c)
        val edges = listOf(
            line(o, a), joint, line(c, b), line(b, o),
            Edge(BSplineCurve(degree, knots, bendAt(0.0)), knots.first(), knots.last(), a, a2),
            Edge(BSplineCurve(degree, knots, bendAt(SIDE)), knots.first(), knots.last(), c, c2),
            line(a2, c2), line(og, o), line(bg, b), line(a2g, a2), line(c2g, c2),
            line(og, a2g), line(a2g, c2g), line(c2g, bg), line(bg, og),
        )
        val loop = { at: List<Vertex> -> loopOf(edges, at) }
        val lineKnots = listOf(0.0, 0.0, 1.0, 1.0)
        val ends = listOf(0.0, SIDE)
        val top = BSplineSurface(1, 1, lineKnots, lineKnots, ends.map { x -> ends.map { y -> Vec3(x, y, HIGH) } })
        val bend = BSplineSurface(degree, 1, knots, lineKnots, bendAt(0.0).zip(bendAt(SIDE)) { p, q -> listOf(p, q) })
        val face = { surface: Surface, outward: Vec3, name: FaceName, at: List<Vertex> ->
            val middle =
                (surface as? BSplineSurface)?.let { Vec2((it.spanU.start + it.spanU.endInclusive) / 2, MIDDLE) } ?: Vec2(MIDDLE, MIDDLE)
            Face(surface, surface.normal(middle) dot outward > 0.0, listOf(loop(at)), name)
        }
        Body(
            listOf(
                face(top, Vec3.Z, TOP, listOf(o, a, c, b)),
                face(bend, Vec3(1.0, 0.0, 1.0), BEND_FACE, listOf(a, a2, c2, c)),
                face(Plane(Frame(Vec3(out, 0.0, 0.0), Vec3.Y, Vec3.Z)), Vec3.X, FaceName("wall +x"), listOf(a2g, c2g, c2, a2)),
                face(Plane(Frame(Vec3(0.0, SIDE, 0.0), Vec3.X, Vec3.Z)), Vec3.Y, FaceName("wall +y"), listOf(bg, b, c, c2, c2g)),
                face(Plane(Frame(Vec3.ZERO, Vec3.Y, Vec3.Z)), -Vec3.X, FaceName("wall -x"), listOf(og, o, b, bg)),
                face(Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z)), -Vec3.Y, FaceName("wall -y"), listOf(og, a2g, a2, a, o)),
                face(Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Y)), -Vec3.Z, FaceName("floor"), listOf(og, bg, c2g, a2g)),
            ),
        )
    }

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

    companion object {
        const val SIDE = 10.0
        const val HIGH = 8.0
        const val BEND = 2.0

        /** How far a bend's cubic leaves the top and arrives at its foot: not a circle's (0.55 of [BEND]). */
        const val PULL = 0.8

        /** How far out the bend's foot leans for each unit down: at a crease with the upright wall below. */
        const val LEAN = 0.5
        const val MIDDLE = 0.5

        /** A bend as one cubic, out and down from the top's edge. */
        val CUBIC = listOf(Vec2(0.0, 0.0), Vec2(PULL, 0.0), Vec2(BEND - PULL * LEAN, BEND - PULL), Vec2(BEND, BEND))

        val TOP = FaceName("top")
        val BEND_FACE = FaceName("bend")
    }
}
