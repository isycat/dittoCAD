package dittocad.kernel.construct

import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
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

internal class SteppedPlane(private val body: Body, private val face: Face, asked: Tolerance) {
    private val tolerance = asked.over(body)
    private val normal = face.normalAt(face.edges.first().midpoint)

    fun moved(by: Vec3): Body? {
        val uses = face.loops.singleOrNull()?.coedges ?: return null
        val distance = normal dot by
        if ((by - normal * distance).length > tolerance.linear || abs(distance) <= tolerance.linear) return null
        val sides = sides(uses, distance) ?: return null
        val strips = if (sides.all { it.flat }) flat(sides, distance) else curved(sides, distance)
        return strips?.let { joined(it, normal * distance) }
    }

    private fun sides(uses: List<Coedge>, distance: Double): List<Side>? {
        val sides = uses.map { use ->
            val other = body.facesOn(use.edge).singleOrNull { it !== face } ?: return null
            Side(use, other.takeUnless { smoothAlong(use.edge, face, other, tolerance) })
        }
        val kept = if (distance > 0.0 && sides.all { it.flat }) acrossGaps(sides) else sides
        return kept.takeIf { list -> list.any { it.wall == null } }
    }

    private fun acrossGaps(sides: List<Side>): List<Side> {
        val corners = sides.indices.filter { i ->
            (sides[i].along - sides[(i + sides.lastIndex) % sides.size].along).length > tolerance.angular
        }
        if (corners.size == sides.size || corners.isEmpty()) return sides
        val continued = buildMap {
            (corners + (corners.first() + sides.size)).zipWithNext { start, end ->
                val first = sides[start]
                val last = sides[(end - 1) % sides.size]
                val plane = first.wall?.surface as? Plane ?: return@zipWithNext
                if (last.wall == null || (first.out - last.out).length > tolerance.angular) return@zipWithNext
                val middle = (start + 1 until end - 1).map { it % sides.size }
                if (middle.any { abs(plane.signedDistance(sides[it].use.endVertex.position)) > tolerance.linear }) return@zipWithNext
                middle.filter { sides[it].wall == null || (sides[it].out - first.out).length > tolerance.angular }
                    .forEach { put(it, first.out) }
            }
        }
        return sides.mapIndexed { i, side -> continued[i]?.let { Side(side.use, null, it) } ?: side }
    }

    private fun joined(strips: List<Strip>, by: Vec3): Body? {
        val rim = Loop(strips.map { it.top })
        val cap = Face(face.surface.transformed(Transform.translation(by)), face.forward, listOf(rim), face.name, face.origins)
        val shortened = shortened(strips)
        val changed = strips.filter { it.side.wall != null }.groupBy { checkNotNull(it.side.wall) }.mapValues { (wall, parts) ->
            val edges = parts.associateBy { it.side.use.edge }
            val loops = wall.loops.map { loop ->
                val path = loop.coedges.flatMap { edges[it.edge]?.back ?: listOf(it) }
                val boundary = path.flatMap { use ->
                    val replacement = shortened[use.edge] ?: return@flatMap listOf(use)
                    if (use.forward) replacement else replacement.map(Coedge::reversed)
                }
                Loop(boundary)
            }
            wall.withLoops(loops)
        }
        val added = strips.mapIndexedNotNull { index, strip -> strip.step(face.name, index) }
        if (strips.any { it.side.continued != null }) {
            val merged = Simplifier(tolerance).run(listOf(cap) + changed.values + added)
            val removed = (changed.keys + face).associateWith { emptyList<Face>() }
            val result = carriedBody(body, removed, merged)
            return result.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
        }
        return CrossingWalls(body, face, tolerance).join(listOf(cap), added, changed, (normal dot by) > 0.0)
    }

    private fun shortened(strips: List<Strip>): Map<Edge, List<Coedge>> {
        val walls = strips.mapNotNull { it.side.wall }.distinct()
        val shared = walls.flatMap { it.edges }.groupingBy { it }.eachCount().filterValues { it == 2 }.keys
        val at = shared.flatMap { listOf(it.startVertex to it, it.endVertex to it) }.groupBy({ it.first }, { it.second })
        return buildMap {
            strips.forEachIndexed { index, strip ->
                val previous = strips[(index + strips.lastIndex) % strips.size]
                val corner = strip.side.use.startVertex
                val edge = at[corner]?.singleOrNull() ?: return@forEachIndexed
                val beside = body.facesOn(edge)
                if (previous.side.wall !in beside || strip.side.wall !in beside) return@forEachIndexed
                val rail = strip.back.last().edge
                if (edge.curve is Line && rail.curve is Line) {
                    val moved = continued(edge, corner, strip.top.startVertex) ?: return@forEachIndexed
                    put(edge, listOf(Coedge(moved, true)))
                    put(rail, emptyList())
                }
            }
        }
    }

    private fun continued(edge: Edge, old: Vertex, tip: Vertex): Edge? {
        val a = if (edge.startVertex === old) tip else edge.startVertex
        val b = if (edge.endVertex === old) tip else edge.endVertex
        val along = edge.endVertex.position - edge.startVertex.position
        return if ((b.position - a.position) dot along > 0.0) line(a, b) else null
    }

    private fun flat(sides: List<Side>, distance: Double): List<Strip>? {
        val rails = sides.indices.map { index ->
            val side = sides[index]
            val previous = sides[(index + sides.lastIndex) % sides.size]
            val corner = side.use.startVertex
            val along = previous.out cross side.out
            val rise = normal dot along
            val delta = when {
                abs(rise) > tolerance.angular -> along * (distance / rise)
                (side.out - previous.out).length <= tolerance.angular && (side.continued != null || previous.continued != null) -> {
                    val across = normal - side.out * (normal dot side.out)
                    across * (distance / (normal dot across))
                }
                previous.wall == null && side.wall == null -> normal * distance
                else -> return null
            }
            Coedge(line(corner, Vertex(corner.position + delta)), true)
        }
        return sides.mapIndexed { i, side ->
            val start = rails[i]
            val end = rails[(i + 1) % rails.size]
            if ((end.endVertex.position - start.endVertex.position) dot side.along <= tolerance.linear) return null
            val top = Coedge(line(start.endVertex, end.endVertex), true)
            val surface = Plane(Frame.fromZ(side.use.startVertex.position, side.out.normalized()))
            Strip(side, start, end, top, surface, distance > 0.0)
        }
    }

    private fun curved(sides: List<Side>, distance: Double): List<Strip>? {
        val prism = Prisms.of(face, distance, face.name.value, tolerance).orNull() ?: return null
        val onto = sides.mapIndexedNotNull { i, side ->
            val wall = side.wall ?: return@mapIndexedNotNull null
            val panel = prism.faceCalled(panelName(i)) ?: return null
            val held = (wall.normalAtMiddleOf(side.use.edge) dot panel.normalAtMiddleOf(side.use.edge)) > 0.0
            panel.name to (wall.surface to (wall.forward == held))
        }.toMap()
        val laid = if (onto.isEmpty()) {
            prism
        } else {
            outcomeOf { Resurfacing(prism, OntoWalls(onto, tolerance), tolerance).result() }.orNull() ?: return null
        }
        return stripsOn(laid, sides, distance > 0.0)
    }

    private fun panelName(index: Int) = FaceName("${face.name.value}.${ExtrusionRoles.side(0, index)}")

    private fun stripsOn(laid: Body, sides: List<Side>, out: Boolean): List<Strip>? {
        val panels = sides.indices.mapNotNull { laid.faceCalled(panelName(it)) }
        val role = if (out) ExtrusionRoles.TOP else ExtrusionRoles.BOTTOM
        val cap = laid.faceCalled(FaceName("${face.name.value}.$role"))?.takeIf { panels.size == sides.size }
        val tops = cap?.let { tops(laid, panels, it, out) } ?: return null
        val rails = rails(laid, panels, tops, sides) ?: return null
        return sides.mapIndexed { i, side ->
            val panel = panels[i]
            val top = tops[i]
            val next = rails[(i + 1) % sides.size]
            Strip(side, rails[i], next, top, panel.surface, panel.forward == out)
        }
    }

    private fun tops(laid: Body, panels: List<Face>, cap: Face, out: Boolean): List<Coedge>? {
        return panels.map { panel ->
            val rim = panel.loops.singleOrNull()?.coedges ?: return null
            val use = rim.singleOrNull { cap in laid.facesOn(it.edge) } ?: return null
            if (out) use.reversed() else use
        }.takeIf { rim -> rim.indices.all { i -> rim[i].endVertex === rim[(i + 1) % rim.size].startVertex } }
    }

    private fun rails(laid: Body, panels: List<Face>, tops: List<Coedge>, sides: List<Side>): List<Coedge>? {
        return tops.mapIndexed { i, top ->
            val start = sides[i].use.startVertex
            val panel = panels[i]
            val previous = panels[(i + panels.lastIndex) % panels.size]
            val rail = panel.edges.singleOrNull {
                previous in laid.facesOn(it) && (it.startVertex === top.startVertex || it.endVertex === top.startVertex)
            } ?: return null
            ascending(rail, top.startVertex, start) ?: return null
        }
    }

    private fun ascending(edge: Edge, tip: Vertex, start: Vertex): Coedge? {
        val up = Coedge(edge, edge.endVertex === tip)
        if (up.startVertex.position.distanceTo(start.position) > tolerance.linear) return null
        val ends = if (up.forward) start to tip else tip to start
        return Coedge(Edge(edge.curve, edge.start, edge.end, ends.first, ends.second), up.forward)
    }

    private inner class Side(val use: Coedge, val wall: Face?, val continued: Vec3? = null) {
        val flat get() = use.edge.curve is Line && (wall == null || wall.surface is Plane)
        val along get() = (use.endVertex.position - use.startVertex.position).normalized()
        val out get() = continued ?: wall?.normalAtMiddleOf(use.edge) ?: (along cross normal)
    }

    private class Strip(val side: Side, start: Coedge, end: Coedge, val top: Coedge, val surface: Surface, val forward: Boolean) {
        val back = listOf(end, top.reversed(), start.reversed())

        fun step(name: FaceName, index: Int): Face? {
            if (side.wall != null) return null
            return Face(surface, forward, listOf(Loop(listOf(side.use) + back)), FaceName("${name.value}~step$index"))
        }
    }

    private fun line(a: Vertex, b: Vertex): Edge {
        val delta = b.position - a.position
        return Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
    }
}
