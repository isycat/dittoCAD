package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

internal class ContinuedFlanks(
    private val core: Body,
    private val wall: Double,
    private val fit: Tolerance,
    private val incident: (Edge) -> List<Face> = core::facesOn,
) {
    fun trimmed(slot: Face): Body? {
        val axis = (slot.surface as? Cylinder)?.frame?.z ?: return null
        val flank = core.facesMeeting(slot.bounds, wall + fit.linear).firstOrNull { it.surface is OffsetSurface } ?: return null
        val cap = core.facesBeside(flank).firstOrNull { perpendicular(it, axis) }
        return cap?.let { trimmed(flank, it) }
    }

    private fun trimmed(flank: Face, cap: Face): Body? {
        val edge = shared(flank, cap) ?: return null
        val rim = cap.loops.singleOrNull { loop -> loop.coedges.any { it.edge === edge } }
        return rim?.let { around(it, cap) }
    }

    private fun perpendicular(face: Face, axis: Vec3): Boolean {
        val plane = face.surface as? Plane ?: return false
        return (plane.frame.z cross axis).length <= fit.angular
    }

    private fun shared(face: Face, mate: Face): Edge? = face.edges.singleOrNull { mate in incident(it) }

    private fun across(face: Face, edge: Edge) = incident(edge).singleOrNull { it !== face }

    private fun around(rim: Loop, cap: Face): Body? {
        val edges = rim.coedges.map { it.edge }
        val corners = (edges + edges.first()).zipWithNext().filter { (a, b) -> leg(a) && leg(b) }
        if (corners.isEmpty()) return null
        val changes = corners.map { (a, b) ->
            val arms = listOfNotNull(across(cap, a), across(cap, b))
            solve(arms) ?: return null
        }
        return replace(changes)
    }

    private fun leg(edge: Edge): Boolean {
        val length = edge.startVertex.position.distanceTo(edge.endVertex.position)
        return edge.curve is Line && abs(length - wall) <= fit.linear
    }

    private class Arm(val flat: Face, val support: Face, val rail: Edge)

    private fun arm(flat: Face): Arm? {
        if (flat.surface !is Plane || flat.loops.size != 1) return null
        val fourSides = flat.edges.size == 4
        if (!fourSides || flat.edges.any { it.curve !is Line }) return null
        return flat.edges.mapNotNull { edge ->
            val side = across(flat, edge)?.takeIf { it.surface is Cylinder || it.surface is OffsetSurface }
            side?.let { Arm(flat, it, edge) }
        }.singleOrNull()
    }

    private fun solve(flats: List<Face>): Change? {
        val arms = flats.mapNotNull(::arm)
        val root = arms.singleOrNull { it.support.surface is Cylinder } ?: return null
        val flank = arms.singleOrNull { it.support.surface is OffsetSurface } ?: return null
        return turn(root, flank)?.let { changed(root, flank, it) }
    }

    private fun turn(root: Arm, flank: Arm): FlankTurn.Join? {
        val apex = shared(root.flat, flank.flat) ?: return null
        val tube = root.support.surface as Cylinder
        val side = flank.support.surface as OffsetSurface
        val straight = listOf(root.rail, flank.rail, apex).all { ((it.curve as Line).direction cross tube.frame.z).length <= fit.angular }
        if (!straight || abs(abs(side.distance) - wall) > fit.linear) return null
        return FlankTurn(tube, side, fit).continued(root.rail.midpoint, flank.rail.midpoint, apex.midpoint)
    }

    private class Change(
        val removed: List<Face>,
        val round: Face,
        val face: Face,
        val next: OffsetSurface,
        val sections: List<End>,
        val rails: List<Edge>,
    )

    private class End(val cap: Face, val a: Vertex, val b: Vertex, val point: Vertex, val arc: Pair<Edge, Edge>, val side: Edge) {
        val lead = straightEdge(b, point)
    }

    private fun changed(root: Arm, flank: Arm, next: FlankTurn.Join): Change? {
        val caps = core.facesBeside(root.flat).intersect(core.facesBeside(flank.flat))
        if (caps.size != 2 || caps.any { !perpendicular(it, next.axis) }) return null
        val sections = caps.map { section(it, root, flank, next) ?: return null }
        return Change(listOf(root.flat, flank.flat), root.support, flank.support, next.surface, sections, listOf(root.rail, flank.rail))
    }

    private fun section(cap: Face, root: Arm, flank: Arm, next: FlankTurn.Join): End? {
        val (arc, a) = end(root, cap) ?: return null
        val (side, b) = end(flank, cap) ?: return null
        val point = Vertex(b.position + next.step)
        return extendedArc(arc, a, point)?.let { End(cap, a, b, point, arc to it, side) }
    }

    private fun end(arm: Arm, cap: Face): Pair<Edge, Vertex>? {
        val other = shared(arm.support, cap) ?: return null
        val vertices = listOf(arm.rail.startVertex, arm.rail.endVertex)
        return vertices.singleOrNull { it === other.startVertex || it === other.endVertex }?.let { other to it }
    }

    private fun extendedArc(edge: Edge, a: Vertex, point: Vertex): Edge? {
        val circle = edge.curve as? Circle ?: return null
        val from = a.position - circle.frame.origin
        val to = point.position - circle.frame.origin
        val turn = atan2((from cross to) dot circle.frame.z, from dot to)
        return when {
            a === edge.startVertex && turn < 0.0 -> Edge(circle, edge.start + turn, edge.end, point, edge.endVertex)
            a === edge.endVertex && turn > 0.0 -> Edge(circle, edge.start, edge.end + turn, edge.startVertex, point)
            else -> null
        }
    }

    private fun replace(changes: List<Change>): Body? {
        val gone = changes.flatMap { it.removed }
        val edges = gone.flatMap { it.edges }.toSet()
        if (gone.size != gone.distinct().size || changes.distinctBy { it.face }.size != changes.size) return null
        val sections = changes.flatMap { it.sections }
        val moved = sections.flatMap { listOf(it.a to it.point, it.b to it.point) }.toMap()
        val trims = sections.associate { it.arc }
        val extended = sections.associateBy { it.side }
        val rails = changes.flatMap { change ->
            val ends = change.sections
            val rail = straightEdge(ends.first().point, ends.last().point)
            change.rails.map { it to rail }
        }.toMap()
        fun use(old: Coedge): Coedge? {
            val edge = trims[old.edge] ?: rails[old.edge] ?: return old.takeIf { it.edge !in edges }
            return Coedge(edge, edge.startVertex === (moved[old.startVertex] ?: old.startVertex))
        }
        fun uses(old: Coedge): List<Coedge> {
            val end = extended[old.edge] ?: return listOfNotNull(use(old))
            val forward = old.endVertex === end.b
            val lead = Coedge(end.lead, forward)
            return if (forward) listOf(old, lead) else listOf(lead, old)
        }
        val sheets = changes.associate { it.face to it.next }
        val changed = changes.flatMap { listOf(it.face, it.round) + it.sections.map { section -> section.cap } }.distinct()
        val replacements = changed.associateWith { face ->
            val loops = face.loops.map { Loop(it.coedges.flatMap(::uses)) }
            listOf(Face(sheets[face] ?: face.surface, face.forward, loops, face.name, face.origins))
        }
        val result = carriedBody(core, replacements + gone.associateWith { emptyList<Face>() }, emptyList())
        val findings = BodyCheck.findingsSince(result, listOf(core), fit)
        return result.takeIf { findings.isEmpty() }
    }
}

internal class FlankTurn(private val tube: Cylinder, private val flank: OffsetSurface, private val fit: Tolerance) {
    private val axis = tube.frame.z
    private val base = flank.base

    class Join(val surface: OffsetSurface, val step: Vec3, val axis: Vec3)

    private fun across(v: Vec3) = v - axis * (v dot axis)

    fun continued(a: Vec3, b: Vec3, p: Vec3): Join? {
        if (!extruded() || !radial(a, p) || abs(p.distanceTo(b) - abs(flank.distance)) > fit.linear) return null
        val first = across(base.net.first().first() - p).length <= fit.linear
        val rows = if (first) base.net else base.net.asReversed()
        val delta = rows.first().first() - rows[1].first()
        val atEnd = delta.length > fit.linear && across(rows.first().first() - p).length <= fit.linear
        if (!atEnd || !offset(first, delta, b - p)) return null
        val step = crossing(a, b, delta.normalized()) ?: return null
        val surface = OffsetSurface(extend(first, delta.length, step), flank.distance)
        return Join(surface, step, axis).takeIf { between(a - p, b - p, b + step - p) }
    }

    private fun extruded(): Boolean {
        if (base.degreeV != 1 || base.weights != null || base.net.first().size != 2) return false
        val degree = base.degreeU
        val knots = base.knotsU
        if (knots[degree] != knots.first() || knots[knots.lastIndex - degree] != knots.last()) return false
        val run = base.net.first().last() - base.net.first().first()
        return (run cross axis).length <= fit.linear && base.net.all { (it.last() - it.first()).distanceTo(run) <= fit.linear }
    }

    private fun offset(first: Boolean, delta: Vec3, displacement: Vec3): Boolean {
        val run = base.net.first().last() - base.net.first().first()
        val normal = (if (first) -delta else delta) cross run
        if (normal.length == 0.0 || abs(delta dot axis) > fit.linear) return false
        return (normal.normalized() * flank.distance).distanceTo(displacement) <= fit.linear
    }

    private fun radial(a: Vec3, p: Vec3): Boolean {
        val offset = abs(flank.distance)
        val radial = across(a - tube.frame.origin)
        val same = abs(radial.length - tube.radius) <= fit.linear
        return same && tube.radius > offset + fit.linear && (a - radial.normalized() * offset).distanceTo(p) <= fit.linear
    }

    private fun between(a: Vec3, b: Vec3, c: Vec3): Boolean {
        val first = (a cross c) dot axis
        val last = (c cross b) dot axis
        return first * last > 0 && (a dot b) > 0 && (a dot c) > 0
    }

    private fun crossing(a: Vec3, b: Vec3, direction: Vec3): Vec3? {
        val relative = across(b - tube.frame.origin)
        val gap = tube.radius - relative.length
        val toward = relative dot direction
        if (gap <= fit.linear || toward <= fit.linear) return null
        val difference = gap * (tube.radius + relative.length)
        val distance = difference / (sqrt(toward * toward + difference) + toward)
        return (direction * distance).takeIf { distance < a.distanceTo(b) && distance > fit.linear }
    }

    private fun extend(first: Boolean, spacing: Double, step: Vec3): BSplineSurface {
        val degree = base.degreeU
        val knots = if (first) base.knotsU else base.knotsU.asReversed()
        val net = if (first) base.net else base.net.asReversed()
        val u = knots.first() + (knots.first() - knots[degree + 1]) * step.length / (spacing * degree)
        val extra = List(degree) { i -> net.first().map { it + step * ((degree - i).toDouble() / degree) } }
        // The last new pole and the first interior pole straddle the old endpoint in the ratio of the two knot spans.
        val values = List(degree + 1) { u } + knots.drop(2)
        val rows = extra + net.drop(1)
        return if (first) base.copy(knotsU = values, net = rows) else base.copy(knotsU = values.asReversed(), net = rows.asReversed())
    }
}
