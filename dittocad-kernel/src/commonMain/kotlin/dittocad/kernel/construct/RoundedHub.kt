package dittocad.kernel.construct

import dittocad.kernel.blend.sectionNear
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.wrapped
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
import kotlin.math.abs
import kotlin.math.sqrt

// A flat end passes a tapered hub and leaves a curved triangle on the round at its top.
internal class RoundedHub(private val body: Body, private val face: Face, private val neighbours: (Edge) -> List<Face> = body::facesOn) {
    private val fit = Tolerance.DEFAULT
    private fun across(edge: Edge, from: Face) = neighbours(edge).singleOrNull { it !== from }

    private fun between(left: Face, right: Face) = left.edges.singleOrNull { across(it, left) === right }

    private class Walls(val cap: Face, val side: Face, val roll: Face, val taper: Face, val tip: Face, val corner: Face)

    private fun walls(): Walls? {
        val rim = face.loops.singleOrNull()?.coedges ?: return null
        val around = rim.map { across(it.edge, face) ?: return null }
        val walls = supports(around) ?: return null
        val all = with(walls) { listOf(taper, roll, cap, tip, corner, side) }
        val order = around.dropWhile { it !== walls.taper } + around.takeWhile { it !== walls.taper }
        val triangle = walls.tip.edges.map { across(it, walls.tip) }.toSet() == setOf(face, walls.cap, walls.corner)
        val follows = order == all || order == listOf(walls.taper) + all.drop(1).asReversed()
        return walls.takeIf { triangle && follows }
    }

    private fun supports(around: List<Face>): Walls? {
        val roll = around.singleOrNull { it.surface is Torus && it.forward } ?: return null
        val corner = around.singleOrNull { it.surface is BSplineSurface } ?: return null
        val flats = besideRoll(around.filter { it.surface is Plane }, roll) ?: return null
        val cones = besideRoll(around.filter { it.surface is Cone && it.forward }, roll) ?: return null
        val (taper, tip) = cones
        return Walls(flats.first, flats.second, roll, taper, tip, corner).takeIf {
            tip.edges.size == CORNER_FACES && tip.surface == taper.surface
        }
    }

    private fun besideRoll(pair: List<Face>, roll: Face): Pair<Face, Face>? {
        val near = pair.singleOrNull { between(it, roll)?.curve is Circle } ?: return null
        return pair.singleOrNull { it !== near }?.let { near to it }
    }

    private class Cap(val toe: Vertex, val outer: Vertex, val heel: Vertex, val plane: Plane)

    private fun Walls.raised(by: Vec3): Cap? {
        val old = face.surface as? Plane ?: return null
        val top = cap.surface as Plane
        val wall = side.surface as Plane
        val ring = roll.surface as Torus
        val up = cap.normalAt(cap.edges.first().midpoint)
        val out = side.normalAt(side.edges.first().midpoint)
        val toward = face.normalAt(face.edges.first().midpoint)
        val raised = by.isFinite && (toward dot by) > fit.linear && (toward cross by).length <= fit.linear
        if (!raised || !aligned(up, out, toward)) return null
        val moved = Plane(old.frame.copy(origin = old.frame.origin + by))
        return capOf(top, wall, ring, moved, FrameAxes(up, out, toward))
    }

    private class FrameAxes(val up: Vec3, val out: Vec3, val toward: Vec3)

    private fun Walls.aligned(up: Vec3, out: Vec3, toward: Vec3): Boolean {
        val cone = taper.surface as Cone
        val ring = roll.surface as Torus
        val aligned = (ring.frame.z cross up).length <= fit.angular && abs(up dot out) <= fit.angular
        val square = abs(up dot toward) <= fit.angular && abs(toward dot out) <= fit.angular
        val coaxial = (cone.frame.z cross up).length <= fit.angular &&
            ((cone.frame.origin - ring.frame.origin) cross up).length <= fit.linear
        return aligned && square && coaxial
    }

    private fun capOf(top: Plane, wall: Plane, ring: Torus, moved: Plane, axes: FrameAxes): Cap? = with(axes) {
        val origin = ring.frame.origin
        val centre = origin + up * ring.minor
        val x = (wall.frame.origin - origin) dot out
        val y = (moved.frame.origin - origin) dot toward
        val depth = sqrt(ring.major * ring.major - y * y)
        val radial = sqrt(x * x + y * y) - ring.major
        val reached = depth.isFinite() && x > depth && x < ring.major
        val exterior = y < 0.0 && radial > fit.linear && radial < ring.minor
        if (!reached || !exterior) return null
        val at = origin + out * x + toward * y
        val toe = Vertex(centre + out * depth + toward * y)
        val heel = Vertex(at + up * sqrt(ring.minor * ring.minor - radial * radial))
        Cap(toe, Vertex(at + up * ring.minor), heel, moved).takeIf { abs(top.signedDistance(centre)) <= fit.linear }
    }

    private class Trim(val cap: Vertex, val roll: Vertex, val turn: Vertex, val taper: Vertex, val wide: ContinuedRail)

    private fun Walls.trim(): Trim? {
        val wide = (corner.surface as BSplineSurface).continuedRail(side.surface as Plane, cap.surface as Plane) ?: return null
        val rim = between(taper, roll) ?: return null
        val turn = curveSurfaceContact(rim.curve, rim.start, rim.end, wide.surface, fit).parameters.singleOrNull() ?: return null
        return crossings(wide, Vertex(rim.curve.point(turn)))
    }

    private fun Walls.crossings(wide: ContinuedRail, at: Vertex): Trim? {
        val end = wide.rail.roots(cap).singleOrNull() ?: return null
        val rail = wide.rail
        val up = cap.normalAt(at.position)
        val first = rail.roots(roll).singleOrNull { ((rail.point(it) - at.position) dot up) > fit.linear } ?: return null
        val last = rail.roots(taper).singleOrNull { ((rail.point(it) - at.position) dot up) < -fit.linear } ?: return null
        return Trim(Vertex(rail.point(end)), Vertex(rail.point(first)), at, Vertex(rail.point(last)), wide)
            .takeIf { (end - first) * (last - first) < 0.0 }
    }

    private fun BSplineCurve.roots(on: Face) = curveSurfaceContact(this, from, to, on.surface, fit).parameters

    fun moved(by: Vec3): Body? {
        val walls = walls() ?: return null
        val top = walls.raised(by) ?: return null
        val trim = outcomeOf { walls.trim() }.orNull() ?: return null
        val up = walls.cap.normalAt(top.toe.position)
        if (((top.heel.position - trim.turn.position) dot up) <= fit.linear) return null
        if (((top.outer.position - trim.cap.position) dot by) <= fit.linear * by.length) return null
        return outcomeOf { walls.joined(top, trim)?.takeIf { BodyCheck.soundSince(it, listOf(body), fit) } }.orNull()
    }

    private class Ends(val from: Vertex, val foot: Vertex, val stop: Vertex, val onCap: Vertex, val onCone: Vertex)

    private fun Walls.ends(rim: Edge, crown: Edge, curved: Edge): Ends? {
        val bottom = between(face, side) ?: return null
        val apex = between(tip, cap) ?: return null
        val from = curved.awayFrom(bottom) ?: return null
        val foot = bottom.awayFrom(curved) ?: return null
        val stop = apex.awayFrom(between(face, tip) ?: return null) ?: return null
        val onCap = crown.awayFrom(between(face, roll) ?: return null) ?: return null
        val onCone = rim.awayFrom(between(face, roll) ?: return null) ?: return null
        return Ends(from, foot, stop, onCap, onCone)
    }

    private fun Trim.continues(edge: Edge, from: Vertex): Boolean {
        val rail = wide.rail
        val to = if (from === edge.startVertex) edge.endVertex else edge.startVertex
        val vertices = listOf(from, to, taper, roll, cap)
        val parameters = vertices.map { rail.parameter(it.position) }
        val onRail = parameters.zip(vertices).all { (t, vertex) ->
            val gap = if (vertex === to) fit.over(body).linear else fit.linear
            rail.point(t).distanceTo(vertex.position) <= gap
        }
        val along = parameters.zipWithNext { a, b -> b - a }
        return onRail && (along.all { it > 0.0 } || along.all { it < 0.0 })
    }

    private fun Walls.joined(top: Cap, trim: Trim): Body? {
        val rim = between(taper, roll) ?: return null
        val crown = between(cap, roll) ?: return null
        val curved = between(corner, side) ?: return null
        val ends = ends(rim, crown, curved) ?: return null
        if (!trim.continues(curved, ends.from)) return null
        val circle = crown.arcFrom(top.toe, ends.onCap) ?: return null
        val below = rim.arcFrom(trim.turn, ends.onCone) ?: return null
        // From the cap down, the corner meets the flat, the rounded rim, the taper and the flat again.
        val newCap = intersection(trim.wide.surface, cap.surface, trim.cap, ends.stop).reversed()
        val toTop = line(trim.cap, top.outer)
        val flat = line(top.outer, top.toe)
        val land = line(top.outer, top.heel)
        val atEnd = intersection(roll.surface, top.plane, top.toe, top.heel)
        val round = intersection(roll.surface, side.surface, top.heel, trim.roll)
        val dipped = intersection(trim.wide.surface, roll.surface, trim.roll, trim.turn)
        val onTaper = intersection(trim.wide.surface, taper.surface, trim.taper, trim.turn)
        val run = intersection(taper.surface, side.surface, ends.foot, trim.taper)
        val first = segment(trim.wide.rail, trim.taper, ends.from)
        val last = segment(trim.wide.rail, trim.roll, trim.cap)
        val capFace = laid(cap, setOf(crown), listOf(newCap, toTop, flat, circle))
        val torusFace = laid(roll, setOf(crown, rim), listOf(circle.reversed(), atEnd, round, dipped, below))
        val coneFace = laid(taper, setOf(rim), listOf(below.reversed(), onTaper.reversed(), run.reversed()))
        val flatFace = laid(side, setOf(curved), listOf(run, first))
        val path = listOf(first.reversed(), onTaper, dipped.reversed(), last, newCap.reversed())
        val curvedFace = laid(corner, setOf(curved), path, trim.wide.surface)
        val name = FaceName("${side.name.value}~${face.name.value}")
        if (body.faceNamed(name) != null) return null
        val reverse = capFace.loops.any { flat.reversed() in it.coedges }
        fun loop(uses: List<Coedge>) = Loop(uses).let { if (reverse) it.reversed() else it }
        val sideLoop = loop(listOf(last.reversed(), round.reversed(), land.reversed(), toTop.reversed()))
        val island = Face(side.surface, side.forward, listOf(sideLoop), name, side.origins)
        val movedLoop = loop(listOf(flat.reversed(), land, atEnd.reversed()))
        val moved = Face(top.plane, face.forward, listOf(movedLoop), face.name, face.origins)
        return carriedBody(
            body,
            mapOf(
                face to listOf(moved),
                cap to listOf(capFace),
                taper to listOf(coneFace),
                roll to listOf(torusFace),
                corner to listOf(curvedFace),
                side to listOf(flatFace, island),
                tip to emptyList(),
            ),
            emptyList(),
        )
    }

    private fun Walls.laid(on: Face, extra: Set<Edge>, path: List<Coedge>, surface: Surface = on.surface): Face {
        val gone = setOf(face, tip)
        val edges = on.edges.filterTo(LinkedHashSet()) { it in extra || across(it, on) in gone }
        val loop = on.loops.singleOrNull { ring -> ring.coedges.any { it.edge in edges } }
        val replacement = loop?.withPath(edges, path) ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the new boundary does not join the remaining edges of ${on.name}",
            listOf(path.first().startVertex.position),
            listOf(face.name, on.name),
        )
        return Face(surface, on.forward, on.loops.map { if (it === loop) replacement else it }, on.name, on.origins)
    }

    private fun Edge.awayFrom(other: Edge) = listOf(startVertex, endVertex).singleOrNull {
        it !== other.startVertex && it !== other.endVertex
    }

    private fun Edge.arcFrom(point: Vertex, kept: Vertex): Coedge? {
        val circle = curve as Circle
        val t = wrapped(circle.parameter(point.position), start, circle.period)
        if (t <= start || t >= end) return null
        return if (kept === endVertex) {
            Coedge(Edge(circle, t, end, point, kept), true)
        } else {
            Coedge(Edge(circle, start, t, kept, point), false)
        }
    }

    private fun intersection(a: Surface, b: Surface, from: Vertex, to: Vertex): Coedge {
        val ends = listOf(from.position, to.position)
        val span = from.position.distanceTo(to.position)
        return segment(sectionNear(a, b, from.position, span, fit, ends, followed = true), from, to)
    }

    private fun line(from: Vertex, to: Vertex) = segment(Line(from.position, (to.position - from.position).normalized()), from, to)

    private fun segment(curve: Curve, from: Vertex, to: Vertex): Coedge {
        val a = curve.parameter(from.position)
        val end = curve.parameter(to.position)
        val b = curve.period?.let { wrapped(end, a - it / 2, it) } ?: end
        return if (a < b) Coedge(Edge(curve, a, b, from, to), true) else Coedge(Edge(curve, b, a, to, from), false)
    }
}
