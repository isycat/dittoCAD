package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A rounded upright's corner under a chamfer wider than its round, between flat sides: [rolled] is the round of the same
 * radius a ball rolls there along the line the sides meet in, whose foot is narrower than the [upright]'s round. Its
 * place is taken by the upright's own arc carried straight along that line: one face that meets the upright all along
 * its arc, keeps that arc's width up to the flat it ends on, and touches both sides all the way.
 */
internal class SweptUpright(private val body: Body, private val rolled: Face, private val upright: Face, private val tolerance: Tolerance) {
    /** Where the corner touches one of its [side]s: from [foot] on the upright's rail to [top], where the rolled round [ended]. */
    private class Rail(val side: Face, val foot: Vertex, val from: Vertex, val top: Vertex, val ended: Vertex) {
        val edge = segment(foot, top)
    }

    /** The body with the corner's face so, called [name]; null where a side or what it ends on is no plane, or it finds no room. */
    fun laid(name: FaceName, mode: BlendCorner): Body? {
        val round = upright.surface as? Cylinder ?: return null
        val along = (rolled.surface as? Cylinder)?.frame?.z ?: return null
        val beside = rolled.edges.filter { it.curve is Line }.map { it to across(it, rolled) }
        val end = rolled.edges.map { across(it, rolled) }.distinct().singleOrNull { far ->
            far !== upright &&
                beside.none { it.second === far }
        }
        val flat = beside.size == 2 && end?.surface is Plane && beside.all { (_, side) -> side.surface is Plane }
        val foot = if (flat) footOf(round, beside.map { it.second }) else null
        return foot?.let { (plane, feet) ->
            val ends = Ends(round, along, plane, planeOf(checkNotNull(end)))
            if (mode == BlendCorner.EVEN) {
                laid(ends, beside, feet, end, name)
            } else {
                ends.cone(beside, feet, end, name)
            }
        }
    }

    /** The face across [edge] from [face]. */
    private fun across(edge: Edge, face: Face): Face = body.facesOn(edge).single { it !== face }

    /** The arc of [round] in the plane [foot], and that arc carried [along] onto the plane [end]. */
    private inner class Ends(val round: Cylinder, val along: Vec3, foot: Plane, val end: Plane) {
        val centre = carried(round.frame.origin, round.frame.z, foot)
        private val halves = listOf(round.frame.x, round.frame.y).map { carried(centre + it * round.radius, round.frame.z, foot) - centre }

        fun up(point: Vec3): Vec3 = carried(point, along, end)

        val low: Curve get() = conic(centre, halves.first(), halves.last())
        val high: Curve get() = up(centre).let { at -> conic(at, up(centre + halves.first()) - at, up(centre + halves.last()) - at) }

        /** The contacts on equally inclined sides lie on a circle square to the leaning upright. */
        fun cone(beside: List<Pair<Edge, Face>>, feet: List<Vertex>, flat: Face, name: FaceName): Body? {
            val axis = round.frame.z
            val base = round.frame.origin + axis * ((feet.first().position - round.frame.origin) dot axis)
            val level = abs((feet.last().position - base) dot axis) <= tolerance.linear
            val tip = Vertex(carried(base, axis, planeOf(beside.first().second)))
            val height = (tip.position - base) dot axis
            val rises = height.isFinite() && abs(height) > tolerance.linear
            val joined = abs(planeOf(beside.last().second).signedDistance(tip.position)) <= tolerance.linear
            val top = Vertex(up(tip.position))
            val past = (end.signedDistance(tip.position) * end.signedDistance(base)) < 0.0
            val endsShort = past && tip.position.distanceTo(top.position) > tolerance.linear
            val fits = level && rises && joined
            if (!fits || endsShort) return null
            val seam = if (tip.position.distanceTo(top.position) > tolerance.linear) segment(tip, top) else null
            val rails = beside.zip(feet).map { (ran, foot) ->
                val old = railOf(ran.first, ran.second, foot, flat, this) ?: return null
                Rail(old.side, foot, old.from, tip, old.ended)
            }
            val frame = round.frame.copy(origin = base)
            val cone = Cone(frame, round.radius, -round.radius / height)
            val low = along(Circle(frame, round.radius), feet.first(), feet.last(), (feet.first().position + feet.last().position) / 2.0)
            return trimmed(rails, listOf(upright to low, flat to null), seam)?.let { remade ->
                val loop = closedLoop(rails.map(Rail::edge) + low, cone, upright.forward)
                val corner = Face(cone, upright.forward, listOf(loop), name)
                body.withCorner(remade, rolled, corner)
            }
        }

        /** The arc from [one] to [other] carried along, as far again past either end as it runs between them. */
        fun swept(one: Vec3, other: Vec3): BSplineSurface {
            val (a, b) = listOf(one, other).map {
                (it - round.frame.origin).let { out -> (out - round.frame.z * (out dot round.frame.z)).normalized() }
            }
            val turned = a dot b
            val row = listOf(one, centre + (one + other - centre * 2.0) / (1.0 + turned), other)
            val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
            val net = row.map { low -> (up(low) - low).let { listOf(low - it, low + it * 2.0) } }
            val weights = listOf(1.0, sqrt((1.0 + turned) / 2), 1.0).map { listOf(it, it) }
            return BSplineSurface(2, 1, knots, listOf(0.0, 0.0, 1.0, 1.0), net, weights)
        }
    }

    /**
     * The plane the corner's foot lies in and where it meets each of [sides]: through the lines the chamfers' feet run
     * along where both sides are chamfers, else through the one's, as square to the [round] as it can lie.
     */
    private fun footOf(round: Cylinder, sides: List<Face>): Pair<Plane, List<Vertex>>? {
        val rails = upright.edges.filter { it.curve is Line }.associateBy { across(it, upright) }
        // Where the upright's rail on a wall ends at the wall's chamfer, the foot line of that chamfer passes there.
        val ends = sides.map { side ->
            if (side in rails) {
                null
            } else {
                rails.entries.firstNotNullOfOrNull { (wall, rail) ->
                    listOf(rail.startVertex, rail.endVertex).firstOrNull { it in verticesOf(side) }?.let { it to wall }
                } ?: return null
            }
        }
        val lines = sides.zip(ends).mapNotNull { (side, end) -> end?.let { planeOf(side).frame.z cross planeOf(it.second).frame.z } }
        val first = lines.firstOrNull()?.normalized() ?: return null
        val normal = lines.getOrNull(1)?.let { first cross it } ?: (round.frame.z - first * (round.frame.z dot first))
        val plane = Plane(Frame.fromZ(ends.firstNotNullOf { it }.first.position, normal.normalized()))
        val feet = sides.zip(ends).map { (side, end) ->
            end?.first ?: Vertex(lineOf(rails.getValue(side)).let { carried(it.point(0.0), it.direction, plane) })
        }
        return (plane to feet).takeIf { feet.all { at -> abs(plane.signedDistance(at.position)) <= tolerance.linear } }
    }

    private fun verticesOf(face: Face): Set<Vertex> = face.edges.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }

    private fun laid(ends: Ends, beside: List<Pair<Edge, Face>>, feet: List<Vertex>, end: Face, name: FaceName): Body? {
        val rails = beside.zip(feet).mapNotNull { (ran, foot) -> railOf(ran.first, ran.second, foot, end, ends) }
        if (rails.size < 2) return null
        val (one, other) = rails
        val low = along(ends.low, one.foot, other.foot, (one.foot.position + other.foot.position) / 2.0)
        val high = along(ends.high, one.top, other.top, ends.up(low.midpoint))
        val remade = trimmed(rails, listOf(upright to low, end to high)) ?: return null
        val surface = ends.swept(one.foot.position, other.foot.position)
        val at = low.midpoint
        val forward = (surface.normal(surface.parameters(at)) dot upright.normalAt(at)) > 0.0
        val corner = Face(surface, forward, listOf(closedLoop(listOf(low, one.edge, high, other.edge), surface, forward)), name)
        return body.withCorner(remade, rolled, corner)
    }

    /**
     * The corner's rail on [side], where the rolled round [ran]. Where it comes to the [end] just as far as the next corner
     * does, the edge between the two there is gone and they share its corner.
     */
    private fun railOf(ran: Edge, side: Face, foot: Vertex, end: Face, ends: Ends): Rail? {
        val onEnd = verticesOf(end)
        val (ended, from) = listOf(ran.startVertex, ran.endVertex).partition { it in onEnd }
        val top = ends.up(foot.position)
        val met = verticesOf(side).firstOrNull { it in onEnd && it !in ended && it.position.distanceTo(top) <= tolerance.linear }
        return if (from.size == 1) Rail(side, foot, from.single(), met ?: Vertex(top), ended.single()) else null
    }

    /** The faces run to their new rails, keeping a seam only beyond the tip. */
    private fun trimmed(rails: List<Rail>, ends: List<Pair<Face, Edge?>>, seam: Edge? = null): Map<Face, Face>? {
        val walls = upright.edges.filter { it.curve is Line }.mapTo(LinkedHashSet()) { across(it, upright) }
        val moved = rails.associate { it.ended to (seam?.endVertex ?: it.top) } +
            rails.filter { it.side in walls }.associate { it.from to it.foot }
        val gone = rolled.edges.toSet() + rails.flatMap { rail ->
            val shut = rail.side.edges.filter { rail.ended in it.ends() && rail.top in it.ends() }
            shut + upright.edges.filter { it.curve !is Line && rail.side in body.facesOn(it) }
        }
        val laid = rails.map { it.side to listOfNotNull(it.edge, seam) } + ends.map { it.first to listOfNotNull(it.second) }
        val left = laid.flatMap { it.first.edges }.distinct().filter { it !in gone }
        val kept = left.mapNotNull { edge -> reached(edge, moved)?.let { edge to it } }.toMap()
        if (kept.size != left.size) return null
        val remade = laid.mapNotNull { (face, edges) -> relooped(face, gone, kept, edges)?.let { face to it } }
        return remade.toMap().takeIf { it.size == laid.size }
    }

    private fun Edge.ends(): List<Vertex> = listOf(startVertex, endVertex)

    /** [edge] run to where its ends have [moved]; null where it is no line, or no length of it is left. */
    private fun reached(edge: Edge, moved: Map<Vertex, Vertex>): Edge? {
        val (from, to) = listOf(edge.startVertex, edge.endVertex).map { moved[it] ?: it }
        if (from === edge.startVertex && to === edge.endVertex) return edge
        val line = edge.curve as? Line ?: return null
        val (start, end) = listOf(from, to).map { line.parameter(it.position) }
        return if (end - start > tolerance.linear) Edge(line, start, end, from, to) else null
    }

    /** The new [edges] take the place of a single run of the face's old edges. */
    private fun relooped(face: Face, gone: Set<Edge>, kept: Map<Edge, Edge>, edges: List<Edge>): Face? {
        val loops = face.loops.map { loop ->
            val first = loop.coedges.indices.filter {
                loop.coedges[it].edge in gone &&
                    loop.coedges[(it + loop.coedges.size - 1) % loop.coedges.size].edge !in gone
            }
            if (first.isEmpty()) return@map Loop(loop.coedges.map { it.copy(edge = kept.getValue(it.edge)) })
            val turned = loop.coedges.drop(first.singleOrNull() ?: return null) + loop.coedges.take(first.single())
            val rest = turned.dropWhile { it.edge in gone }.map { it.copy(edge = kept.getValue(it.edge)) }
            Loop(rest + walk(rest.last().endVertex, edges))
        }
        return Face(face.surface, face.forward, loops, face.name, face.origins)
    }
}

private fun Body.withCorner(remade: Map<Face, Face>, old: Face, corner: Face): Body =
    carriedBody(this, (remade + (old to corner)).mapValues { listOf(it.value) }, emptyList())

/** Where the line through [point] along [way] meets [plane]. */
private fun carried(point: Vec3, way: Vec3, plane: Plane): Vec3 = point - way * (plane.signedDistance(point) / (plane.frame.z dot way))

/** The ellipse with [one] and [other] for conjugate half diameters, a circle where round. */
private fun conic(centre: Vec3, one: Vec3, other: Vec3): Curve {
    val turn = atan2(2 * (one dot other), (one dot one) - (other dot other)) / 2
    val major = one * cos(turn) + other * sin(turn)
    val minor = one * cos(turn + PI / 2) + other * sin(turn + PI / 2)
    val frame = Frame(centre, major.normalized(), minor.normalized())
    return if (major.length - minor.length <= Tolerance.DEFAULT.linear) {
        Circle(frame, major.length)
    } else {
        Ellipse(frame, major.length, minor.length)
    }
}
