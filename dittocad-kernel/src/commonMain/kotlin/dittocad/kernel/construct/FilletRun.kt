package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

// Along a fillet, each section ends on a line between two walls. Only the two ends of the run need a new trim.
internal class FilletRun(
    private val body: Body,
    private val tolerance: Tolerance,
    private val incident: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit = tolerance.over(body)
    private val borders = RoundBorders(tolerance)
    private val reach by lazy { minOf(tolerance.meeting(body).linear, LOOSEST_FIT) }

    private class Band(val face: Face, val rails: Map<Edge, Face>, val sharp: Curve) {
        val ends = face.edges.filterNot(rails::containsKey)
    }

    private class Change(val edge: Edge, val pieces: List<Edge>)

    private class Joint(val at: Vertex, val changes: List<Change>, val more: Map<Edge, Edge> = emptyMap(), val gone: Face? = null)

    fun removed(rounds: List<Round>): Body? = outcomeOf { joined(rounds) }.orNull()
        ?.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }

    private fun joined(rounds: List<Round>): Body? {
        val bands = rounds.mapNotNull(::band)
        if (bands.size != rounds.size) return null
        val users = bands.flatMap { band -> band.ends.map { it to band } }.groupBy({ it.first }, { it.second })
        val seams = users.filterValues { it.size == 2 }
        val ends = bands.associateWith { it.ends.filterNot(seams::containsKey) }.filterValues { it.isNotEmpty() }
        if (ends.size != 2 || seams.size + 1 != bands.size) return null
        return seams.placed { edge, pair -> joint(edge, pair.first(), pair.last()) }?.let { joints ->
            ends.placed(::stop)?.let { close(bands, joints, it) }
        }
    }

    private fun close(bands: List<Band>, joints: Map<Edge, Joint>, stops: Map<Band, Joint>): Body? {
        val corners = joints.values + stops.values
        val changes = bands.flatMap { band -> sharpened(band, joints, stops[band]) ?: return null }
        val gone = bands.map { it.face }.toSet() + corners.mapNotNull { it.gone }
        return Patches().patched(gone, changes + corners.flatMap { it.changes })
    }

    private fun <K, V> Map<K, V>.placed(place: (K, V) -> Joint?): Map<K, Joint>? {
        return mapValues { (key, value) -> place(key, value) ?: return null }
    }

    private fun sharpened(band: Band, joints: Map<Edge, Joint>, stop: Joint?): List<Change>? {
        val points = band.ends.mapNotNull(joints::get) + listOfNotNull(stop)
        if (points.size != 2) return null
        val sharp = between(band.sharp, points.first().at, points.last().at) ?: return null
        return band.rails.keys.map { rail -> Change(rail, listOfNotNull(sharp, stop?.more?.get(rail))) }
    }

    private fun band(round: Round): Band? {
        val face = body.faceCalled(round.face) ?: return null
        if (round.rails.size != 2 || face.loops.size != 1) return null
        val rails = round.rails.mapNotNull { edge -> across(face, edge)?.let { edge to it } }.toMap()
        val walls = rails.values.map { it.surface }
        val analytic = walls.all { it is Plane || it is Cylinder }
        if (walls.size != 2 || walls.none { it is Plane } || !analytic) return null
        val hit = intersect(walls.first(), walls.last(), tolerance) as? SurfaceIntersection.Curves
        return hit?.curves?.singleOrNull()?.takeIf { it is Line || it is Circle }?.let { Band(face, rails, it) }
    }

    private fun across(face: Face, edge: Edge): Face? = incident(edge).singleOrNull { it !== face }

    private fun joint(seam: Edge, first: Band, next: Band): Joint? {
        val common = first.rails.values.intersect(next.rails.values.toSet()).singleOrNull()?.surface as? Plane ?: return null
        val (rail, wall) = first.rails.entries.singleOrNull { it.value.surface !== common } ?: return null
        val corner = rail.shared(seam) ?: return null
        val side = next.rails.values.singleOrNull { it.surface !== common } ?: return null
        val edge = sharedAt(corner, wall, side) ?: return null
        val at = extended(edge, common) ?: return null
        return Joint(at, listOf(moved(edge, corner, at) ?: return null))
    }

    private fun extended(edge: Edge, plane: Plane): Vertex? {
        val line = edge.curve as? Line ?: return null
        val along = line.derivative(edge.start)
        val rate = along dot plane.frame.z
        if (abs(rate) <= tolerance.angular) return null
        return Vertex(edge.midpoint - along * (plane.signedDistance(edge.midpoint) / rate))
    }

    private fun sharedAt(corner: Vertex, first: Face, second: Face): Edge? = body.edgesEnding(corner).singleOrNull {
        val faces = incident(it)
        first in faces && second in faces
    }

    private fun Edge.ends() = listOf(startVertex, endVertex)

    private fun Edge.shared(edge: Edge): Vertex? = ends().singleOrNull { it in edge.ends() }

    private fun between(curve: Curve, a: Vertex, b: Vertex): Edge? = borders.between(curve, a, b)?.edge?.takeIf { it.endGap <= reach }

    private fun moved(edge: Edge, corner: Vertex, to: Vertex): Change? {
        val from = edge.ends().singleOrNull { it !== corner } ?: return null
        val made = between(edge.curve, from, to) ?: return null
        return Change(edge, listOf(made))
    }

    private fun stop(band: Band, ends: List<Edge>): Joint? = when (ends.size) {
        1 -> {
            val end = ends.single()
            val cap = across(band.face, end)
            when (cap?.surface) {
                is Sphere -> ballEnd(band, cap, end)
                is BSplineSurface -> sectioned(band, cap, end)
                is Plane -> squared(band, cap, end)
                else -> null
            }
        }
        2 -> trimmed(band, ends)
        else -> null
    }

    private fun corner(band: Band, cap: Face, end: Edge, rail: Edge): Triple<Edge, Vertex, Vertex>? {
        val from = end.shared(rail) ?: return null
        val wall = band.rails.getValue(rail)
        val edge = sharedAt(from, wall, cap) ?: return null
        val other = band.rails.values.singleOrNull { it !== wall }?.surface as? Plane
        return other?.let { extended(edge, it) }?.let { Triple(edge, from, it) }
    }

    private class Junction(val seam: Edge, val ring: Edge? = null, val arc: Edge? = null)

    private fun ballEnd(band: Band, ball: Face, end: Edge): Joint? {
        val line = band.sharp as? Line ?: return null
        val sphere = ball.surface as Sphere
        val origin = sphere.frame.origin
        val at = Vertex(line.point(line.parameter(origin)))
        val rims = ball.edges.filterNot { it === end }
        val ring = rims.singleOrNull { across(ball, it)?.surface is Torus }
        val joint = if (ring == null) {
            mitre(ball, rims, at, sphere)?.let { Junction(it) }
        } else {
            curved(ball, rims, at, ring)
        } ?: return null
        return closeBall(band, ball, end, at, joint)
    }

    private fun closeBall(band: Band, ball: Face, end: Edge, at: Vertex, joint: Junction): Joint? {
        val rims = ball.edges.filterNot { it === end }
        val sides = band.rails.mapNotNull { (rail, wall) ->
            val corner = rail.shared(end) ?: return@mapNotNull null
            val rim = rims.singleOrNull { it.shared(rail) === corner } ?: return@mapNotNull null
            val other = across(ball, rim) ?: return@mapNotNull null
            val edge = sharedAt(corner, wall, other) ?: return@mapNotNull null
            val meet = joint.arc?.ends()?.single { it !== at }
            moved(edge, corner, if (rim === joint.ring && meet != null) meet else at)
        }
        val caps = rims.map { rim ->
            val arc = if (rim === joint.ring) null else joint.arc
            Change(rim, listOfNotNull(joint.seam, arc))
        }
        val extra = joint.arc?.let { arc ->
            val rail = band.rails.keys.singleOrNull { joint.ring?.shared(it) != null } ?: return null
            mapOf(rail to arc)
        }.orEmpty()
        return Joint(at, sides + caps, extra, ball).takeIf { sides.size == band.rails.size }
    }

    private fun curved(ball: Face, rims: List<Edge>, at: Vertex, ring: Edge): Junction? {
        val tube = rims.singleOrNull { it !== ring } ?: return null
        val tip = ring.shared(tube) ?: return null
        val top = ring.ends().singleOrNull { it !== tip } ?: return null
        val torus = across(ball, ring)?.surface as? Torus ?: return null
        val cylinder = across(ball, tube)?.surface as? Cylinder ?: return null
        val sphere = ball.surface as Sphere
        return RimContact(torus, cylinder, sphere, tolerance).circle(top, at, tip)?.let { crest ->
            val meet = crest.ends().single { it !== at }
            val curve = dittocad.kernel.blend.between(torus, cylinder, tip.position, meet.position, tolerance)
            between(curve, tip, meet)?.let { Junction(it, ring, crest) }
        }
    }

    internal class RimContact(
        private val torus: Torus,
        private val cylinder: Cylinder,
        private val sphere: Sphere,
        private val tolerance: Tolerance,
    ) {
        private val origin = sphere.frame.origin
        private val radial = origin - torus.frame.origin
        private val radius = cylinder.radius

        private fun aligned(): Boolean {
            val same = abs(radius - torus.minor) <= tolerance.linear && abs(radius - sphere.radius) <= tolerance.linear
            val along = (cylinder.frame.z cross torus.frame.z).length <= tolerance.angular
            val onRing = abs(radial.length - torus.major) <= tolerance.linear && abs(radial dot torus.frame.z) <= tolerance.linear
            return same && along && onRing && cylinder.frame.offAxis(origin) <= tolerance.linear
        }

        // The torus crest meets the cylinder on a chord at a distance r²/(2R) behind the cylinder axis.
        fun circle(top: Vertex, at: Vertex, tip: Vertex): Edge? {
            if (!aligned()) return null
            val outward = radial.normalized()
            val axis = top.position - origin
            val leg = at.position - top.position
            val correctTip = origin + outward * radius
            if (tip.position.distanceTo(correctTip) > tolerance.linear || !onTop(axis, leg)) return null
            return section(top, at, outward, leg.normalized())
        }

        private fun section(top: Vertex, at: Vertex, outward: Vec3, side: Vec3): Edge? {
            val cosine = -radius / (2 * torus.major)
            val direction = side - outward * (side dot outward)
            if (direction.length <= tolerance.angular || (side dot outward) >= cosine) return null
            val along = direction.normalized()
            val crest = outward * cosine + along * sqrt(1 - cosine * cosine)
            val meet = Vertex(top.position + crest * radius)
            val circle = Circle(Frame(top.position, outward, along), radius)
            return RoundBorders(tolerance).between(circle, at, meet)?.edge?.takeIf { it.endGap <= tolerance.linear }
        }

        private fun onTop(axis: Vec3, leg: Vec3): Boolean =
            abs(axis.length - radius) <= tolerance.linear && abs(leg.length - radius) <= tolerance.linear &&
                (axis cross torus.frame.z).length <= tolerance.linear && abs(leg dot torus.frame.z) <= tolerance.linear
    }

    // The bisector ellipse of the surviving cylinders runs from their common contact to the new sharp edge.
    private fun mitre(ball: Face, rims: List<Edge>, at: Vertex, sphere: Sphere): Edge? {
        if (rims.size != 2 || ball.loops.size != 1) return null
        val tip = rims.first().shared(rims.last()) ?: return null
        val origin = sphere.frame.origin
        val major = at.position - origin
        val minor = tip.position - origin
        val square = abs(major dot minor) <= tolerance.angular * major.length * minor.length
        val fits = abs(minor.length - sphere.radius) <= tolerance.linear && major.length > sphere.radius
        return if (square && fits && rims.all { reaches(ball, it, sphere, at, tip) }) {
            val ellipse = Ellipse(Frame(origin, major.normalized(), minor.normalized()), major.length, sphere.radius)
            Edge(ellipse, 0.0, PI / 2, at, tip)
        } else {
            null
        }
    }

    private fun reaches(ball: Face, edge: Edge, sphere: Sphere, at: Vertex, tip: Vertex): Boolean {
        val wall = across(ball, edge) ?: return false
        val tube = wall.surface as? Cylinder ?: return false
        val same = abs(tube.radius - sphere.radius) <= tolerance.linear && wall.forward == ball.forward
        val through = tube.frame.offAxis(sphere.frame.origin) <= tolerance.linear
        val normal = abs((tip.position - sphere.frame.origin) dot tube.frame.z) <= tolerance.linear
        return same && through && normal && abs(tube.signedDistance(at.position)) <= tolerance.linear
    }

    private fun squared(band: Band, cap: Face, end: Edge): Joint? {
        val flat = cap.surface as? Plane ?: return null
        val axes = band.rails.keys.mapNotNull { corner(band, cap, end, it) }.takeIf { it.size == 2 } ?: return null
        val tip = axes.first().third
        val same = axes.last().third.position.distanceTo(tip.position) <= fit.linear
        if (!same || abs(flat.signedDistance(tip.position)) > fit.linear) return null
        val sides = axes.map { (edge, from) -> moved(edge, from, tip) ?: return null }
        return Joint(tip, sides + Change(end, emptyList()))
    }

    private fun sectioned(band: Band, cap: Face, end: Edge): Joint? {
        val surface = cap.surface as? BSplineSurface ?: return null
        val line = band.sharp as? Line ?: return null
        val tip = through(line, surface) ?: return null
        val cuts = band.rails.mapValues { (rail, face) ->
            rail.shared(end)?.let { section(cap, face, it, tip) } ?: return null
        }
        return Joint(tip, listOf(Change(end, cuts.values.toList())), cuts)
    }

    private fun through(line: Line, surface: BSplineSurface): Vertex? {
        val extent = surface.net.flatten().map(line::parameter)
        val hits = curveSurfaceContact(line, extent.min() - tolerance.linear, extent.max() + tolerance.linear, surface, tolerance)
        return hits.parameters.singleOrNull()?.let { Vertex(line.point(it)) }
    }

    private fun section(cap: Face, face: Face, a: Vertex, b: Vertex): Edge? {
        val crossing = borders.crossing(cap.surface, face.surface, a, b)
            ?: dittocad.kernel.blend.between(cap.surface, face.surface, a.position, b.position, fit)
        return between(crossing, a, b)
    }

    // Where a wall cuts the end, its short intersection goes on up to the spline, and the plane trims the spline.
    private fun trimmed(band: Band, ends: List<Edge>): Joint? {
        val end = ends.singleOrNull { across(band.face, it)?.surface is BSplineSurface } ?: return null
        val spline = across(band.face, end) ?: return null
        val lip = ends.singleOrNull { it !== end } ?: return null
        val wall = across(band.face, lip) ?: return null
        return cutBy(band, end, lip, spline, wall)
    }

    private fun cutBy(band: Band, end: Edge, lip: Edge, spline: Face, wall: Face): Joint? {
        val part = end.shared(lip) ?: return null
        val (rail, flat) = band.rails.entries.singleOrNull { it.value.surface is Plane } ?: return null
        val (other, side) = band.rails.entries.singleOrNull { it.value.surface is Cylinder } ?: return null
        val corner = rail.shared(lip) ?: return null
        val start = other.shared(end) ?: return null
        val short = sharedAt(corner, flat, wall) ?: return null
        val border = sharedAt(start, spline, side) ?: return null
        val tip = crossed(border, flat, start) ?: return null
        val edge = section(spline, flat, part, tip) ?: return null
        val sidewall = moved(short, corner, part) ?: return null
        val shortened = moved(border, start, tip) ?: return null
        val changes = listOf(sidewall, shortened, Change(lip, emptyList()), Change(end, listOf(edge)))
        return Joint(tip, changes, mapOf(rail to edge))
    }

    private fun crossed(border: Edge, flat: Face, from: Vertex): Vertex? {
        val hits = curveSurfaceContact(border.curve, border.start, border.end, flat.surface, tolerance)
        val nearest = if (border.startVertex === from) hits.parameters.firstOrNull() else hits.parameters.lastOrNull()
        return nearest?.let { Vertex(border.curve.point(it)) }
    }

    private inner class Patches {
        fun patched(gone: Set<Face>, changes: List<Change>): Body? {
            val replacements = changes.associate { it.edge to it.pieces }
            if (replacements.size != changes.size) return null
            val faces = replacements.keys.flatMap(incident).toSet() - gone
            val changed = faces.associateWith { face ->
                val loops = face.loops.map { loop -> rejoined(loop, replacements) ?: return null }
                listOf(face.withLoops(loops))
            }
            return carriedBody(body, changed + gone.associateWith { emptyList() }, emptyList())
        }

        private fun rejoined(loop: Loop, changes: Map<Edge, List<Edge>>): Loop? {
            if (loop.coedges.none { it.edge in changes }) return loop
            val edges = loop.coedges.flatMap { changes[it.edge] ?: listOf(it.edge) }
            val start = loop.coedges.firstOrNull { it.edge !in changes }
                ?: loop.coedges.firstNotNullOfOrNull { continued(it, changes) } ?: return null
            val adjacent = edges.flatMap { edge -> edge.ends().map { it to edge } }.groupBy({ it.first }, { it.second })
            val ordered = generateSequence(start) { use ->
                val vertex = use.endVertex
                val next = adjacent[vertex]?.singleOrNull { it !== use.edge } ?: return@generateSequence null
                Coedge(next, next.startVertex === vertex)
            }.take(edges.size).toList()
            val closes = ordered.last().endVertex === start.startVertex
            return Loop(ordered).takeIf { closes && ordered.distinctBy { it.edge }.size == edges.size }
        }

        private fun continued(use: Coedge, changes: Map<Edge, List<Edge>>): Coedge? {
            val edge = changes[use.edge]?.singleOrNull() ?: return null
            val along = use.endVertex.position - use.startVertex.position
            val travel = (edge.endVertex.position - edge.startVertex.position) dot along
            return if (travel == 0.0) null else Coedge(edge, travel > 0.0)
        }
    }
}
