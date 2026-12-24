package dittocad.kernel.construct

import dittocad.kernel.blend.meetingOf
import dittocad.kernel.blend.sectionNear
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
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
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot

internal class ToothPocket(
    private val body: Body,
    private val wall: Double,
    private val fit: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private fun across(face: Face, edge: Edge) = neighbours(edge).singleOrNull { it !== face }

    private fun shared(face: Face, other: Face) = face.edges.singleOrNull { across(face, it) === other }

    fun covered(crest: Face): Boolean {
        val cone = crest.surface as? Cone ?: return false
        if (!crest.forward || crest.loops.size != 1) return false
        val rails = crest.edges.filter { it.curve is Line && across(crest, it)?.surface is BSplineSurface }
        val arcs = crest.edges.filter { edge ->
            val circle = edge.curve as? Circle ?: return@filter false
            edge.end - edge.start < PI && aligned(circle.frame, cone.frame) && across(crest, edge)?.surface is Cone
        }
        if (rails.size != 2 || arcs.size != 2 || rails.size + arcs.size != crest.edges.size) return false
        val points = rails.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        return points.all { abs(cone.signedDistance(it)) <= fit.linear } && withinReach(points, cone)
    }

    private fun withinReach(points: List<Vec3>, cone: Cone): Boolean {
        val radii = points.map { point ->
            val d = point - cone.frame.origin
            d - cone.frame.z * (d dot cone.frame.z)
        }
        if (radii.any { it.length <= fit.linear }) return false
        val dirs = radii.map(Vec3::normalized)
        val cosine = dirs.minOf { a -> dirs.minOf { b -> a dot b } }.coerceAtMost(1.0)
        // At any height the nearer rail is at most half the sweep away, plus the rails' chord error.
        val reach = radii.maxOf { it.length } * (acos(cosine) / 2 + 1.0 - cosine)
        return cosine > 0.0 && reach + fit.linear * hypot(1.0, cone.slope) < wall
    }

    fun replace(core: Body, groups: Collection<List<Face>>, open: Set<FaceName>, selected: Face?): Body? {
        val unchanged = core.takeIf { selected == null }
        val crests = groups.filter { it.size > 1 && it.all(::covered) }.flatten()
        if (crests.isEmpty() || (selected != null && selected !in crests)) return unchanged
        return outcomeOf { replaced(core, crests, open) }.orNull() ?: unchanged
    }

    private class Repair(val before: Set<Face>, val after: List<Face>)

    private fun replaced(core: Body, crests: List<Face>, open: Set<FaceName>): Body? {
        val repairs = crests.map { face -> repair(core, face, open) ?: return null }
        val removed = repairs.flatMap { it.before }
        val added = repairs.flatMap { it.after }
        val unique = removed.distinct().size == removed.size && added.distinctBy { it.name }.size == added.size
        val collides = added.any { core.faceNamed(it.name) != null || body.faceNamed(it.name) != null }
        if (!unique || collides) return null
        val made = carriedBody(core, removed.associateWith { emptyList() }, added)
        return made.takeIf { BodyCheck.soundSince(it, listOf(core), fit) }
    }

    private fun repair(core: Body, crest: Face, open: Set<FaceName>): Repair? {
        val sides = body.facesBeside(crest).filter { it.surface is BSplineSurface }
        if (sides.any { face -> face.name in open || body.facesBeside(face).any { it.name in open } }) return null
        return isolated(core, crest, sides)?.let { solve(crest, it) }
    }

    private fun solve(crest: Face, pocket: Set<Face>): Repair? {
        val solved = cavity(crest) ?: return null
        return Repair(
            pocket,
            solved.faces.map { face ->
                Face(face.surface, face.forward, face.loops, FaceName("${crest.name.value}.${face.name.value}"))
            },
        )
    }

    private fun isolated(core: Body, crest: Face, sides: List<Face>): Set<Face>? {
        val near = core.facesMeeting(crest.bounds, wall).filter { it.surface is BSplineSurface }
        val inner = sides.map { side -> near.singleOrNull { shifted(it, side) } ?: return null }
        if (inner.size != 2 || inner.last() !in core.facesBeside(inner.first())) return null
        val pocket = inner.flatMapTo(linkedSetOf(), core::facesBeside)
        val axis = (crest.surface as Cone).frame
        return pocket.takeIf { walls ->
            walls.all { face -> (face in inner || axial(face, axis)) && core.facesBeside(face).all { it in walls } }
        }
    }

    private fun shifted(face: Face, side: Face): Boolean {
        val a = face.surface as BSplineSurface
        val b = side.surface as BSplineSurface
        if (a.spanU != b.spanU || a.spanV != b.spanV) return false
        val centre = Vec2((a.spanU.start + a.spanU.endInclusive) / 2, (a.spanV.start + a.spanV.endInclusive) / 2)
        return a.point(centre).distanceTo(b.point(centre) - b.normal(centre) * wall) <= fit.linear
    }

    private fun axial(face: Face, axis: Frame): Boolean = when (val surface = face.surface) {
        is Cylinder -> aligned(surface.frame, axis)
        is Cone -> aligned(surface.frame, axis)
        is Plane -> (surface.frame.z cross axis.z).length <= fit.angular
        else -> false
    }

    private fun aligned(frame: Frame, axis: Frame) =
        (frame.z cross axis.z).length <= fit.angular && ((frame.origin - axis.origin) cross axis.z).length <= fit.linear

    private class Ends(val crest: Face, val base: Surface, val cap: Surface, val flat: Surface, val opening: Mouth? = null) {
        val toe = if (opening == null) flat else cap
    }

    private class Side(val surface: Surface, val heel: Vec3, val toe: Vec3, val corner: Vec3)

    private fun cavity(crest: Face, opening: Mouth? = null): Body? {
        val rim = crest.loops.singleOrNull()?.coedges ?: return null
        val large = rim.singleOrNull { it.edge.curve is Circle && across(crest, it.edge)?.forward == true } ?: return null
        val small = rim.singleOrNull { it.edge.curve is Circle && across(crest, it.edge)?.forward == false } ?: return null
        return between(crest, large, small, rim.filter { it.edge.curve is Line }, opening)
    }

    private fun between(crest: Face, large: Coedge, small: Coedge, rails: List<Coedge>, opening: Mouth?): Body? {
        val bottom = across(crest, large.edge) ?: return null
        val top = across(crest, small.edge) ?: return null
        val flat = body.facesBeside(top).singleOrNull { it.surface is Plane } ?: return null
        if (!flat.forward) return null
        val left = rails.singleOrNull { it.startVertex === large.endVertex && it.endVertex === small.startVertex } ?: return null
        val right = rails.singleOrNull { it.startVertex === small.endVertex && it.endVertex === large.startVertex } ?: return null
        val side1 = side(crest, left.edge, bottom, top, flat) ?: return null
        val side2 = side(crest, right.edge, bottom, top, flat) ?: return null
        if (opening != null && opening.cap !== top) return null
        val ends = if (opening != null) {
            Ends(crest, bottom.surface.offset(-wall), top.surface, flat.surface, opening)
        } else {
            Ends(crest, bottom.surface.offset(-wall), top.surface.offset(wall), flat.surface.offset(-wall))
        }
        return build(side1, side2, ends, large.edge.midpoint, small.edge.midpoint)
    }

    private fun side(crest: Face, rail: Edge, bottom: Face, top: Face, flat: Face): Side? {
        val face = across(crest, rail) ?: return null
        if (!face.forward || face.loops.size != 1) return null
        if (!body.facesBeside(face).all { axial(it, (crest.surface as Cone).frame) }) return null
        return flank(face, rail, bottom, top, flat)
    }

    private fun flank(face: Face, rail: Edge, bottom: Face, top: Face, flat: Face): Side? {
        val spline = face.surface as? BSplineSurface ?: return null
        val base = shared(face, bottom) ?: return null
        val shelf = shared(face, flat) ?: return null
        val cap = shared(face, top) ?: return null
        val heel = base.awayFrom(rail) ?: return null
        val toe = shelf.awayFrom(cap) ?: return null
        val corner = cap.awayFrom(rail) ?: return null
        val extended = extend(spline, rail.midpoint) ?: return null
        return Side(OffsetSurface(extended, -wall), heel, toe, corner)
    }

    private fun Edge.awayFrom(edge: Edge) = listOf(startVertex, endVertex)
        .singleOrNull { it !== edge.startVertex && it !== edge.endVertex }?.position

    private fun extend(spline: BSplineSurface, near: Vec3): BSplineSurface? {
        if (spline.net.size != spline.degreeU + 1 || spline.weights != null) return null
        if (spline.knotsU.any { it != spline.spanU.start && it != spline.spanU.endInclusive }) return null
        val start = spline.net.first().minOf { it.distanceTo(near) }
        val end = spline.net.last().minOf { it.distanceTo(near) }
        val rows = if (start < end) spline.net else spline.net.asReversed()
        val continued = continueRows(rows)
        return spline.copy(net = if (start < end) continued else continued.asReversed())
    }

    // The first points in the de Casteljau triangle continue the same polynomial over twice its span.
    private fun continueRows(net: List<List<Vec3>>): List<List<Vec3>> = if (net.size == 1) {
        net
    } else {
        val next = net.zipWithNext { a, b -> a.indices.map { b[it] * 2.0 - a[it] } }
        listOf(net.first()) + continueRows(next)
    }

    fun opened(cap: Face, closed: (Face) -> Body?): Body? {
        if (cap.forward || cap.surface !is Cone || cap.loops.size != 1) return null
        val cones = cap.edges.filter { it.curve is Circle }.mapNotNull { across(cap, it) }
        return cones.singleOrNull(::covered)?.let { opened(cap, it, closed) }
    }

    private fun opened(cap: Face, crest: Face, closed: (Face) -> Body?): Body? {
        val flat = body.facesBeside(cap).singleOrNull { it.surface is Plane } ?: return null
        val edge = shared(cap, flat) ?: return null
        val arc = cap.loops.single().coedges.singleOrNull { it.edge === edge } ?: return null
        if (edge.curve !is Circle || edge.end - edge.start >= PI) return null
        return cavity(crest, Mouth(cap, flat, arc, crest, closed))
    }

    private inner class Mouth(
        val cap: Face,
        private val flat: Face,
        val arc: Coedge,
        private val crest: Face,
        private val closed: (Face) -> Body?,
    ) {
        fun straddles(c: Vertex, f: Vertex): Boolean =
            flat.surface.signedDistance(c.position) > fit.linear && flat.surface.signedDistance(f.position) < -fit.linear

        fun joined(inside: List<Face>, rim: ToothRim, rising: Coedge, falling: Coedge): Body? {
            val hollow = closed(crest) ?: return null
            if (hollow.faceNamed(cap.name) !== cap || hollow.faceNamed(flat.name) !== flat) return null
            val pocket = oldPocket(hollow, inside) ?: return null
            val front = rim.front(cap, rising, falling)
            val shelf = rim.shelf(flat)
            val changes = pocket.associateWith { emptyList<Face>() } + mapOf(cap to listOf(front), flat to listOf(shelf))
            val added = inside.map { face ->
                val source = if (face.surface === cap.surface) {
                    pocket.singleOrNull { it.surface is Plane }
                } else {
                    pocket.singleOrNull { it.surface == face.surface }
                } ?: return null
                Face(face.surface, !face.forward, face.loops.map(Loop::reversed), source.name)
            }
            val made = carriedBody(hollow, changes, added)
            return made.takeIf { BodyCheck.soundSince(it, listOf(hollow), fit) }
        }

        private fun oldPocket(hollow: Body, inside: List<Face>): Set<Face>? {
            val sides = inside.filter { it.surface !is Cone }.takeIf { it.size == 2 } ?: return null
            val near = hollow.facesMeeting(crest.bounds, wall)
            val pair = sides.map { side -> near.singleOrNull { it.surface == side.surface } ?: return null }
            return if (pair.last() in hollow.facesBeside(pair.first())) isolatedPair(hollow, pair) else null
        }

        private fun isolatedPair(hollow: Body, pair: List<Face>): Set<Face>? {
            val pocket = pair.flatMapTo(linkedSetOf(), hollow::facesBeside)
            val contained = pocket.all { face -> hollow.facesBeside(face).all { it in pocket } }
            val ends = pocket - pair
            val axial = ends.count { it.surface is Cone } == 2 && ends.count { it.surface is Plane } == 1
            return pocket.takeIf { contained && axial && ends.all { it.surface is Cone || it.surface is Plane } }
        }
    }

    private class Corners(val a: Vertex, val b: Vertex, val c: Vertex, val d: Vertex, val e: Vertex, val f: Vertex) {
        fun behind(crest: Face, depth: Double) = listOf(a, b, c, d, e, f).all { crest.surface.signedDistance(it.position) < -depth }
    }

    private fun build(left: Side, right: Side, ends: Ends, low: Vec3, high: Vec3): Body? {
        fun meet(s: Surface, at: Vec3) = meetingOf(listOf(left.surface, right.surface, s), at, Tolerance.DEFAULT)?.let(::Vertex)
        fun corner(side: Side) = meetingOf(listOf(side.surface, ends.cap, ends.flat), side.corner, Tolerance.DEFAULT)?.let(::Vertex)
        val a = meet(ends.base, (left.heel + right.heel) / 2.0)
        val b = meet(ends.base, low)
        val c = meet(ends.cap, high)
        if (a == null || b == null || c == null) return null
        val d = corner(left)
        val e = corner(right)
        val f = meet(ends.toe, (left.toe + right.toe) / 2.0)
        if (d == null || e == null || f == null) return null
        val corners = Corners(a, b, c, d, e, f)
        return if (!corners.behind(ends.crest, wall + fit.linear) || ends.opening?.straddles(c, f) == false) {
            null
        } else {
            pocket(left.surface, right.surface, ends, corners)
        }
    }

    private fun pocket(left: Surface, right: Surface, ends: Ends, points: Corners): Body? = with(points) {
        val ba = seam(left, ends.base, b, a)
        val ab = seam(right, ends.base, a, b)
        val bc = seam(left, right, b, c)
        val af = seam(left, right, a, f)
        val dc = seam(left, ends.cap, d, c)
        val ce = seam(right, ends.cap, c, e)
        val fd = seam(left, ends.toe, f, d)
        val ef = seam(right, ends.toe, e, f)
        val mouth = ends.opening
        val pieces = mouth?.let { ToothRim.split(it.arc, d, e, fit) ?: return@with null }
        val de = pieces?.middle ?: seam(ends.cap, ends.flat, d, e)
        fun face(surface: Surface, name: String, vararg edges: Coedge) =
            Face(surface, surface !== ends.cap, listOf(Loop(edges.toList())), FaceName(name))
        val walls = listOf(
            face(left, "left", bc.reversed(), ba, af, fd, dc),
            face(right, "right", bc, ce, ef, af.reversed(), ab),
            face(ends.base, "base", ba.reversed(), ab.reversed()),
        )
        val toe = face(ends.toe, "flat", fd.reversed(), ef.reversed(), de.reversed())
        if (mouth != null && pieces != null) {
            mouth.joined(walls + toe, pieces, dc, ce)
        } else {
            val cap = face(ends.cap, "cap", dc.reversed(), de, ce.reversed())
            Body(walls + cap + toe).takeIf { BodyCheck.findings(it, Tolerance.DEFAULT).isEmpty() }
        }
    }

    private fun seam(a: Surface, b: Surface, from: Vertex, to: Vertex): Coedge {
        val ends = listOf(from.position, to.position)
        val span = from.position.distanceTo(to.position)
        val curve = sectionNear(a, b, from.position, span, Tolerance.DEFAULT, ends, followed = true)
        val start = curve.parameter(from.position)
        val end = curve.parameter(to.position)
        val last = curve.period?.let { wrapped(end, start - it / 2, it) } ?: end
        return if (start < last) {
            Coedge(Edge(curve, start, last, from, to), true)
        } else {
            Coedge(Edge(curve, last, start, to, from), false)
        }
    }
}
