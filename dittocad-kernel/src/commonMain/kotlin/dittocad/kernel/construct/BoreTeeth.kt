package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

// Intersect the expanded tooth with the next two teeth in the common section of the bore.
internal class BoreTeeth(
    private val body: Body,
    private val tolerance: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit by lazy { tolerance.over(body) }

    fun moved(name: FaceName, distance: Double): Body? {
        val face = body.faceCalled(name)?.takeIf { it.forward } ?: return null
        val tooth = band(face) ?: return null
        val bore = tooth.lines.map { reached(tooth, it) ?: return null }
        val host = bore.first().gap.surface
        if (!same(host, bore.last().gap.surface) || !centred(tooth.surface, host)) return null
        if (tooth.arcs.any { host.signedDistance(it.midpoint) >= -fit.linear }) return null
        val radius = tooth.surface.radius + distance
        return when {
            radius <= fit.linear -> removed(tooth, bore)
            distance > fit.linear -> grown(tooth, bore, tooth.surface.copy(radius = radius))
            else -> null
        }
    }

    private fun same(a: Cylinder, b: Cylinder): Boolean =
        abs(a.radius - b.radius) <= fit.linear && a.frame.offAxis(b.frame.origin) <= fit.linear &&
            (a.frame.z cross b.frame.z).length <= fit.angular

    private fun centred(tooth: Cylinder, bore: Cylinder): Boolean =
        abs(bore.signedDistance(tooth.frame.origin)) <= fit.linear && tooth.radius < bore.radius

    private class Band(val face: Face, val surface: Cylinder, val lines: List<Edge>, val arcs: List<Edge>, val ends: Set<Face>)

    private fun band(face: Face): Band? {
        val cylinder = face.surface as? Cylinder ?: return null
        val edges = face.loops.singleOrNull()?.coedges?.map { it.edge } ?: return null
        val lines = edges.filter { it.curve is Line }
        val arcs = edges.filter { it.curve is Circle }
        if (lines.size != 2 || arcs.size != 2 || lines.size + arcs.size != edges.size) return null
        val axis = cylinder.frame.z
        val ends = arcs.mapNotNull { edge -> cap(edge, face, axis) }.toSet()
        return Band(face, cylinder, lines, arcs, ends).takeIf { ends.size == 2 }
    }

    private fun cap(edge: Edge, face: Face, axis: Vec3): Face? {
        val cap = neighbours(edge).singleOrNull { it !== face } ?: return null
        val plane = cap.surface as? Plane ?: return null
        return cap.takeIf { (plane.frame.z cross axis).length <= fit.angular }
    }

    private fun across(from: Band, rail: Edge): Band? {
        val beside = neighbours(rail).singleOrNull { it !== from.face } ?: return null
        val next = band(beside) ?: return null
        val parallel = (next.surface.frame.z cross from.surface.frame.z).length <= fit.angular
        return next.takeIf { parallel && next.ends == from.ends && rail in next.lines }
    }

    private class Gap(val seam: Edge, val gap: Band, val other: Edge)

    private fun reached(tooth: Band, seam: Edge): Gap? {
        val gap = across(tooth, seam)?.takeUnless { it.face.forward } ?: return null
        val other = gap.lines.single { it !== seam }
        return Gap(seam, gap, other)
    }

    private fun removed(tooth: Band, bore: List<Gap>): Body? {
        val (left, right) = bore
        val combined = replace(left.gap, left.gap.surface, mapOf(left.seam to right.other)) ?: return null
        val widened = combined.next?.takeIf { face ->
            face.edges.none { it.curve is Circle && it.end - it.start >= (it.curve as Circle).period - fit.angular }
        } ?: return null
        val merged = Face(widened.surface, widened.forward, widened.loops, widened.name, widened.origins + right.gap.face.origins)
        return joined(tooth, listOf(combined.copy(next = merged), gone(tooth), gone(right.gap)))
    }

    private class Contact(val seam: Edge, val trimmed: Change)

    private fun grown(tooth: Band, bore: List<Gap>, wide: Cylinder): Body? {
        val contacts = bore.map { side -> contact(side, wide) ?: return null }
        val rails = bore.zip(contacts).associate { (side, cut) -> side.seam to cut.seam }
        val raised = replace(tooth, wide, rails) ?: return null
        val next = raised.next ?: return null
        val outside = next.edges.any { it.curve is Circle && bore.first().gap.surface.signedDistance(it.midpoint) >= -fit.linear }
        return if (outside) null else joined(tooth, listOf(raised) + contacts.map { it.trimmed } + bore.map { gone(it.gap) })
    }

    private fun contact(side: Gap, wide: Cylinder): Contact? {
        val next = across(side.gap, side.other)?.takeIf { it.face.forward } ?: return null
        val seam = seam(side, next, wide) ?: return null
        val trimmed = replace(next, next.surface, mapOf(side.other to seam)) ?: return null
        val ends = trimmed.next?.edges?.filter { it.curve is Circle } ?: return null
        return Contact(seam, trimmed).takeIf {
            ends.zip(next.arcs).all { (after, before) -> after.end - after.start < before.end - before.start }
        }
    }

    private fun seam(side: Gap, next: Band, wide: Cylinder): Edge? {
        val host = side.gap.surface
        val far = next.lines.single { it !== side.other }
        if (!centred(next.surface, host) || !covered(side, wide) || wide.signedDistance(far.midpoint) <= fit.linear) return null
        return lineOfContact(side.other, next.surface, wide, host)
    }

    private fun lineOfContact(rail: Edge, next: Cylinder, wide: Cylinder, host: Cylinder): Edge? {
        val a = intersection(rail.startVertex.position, next, wide, host) ?: return null
        val b = intersection(rail.endVertex.position, next, wide, host) ?: return null
        val delta = b - a
        return Edge(Line(a, delta.normalized()), 0.0, delta.length, Vertex(a), Vertex(b))
    }

    // On the bore the farthest point from a tooth centre lies on the opposite generator.
    private fun covered(side: Gap, wide: Cylinder): Boolean {
        if (wide.signedDistance(side.other.midpoint) >= -fit.linear) return false
        return side.gap.arcs.none { edge ->
            val circle = edge.curve as Circle
            val centre = circle.frame.origin
            val far = centre + (centre - wide.frame.origin)
            from(circle, edge.start, far) <= edge.end + fit.angular
        }
    }

    private fun intersection(p: Vec3, other: Cylinder, wide: Cylinder, bore: Cylinder): Vec3? {
        val axis = wide.frame.z
        fun centre(cylinder: Cylinder): Vec3 {
            val origin = cylinder.frame.origin
            return origin + axis * ((p - origin) dot axis)
        }
        val a = centre(wide)
        val delta = centre(other) - a
        val d = delta.length
        if (d <= fit.linear) return null
        val along = (d * d + (wide.radius - other.radius) * (wide.radius + other.radius)) / (2 * d)
        val square = (wide.radius - along) * (wide.radius + along)
        if (square <= fit.linear * fit.linear) return null
        val base = a + delta * (along / d)
        val off = (axis cross delta) * (sqrt(square) / d)
        return listOf(base + off, base - off).singleOrNull { bore.signedDistance(it) < -fit.linear }
    }

    private data class Change(val old: Face, val next: Face?, val arcs: Map<Edge, Edge?>)

    private fun gone(band: Band) = Change(band.face, null, band.arcs.associateWith { null })

    private fun replace(band: Band, surface: Cylinder, lines: Map<Edge, Edge>): Change? {
        val corners = lines.flatMap { (old, next) ->
            listOf(old.startVertex, old.endVertex).map { v ->
                val options = listOf(next.startVertex, next.endVertex)
                val u = options.singleOrNull { abs((it.position - v.position) dot surface.frame.z) <= fit.linear } ?: return null
                v to u
            }
        }.toMap()
        val arcs = band.arcs.associateWith { edge ->
            val a = corners[edge.startVertex] ?: edge.startVertex
            val b = corners[edge.endVertex] ?: edge.endVertex
            val circle = (edge.curve as Circle).copy(radius = surface.radius)
            val lo = circle.parameter(a.position)
            val hi = from(circle, lo, b.position)
            if (hi - lo <= fit.angular || circle.period - (hi - lo) <= fit.angular) return null
            Edge(circle, lo, hi, a, b)
        }
        val path = band.face.loops.single().coedges.map { old ->
            val rail = lines[old.edge]
            if (rail == null) {
                Coedge(arcs[old.edge] ?: old.edge, old.forward)
            } else {
                Coedge(rail, rail.startVertex === corners.getValue(old.startVertex))
            }
        }
        val next = Face(surface, band.face.forward, listOf(Loop(path)), band.face.name, band.face.origins)
        return Change(band.face, next, arcs)
    }

    private fun from(circle: Circle, start: Double, p: Vec3): Double {
        val angle = circle.parameter(p)
        return angle + kotlin.math.ceil((start - angle) / circle.period) * circle.period
    }

    private fun joined(tooth: Band, changes: List<Change>): Body? {
        if (changes.map { it.old }.toSet().size != changes.size) return null
        val arcs = changes.flatMap { it.arcs.entries }.associate { it.key to it.value }
        val caps = tooth.ends.associateWith { cap ->
            val loops = cap.loops.map { loop ->
                val path = loop.coedges.mapNotNull { use ->
                    if (use.edge !in arcs) use else arcs[use.edge]?.let { Coedge(it, use.forward) }
                }
                Loop(path)
            }
            listOf(cap.withLoops(loops))
        }
        val walls = changes.associate { it.old to listOfNotNull(it.next) }
        val made = carriedBody(body, caps + walls, emptyList())
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }
}
