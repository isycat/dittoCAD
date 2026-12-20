package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.blend.meet
import dittocad.kernel.construct.ChamferSector.Span
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.hypot

// Below the two valleys, the extensions of the neighbouring walls meet under the old cap.
internal class InsetSector(private val edges: SectorEdges, private val span: Span, private val selected: Face) {
    private val cone = selected.surface as Cone
    private val axis = if (cone.slope > 0) cone.frame.z else -cone.frame.z
    private val base = span.flat.edge.curve as Circle
    private val rate = abs(cone.slope)
    private val fine = edges.fine

    private class Post(val edge: Edge, val at: Vertex)
    private class Flank(val side: SectorSide, val root: Post, val tip: Post, val mate: Face)
    private class Point(val flat: Vertex, val low: Vertex, val upright: Edge)

    private class Cut(val cap: Edge, val rim: Edge, val flank: Edge, val inner: Edge, val tip: Vertex, val changes: Map<Face, List<Face>>)

    fun moved(distance: Double): Body? {
        val shift = -distance * hypot(1.0, rate)
        val height = (base.frame.origin - cone.frame.origin) dot cone.frame.z
        val radius = cone.radius + cone.slope * height - shift
        if (radius <= fine || shift <= fine || rate <= edges.tolerance.angular) return null
        val target = Cone(cone.frame.copy(origin = base.frame.origin), radius, cone.slope)
        val flanks = span.sides.mapNotNull(::flank)
        val walls = flanks.flatMap { listOf(it.side.face, it.mate) }
        if (flanks.size != span.sides.size || walls.toSet().size != walls.size) return null
        return point(flanks, radius)?.let { Shift(target, it, shift / rate).moved(flanks) }
    }

    private fun post(side: SectorSide, rim: Edge): Post? {
        val corner = edges.shared(side.edge, rim) ?: return null
        val line = side.face.edges.singleOrNull { edge ->
            val curve = edge.curve as? Line
            curve != null && (edge.startVertex === corner || edge.endVertex === corner) &&
                (curve.direction cross axis).length <= edges.tolerance.angular
        } ?: return null
        return Post(line, corner)
    }

    private fun flank(side: SectorSide): Flank? {
        if (!edges.flatWall(side.face, cone) || side.face.loops.size != 1) return null
        val root = post(side, span.flat.edge) ?: return null
        val tip = post(side, span.tip.edge) ?: return null
        val other = edges.beside(side.face, root.edge) ?: return null
        val outer = edges.beside(side.face, tip.edge)
        val radial = root.at.position - base.frame.origin
        val grows = ((tip.at.position - root.at.position) dot radial.normalized()) > fine
        return if (outer === span.tip.face && grows && edges.flatWall(other, cone)) Flank(side, root, tip, other) else null
    }

    private fun point(flanks: List<Flank>, radius: Double): Point? {
        val a = flanks.first().mate.surface as Plane
        val b = flanks.last().mate.surface as Plane
        if ((a.frame.z cross b.frame.z).length <= edges.tolerance.angular) return null
        val centre = meet(a, b, span.flat.face.surface as Plane)
        val offset = centre - base.frame.origin
        if (!centre.isFinite || offset.length <= radius + fine || offset.length >= base.radius - fine) return null
        return if (inside(flanks, offset)) point(centre, (offset.length - radius) / rate) else null
    }

    private fun point(centre: Vec3, depth: Double): Point {
        val flat = Vertex(centre)
        val low = Vertex(centre + axis * depth)
        return Point(flat, low, line(flat, low))
    }

    private fun inside(flanks: List<Flank>, offset: Vec3): Boolean {
        val (a, b) = flanks.map { it.root.at.position - base.frame.origin }
        val between = ((a cross offset) dot axis) * ((offset cross b) dot axis) > 0.0
        val radial = offset.normalized()
        return between && ((a - offset) dot radial) > fine && ((b - offset) dot radial) > fine
    }

    private fun line(a: Vertex, b: Vertex): Edge {
        val delta = b.position - a.position
        return Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
    }

    private inner class Shift(val target: Cone, val peak: Point, val depth: Double) {
        private fun below(old: Post): Vertex? {
            val far = if (old.edge.startVertex === old.at) old.edge.endVertex else old.edge.startVertex
            val length = (far.position - old.at.position) dot axis
            return if (depth < length - fine) Vertex(old.at.position + axis * depth) else null
        }

        private fun seam(wall: Face, a: Vertex, b: Vertex): Edge? {
            val curve = edges.borders.crossing(target, wall.surface, a, b) ?: return null
            return edges.borders.between(curve, a, b)?.edge
        }

        private fun cut(flank: Flank): Cut? {
            val a = below(flank.root) ?: return null
            val b = below(flank.tip) ?: return null
            val post = edges.replaced(flank.root.edge, flank.root.at, a) ?: return null
            val rim = edges.replaced(flank.tip.edge, flank.tip.at, b) ?: return null
            val outside = seam(flank.side.face, a, b) ?: return null
            val inside = seam(flank.mate, peak.low, a) ?: return null
            val cap = line(flank.root.at, peak.flat)
            val gone = setOf(flank.root.edge, flank.tip.edge, flank.side.edge)
            val wall = edges.change(flank.side.face, gone, listOf(outside, post, rim)) ?: return null
            val extension = edges.change(flank.mate, gone, listOf(cap, peak.upright, inside, post)) ?: return null
            val changes = mapOf(flank.side.face to listOf(wall), flank.mate to listOf(extension))
            return Cut(cap, rim, outside, inside, b, changes)
        }

        fun moved(flanks: List<Flank>): Body? {
            val a = cut(flanks.first()) ?: return null
            val b = cut(flanks.last()) ?: return null
            val old = span.tip.edge.curve as Circle
            val circle = old.copy(frame = old.frame.copy(origin = old.frame.origin + axis * depth))
            val arc = edges.borders.between(circle, a.tip, b.tip)?.edge ?: return null
            return joined(flanks, a, b, arc)
        }

        private fun joined(flanks: List<Flank>, a: Cut, b: Cut, arc: Edge): Body? {
            val boundary = listOf(arc, a.flank, b.flank, a.inner, b.inner)
            val face = Face(target, true, listOf(closedLoop(boundary, target, true)), selected.name, selected.origins)
            val gone = flanks.map { it.tip.edge }.toSet() + span.tip.edge
            val cap = edges.change(span.flat.face, setOf(span.flat.edge), listOf(a.cap, b.cap)) ?: return null
            val tip = edges.change(span.tip.face, gone, listOf(a.rim, b.rim, arc)) ?: return null
            val changes = mapOf(selected to listOf(face), span.flat.face to listOf(cap), span.tip.face to listOf(tip))
            return edges.built(changes + a.changes + b.changes, emptyList())
        }
    }
}
