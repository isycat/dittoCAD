package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.chainedLoops
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs

internal class FluteBevel(private val body: Body, asked: Tolerance, private val adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val fit = asked.over(body)

    fun cut(edge: Edge, by: Double, name: String) = cut(edge, Section.Flat(by), name)

    fun cut(edge: Edge, section: Section, name: String): Body? {
        val owners = adjacent(edge)
        val wall = owners.singleOrNull { it.surface is Cylinder && !it.forward } ?: return null
        val top = owners.singleOrNull { it.surface is Cone && it.forward } ?: return null
        val label = owners.map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        return outcomeOf { cut(edge, wall, top, section, label) }.orNull()
    }

    private fun cut(edge: Edge, wall: Face, top: Face, section: Section, name: String): Body? {
        val cone = top.surface as Cone
        val bore = wall.surface as Cylinder
        val span = cone.frame.offAxis(bore.frame.origin)
        val parallel = (cone.frame.z cross bore.frame.z).length <= fit.angular
        val coaxial = span <= fit.linear
        val fluted = parallel && !coaxial && abs(cone.slope) > fit.angular
        if (!fluted || section.size <= bore.radius * 2) return null
        val accuracy = if (section is Section.Round) minOf(fit.linear, Tolerance.DEFAULT.linear) else fit.linear
        val contacts = FluteContacts(cone, bore, section, accuracy)
        val edgeOnCap = top.loops.singleOrNull { it.coedges.size == 1 }?.coedges?.single()?.edge
        val inner = edgeOnCap?.curve as? Circle ?: return null
        val centred = cone.frame.offAxis(inner.frame.origin) <= fit.linear
        val simple = top.loops.size == 2 && contacts.regular && centred
        return if (simple) Cut(top, contacts, edgeOnCap).join(edge, name) else null
    }

    private class Rail(val old: Edge, val raised: Edge, val tip: Vertex)

    private inner class Cut(val top: Face, val contacts: FluteContacts, val edgeOnCap: Edge) {
        private val inner = edgeOnCap.curve as Circle
        private val walls = mutableMapOf<Face, List<Face>>()
        private val removed = mutableSetOf<Edge>()
        private val band = mutableListOf<Edge>()
        private val ends = mutableListOf<FluteContacts.End>()
        private val rails = mutableMapOf<Vertex, Rail>()

        fun join(edge: Edge, name: String): Body? {
            val queue = ArrayDeque<Edge>()
            queue.addLast(edge)
            while (queue.isNotEmpty()) {
                val rim = queue.removeFirst()
                if (removed.add(rim) && !trim(rim, queue)) return null
            }
            return if (ends.size == 2) closed(name) else null
        }

        private fun closed(name: String): Body? {
            val (a, b) = ends.sortedBy { it.station }
            val label = FaceName(name)
            val ordered = b.station > a.station && a.station >= -PI / 2 && b.station <= PI / 2
            if (!ordered || body.facesCalled(label).isNotEmpty()) return null
            val lip = contacts.lip(a, b, inner, fit.linear) ?: return null
            val cap = if (lip.size == 1) update(top, removed, listOf(a.kept, b.kept) + lip) else capped(a, b, lip)
            return cap?.let { assemble(it, label, lip) }
        }

        private fun assemble(cap: Face, label: FaceName, lip: List<Edge>): Body? {
            walls[top] = listOf(cap)
            val sheet = contacts.surface()
            val out = sheet is Pipe || (sheet.normal(Vec2(0.0, 0.5)) dot contacts.radial) > 0.0
            val loop = closedLoop(band + lip, sheet, out)
            val face = Face(sheet, out, listOf(loop), label)
            val made = carriedBody(body, walls, listOf(face))
            return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        }

        private fun capped(a: FluteContacts.End, b: FluteContacts.End, lip: List<Edge>): Face? {
            val cap = adjacent(edgeOnCap).singleOrNull { it !== top && it.surface is Plane } ?: return null
            val cross = lip[1]
            val far = inner.frame.origin - contacts.radial * inner.radius
            val circle = along(inner, cross.startVertex, cross.endVertex, far)
            val outside = along(inner, cross.startVertex, cross.endVertex, inner.frame.origin + contacts.radial * inner.radius)
            val cut = cross.bounds.union(outside.bounds)
            if (cap.edgeTree.overlapping(cut, fit.linear).any { cap.edges[it] !== edgeOnCap }) return null
            val outer = cap.loops.single { it.coedges.singleOrNull()?.edge === edgeOnCap }
            val newLoop = closedLoop(listOf(circle, cross), cap.surface, cap.forward)
            walls[cap] = listOf(cap.withLoops(cap.loops.map { if (it === outer) newLoop else it }))
            val keep = top.loops.flatMap { it.coedges }.filterNot { it.edge === edgeOnCap || it.edge in removed }
            val loops = chainedLoops(keep, listOf(a.kept, b.kept, lip.first(), lip.last(), circle)) ?: return null
            return top.withLoops(loops)
        }

        private fun rail(v: Vertex): Rail? {
            val post = body.edgesEnding(v).singleOrNull { it.curve is Line } ?: return null
            val line = post.curve as Line
            val end = if (post.startVertex === v) post.endVertex else post.startVertex
            val offset = abs(contacts.cone.frame.offAxis(v.position) - contacts.radius)
            val along = (line.direction cross contacts.axis).length <= fit.angular
            if (!along || offset > fit.linear || contacts.depth(end.position) <= contacts.furthest + fit.linear) return null
            val tip = Vertex(contacts.lift(v.position))
            val a = if (post.startVertex === v) tip else end
            val b = if (post.endVertex === v) tip else end
            val moved = Edge(line, line.parameter(a.position), line.parameter(b.position), a, b)
            return Rail(post, moved, tip)
        }

        private inner class Panel(private val rim: Edge, private val queue: ArrayDeque<Edge>, private val surface: Cylinder) {
            val gone = mutableSetOf(rim)
            val added = mutableListOf<Edge>()

            fun trace(): Edge? {
                val a = tip(rim.startVertex, rim.endVertex) ?: return null
                val b = tip(rim.endVertex, rim.startVertex) ?: return null
                return contacts.trace(surface, a, b)
            }

            private fun tip(v: Vertex, from: Vertex): Vertex? {
                if (contacts.outside(v.position) <= 0) return beside(v)
                val end = contacts.end(rim, from, surface) ?: return null
                ends += end
                added += end.kept
                return end.tip
            }

            private fun beside(v: Vertex): Vertex? {
                val side = rails.getOrPut(v) { rail(v) ?: return null }
                val next = body.edgesEnding(v).singleOrNull { it !== rim && it !== side.old } ?: return null
                if (top !in adjacent(next)) return null
                queue.addLast(next)
                gone += side.old
                added += side.raised
                return side.tip
            }
        }

        private fun trim(rim: Edge, queue: ArrayDeque<Edge>): Boolean {
            val face = adjacent(rim).singleOrNull { it !== top } ?: return false
            val surface = face.surface as? Cylinder ?: return false
            val reaches = contacts.outside(rim.startVertex.position) < 0 || contacts.outside(rim.endVertex.position) < 0
            if (!reaches || face in walls || !parallelTo(face, surface)) return false
            val panel = Panel(rim, queue, surface)
            return panel.trace()?.let { changed(face, panel, it) } ?: false
        }

        private fun changed(face: Face, panel: Panel, trace: Edge): Boolean {
            val wall = update(face, panel.gone, panel.added + trace) ?: return false
            band += trace
            walls[face] = listOf(wall)
            return true
        }

        private fun parallelTo(face: Face, surface: Cylinder): Boolean {
            val regular = face.loops.size == 1 && face.edges.count { it.curve is Line } == 2
            val parallel = (surface.frame.z cross contacts.axis).length <= fit.angular
            val offset = contacts.cone.frame.offAxis(surface.frame.origin)
            val inset = if (face.forward) offset + abs(surface.radius - contacts.radius) else abs(offset - contacts.radius)
            return regular && parallel && inset <= fit.linear
        }

        private fun update(face: Face, gone: Set<Edge>, plus: List<Edge>): Face? {
            val old = face.loops.singleOrNull { loop -> loop.coedges.any { it.edge in gone } } ?: return null
            val keep = old.coedges.filterNot { it.edge in gone }
            val loop = chainedLoops(keep, plus)?.singleOrNull() ?: return null
            return face.withLoops(face.loops.map { if (it === old) loop else it })
        }
    }
}
