package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.hypot

internal class ChamferSector(body: Body, tolerance: Tolerance, adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val edges = SectorEdges(body, tolerance, adjacent)
    private val fine = edges.fine

    class Span(val flat: SectorSide, val tip: SectorSide, val sides: List<SectorSide>) {
        val frame = (flat.edge.curve as Circle).frame
        val radius = (tip.edge.curve as Circle).radius
    }

    private class Cut(val end: SectorEnd, val top: Edge, val bottom: Edge, val start: Vertex, val finish: Vertex, val boundary: List<Edge>)

    fun span(face: Face): Span? = span(face, false)

    private fun span(face: Face, allowFlats: Boolean): Span? {
        val cone = face.surface as? Cone ?: return null
        val quadrilateral = face.edges.size == 4
        if (!face.forward || !quadrilateral) return null
        val around = edges.around(face) ?: return null
        return span(cone, around, allowFlats)
    }

    private fun span(cone: Cone, around: List<SectorSide>, allowFlats: Boolean): Span? {
        val flat = around.singleOrNull { edges.cap(it, cone) } ?: return null
        val rim = around.singleOrNull { edges.coaxial(it.face, cone) } ?: return null
        val sides = around.filter { it !== flat && it !== rim }
        val bounded = rim.edge.curve is Circle && !rim.edge.isClosed && rim.edge.end - rim.edge.start < PI
        val walls = sides.size == 2 && sides.all { edges.axial(it.face, cone) || (allowFlats && edges.flatWall(it.face, cone)) }
        return if (bounded && walls) Span(flat, rim, sides) else null
    }

    fun closed(face: Face, distance: Double): Body? {
        if (!distance.isFinite() || abs(distance) <= fine) return null
        val span = span(face, true) ?: return null
        if (distance < 0.0) {
            return InsetSector(edges, span, face).moved(distance) ?: ShaftBevel(edges, span, face).moved(distance)
        }
        return closed(face, span, distance)
    }

    private fun closed(face: Face, span: Span, distance: Double): Body? {
        // The entire sector is behind the shifted cone once its outer arc reaches the plane.
        val loss = face.surface.signedDistance(span.frame.origin + span.frame.x * span.radius)
        if (loss <= fine || distance < loss - fine) return null
        return sharpen(face, span)
    }

    private fun sharpen(face: Face, span: Span): Body? {
        val ends = span.sides.map { side ->
            val corner = edges.corner(span.flat, span.tip, side) ?: return null
            Cut(corner.side, corner.top, corner.bottom, corner.point, corner.point, emptyList())
        }
        val arc = arc(Circle(span.frame, span.radius), ends.first().finish, ends.last().finish) ?: return null
        return updated(span, ends, arc, arc, emptyList(), face)
    }

    private fun arc(circle: Circle, a: Vertex, b: Vertex) = edges.borders.between(circle, a, b)?.edge

    private fun updated(span: Span, ends: List<Cut>, top: Edge, bottom: Edge, appended: List<Face>, remove: Face? = null): Body? {
        val gone = listOf(span.flat.edge, span.tip.edge) + ends.flatMap { listOf(it.end.upper, it.end.lower) }
        val removed = (gone + remove?.edges.orEmpty()).toSet()
        val a = edges.change(span.flat.face, removed, ends.map { it.top } + top) ?: return null
        val b = edges.change(span.tip.face, removed, ends.map { it.bottom } + bottom) ?: return null
        return changedWalls(ends, removed)?.let { walls ->
            val changes = walls + mapOf(span.flat.face to listOf(a), span.tip.face to listOf(b))
            edges.built(changes + listOfNotNull(remove).associateWith { emptyList<Face>() }, appended)
        }
    }

    private fun changedWalls(ends: List<Cut>, gone: Set<Edge>): Map<Face, List<Face>>? = ends.associate { cut ->
        val side = edges.change(cut.end.wall, gone, listOf(cut.top, cut.bottom) + cut.boundary) ?: return null
        cut.end.wall to listOf(side)
    }

    fun rounded(span: Span, old: Face, radius: Double, name: String): Body? {
        val cone = old.surface as Cone
        val axis = if (cone.slope > 0) cone.frame.z else -cone.frame.z
        val frame = Frame.fromZ(span.frame.origin, axis)
        val shoulder = cone.radius + cone.slope * ((frame.origin - cone.frame.origin) dot cone.frame.z)
        val label = FaceName(listOf(old.name.value, span.tip.face.name.value).sorted().joinToString("|", "$name[", "]"))
        return Profile(frame, span.radius, shoulder, abs(cone.slope), radius).filleted(span, old.name, label)
    }

    private inner class Profile(val frame: Frame, val radius: Double, shoulder: Double, val slope: Double, val d: Double) {
        private val major = radius - d
        private val across = d / hypot(1.0, slope)
        private val touch = major + across
        private val drop = (touch - shoulder) / slope
        private val level = drop + across * slope

        // Continue the original contact along the cone normal up to the plane.
        private val lip = touch + drop / slope
        private val returnSide = Cone(frame, lip, -1.0 / slope)
        private val fillet = Torus(frame.copy(origin = frame.origin + frame.z * level), major, d)

        fun filleted(span: Span, picked: FaceName, label: FaceName): Body? {
            if (major <= d || drop <= fine || lip >= radius - fine) return null
            val sharp = span.tip.edge
            val ends = listOf(sharp.startVertex, sharp.endVertex).map { vertex ->
                val end = wall(span, vertex) ?: return null
                cut(end) ?: return null
            }
            return join(span, ends, picked, label)
        }

        private fun wall(span: Span, at: Vertex): SectorEnd? {
            val face = span.sides.singleOrNull { it.face in edges.body.facesAt[at].orEmpty() }?.face ?: return null
            return edges.end(span.flat.face, span.tip.face, face, at, at)
        }

        private fun join(span: Span, ends: List<Cut>, picked: FaceName, label: FaceName): Body? {
            val (a, b) = ends
            val top = arc(Circle(frame, lip), a.start, b.start) ?: return null
            val seat = frame.copy(origin = frame.origin + frame.z * drop)
            val bottom = arc(Circle(fillet.frame, radius), a.finish, b.finish) ?: return null
            return arc(Circle(seat, touch), a.boundary.first().endVertex, b.boundary.first().endVertex)?.let { middle ->
                val side = strip(returnSide, picked, listOf(top, middle, a.boundary.first(), b.boundary.first()))
                val round = strip(fillet, label, listOf(middle, bottom, a.boundary.last(), b.boundary.last()))
                updated(span, ends, top, bottom, listOf(side, round))
            }
        }

        private fun strip(surface: Surface, label: FaceName, edges: List<Edge>) =
            Face(surface, true, listOf(closedLoop(edges, surface, true)), label)

        private fun cut(end: SectorEnd): Cut? {
            val near = fillet.parameters(end.at.position).x
            val one = SectionAcross(returnSide, end.wall.surface, near, 0.0, drop)
            val two = SectionAcross(fillet, end.wall.surface, near, -atan(slope), 0.0)
            val a = Vertex(one.point(0.0))
            val b = Vertex(one.point(1.0))
            val c = Vertex(two.point(1.0))
            if (b.position.distanceTo(two.point(0.0)) > fine) return null
            val top = edges.replaced(end.upper, end.at, a) ?: return null
            return edges.replaced(end.lower, end.at, c)?.let { bottom ->
                Cut(end, top, bottom, a, c, listOf(Edge(one, 0.0, 1.0, a, b), Edge(two, 0.0, 1.0, b, c)))
            }
        }
    }
}
