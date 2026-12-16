package dittocad.kernel.construct

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.check.area
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.about
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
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
        private val landings = cuts.crossings(patch).filter { it in owners }
        private val curves = (landings + boundaries.getValue(patch).map { it.first.edge }.filter { it in owners }).distinct()
        private val old = grown.keys.flatMap { face -> boundaries.getValue(face).map { it.first.edge } }.distinct()
        private val onPatch = old.filter { it in cuts.crossings(patch) }.groupBy { setOf(it.startVertex, it.endVertex) }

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
            val ordered = stops.mapValues { (edge, points) ->
                val sorted = points.sortedBy { it.at }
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

        // A meeting creates one junction on two parent intervals before any region is traced.
        private fun meet(a: Edge, b: Edge, stops: Map<Edge, MutableList<Stop>>) {
            val wall = wallsOn(b).firstOrNull { it !in wallsOn(a) } ?: return
            val contact = curveSurfaceContact(a.curve, a.start, a.end, wall.surface, tolerance)
            if (contact.liesOnSurface) return meetOnSurface(a, b, stops)
            for (at in contact.parameters) {
                val point = a.curve.point(at)
                val other = b.parameterOf(point)
                if (b.curve.point(other).distanceTo(point) > tolerance.linear) continue
                val junction = Junction(Vertex(point), false)
                stops.getValue(a) += Stop(at, junction)
                stops.getValue(b) += Stop(other, junction)
            }
        }

        // A cut lying on the other's wall meets it where the other crosses its own wall; two lying on each other's walls
        // run along one curve and meet end to end, where neither runs over the other: there each landing is cut twice.
        private fun meetOnSurface(a: Edge, b: Edge, stops: Map<Edge, MutableList<Stop>>) {
            val wall = wallsOn(a).firstOrNull { it !in wallsOn(b) }
            val contact = wall?.let { curveSurfaceContact(b.curve, b.start, b.end, it.surface, tolerance) }
            if (contact != null && !contact.liesOnSurface) {
                for (at in contact.parameters) {
                    val point = b.curve.point(at)
                    val other = a.parameterOf(point)
                    if (a.curve.point(other).distanceTo(point) > tolerance.linear) continue
                    val junction = Junction(Vertex(point), false)
                    stops.getValue(b) += Stop(at, junction)
                    stops.getValue(a) += Stop(other, junction)
                }
                return
            }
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
            val sides = grown.keys.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
            val shared = sides.filterValues { it.size == 2 }.keys.groupBy { sides.getValue(it).toSet() }
            val incident = crossings.flatMap { (edge, sources) ->
                listOf(edge.startVertex, edge.endVertex).flatMap { vertex -> sources.map { vertex to it.wall } }
            }.groupBy({ it.first }, { it.second })
            return incident.flatMap { (vertex, walls) ->
                shared[walls.toSet()].orEmpty().flatMap { edge ->
                    val faces = sides.getValue(edge)
                    extension(edge, vertex, faces)?.let { added -> faces.map { it to added } }.orEmpty()
                }
            }.groupBy({ it.first }, { it.second })
        }

        private fun extension(edge: Edge, vertex: Vertex, faces: List<Face>): Edge? {
            val line = edge.curve as? Line ?: return null
            val t = line.parameter(vertex.position)
            if (line.point(t).distanceTo(vertex.position) > tolerance.linear) return null
            val link = when {
                t > edge.end + tolerance.linear -> Edge(line, edge.end, t, edge.endVertex, vertex)
                t < edge.start - tolerance.linear -> Edge(line, t, edge.start, vertex, edge.startVertex)
                else -> null
            }
            return link?.takeIf {
                faces.all { face -> curveSurfaceContact(line, it.start, it.end, face.surface, tolerance).liesOnSurface }
            }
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
            val loops = RegionTracer(face.surface, face.forward, tolerance).trace(rim, interior, sheet.loops)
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
            val made = if (outline == face.loops) face else Face(face.surface, face.forward, outline, face.name, face.origins)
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

    private class Stop(val at: Double, val junction: Junction)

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
