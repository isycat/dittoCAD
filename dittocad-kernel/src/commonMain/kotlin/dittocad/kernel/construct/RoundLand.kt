package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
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

// A cylindrical strip between notches ends at the intersection of its flanks or at their two roots.
internal class RoundLand(private val body: Body, asked: Tolerance, private val found: (Edge) -> List<Face> = body::facesOn) {
    private val tolerance = asked.over(body)
    private val borders = RoundBorders(tolerance)

    /** The faces on each edge looked up so far: the slot and the strip ask about the same edges. */
    private val known = LinkedHashMap<Edge, List<Face>>()

    private fun neighbours(edge: Edge): List<Face> = known.getOrPut(edge) { found(edge) }

    fun moved(name: FaceName, distance: Double): Body? {
        val land = body.faceCalled(name) ?: return null
        val cylinder = land.surface as? Cylinder ?: return null
        val uses = land.loops.singleOrNull()?.coedges ?: return null
        if (!land.forward || !distance.isFinite() || abs(distance) <= tolerance.linear) return null
        val radius = cylinder.radius + distance
        if (radius <= tolerance.linear) return null
        val slot = outcomeOf { ShaftSlot(body, land, tolerance, ::neighbours).moved(distance) }.orNull()
        return slot ?: outcomeOf { Strip(land, cylinder, uses, radius).made() }.orNull()
            ?.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun across(face: Face, edge: Edge) = neighbours(edge).singleOrNull { it !== face }

    private fun line(a: Vertex, b: Vertex): Coedge? {
        val delta = b.position - a.position
        if (delta.length <= tolerance.linear) return null
        return Coedge(Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b), true)
    }

    private inner class Strip(val land: Face, val cylinder: Cylinder, val uses: List<Coedge>, val radius: Double) {
        val frame = cylinder.frame
        val axis = frame.z
        val grows = radius > cylinder.radius

        fun made(): Body? {
            val ends = uses.filter { it.edge.curve is Circle }
            val sides = uses.filter { it.edge.curve is Line }
            if (ends.size != 2 || sides.size != 2 || ends.size + sides.size != uses.size) return null
            return wall(sides.first())?.let { first ->
                wall(sides.last())?.let { second -> joined(first, second, ends) }
            }
        }

        private fun joined(first: Wall, second: Wall, ends: List<Coedge>): Body? {
            if (first.face === second.face || first.rest === second.rest) return null
            val common = if (grows) ridge(first, second) ?: return null else null
            val walls = listOf(first, second)
            val caps = ends.mapIndexed { i, edge -> end(i, edge, walls, common) ?: return null }
            return assembled(first, second, caps)
        }

        private fun assembled(first: Wall, second: Wall, caps: List<Cover>): Body? {
            val joins = caps.flatMap { it.links }.associateBy { it.startVertex }
            if (joins.size != uses.size) return null
            return first.splice(joins, null)?.let { a ->
                second.splice(joins, a.seam.edge.takeIf { grows })?.let { b -> patched(first, second, caps, a, b) }
            }
        }

        private fun patched(first: Wall, second: Wall, caps: List<Cover>, a: Splice, b: Splice): Body? {
            val fresh = if (grows) {
                emptyList()
            } else {
                val replacement = mapOf(first.rail.edge to a.seam.reversed(), second.rail.edge to b.seam.reversed()) +
                    caps.associate { it.arc.edge to (it.fresh ?: return null) }
                val loop = Loop(uses.map { replacement.getValue(it.edge) })
                listOf(Face(Cylinder(frame, radius), true, listOf(loop), land.name, land.origins))
            }
            val changes = mapOf(land to fresh) + a.changes + b.changes
            return carriedBody(body, changes, caps.map { it.cover })
        }

        private fun radial(p: Vec3): Vec3 {
            val d = p - frame.origin
            return d - axis * (d dot axis)
        }

        private fun ridge(a: Wall, b: Wall): Vec3? {
            val u = a.normal
            val v = b.normal
            val den = (u cross v).let { it dot it }
            if (den <= tolerance.angular * tolerance.angular) return null
            val h = radial(a.rail.edge.midpoint) dot u
            val k = radial(b.rail.edge.midpoint) dot v
            val cos = u dot v
            val x = (h - k * cos) / den
            val y = (k - h * cos) / den
            if (x <= 0.0 || y <= 0.0) return null
            val p = u * x + v * y
            return p.takeIf { it.length > cylinder.radius && it.length <= radius }
        }

        private fun wall(side: Coedge): Wall? {
            if (!parallel(side)) return null
            val face = upright(land, side.edge) ?: return null
            val wire = face.loops.singleOrNull()?.coedges ?: return null
            val rail = side.reversed()
            if (rail !in wire) return null
            return wire.singleOrNull { it != rail && parallel(it) }?.let { root -> rooted(face, rail, root) }
        }

        private fun upright(from: Face, edge: Edge) = across(from, edge)?.takeIf {
            it.surface is Plane && abs(it.normalAt(edge.midpoint) dot axis) <= tolerance.angular
        }

        private fun rooted(face: Face, rail: Coedge, root: Coedge): Wall? {
            val rest = upright(face, root.edge) ?: return null
            val p = radial(root.edge.midpoint)
            return Wall(face, rail, root, rest, p).takeIf {
                p.length < cylinder.radius && (grows || abs(p.length - radius) <= tolerance.linear)
            }
        }

        private fun parallel(coedge: Coedge): Boolean {
            val path = coedge.edge.curve as? Line ?: return false
            return (path.direction cross axis).length <= tolerance.angular
        }

        private fun end(index: Int, arc: Coedge, walls: List<Wall>, crest: Vec3?): Cover? {
            val circle = arc.edge.curve as Circle
            if (!onShoulder(arc.edge, circle)) return null
            val center = circle.frame.origin
            val top = crest?.let { Vertex(center + it) }

            fun link(v: Vertex): Coedge? {
                val wall = walls.singleOrNull { it.rail.startVertex === v || it.rail.endVertex === v } ?: return null
                return line(v, top ?: Vertex(center + wall.p))
            }

            return link(arc.startVertex)?.let { a -> link(arc.endVertex)?.let { b -> cover(index, arc, circle, a, b) } }
        }

        private fun onShoulder(edge: Edge, circle: Circle): Boolean {
            val shoulder = across(land, edge) ?: return false
            return frame.offAxis(circle.frame.origin) <= tolerance.linear && (circle.frame.z cross axis).length <= tolerance.angular &&
                abs(circle.radius - cylinder.radius) <= tolerance.linear && smoothAlong(edge, land, shoulder, tolerance)
        }

        private fun cover(index: Int, arc: Coedge, circle: Circle, a: Coedge, b: Coedge): Cover? {
            val center = circle.frame.origin
            val fresh = if (grows) null else borders.between(Circle(circle.frame, radius), a.endVertex, b.endVertex) ?: return null
            val loop = Loop(listOfNotNull(arc, b, fresh?.reversed(), a.reversed()))
            val normal = (arc.endVertex.position - arc.startVertex.position) cross (b.endVertex.position - b.startVertex.position)
            val plane = Plane(Frame.fromZ(center, axis))
            val cover = Face(plane, (normal dot axis) > 0.0, listOf(loop), FaceName("${land.name.value}~step$index"))
            return Cover(arc, fresh, listOf(a, b), cover)
        }

        private inner class Wall(val face: Face, val rail: Coedge, val root: Coedge, val rest: Face, val p: Vec3) {
            val normal = face.normalAt(rail.edge.midpoint)

            fun splice(joins: Map<Vertex, Coedge>, previous: Edge?): Splice? {
                val from = joins[rail.startVertex] ?: return null
                val to = joins[rail.endVertex] ?: return null
                val seam = if (previous == null) line(from.endVertex, to.endVertex) else Coedge(previous, false)
                if (seam == null || seam.startVertex !== from.endVertex || seam.endVertex !== to.endVertex) return null
                return rebuild(from, to, seam)
            }

            private fun rebuild(from: Coedge, to: Coedge, seam: Coedge): Splice? {
                val wire = face.loops.single().coedges
                val i = wire.indexOf(rail)
                val run = wire.drop(i + 1) + wire.take(i)
                if (grows) {
                    val onward = from.endVertex.position - from.startVertex.position
                    if ((onward dot (rail.edge.midpoint - root.edge.midpoint)) <= 0.0) return null
                    val loop = Loop(listOf(from, seam, to.reversed()) + run)
                    val fresh = Face(face.surface, face.forward, listOf(loop), face.name, face.origins)
                    return Splice(seam, mapOf(face to listOf(fresh)))
                }
                return divided(from, to, seam, run)
            }

            private fun divided(from: Coedge, to: Coedge, seam: Coedge, run: List<Coedge>): Splice? {
                // The old flank survives on either side of the strip. Its root now joins the other flank to the cylinder.
                val j = run.indexOf(root)
                if (j <= 0 || j >= run.lastIndex) return null
                if (listOf(from, to).any { root.edge.distanceTo(it.endVertex.position) > tolerance.linear }) return null
                return pieces(from, to, seam, run, j)
            }

            private fun pieces(from: Coedge, to: Coedge, seam: Coedge, run: List<Coedge>, j: Int): Splice? {
                val short = line(from.endVertex, root.endVertex) ?: return null
                val other = line(root.startVertex, to.endVertex) ?: return null
                val pieces = listOf(
                    Loop(listOf(from, short) + run.drop(j + 1)),
                    Loop(run.take(j) + listOf(other, to.reversed())),
                ).mapIndexed { index, loop ->
                    Face(face.surface, face.forward, listOf(loop), FaceName("${face.name.value}#$index"), face.origins)
                }
                val opposite = root.reversed()
                val divided = listOf(short.reversed(), seam, other.reversed())
                val loops = rest.loops.map { loop ->
                    Loop(loop.coedges.flatMap { if (it == opposite) divided else listOf(it) })
                }
                val next = Face(rest.surface, rest.forward, loops, rest.name, rest.origins)
                return Splice(seam, mapOf(face to pieces, rest to listOf(next)))
            }
        }
    }

    private class Cover(val arc: Coedge, val fresh: Coedge?, val links: List<Coedge>, val cover: Face)
    private class Splice(val seam: Coedge, val changes: Map<Face, List<Face>>)
}
