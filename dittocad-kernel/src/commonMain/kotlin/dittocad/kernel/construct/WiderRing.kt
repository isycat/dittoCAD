package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

internal class WiderRing(
    private val body: Body,
    private val face: Face,
    private val fit: Tolerance,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val old = face.surface as Torus
    private val frame = old.frame
    private val at = Vec2(old.major, 0.0)

    private fun section(edge: Edge): Vec2? {
        val c = edge.curve as? Circle ?: return null
        if (!edge.isClosed || frame.offAxis(c.frame.origin) > fit.linear || (frame.z cross c.frame.z).length > fit.angular) return null
        return Vec2(c.radius, (c.frame.origin - frame.origin) dot frame.z)
    }

    private fun vector(edge: Edge): Vec2? {
        val p = section(edge) ?: return null
        val d = p - at
        if (abs(d.length - old.minor) > fit.linear || d.length <= fit.linear) return null
        return d * (1.0 / d.length)
    }

    fun grown(radius: Double): Body? {
        if (face.edges.size != 2 || face.loops.size != 2) return null
        if (!radius.isFinite() || radius <= old.minor + fit.linear) return null
        return rolled(radius)
    }

    private fun rolled(radius: Double): Body? {
        val sides = face.edges.mapNotNull(::vector)
        if (sides.size != face.edges.size) return null
        val sum = sides.first() + sides.last()
        if (sum.length <= fit.angular) return null
        return offset(radius, sides, sum)
    }

    private fun offset(radius: Double, sides: List<Vec2>, sum: Vec2): Body? {
        // Both support offsets advance by the same amount along their own normal.
        val centre = at + sum * (2 * (old.minor - radius) / (sum dot sum))
        // A spindle is regular on this arc only if the trimmed profile stays off the axis.
        val reachesInside = -sum.x >= (sum dot sum) / 2
        if (centre.x <= fit.linear || (reachesInside && centre.x <= radius + fit.linear)) return null
        val arc = Arc(centre, radius, sum * (1.0 / sum.length))
        val ends = face.edges.mapIndexed { i, edge -> arc.walk(edge, sides[i]) ?: return null }
        return arc.assembled(ends)
    }

    private class End(val edge: Edge, val wall: Face, val point: Vec2, val gone: Set<Face>)

    private class Span(val wall: Face, val other: Edge, val start: Vec2, val end: Vec2)

    private fun span(previous: Face, edge: Edge): Span? {
        val wall = neighbours(edge).singleOrNull { it !== previous } ?: return null
        if (wall === face || wall.loops.size != 2) return null
        val other = wall.edges.singleOrNull { it !== edge } ?: return null
        val start = section(edge) ?: return null
        val end = section(other) ?: return null
        return Span(wall, other, start, end).takeIf { (end - start).length > fit.linear }
    }

    private inner class Arc(val centre: Vec2, val radius: Double, val mid: Vec2) {
        private fun line(a: Vec2, b: Vec2): List<Vec2> {
            val v = b - a
            val foot = a + v * (((centre - a) dot v) / (v dot v))
            val d = foot - centre
            val h2 = radius * radius - (d dot d)
            if (h2 <= 0.0) return emptyList()
            val step = v * (sqrt(h2) / v.length)
            return listOf(foot + step, foot - step).filter { ((it - a) dot v) > 0 && ((b - it) dot v) > 0 }
        }

        private fun turn(a: Vec2, b: Vec2, t: Torus): List<Vec2>? {
            if (frame.offAxis(t.frame.origin) > fit.linear || (frame.z cross t.frame.z).length > fit.angular) return null
            val other = Vec2(t.major, (t.frame.origin - frame.origin) dot frame.z)
            val u = a - other
            val v = b - other
            val dir = other - centre
            val length = dir.length
            if (length <= fit.linear || (u + v).length <= fit.linear) return null
            val along = (radius * radius - t.minor * t.minor + length * length) / (2 * length)
            val reach = radius * radius - along * along
            if (reach <= 0.0) return emptyList()
            val foot = centre + dir * (along / length)
            val h = Vec2(-dir.y, dir.x) * (sqrt(reach) / length)
            return listOf(foot + h, foot - h).filter { ((it - other) dot (u + v)) > (u dot (u + v)) }
        }

        private fun meetings(span: Span): List<Vec2>? = with(span) {
            when (val surface = wall.surface) {
                is Plane, is Cylinder, is Cone -> line(start, end)
                is Torus -> {
                    val limits = wall.edges.map { surface.parameters(it.midpoint).y }
                    if (abs(limits.first() - limits.last()) >= PI) null else turn(start, end, surface)
                }
                else -> null
            }
        }

        private fun crossed(span: Span, side: Vec2): List<Vec2>? {
            val choices = meetings(span) ?: return null
            val onArc = choices.filter { (mid dot (it - centre)) >= (mid dot side) * radius }
            return onArc.takeIf { points -> points.all { (mid cross (it - centre)) * (mid cross side) > 0 } }
        }

        fun walk(first: Edge, side: Vec2): End? {
            val initial = span(face, first) ?: return null
            val kind = initial.wall.surface
            if (kind !is Plane && kind !is Cylinder && kind !is Cone) return null
            val direct = centre + side * radius
            val v = initial.end - initial.start
            if (abs(v dot side) > fit.linear || ((direct - initial.start) dot v) <= 0) return null
            return if (((initial.end - direct) dot v) > 0) {
                End(first, initial.wall, direct, emptySet())
            } else {
                beyond(initial, side)
            }
        }

        private fun beyond(initial: Span, side: Vec2): End? {
            val gone = mutableSetOf<Face>()
            var current = initial
            while (gone.add(current.wall)) {
                val edge = current.other
                val next = span(current.wall, edge) ?: break
                val hits = crossed(next, side) ?: break
                if (hits.isNotEmpty()) return hits.singleOrNull()?.let { End(edge, next.wall, it, gone) }
                current = next
            }
            return null
        }

        private fun replace(end: End): Pair<Face, Loop> {
            val rim = end.edge
            val c = rim.curve as Circle
            val origin = frame.origin + frame.z * end.point.y
            val moved = c.copy(frame = c.frame.copy(origin = origin), radius = end.point.x)
            val v = Vertex(moved.point(rim.start))
            val replacement = Edge(moved, rim.start, rim.end, v, v)
            val was = end.wall.loops.single { it.coedges.singleOrNull()?.edge === rim }
            val use = Coedge(replacement, was.coedges.single().forward)
            val loops = end.wall.loops.map { if (it === was) Loop(listOf(use)) else it }
            return end.wall.withLoops(loops) to Loop(listOf(use.reversed()))
        }

        fun assembled(ends: List<End>): Body? {
            val gone = ends.flatMap { it.gone }.toSet()
            if (gone.isEmpty() || ends.first().wall === ends.last().wall) return null
            if (gone.size != ends.sumOf { it.gone.size } || ends.any { it.wall in gone || it.point.x <= fit.linear }) return null
            val made = ends.map(::replace)
            val torus = Torus(frame.copy(origin = frame.origin + frame.z * centre.y), centre.x, radius, atan2(mid.y, mid.x) - PI)
            val ring = Face(torus, face.forward, made.map { it.second }, face.name, face.origins)
            val walls = ends.zip(made).associate { it.first.wall to listOf(it.second.first) }
            val changes = gone.associateWith { emptyList<Face>() } + walls + (face to listOf(ring))
            return carriedBody(body, changes, emptyList()).takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        }
    }
}
