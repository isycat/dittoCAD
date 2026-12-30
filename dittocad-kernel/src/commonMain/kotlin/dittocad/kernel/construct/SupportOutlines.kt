package dittocad.kernel.construct

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.check.area
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.about
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import kotlin.math.atan2

internal class SupportOutlines private constructor(
    val regions: Map<Face, List<Region>>,
    val crossings: Map<Edge, List<Crossing>>,
    val rims: Map<Face, Map<Edge, Edge>>,
) {
    class Region(val face: Face, val area: Double, val inside: Vec3, val inWall: Boolean)
    class Crossing(val patch: Face, val wall: Face, val parent: Edge)

    companion object {
        fun of(patch: Face, walls: List<Face>, tolerance: Tolerance) = of(patch, walls, emptyMap(), tolerance)

        fun of(patch: Face, walls: List<Face>, continued: Map<Face, Face>, tolerance: Tolerance): Outcome<SupportOutlines> = outcomeOf {
            val sides = walls.distinct()
            val faces = sides + patch
            about(faces.map { it.name }, { patch.bounds.center }) {
                val contacts = Contacts(patch, sides, continued, tolerance)
                val pieces = contacts.pieces()
                val crossings = pieces.flatMap { (parent, parts) ->
                    parts.map { it to contacts.around(parent, it) }
                }.toMap()
                val rims = faces.associateWith { face -> contacts.parents(face, pieces) }
                val links = contacts.extensions(crossings)
                val regions = faces.associateWith { face -> contacts.regions(face, pieces, links[face].orEmpty()) }
                SupportOutlines(regions, crossings, rims)
            }
        }
    }

    private class Contacts(private val patch: Face, walls: List<Face>, continued: Map<Face, Face>, private val tolerance: Tolerance) {
        private val grown = walls.mapNotNull { face -> continued[face]?.takeUnless { it === face }?.let { face to it } }.toMap()
        private val sides = grown.keys.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        private val shared = sides.filterValues { it.size == 2 }.keys.groupBy { sides.getValue(it).toSet() }
        private val sheets = walls + grown.values
        private val cuts = Arrangement(Body(listOf(patch)), Body(sheets), tolerance)
        private val boundaries = (sheets + patch).associateWith { face ->
            face.loops.flatMap { loop -> loop.coedges.flatMap { use -> cuts.piecesOf(use).map { it to use.edge } } }
        }
        private val owners = walls.flatMap { face ->
            val sheet = grown[face] ?: face
            val rim = boundaries.getValue(sheet).map { it.first.edge }
            (cuts.crossings(sheet) + rim).map { it to face }
        }.groupBy({ it.first }, { it.second })
        private val patchCrossings = cuts.crossings(patch)
        private val patchCrossingSet = patchCrossings.toSet()
        private val landings = patchCrossings.filter { it in owners }
        private val curves = (landings + boundaries.getValue(patch).map { it.first.edge }.filter { it in owners }).distinct()
        private val old = grown.keys.flatMap { face -> boundaries.getValue(face).map { it.first.edge } }.distinct()
        private val onPatch = old.filter { it in patchCrossingSet }.groupBy { setOf(it.startVertex, it.endVertex) }

        private fun wallsOn(edge: Edge): List<Face> = owners[edge] ?: open(edge.midpoint)

        fun around(parent: Edge, edge: Edge): List<Crossing> {
            val point = edge.midpoint
            val tangent = edge.curve.derivative((edge.start + edge.end) / 2).normalized()
            val normal = patch.normalAt(point)
            val across = tangent cross normal
            return wallsOn(parent).sortedBy { wall ->
                val side = wall.normalAt(point)
                atan2(side dot across, side dot normal)
            }.map { Crossing(patch, it, if (edge.curve === parent.curve) parent else edge) }
        }

        private fun open(at: Vec3): Nothing = fail(FailureKind.OPEN_BOUNDARY, "a split face's boundary does not close", listOf(at))

        fun pieces(): Map<Edge, List<Edge>> {
            val stops = curves.associateWith { edge ->
                mutableListOf(Stop(edge.start, Junction(edge.startVertex, true)), Stop(edge.end, Junction(edge.endVertex, true)))
            }
            if (grown.isNotEmpty()) insertRims(stops)
            val tree = BoxTree(curves.map { it.bounds })
            curves.forEachIndexed { index, edge ->
                tree.overlapping(edge.bounds, tolerance.linear).filter { it > index }.forEach { other ->
                    val next = curves[other]
                    if (next.curve is Line) meet(next, edge, stops) else meet(edge, next, stops)
                }
            }
            val ordered = ordered(stops).mapValues { (edge, sorted) ->
                sorted.zipWithNext().forEach { (a, b) ->
                    val speed = edge.curve.derivative(a.at).length
                    if ((b.at - a.at) * speed <= tolerance.linear && a.junction.at.distanceTo(b.junction.at) <= tolerance.linear) {
                        if (!a.junction.join(b.junction)) open(a.junction.at)
                    }
                }
                sorted
            }
            return ordered.mapValues { (edge, points) -> split(edge, points) }
        }

        // A seam can pin a contact only if neither parent passes another stop on the way.
        private fun ordered(stops: Map<Edge, List<Stop>>): Map<Edge, List<Stop>> {
            val sorted = stops.mapValues { (_, points) -> points.sortedBy { it.at } }
            if (shared.isEmpty() || sorted.values.none { points -> points.any { it.pinned != null } }) return sorted
            val blocked = mutableSetOf<Junction>()
            for (points in sorted.values) {
                for (i in 1 until points.size) {
                    val a = points[i - 1]
                    val b = points[i]
                    if ((a.pinned != null || b.pinned != null) && !apart(a, b)) {
                        blocked += a.junction
                        blocked += b.junction
                    }
                }
            }
            return sorted.mapValues { (_, points) ->
                points.map { if (it.junction in blocked) it else it.pinned ?: it }
            }
        }

        private fun apart(a: Stop, b: Stop): Boolean = listOfNotNull(a, a.pinned).all { left ->
            listOfNotNull(b, b.pinned).all { right ->
                left.at < right.at && left.junction.at.distanceTo(right.junction.at) > tolerance.linear
            }
        }

        private fun insertRims(stops: Map<Edge, MutableList<Stop>>) {
            val corners = old.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
            val tree = BoxTree(corners.map { Aabb(it.position, it.position) })
            for (edge in curves) {
                for (index in tree.overlapping(edge.bounds, tolerance.linear)) {
                    val vertex = corners[index]
                    val t = edge.parameterOf(vertex.position)
                    if (edge.curve.point(t).distanceTo(vertex.position) <= tolerance.linear) {
                        stops.getValue(edge) += Stop(t, Junction(vertex, true))
                    }
                }
            }
        }

        private fun support(wall: Face) = if (wall.surface is BSplineSurface) grown[wall]?.surface ?: wall.surface else wall.surface

        // A meeting creates one junction on two parent intervals before any region is traced.
        private fun meet(a: Edge, b: Edge, stops: Map<Edge, MutableList<Stop>>) {
            val wall = wallsOn(b).firstOrNull { it !in wallsOn(a) } ?: return
            val contact = curveSurfaceContact(a.curve, a.start, a.end, support(wall), tolerance)
            if (contact.liesOnSurface) return meetOnSurface(a, b, stops)
            record(a, b, contact.parameters, stops)
        }

        private fun record(a: Edge, b: Edge, parameters: List<Double>, stops: Map<Edge, MutableList<Stop>>) {
            if (parameters.isEmpty()) return
            val hits = parameters.mapNotNull { at ->
                val point = a.curve.point(at)
                val other = b.parameterOf(point)
                WallContact(point, at, other).takeIf { b.curve.point(other).distanceTo(point) <= tolerance.linear }
            }
            val seam = if (hits.size == 1) seamOf(a, b) else null
            for (hit in hits) {
                val junction = Junction(Vertex(hit.point), false)
                val pinned = seam?.let { hit.onSeam(a, b, it, patch.surface, tolerance) }?.let {
                    val pin = Junction(Vertex(it.point), false)
                    Stop(it.first, pin) to Stop(it.second, pin)
                }
                stops.getValue(a) += Stop(hit.first, junction, pinned?.first)
                stops.getValue(b) += Stop(hit.second, junction, pinned?.second)
            }
        }

        private fun seamOf(a: Edge, b: Edge): Line? {
            if (shared.isEmpty() || a.curve !is IntersectionCurve || b.curve !is IntersectionCurve) return null
            return shared[(wallsOn(a) + wallsOn(b)).toSet()]?.singleOrNull()?.curve as? Line
        }

        // A cut lying on the other's wall meets it where the other crosses its own wall; two lying on each other's walls
        // run along one curve and meet end to end, where neither runs over the other: there each landing is cut twice.
        private fun meetOnSurface(a: Edge, b: Edge, stops: Map<Edge, MutableList<Stop>>) {
            val wall = wallsOn(a).firstOrNull { it !in wallsOn(b) }
            val contact = wall?.let { curveSurfaceContact(b.curve, b.start, b.end, support(it), tolerance) }
            if (contact != null && !contact.liesOnSurface) return record(b, a, contact.parameters, stops)
            (overlapAt(a, b) ?: overlapAt(b, a))?.let(::open)
        }

        // Where [a]'s middle or an end of it lies on [b] short of b's ends.
        private fun overlapAt(a: Edge, b: Edge): Vec3? {
            val ends = listOf(b.start, b.end).map(b.curve::point)
            return listOf(a.curve.point(a.start), a.curve.point(a.end), a.midpoint).firstOrNull { point ->
                val t = b.parameterOf(point)
                val on = b.curve.point(t).distanceTo(point) <= tolerance.linear
                t > b.start && t < b.end && on && ends.all { it.distanceTo(point) > tolerance.linear }
            }
        }

        // A cut ends at a file's vertex as far off it as the file's own edges there miss it, as the cuts allowed.
        private fun heldAt(vertex: Vertex): Double = maxOf(tolerance.linear, cuts.loosened[vertex] ?: 0.0)

        private fun split(edge: Edge, points: List<Stop>): List<Edge> {
            val ordered = points.filterIndexed { index, stop ->
                index == 0 || stop.junction.root !== points[index - 1].junction.root
            }
            if (ordered.size <= 2) return listOf(edge)
            return ordered.zipWithNext { a, b ->
                val start = a.junction.root.vertex
                val end = b.junction.root.vertex
                if (edge.curve.point(a.at).distanceTo(start.position) > heldAt(start)) open(start.position)
                if (edge.curve.point(b.at).distanceTo(end.position) > heldAt(end)) open(end.position)
                val rim = onPatch[setOf(start, end)].orEmpty()
                if (rim.isEmpty()) {
                    Edge(edge.curve, a.at, b.at, start, end)
                } else {
                    rim.singleOrNull { it.curve is Line && edge.curve is Line } ?: open(start.position)
                }
            }
        }

        fun extensions(crossings: Map<Edge, List<Crossing>>): Map<Face, List<Edge>> {
            if (grown.isEmpty()) return emptyMap()
            val incident = crossings.flatMap { (edge, sources) ->
                listOf(edge.startVertex, edge.endVertex).flatMap { vertex -> sources.map { vertex to it.wall } }
            }.groupBy({ it.first }, { it.second })
            val hits = incident.flatMap { (vertex, walls) ->
                shared[walls.toSet()].orEmpty().map { it to vertex }
            }.groupBy({ it.first }, { it.second })
            return hits.flatMap { (edge, vertices) ->
                val faces = sides.getValue(edge)
                spans(edge, vertices, faces).flatMap { span -> faces.map { it to span } }
            }.groupBy({ it.first }, { it.second })
        }

        // A shared line can meet the patch more than once beyond the same end.
        private fun spans(edge: Edge, vertices: List<Vertex>, faces: List<Face>): List<Edge> {
            val line = edge.curve as? Line ?: return emptyList()
            val stops = vertices.mapNotNull { vertex ->
                val t = line.parameter(vertex.position)
                (t to vertex).takeIf { line.point(t).distanceTo(vertex.position) <= tolerance.linear }
            }.sortedBy { it.first }
            val lower = stops.takeWhile { it.first < edge.start - tolerance.linear } + (edge.start to edge.startVertex)
            val upper = listOf(edge.end to edge.endVertex) + stops.takeLastWhile { it.first > edge.end + tolerance.linear }
            val span = { a: Pair<Double, Vertex>, b: Pair<Double, Vertex> ->
                if (b.first - a.first <= tolerance.linear) open(a.second.position)
                Edge(line, a.first, b.first, a.second, b.second)
            }
            val onBoth = { part: Edge ->
                faces.all { curveSurfaceContact(line, part.start, part.end, support(it), tolerance).liesOnSurface }
            }
            return lower.zipWithNext(span).takeLastWhile(onBoth) + upper.zipWithNext(span).takeWhile(onBoth)
        }

        fun parents(face: Face, pieces: Map<Edge, List<Edge>>): Map<Edge, Edge> = buildMap {
            for ((use, parent) in boundaries.getValue(face)) {
                for (edge in pieces[use.edge] ?: listOf(use.edge)) {
                    if (put(edge, parent)?.let { it !== parent } == true) open(edge.midpoint)
                }
            }
        }

        fun regions(face: Face, pieces: Map<Edge, List<Edge>>, links: List<Edge>): List<Region> {
            val sheet = grown[face] ?: face
            val rim = boundaries.getValue(sheet).flatMap { (use, _) ->
                val split = pieces[use.edge] ?: return@flatMap listOf(use)
                (if (use.forward) split else split.asReversed()).map { Coedge(it, use.forward) }
            }
            val real = if (sheet === face) emptyList() else boundaries.getValue(face).map { it.first }
            val landing = if (face === patch) landings else cuts.crossings(sheet)
            val interior = (landing.flatMap { pieces[it] ?: open(it.midpoint) } + real.map { it.edge } + links).distinct()
            val loops = RegionTracer(support(face), face.forward, tolerance).trace(rim, interior, sheet.loops)
            checkUses(face, loops, interior)
            val inside = if (real.isEmpty()) null else Membership(loops, real).inside()
            return loops.mapIndexed { index, outline -> region(face, outline, inside == null || index in inside) }
        }

        private fun checkUses(face: Face, loops: List<List<Loop>>, interior: List<Edge>) {
            val uses = loops.flatten().flatMap { it.coedges }.groupBy { it.edge }
            for (edge in interior) {
                val pair = uses[edge].orEmpty()
                if (face === patch && grown.isNotEmpty() && pair.isEmpty()) continue
                if (pair.size != 2 || pair.first().forward == pair.last().forward) open(edge.midpoint)
            }
        }

        private fun region(face: Face, outline: List<Loop>, inWall: Boolean): Region {
            val made = if (outline == face.loops) face else Face(support(face), face.forward, outline, face.name, face.origins)
            val inside = made.interiorPoints().firstOrNull { made.locate(it, tolerance) == Containment.INSIDE }
                ?: open(made.bounds.center)
            val area = made.area()
            if (!area.isFinite() || area <= 0.0) open(inside)
            return Region(made, area, inside, inWall)
        }

        private inner class Membership(loops: List<List<Loop>>, private val rim: List<Coedge>) {
            private val cells = loops.map { outline -> outline.flatMap { it.coedges } }
            private val cellOf = cells.flatMapIndexed { index, cell -> cell.map { it to index } }.toMap()
            private val marked = mutableMapOf<Int, Boolean>()
            private val pending = ArrayDeque<Int>()

            private fun mark(use: Coedge, inside: Boolean) {
                val cell = cellOf[use] ?: open(use.edge.midpoint)
                val previous = marked.put(cell, inside)
                if (previous == null) pending.addLast(cell)
                if (previous != null && previous != inside) open(use.edge.midpoint)
            }

            // Only a piece of the original rim separates the old wall from its continuation.
            fun inside(): Set<Int> {
                val boundary = rim.mapTo(mutableSetOf()) { it.edge }
                for (use in rim) {
                    mark(use, true)
                    mark(use.reversed(), false)
                }
                while (pending.isNotEmpty()) {
                    val index = pending.removeFirst()
                    for (use in cells[index]) {
                        val opposite = use.reversed()
                        if (use.edge !in boundary && opposite in cellOf) mark(opposite, marked.getValue(index))
                    }
                }
                if (marked.size != cells.size) open(rim.first().edge.midpoint)
                return marked.filterValues { it }.keys
            }
        }
    }

    private class Stop(val at: Double, val junction: Junction, val pinned: Stop? = null)

    private class Junction(val vertex: Vertex, private val existing: Boolean) {
        private var parent: Junction? = null
        private var size = 1
        val root: Junction get() = parent?.root ?: this
        val at: Vec3 get() = vertex.position

        fun join(other: Junction): Boolean {
            val a = root
            val b = other.root
            if (a === b) return true
            if (a.existing && b.existing && a.vertex !== b.vertex) return false
            val (keep, child) = if (b.existing || (!a.existing && b.size > a.size)) b to a else a to b
            child.parent = keep
            keep.size += child.size
            return true
        }
    }
}
