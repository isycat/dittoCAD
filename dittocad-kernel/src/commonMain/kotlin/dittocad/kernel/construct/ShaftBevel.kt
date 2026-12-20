package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.construct.ChamferSector.Span
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.hypot

// A bevel lowered past both roots ends where the flanks meet the same cylindrical shaft.
internal class ShaftBevel(private val edges: SectorEdges, private val span: Span, private val selected: Face) {
    private val cone = selected.surface as Cone
    private val axis = if (cone.slope > 0) cone.frame.z else -cone.frame.z
    private val frame = Frame.fromZ(span.frame.origin, axis)
    private val slope = abs(cone.slope)
    private val fine = edges.fine

    private class Root(val side: SectorSide, val end: SectorEnd, val foot: Vertex, val post: Edge, val shaft: Face) {
        val surface = shaft.surface as Cylinder
    }

    private class Cut(val root: Root, val bottom: Edge, val top: Edge, val seam: Edge, val wall: Face)

    fun moved(distance: Double): Body? {
        if (distance >= -fine || slope <= edges.tolerance.angular) return null
        val base = cone.radius + cone.slope * ((frame.origin - cone.frame.origin) dot cone.frame.z)
        val radius = base + distance * hypot(1.0, slope)
        if (radius <= fine) return null
        val roots = span.sides.mapNotNull(::root)
        return if (roots.size == span.sides.size) joined(roots, base, radius) else null
    }

    private fun joined(roots: List<Root>, base: Double, radius: Double): Body? {
        val (left, right) = roots
        val same = left.surface.coincidesWith(right.surface, edges.tolerance, left.foot.position)
        val shaft = left.surface.radius
        if (!same || left.shaft === right.shaft) return null
        val exposed = radius < shaft - fine && shaft < base - fine
        return if (exposed) Shift(Cone(frame, radius, slope), shaft).moved(roots) else null
    }

    private fun root(side: SectorSide): Root? {
        if (!edges.axial(side.face, cone)) return null
        val p = edges.shared(span.flat.edge, side.edge) ?: return null
        val q = edges.shared(span.tip.edge, side.edge) ?: return null
        return edges.end(span.flat.face, span.tip.face, side.face, p, q)?.let { end ->
            val foot = if (end.upper.startVertex === p) end.upper.endVertex else end.upper.startVertex
            root(side, end, foot)
        }
    }

    private fun root(side: SectorSide, end: SectorEnd, foot: Vertex): Root? {
        val post = side.face.edges.singleOrNull { edge ->
            val curve = edge.curve as? Line
            curve != null && (edge.startVertex === foot || edge.endVertex === foot) &&
                (curve.direction cross axis).length <= edges.tolerance.angular
        } ?: return null
        val shaft = edges.beside(side.face, post) ?: return null
        val simple = shaft.loops.size == 1 && side.face.loops.size == 1
        val bounded = simple && edges.coaxial(shaft, cone) && sameBranch(side, foot, end.at)
        return if (bounded) Root(side, end, foot, post, shaft) else null
    }

    // The two circular intersections exchange branches only on the line of centres.
    private fun sameBranch(side: SectorSide, foot: Vertex, tip: Vertex): Boolean {
        val centre = (side.face.surface as Cylinder).frame.origin
        val across = axis cross (centre - frame.origin)
        if (across.length <= fine) return false
        val normal = across.normalized()
        fun offset(v: Vertex) = (v.position - frame.origin) dot normal
        val start = offset(foot)
        val stop = offset(tip)
        return start * stop > 0.0 && minOf(abs(start), abs(stop)) > fine
    }

    private inner class Shift(val target: Cone, val radius: Double) {
        private fun at(post: Edge, corner: Vertex, height: Double): Vertex? {
            val far = if (post.startVertex === corner) post.endVertex else post.startVertex
            val point = corner.position + axis * (height - ((corner.position - frame.origin) dot axis))
            return if (((far.position - point) dot axis) > fine) Vertex(point) else null
        }

        private fun cut(root: Root): Cut? {
            val start = (radius - target.radius) / slope
            val stop = (span.radius - target.radius) / slope
            val a = at(root.post, root.foot, start) ?: return null
            val b = at(root.end.lower, root.end.at, stop) ?: return null
            val near = target.parameters(a.position).x
            val curve = SectionAcross(target, root.side.face.surface, near, start, stop)
            val aligned = curve.point(0.0).distanceTo(a.position) <= fine && curve.point(1.0).distanceTo(b.position) <= fine
            return if (aligned) trimmed(root, Edge(curve, 0.0, 1.0, a, b)) else null
        }

        private fun trimmed(root: Root, seam: Edge): Cut? {
            val bottom = edges.replaced(root.post, root.foot, seam.startVertex) ?: return null
            val top = edges.replaced(root.end.lower, root.end.at, seam.endVertex) ?: return null
            val gone = setOf(root.post, root.end.lower, root.end.upper, root.side.edge)
            val wall = edges.change(root.side.face, gone, listOf(top, bottom, seam))
            return wall?.let { Cut(root, bottom, top, seam, it) }
        }

        private fun arc(r: Double, a: Vertex, b: Vertex): Edge? {
            val centre = frame.origin + axis * ((a.position - frame.origin) dot axis)
            return edges.borders.between(Circle(frame.copy(origin = centre), r), a, b)?.edge
        }

        fun moved(roots: List<Root>): Body? {
            val cuts = roots.map { cut(it) ?: return null }
            return bounded(cuts)
        }

        private fun bounded(cuts: List<Cut>): Body? {
            val (a, b) = cuts
            val cap = arc(radius, a.root.foot, b.root.foot) ?: return null
            val bottom = arc(radius, a.seam.startVertex, b.seam.startVertex) ?: return null
            return arc(span.radius, a.seam.endVertex, b.seam.endVertex)?.let { joined(cuts, cap, bottom, it) }
        }

        private fun shaft(cuts: List<Cut>, lower: Edge, upper: Edge): Face {
            val (left, right) = cuts.map { it.root.shaft }
            val border = cuts.flatMap { (it.root.shaft.edges - it.root.post) + it.bottom } + lower + upper
            val loop = closedLoop(border, left.surface, true)
            return Face(left.surface, true, listOf(loop), left.name, left.origins + right.origins)
        }

        private fun joined(cuts: List<Cut>, cap: Edge, bottom: Edge, top: Edge): Body? {
            val flat = cuts.map { it.root.end.upper }.toSet() + span.flat.edge
            val rim = cuts.map { it.root.end.lower }.toSet() + span.tip.edge
            val floor = edges.change(span.flat.face, flat, listOf(cap)) ?: return null
            val tip = edges.change(span.tip.face, rim, cuts.map { it.top } + top) ?: return null
            val loop = closedLoop(cuts.map { it.seam } + bottom + top, target, true)
            val bevel = Face(target, true, listOf(loop), selected.name, selected.origins)
            val changed = mapOf(selected to listOf(bevel), span.flat.face to listOf(floor), span.tip.face to listOf(tip))
            val (a, b) = cuts.map { it.root.shaft }
            val joined = mapOf(a to listOf(shaft(cuts, cap, bottom)), b to emptyList())
            return edges.built(changed + joined + cuts.associate { it.root.side.face to listOf(it.wall) }, emptyList())
        }
    }
}
