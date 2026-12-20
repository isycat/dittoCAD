package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sqrt

internal fun Body.roundedRib(edges: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body? {
    val straight = edges.singleOrNull()?.takeIf { it.curve is Line && !it.isClosed } ?: return null
    return outcomeOf {
        RibCorner(this, straight, radius, tolerance).made(name) ?: RibRim(this, straight, radius, tolerance).made(name)
    }.orNull()
}

// The last contact on a low rib is its foot. The other contact remains tangent to its top.
internal class RibRim(
    private val body: Body,
    private val edge: Edge,
    private val radius: Double,
    private val tolerance: Tolerance,
    private val meeting: (Aabb, Double) -> List<Face> = body::facesMeeting,
) {
    private val points = listOf(edge.startVertex, edge.endVertex)
    private val origin = points.first().position
    private val axis = (points.last().position - origin).normalized()

    private class End(val wall: Face, val edge: Edge, val foot: Vertex, val rim: Edge, val far: Vertex)

    private class Band(val side: Face, val top: Face, val bottom: Edge, val ends: List<End>, val height: Double)

    private fun incident(face: Face, point: Vertex): Edge? =
        face.edges.singleOrNull { it !== edge && (it.startVertex === point || it.endVertex === point) }

    private fun other(edge: Edge, at: Vertex): Vertex = if (edge.startVertex === at) edge.endVertex else edge.startVertex

    private fun end(side: Face, top: Face, at: Vertex): End? {
        val post = incident(side, at) ?: return null
        val beyond = body.facesOn(post).singleOrNull { it !== side } ?: return null
        val rim = incident(top, at) ?: return null
        val flat = beyond.surface is Plane && rim.curve is Line && beyond in body.facesOn(rim)
        val vertical = flat && abs(beyond.normalAt(at.position) dot top.normalAt(at.position)) <= tolerance.angular
        return if (vertical) End(beyond, post, other(post, at), rim, other(rim, at)) else null
    }

    private fun ends(side: Face, top: Face): List<End>? {
        val strip = side.loops.size == 1 && side.edges.size == points.size * 2
        if (!strip || side.edges.any { it.curve !is Line }) return null
        return points.map { end(side, top, it) ?: return null }
    }

    private fun band(side: Face, top: Face): Band? {
        val ends = ends(side, top) ?: return null
        val bottom = side.edges.singleOrNull { it !== edge && ends.none { end -> end.edge === it } } ?: return null
        val base = body.facesOn(bottom).singleOrNull { it !== side }
        val up = top.normalAt(origin)
        val height = (origin - ends.first().foot.position) dot up
        val square = ends.zip(points).all { (end, p) -> (p.position - up * height).distanceTo(end.foot.position) <= tolerance.linear }
        val lower = base?.surface is Plane && base.normalAt(origin).distanceTo(up) <= tolerance.angular
        val low = height > tolerance.linear && height < radius - tolerance.linear
        return Band(side, top, bottom, ends, height).takeIf { lower && square && low }
    }

    private class Contact(val feet: List<Vertex>, val contacts: List<Vertex>, val rail: Edge, val rest: List<Edge>)

    private fun reach(band: Band, depth: Double): Contact? {
        val into = -band.side.normalAt(origin)
        val feet = band.ends.map(End::foot)
        val contacts = band.ends.zip(points).map { (end, p) ->
            val span = end.far.position - p.position
            val width = span dot into
            if (width <= depth + tolerance.linear) return null
            Vertex(p.position + span * (depth / width))
        }
        val along = (contacts.last().position - contacts.first().position) dot axis
        if (along <= tolerance.linear) return null
        val rail = segment(contacts.first(), contacts.last())
        val rest = contacts.zip(band.ends) { point, end -> segment(point, end.far) }
        return Contact(feet, contacts, rail, rest).takeIf { band.top.locate(rail.midpoint, tolerance) == Containment.INSIDE }
    }

    private fun clear(band: Band, reach: Contact): Boolean {
        val hull = (points + reach.feet + reach.contacts).map(Vertex::position)
        val local = listOf(band.side, band.top) + band.ends.map(End::wall)
        val across = reach.contacts.first().position - reach.feet.first().position
        val normal = (axis cross across).normalized()
        val out = if (((origin - reach.feet.first().position) dot normal) < 0.0) normal else -normal
        val sides = listOf(
            reach.feet.first().position to out,
            origin to band.top.normalAt(origin),
            reach.feet.first().position to -band.top.normalAt(origin),
            origin to band.side.normalAt(origin),
        ) + band.ends.zip(points) { end, p -> p.position to end.wall.normalAt(p.position) }
        return RibClearance(hull, tolerance, sides).clear(local, meeting)
    }

    private fun arcs(band: Band, reach: Contact, cylinder: Cylinder): List<Edge> = band.ends.indices.map { i ->
        val at = points[i].position
        val a = reach.feet[i]
        val b = reach.contacts[i]
        val cut = sectionNear(cylinder, band.ends[i].wall.surface, at, radius, tolerance, listOf(a.position, b.position))
        along(cut, a, b, at)
    }

    private fun changed(face: Face, edits: Map<Edge, Coedge>): Face {
        val loops = face.loops.map { loop ->
            if (loop.coedges.none { it.edge in edits }) {
                loop
            } else {
                Loop(
                    loop.coedges.map { old ->
                        edits[old.edge]?.let { if (old.forward) it else it.reversed() } ?: old
                    },
                )
            }
        }
        return face.withLoops(loops)
    }

    private fun rounded(band: Band, reach: Contact, name: String): Body? {
        val up = band.top.normalAt(origin)
        val centre = reach.contacts.first().position - up * radius
        val cylinder = Cylinder(Frame.fromZ(centre, axis, up), radius)
        val arcs = arcs(band, reach, cylinder)
        val loop = closedLoop(arcs + listOf(reach.rail, band.bottom), cylinder, true)
        val label = listOf(band.top, band.side).map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        val fillet = Face(cylinder, true, listOf(loop), FaceName(label))
        val rimEnds = band.ends.mapIndexed { i, end -> end.rim to Coedge(reach.rest[i], end.rim.startVertex === points[i]) }.toMap()
        val top = changed(band.top, rimEnds + (edge to Coedge(reach.rail, true)))
        val walls = band.ends.mapIndexed { i, end ->
            val arc = Coedge(arcs[i], (arcs[i].startVertex === end.foot) == (end.edge.startVertex === end.foot))
            end.wall to listOf(changed(end.wall, rimEnds + (end.edge to arc)))
        }.toMap()
        val altered = walls + (band.side to emptyList()) + (band.top to listOf(top))
        val result = carriedBody(body, altered, listOf(fillet))
        return result.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun band(): Band? {
        val faces = body.facesOn(edge)
        if (faces.size != 2 || faces.any { it.surface !is Plane }) return null
        val (a, b) = faces
        if (abs(a.normalAt(origin) dot b.normalAt(origin)) > tolerance.angular) return null
        return band(a, b) ?: band(b, a)
    }

    fun made(name: String): Body? {
        val band = band() ?: return null
        val depth = sqrt(band.height * (2 * radius - band.height))
        val reach = reach(band, depth)
        return if (reach != null && clear(band, reach)) {
            rounded(band, reach, name)
        } else {
            RibContour(body, edge, radius, tolerance, meeting).made(band.top, band.side, band.height, depth, name)
        }
    }
}
