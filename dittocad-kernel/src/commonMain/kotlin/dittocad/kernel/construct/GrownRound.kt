package dittocad.kernel.construct

import dittocad.kernel.blend.along
import dittocad.kernel.blend.meetingCurve
import dittocad.kernel.blend.meetingOf
import dittocad.kernel.blend.segment
import dittocad.kernel.boolean.runOnReach
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.runOnPastBorders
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
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.meeting
import kotlin.math.abs

/**
 * [body] with each of its fillets [faces] made larger, to [radius], where it lies ([GrownRound]); null where one is not a
 * straight fillet in an inside corner, or is not made so.
 */
fun Rounds.grownInPlace(body: Body, faces: Set<FaceName>, radius: Double, tolerance: Tolerance = Tolerance.DEFAULT): Body? {
    val compute = {
        outcomeOf {
            faces.fold<FaceName, Body?>(body) { made, face -> made?.let { GrownRound.of(it, face, radius, tolerance) } }
        }
    }
    val tries = ambientRoundTries() ?: return compute().orFail()
    return tries.optionalBody(RoundTries.GrownKey(body, faces, radius, tolerance), compute).orFail()
}

/**
 * A straight fillet in an inside corner made larger where it lies: its face drawn to the new radius, and every face it
 * ends on run on out to it. On each wall the new end follows the wall's own edges from the old one, past however many
 * narrow faces stand there, to where the new fillet touches the wall. A face there that goes on from the end's last one,
 * the two with an edge from the wall between them, runs on out to the new fillet with it; past any other the last one
 * gains what the wall loses.
 */
internal class GrownRound private constructor(
    private val body: Body,
    private val old: Face,
    private val walls: List<Face>,
    private val now: Cylinder,
    private val tolerance: Tolerance,
) {
    private val was = old.surface as Cylinder
    private val met = tolerance.meeting(body)

    /** Each edge the new fillet's rail parts, in its two pieces, in its own direction. */
    private val parted = LinkedHashMap<Edge, List<Edge>>()

    /** The edges each face gains, or loses where it has them already. */
    private val changed = LinkedHashMap<Face, MutableList<Edge>>()

    /** The surfaces of the end faces that are run on past their borders. */
    private val onward = LinkedHashMap<Face, Surface>()

    /** A stretch [edge] of the new end's way along a wall, from [at], with the end face [cap] that runs on there. */
    private class Stretch(val edge: Edge, val at: Vertex, val cap: Face) {
        val to = if (edge.startVertex === at) edge.endVertex else edge.startVertex
    }

    /** The end faces that follow the last one along a wall, each from the corner it shares with the one before, up to [to]. */
    private class Passed(val turns: List<Pair<Face, Vertex>>, val to: Vertex)

    /** The surface of this end face, a B-spline run on past its borders as far as the new fillet can reach. */
    private fun Face.onward(): Surface = onward.getOrPut(this) {
        (surface as? BSplineSurface)?.runOnPastBorders(body.runOnReach(now.radius - was.radius), tolerance) ?: surface
    }

    private fun change(face: Face, edge: Edge) {
        changed.getOrPut(face) { mutableListOf() } += edge
    }

    /** The edge on [a] and [b] between [from] and [to]; null where there is none. */
    private fun joined(a: Surface, b: Surface, from: Vertex, to: Vertex): Edge? = tried {
        meetingCurve(a, b, from, to, tolerance)?.let { along(it, from, to, (from.position + to.position) / 2.0) }
    }

    /**
     * The corner on [wall] of the new fillet's end on [cap], with the end faces passed on the way there from the old one's
     * corner [from]: along the wall's own edges where the end faces keep to them, else across the wall where [cap] cuts
     * it. The way is given to the end faces and taken from the wall. Null where it goes neither way.
     */
    private fun cornerOn(wall: Face, rail: Edge, from: Vertex, cap: Face): Passed? {
        val way = alongEdges(wall, rail, from, cap) ?: across(wall, from, cap) ?: return null
        way.forEach { stretch ->
            change(wall, stretch.edge)
            change(stretch.cap, stretch.edge)
        }
        val turns = (listOf(cap) + way.map { it.cap }).zip(way).filter { (before, stretch) -> before !== stretch.cap }
        return Passed(turns.map { (_, stretch) -> stretch.cap to stretch.at }, way.last().to)
    }

    private fun across(wall: Face, from: Vertex, cap: Face): List<Stretch>? {
        val axis = now.frame.z
        val touching = footOn(wall, now)
        val to = Vertex(on(cap.onward(), Line(touching + axis * ((from.position - touching) dot axis), axis)) ?: return null)
        val side = joined(wall.surface, cap.onward(), from, to) ?: return null
        val within = listOf(side.midpoint, to.position).all { wall.locate(it, tolerance) == Containment.INSIDE }
        return listOf(Stretch(side, from, cap)).takeIf { within }
    }

    /** The edges of [wall] from [from], away from its rail [rail], to where the new fillet touches it; null where the end leaves them. */
    private fun alongEdges(wall: Face, rail: Edge, from: Vertex, cap: Face): List<Stretch>? {
        val edges = wall.loops.single { loop -> loop.coedges.any { it.edge === rail } }.coedges.map { it.edge }
        val turned = edges.indexOf(rail).let { edges.drop(it + 1) + edges.take(it) }
        val way = if (turned.first().let { it.startVertex === from || it.endVertex === from }) turned else turned.asReversed()
        val touching = footOn(wall, now)
        val toward = (touching - footOn(wall, was)).normalized()
        val beyond = { p: Vec3 -> (p - touching) dot toward }
        val whole = way.takeWhile { edge -> maxOf(beyond(edge.startVertex.position), beyond(edge.endVertex.position)) < 0.0 }
        val last = way.getOrNull(whole.size)?.takeIf { it !in parted } ?: return null
        val pieces = partedAt(last, beyond)
        val passing = whole.map { it to it } + (last to pieces.minBy { beyond(it.midpoint) })
        val stretches = passing.fold(emptyList<Stretch>()) { done, (edge, passed) ->
            val at = done.lastOrNull()?.to ?: from
            val before = done.lastOrNull()?.cap ?: cap
            val beside = body.facesOn(edge).singleOrNull { it !== wall }?.takeIf { edgeOf(before, it, at) != null }
            done + Stretch(passed, at, beside ?: before)
        }
        val held = stretches.all { stretch ->
            val along = stretch.edge.let { listOf(it.startVertex.position, it.midpoint, it.endVertex.position) }
            along.all { abs(stretch.cap.onward().signedDistance(it)) <= met.linear }
        }
        if (!held) return null
        parted[last] = pieces
        return stretches
    }

    /** [edge] in two pieces, parted where [beyond] is nothing. */
    private fun partedAt(edge: Edge, beyond: (Vec3) -> Double): List<Edge> {
        val rising = beyond(edge.endVertex.position) > beyond(edge.startVertex.position)
        var (near, far) = if (rising) edge.start to edge.end else edge.end to edge.start
        var middle = (near + far) / 2
        while (middle != near && middle != far) {
            if (beyond(edge.curve.point(middle)) < 0.0) near = middle else far = middle
            middle = (near + far) / 2
        }
        val at = Vertex(edge.curve.point(near))
        return listOf(Edge(edge.curve, edge.start, near, edge.startVertex, at), Edge(edge.curve, near, edge.end, at, edge.endVertex))
    }

    /** The one edge between [a] and [b] that ends at [at]; null where there is none. */
    private fun edgeOf(a: Face, b: Face, at: Vertex): Edge? =
        body.edgesEnding(at).singleOrNull { edge -> body.facesOn(edge).let { a in it && b in it } }

    /**
     * The edge the end faces [a] and [b] meet in, run on from the old fillet's corner [at] to the new one: straight the
     * way it comes to the corner where both run on so, as two that meet smoothly there do, else where they cross.
     */
    private fun between(a: Face, b: Face, at: Vertex): Pair<Edge, Vertex>? {
        val edge = edgeOf(a, b, at) ?: return null
        val way = if (edge.startVertex === at) -edge.curve.derivative(edge.start) else edge.curve.derivative(edge.end)
        val straight = on(now, Line(at.position, way.normalized()))?.takeIf { end ->
            listOf(end, (at.position + end) / 2.0).all { p -> listOf(a, b).all { abs(it.onward().signedDistance(p)) <= tolerance.linear } }
        }
        if (straight != null) return Vertex(straight).let { segment(at, it) to it }
        val end = Vertex(meetingOf(listOf(a.onward(), b.onward(), now), at.position, tolerance) ?: return null)
        return joined(a.onward(), b.onward(), at, end)?.let { it to end }
    }

    /** Where [line] meets [surface] near its origin; null where it comes to none. */
    private fun on(surface: Surface, line: Line): Vec3? {
        val square = Frame.fromZ(line.origin, line.direction)
        return meetingOf(listOf(surface) + listOf(square.x, square.y).map { Plane(Frame.fromZ(line.origin, it)) }, line.origin, tolerance)
    }

    /** The new fillet's edges at the end whose old ones are [rims], from the first wall to the second, with its corners there. */
    private fun end(rims: List<Coedge>, rails: List<Edge>): Pair<List<Edge>, List<Vertex>>? {
        val caps = rims.map { rim -> body.facesOn(rim.edge).singleOrNull { it !== old } ?: return null }
        val first = cornerOn(walls[0], rails[0], rims.first().startVertex, caps.first()) ?: return null
        val last = cornerOn(walls[1], rails[1], rims.last().endVertex, caps.last()) ?: return null
        rims.zip(caps).forEach { (rim, cap) -> change(cap, rim.edge) }
        val all = first.turns.asReversed().map { it.first } + caps + last.turns.map { it.first }
        val starts = first.turns.asReversed().map { it.second } + rims.drop(1).map { it.startVertex } + last.turns.map { it.second }
        val inner = all.zipWithNext().zip(starts) { (a, b), at ->
            val (side, corner) = between(a, b, at) ?: return null
            change(a, side)
            change(b, side)
            corner
        }
        val corners = listOf(first.to) + inner + last.to
        val fresh = all.zip(corners.zipWithNext()) { cap, (from, to) ->
            joined(cap.onward(), now, from, to)?.also { change(cap, it) } ?: return null
        }
        return fresh to corners
    }

    private fun made(): Body? {
        val loop = old.loops.singleOrNull()?.coedges ?: return null
        val uses = walls.map { wall -> loop.singleOrNull { wall in body.facesOn(it.edge) } ?: return null }
        val turned = loop.indexOf(uses[0]).let { loop.drop(it + 1) + loop.take(it) }
        val second = turned.indexOf(uses[1])
        val ends = listOf(turned.take(second), turned.drop(second + 1).asReversed().map { it.reversed() })
        return if (ends.any { it.isEmpty() }) null else grown(uses, ends)
    }

    /** The body with the fillet between its old rails [uses], and the rims of its [ends] from the first to the second, made anew. */
    private fun grown(uses: List<Coedge>, ends: List<List<Coedge>>): Body? {
        val rails = uses.map { it.edge }
        val (a, b) = ends.map { end(it, rails) ?: return null }
        val wide = listOf(segment(a.second.first(), b.second.first()), segment(a.second.last(), b.second.last()))
        walls.forEachIndexed { i, wall ->
            change(wall, rails[i])
            change(wall, wide[i])
        }
        val round = chained(a.first + wide[1] + b.first + wide[0]) ?: return null
        val alike = round.first { it.edge === wide[0] }.runsWith(uses[0])
        val made = Face(now, old.forward, listOf(Loop(if (alike) round else round.turnedBack())), old.name, old.origins)
        return rebuiltWith(made)?.takeIf { BodyCheck.soundSince(it, listOf(body), met) }
    }

    private fun rebuiltWith(made: Face): Body? {
        val affected = LinkedHashSet<Face>().apply {
            add(old)
            addAll(changed.keys)
            parted.keys.forEach { addAll(body.facesOn(it)) }
        }
        val replaced = LinkedHashMap<Face, List<Face>>(affected.size)
        for (face in affected) {
            val updated = if (face === old) made else drawn(face) ?: return null
            replaced[face] = listOf(updated)
        }
        return if (body.motion == null) {
            carriedBody(body, replaced, emptyList())
        } else {
            Body(body.faces.flatMap { replaced[it] ?: listOf(it) }, body.motion)
        }
    }

    private fun List<Coedge>.turnedBack(): List<Coedge> = asReversed().map(Coedge::reversed)

    private fun Coedge.runsWith(other: Coedge): Boolean =
        ((endVertex.position - startVertex.position) dot (other.endVertex.position - other.startVertex.position)) > 0.0

    /** [face] with the edges it gains and without those it loses; null where they close no outline. */
    private fun drawn(face: Face): Face? {
        val gains = changed[face].orEmpty()
        if (gains.isEmpty() && face.edges.none { it in parted }) return face
        val loops = face.loops.map { loop ->
            loop.coedges.flatMap { use ->
                val pieces = parted[use.edge]?.map { Coedge(it, use.forward) } ?: listOf(use)
                if (use.forward) pieces else pieces.asReversed()
            }
        }
        val (cut, whole) = loops.partition { loop -> loop.any { it.edge in gains } }
        val outline = if (cut.isEmpty()) emptyList() else listOf(outlineOf(cut.flatten(), gains) ?: return null)
        return Face(onward[face] ?: face.surface, face.forward, (whole + outline).map(::Loop), face.name, face.origins)
    }

    /** The outline of [had] with those of [gains] it has not, and without those it has, the way round it ran. */
    private fun outlineOf(had: List<Coedge>, gains: List<Edge>): List<Coedge>? {
        val kept = had.filter { it.edge !in gains }
        val seed = kept.firstOrNull() ?: return null
        val round = chained(kept.map { it.edge } + gains.filter { edge -> had.none { it.edge === edge } }) ?: return null
        return if (round.first { it.edge === seed.edge }.forward == seed.forward) round else round.turnedBack()
    }

    /** [edges] in turn as one closed round; null where they are none. */
    private fun chained(edges: List<Edge>): List<Coedge>? {
        val first = edges.firstOrNull() ?: return null
        val byVertex = LinkedHashMap<Vertex, ArrayList<Edge>>()
        for (edge in edges) {
            byVertex.getOrPut(edge.startVertex) { ArrayList() } += edge
            if (edge.endVertex !== edge.startVertex) byVertex.getOrPut(edge.endVertex) { ArrayList() } += edge
        }
        fun take(edge: Edge) {
            byVertex[edge.startVertex]?.remove(edge)
            if (edge.endVertex !== edge.startVertex) byVertex[edge.endVertex]?.remove(edge)
        }
        take(first)
        val round = ArrayList<Coedge>(edges.size)
        round += Coedge(first, true)
        var ok = true
        while (ok && round.size < edges.size) {
            val at = round.last().endVertex
            val next = byVertex[at]?.singleOrNull()
            if (next == null) {
                ok = false
            } else {
                take(next)
                round += Coedge(next, next.startVertex === at)
            }
        }
        return round.takeIf { ok && it.last().endVertex === it.first().startVertex }
    }

    companion object {
        /** [body] with its fillet [face] at the larger [radius]; null where it is no straight one in an inside corner, or not made so. */
        fun of(body: Body, face: FaceName, radius: Double, tolerance: Tolerance): Body? {
            val round = Rounds.roundOf(body, face, tolerance) ?: return null
            val old = body.faceCalled(face) ?: return null
            val was = old.surface as? Cylinder ?: return null
            val walls = round.sides.toList().map { side -> body.faceCalled(side.singleOrNull() ?: return null) ?: return null }
            if (round.arc.convex || radius <= round.radius || !walls.all { it.runsAlong(was.frame.z, tolerance) }) return null
            val now = rolled(was, walls, radius, tolerance) ?: return null
            return GrownRound(body, old, walls, now, tolerance).made()
        }

        /** Whether this face is straight along [axis]: a plane or a cylinder that runs that way. */
        private fun Face.runsAlong(axis: Vec3, tolerance: Tolerance): Boolean = when (val on = surface) {
            is Plane -> abs(on.frame.z dot axis) <= tolerance.angular
            is Cylinder -> (on.frame.z cross axis).length <= tolerance.angular
            else -> false
        }

        /** Where the fillet [round] touches [wall], on its axis's own cross-section. */
        private fun footOn(wall: Face, round: Cylinder): Vec3 =
            round.frame.origin.let { it - wall.surface.gradient(it) * wall.surface.signedDistance(it) }

        /** The fillet [was] between [walls] at [radius], its centre line where the walls set off by that much meet. */
        private fun rolled(was: Cylinder, walls: List<Face>, radius: Double, tolerance: Tolerance): Cylinder? {
            val centre = was.frame.origin
            val offset = walls.map { wall ->
                val out = if (wall.surface.signedDistance(centre) < 0.0) -radius else radius
                when (val on = wall.surface) {
                    is Plane -> Plane(Frame(on.frame.origin + on.frame.z * out, on.frame.x, on.frame.y))
                    is Cylinder -> if (on.radius + out > 0.0) Cylinder(on.frame, on.radius + out) else return null
                    else -> return null
                }
            }
            val square = Plane(Frame.fromZ(centre, was.frame.z))
            return meetingOf(offset + square, centre, tolerance)?.let { Cylinder(Frame(it, was.frame.x, was.frame.y), radius) }
        }
    }
}
