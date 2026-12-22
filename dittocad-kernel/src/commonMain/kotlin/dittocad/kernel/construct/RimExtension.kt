package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.exact.Predicates
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.hessian
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex

internal class RimOpening private constructor(val face: Face, val rims: Map<Edge, Face>) {
    companion object {
        fun of(face: Face, neighbours: (Edge) -> List<Face>): RimOpening? {
            if (face.forward || (face.surface !is Cone && face.surface !is Cylinder)) return null
            val rims = face.edges.filterNot { it.isClosed }.mapNotNull { edge ->
                neighbours(edge).singleOrNull { it.surface is BSplineSurface }?.let { edge to it }
            }.toMap()
            return if (rims.isEmpty()) null else RimOpening(face, rims)
        }
    }
}

// Continue a wall to an opening in the wall tangent plane, advancing one thickness along the opening normal.
internal class RimExtension(private val opening: Face, private val thickness: Double, private val fit: Tolerance) {
    private class End(val high: Edge, val low: Edge, val side: Edge)

    private val tips = mutableMapOf<Vertex, End>()
    private val caps = mutableMapOf<Vertex, Face>()
    val ends: Collection<Face> get() = caps.values

    fun sides(use: Coedge, top: Edge, bottom: Edge, number: Int, rise: (Vertex) -> Edge): List<Face>? {
        if (opening.forward || use.edge.isClosed || use.edge.start >= use.edge.end) return null
        if (opening.surface !is Cone && opening.surface !is Cylinder) return null
        val high = top.curve as? BSplineCurve ?: return null
        val low = bottom.curve as? BSplineCurve ?: return null
        return Strip(use.edge, high, low).panels(use, top, bottom, number, rise)
    }

    private fun Strip.panels(use: Coedge, top: Edge, bottom: Edge, number: Int, rise: (Vertex) -> Edge): List<Face>? {
        val rails = rails()
        if (!unfolded(rails, use.forward)) return null
        // The negative side of an inward cone or cylinder is convex, so the complete far wall clears the opening.
        if (rails.slice(1..2).any { rail -> rail.points.any { opening.surface.signedDistance(it) >= -fit.linear } }) return null
        val first = end(rim.startVertex, rise(rim.startVertex), shift(rim.start), use.forward)
        val last = end(rim.endVertex, rise(rim.endVertex), shift(rim.end), !use.forward)
        return if (first != null && last != null) Panels(rails, !use.forward, number).between(top, bottom, first, last) else null
    }

    // Each span's three partial derivatives are convex combinations of the corresponding control differences.
    private fun unfolded(rails: List<BSplineCurve>, forward: Boolean): Boolean {
        if (rails.any { curve -> curve.points.any { !it.isFinite } }) return false
        val sense = if (forward) 1 else -1
        val degree = rails.first().degree
        val (a, b, c, d) = rails.map { it.points }
        return (0 until a.lastIndex step degree).all { start ->
            val span = start..start + degree
            val depths = span.flatMap { listOf(a[it] - d[it], b[it] - c[it]) }
            val shifts = span.flatMap { listOf(b[it] - a[it], c[it] - d[it]) }
            val along = rails.flatMap { rail -> (start until span.last).map { rail.points[it + 1] - rail.points[it] } }
            along.all { t -> depths.all { h -> shifts.all { s -> Predicates.orient3d(t, h, s, Vec3.ZERO) == sense } } }
        }
    }

    private inner class Strip(val rim: Edge, val high: BSplineCurve, val low: BSplineCurve) {
        private fun across(t: Double): Vec3 {
            val edge = high.point(t) - low.point(t)
            val normal = opening.normalAt(rim.curve.point(t))
            val cross = normal cross edge
            if (edge.length <= fit.linear || cross.length <= fit.angular * edge.length) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "the wall has no transverse direction at the opening",
                    listOf(rim.curve.point(t)),
                    listOf(opening.name),
                )
            }
            return normal - edge * ((normal dot edge) / (edge dot edge))
        }

        fun shift(t: Double): Vec3 = across(t).let { it * (thickness / (it dot it)) }

        private fun rate(t: Double): Vec3 {
            val p = rim.curve.point(t)
            val normal = opening.normalAt(p)
            val turning = -(opening.surface.hessian(p) * rim.curve.derivative(t))
            val d = high.point(t) - low.point(t)
            val speed = high.derivative(t) - low.derivative(t)
            val square = d dot d
            val slope = (normal dot d) / square
            val change = ((turning dot d) + (normal dot speed) - 2 * slope * (d dot speed)) / square
            val way = normal - d * slope
            val delta = turning - speed * slope - d * change
            val scale = way dot way
            return (delta - way * (2 * (way dot delta) / scale)) * (thickness / scale)
        }

        private fun shifted(curve: BSplineCurve): Pair<(Double) -> Vec3, (Double) -> Vec3> =
            { t: Double -> curve.point(t) + shift(t) } to { t: Double -> curve.derivative(t) + rate(t) }

        fun rails(): List<BSplineCurve> {
            val curves = listOf(high::point to high::derivative, shifted(high), shifted(low), low::point to low::derivative)
            return hermitesThrough(curves, rim.start, rim.end, fit.linear, high.knots + low.knots)
        }
    }

    private fun end(at: Vertex, rise: Edge, by: Vec3, reverse: Boolean): End? {
        val a = rise.startVertex
        val b = rise.endVertex
        val outer = Vertex(a.position + by)
        val inner = Vertex(b.position + by)
        val existing = tips[at]
        if (existing != null) {
            return existing.takeIf {
                caps.remove(at) != null && it.high.endVertex.position.distanceTo(outer.position) <= fit.linear &&
                    it.low.endVertex.position.distanceTo(inner.position) <= fit.linear
            }
        }
        val end = End(line(a, outer), line(b, inner), line(outer, inner))
        val loop = Loop(listOf(Coedge(end.high, true), Coedge(end.side, true), Coedge(end.low, false), Coedge(rise, false)))
        val normal = (by cross (b.position - a.position)).normalized()
        val plane = Plane(Frame.fromZ(a.position, normal))
        caps[at] = Face(plane, !reverse, listOf(if (reverse) loop.reversed() else loop), FaceName("rim.end${tips.size}"))
        tips[at] = end
        return end
    }

    private fun line(a: Vertex, b: Vertex): Edge {
        val delta = b.position - a.position
        return Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
    }

    private class Panels(val curves: List<BSplineCurve>, val forward: Boolean, val number: Int) {
        fun between(top: Edge, bottom: Edge, first: End, last: End): List<Face> {
            val high = Edge(curves[1], top.start, top.end, first.high.endVertex, last.high.endVertex)
            val low = Edge(curves[2], bottom.start, bottom.end, first.low.endVertex, last.low.endVertex)
            return listOf(
                panel(0, top, high, Coedge(first.high, true), Coedge(last.high, true)),
                panel(1, high, low, Coedge(first.side, true), Coedge(last.side, true)),
                panel(2, low, bottom, Coedge(first.low, false), Coedge(last.low, false)),
            )
        }

        private fun panel(i: Int, near: Edge, far: Edge, start: Coedge, end: Coedge): Face {
            val a = curves[i]
            val points = a.points.zip(curves[i + 1].points) { x, y -> listOf(x, y) }
            val surface = BSplineSurface(a.degree, 1, a.knots, listOf(0.0, 0.0, 1.0, 1.0), points)
            val loop = Loop(listOf(Coedge(near, true), end, Coedge(far, false), start.reversed()))
            return Face(surface, forward, listOf(if (forward) loop else loop.reversed()), FaceName("rim.$number.$i"))
        }
    }
}
