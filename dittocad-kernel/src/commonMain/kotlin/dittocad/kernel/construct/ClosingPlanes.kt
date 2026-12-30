package dittocad.kernel.construct

import dittocad.kernel.boolean.RegionTracer
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import kotlin.math.abs

internal class ClosingPlanes(private val body: Body, asked: Tolerance, private val neighbours: (Edge) -> List<Face> = body::facesOn) {
    private val tolerance = asked.over(body)

    fun moved(name: FaceName, distance: Double): Body? {
        val face = body.faceCalled(name)?.takeIf { polygon(it) } ?: return null
        val reach = Reach(face, distance)
        val sides = face.edges.flatMap(neighbours).distinct().filterNot { it === face }
        val ends = sides.filter { polygon(it) && reach.covers(it) }
        if (ends.isEmpty()) return null
        return outcomeOf { closed(ends + face, sides - ends.toSet(), reach) }.orNull()
    }

    private fun polygon(face: Face): Boolean =
        face.surface is Plane && face.loops.size == 1 && face.edges.isNotEmpty() && face.edges.all { it.curve is Line }

    private fun closed(removed: List<Face>, beside: List<Face>, reach: Reach): Body? {
        val gone = removed.flatMapTo(mutableSetOf()) { it.edges }
        val walls = gone.flatMap(neighbours).distinct() - removed.toSet()
        val pair = supports(walls, beside, gone) ?: return null
        val edge = pair.first.joining(pair.second, reach) ?: return null
        val height = reach.height(edge.startVertex)
        return if (removed.all { reach.covers(it, height) }) joined(removed + walls, pair, edge) else null
    }

    private fun joined(replaced: List<Face>, pair: Pair<Support, Support>, edge: Edge): Body? {
        val first = pair.first.joined(Coedge(edge, true)) ?: return null
        val second = pair.second.joined(Coedge(edge, false)) ?: return null
        val changes = replaced.associateWith { emptyList<Face>() } + first + second
        val made = carriedBody(body, changes, emptyList())
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
    }

    private fun supports(walls: List<Face>, beside: List<Face>, gone: Set<Edge>): Pair<Support, Support>? {
        if (beside.isEmpty() || walls.any { it.surface !is Plane }) return null
        val one = beside.first()
        val (left, right) = walls.partition { samePlane(one, it) }
        val adjacent = beside.toSet()
        val other = right.firstOrNull { it in adjacent } ?: return null
        val cross = normal(one) cross normal(other)
        return if (cross.length > tolerance.angular && right.all { samePlane(other, it) }) {
            Support(one, left, gone) to Support(other, right, gone)
        } else {
            null
        }
    }

    private fun normal(face: Face) = face.normalAt(face.edges.first().midpoint)

    private fun samePlane(a: Face, b: Face): Boolean {
        val na = normal(a)
        val nb = normal(b)
        val parallel = (na cross nb).length <= tolerance.angular && (na dot nb) > 0.0
        return parallel && abs(a.surface.signedDistance(b.edges.first().midpoint)) <= tolerance.linear
    }

    private inner class Reach(face: Face, distance: Double) {
        private val from = face.edges.first().midpoint
        private val direction = if (distance > 0.0) normal(face) else -normal(face)
        private val length = abs(distance)

        fun height(vertex: Vertex): Double = (vertex.position - from) dot direction

        fun covers(wall: Face, limit: Double = length): Boolean = wall.loops.single().coedges.all {
            height(it.startVertex) in -tolerance.linear..(limit + tolerance.linear)
        }
    }

    private inner class Support(private val main: Face, private val faces: List<Face>, gone: Set<Edge>) {
        private val rim = faces.flatMap { it.loops }.flatMap { it.coedges }.filterNot { it.edge in gone }
        private val starts = rim.mapTo(mutableSetOf()) { it.startVertex }
        private val ends = rim.mapTo(mutableSetOf()) { it.endVertex }
        private val from = (ends - starts).singleOrNull()
        private val to = (starts - ends).singleOrNull()

        // Each surviving plane needs the same missing edge, used in opposite directions.
        fun joining(other: Support, reach: Reach): Edge? {
            val a = from ?: return null
            val b = to ?: return null
            val delta = b.position - a.position
            val opposite = other.from === b && other.to === a
            val level = reach.height(a) > tolerance.linear && abs(reach.height(a) - reach.height(b)) <= tolerance.linear
            return if (opposite && level && delta.length > tolerance.linear) {
                Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
            } else {
                null
            }
        }

        fun joined(link: Coedge): Pair<Face, List<Face>>? {
            val tracer = RegionTracer(main.surface, main.forward, tolerance)
            val loops = tracer.trace(rim + link, emptyList()).singleOrNull() ?: return null
            val origins = faces.flatMapTo(mutableSetOf()) { it.origins + it.name }
            return main to listOf(Face(main.surface, main.forward, loops, main.name, origins))
        }
    }
}
