package dittocad.kernel.construct

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs

// Changing an annular slot's end radius leaves its two concentric walls in place and exposes two radial shoulders.
internal class SlotEnd(private val body: Body, asked: Tolerance, private val adjacent: (Edge) -> List<Face> = body::facesOn) {
    private val fit by lazy { asked.over(body) }

    fun moved(face: Face, distance: Double): Body? {
        val surface = face.surface as? Cylinder ?: return null
        if (!distance.isFinite() || abs(distance) <= fit.linear) return null
        val radius = surface.radius + if (face.forward) distance else -distance
        if (radius <= fit.linear || !radius.isFinite()) return null
        return outcomeOf { End(face, surface).moved(radius) }.orNull()
    }

    private inner class End(val face: Face, val surface: Cylinder) {
        private val axis = surface.frame.z

        fun moved(radius: Double): Body? {
            val rim = face.loops.singleOrNull()?.coedges ?: return null
            val sides = rim.filter { it.edge.curve is Line }
            val caps = rim.filter { it.edge.curve is Circle }
            if (sides.size != 2 || caps.size != 2 || sides.size + caps.size != rim.size) return null
            val pair = sides.mapNotNull { side(it.edge) }
            val ends = caps.mapNotNull { cap(it.edge) }.toMap()
            return if (pair.size == 2 && ends.size == 2) join(radius, pair, ends) else null
        }

        private fun side(edge: Edge): Cylinder? {
            val wall = adjacent(edge).singleOrNull { it !== face } ?: return null
            val drum = wall.surface as? Cylinder ?: return null
            val parallel = (drum.frame.z cross axis).length <= fit.angular
            return drum.takeIf { parallel && smoothAlong(edge, face, wall, fit) }
        }

        private fun cap(edge: Edge): Pair<Edge, Face>? {
            val wall = adjacent(edge).singleOrNull { it !== face } ?: return null
            val plane = wall.surface as? Plane ?: return null
            val half = abs(edge.end - edge.start - PI) * surface.radius <= fit.linear
            return if (half && (plane.frame.z cross axis).length <= fit.angular) edge to wall else null
        }

        private fun join(radius: Double, pair: List<Cylinder>, ends: Map<Edge, Face>): Body? {
            val (small, large) = pair.sortedBy { it.radius }
            val orbit = small.frame.offAxis(surface.frame.origin)
            if (small.frame.offAxis(large.frame.origin) > fit.linear || radius >= orbit - fit.linear) return null
            val inner = orbit - small.radius
            val outer = large.radius - orbit
            if (abs(inner - surface.radius) > fit.linear || abs(outer - surface.radius) > fit.linear) return null
            val replacement = surface.copy(radius = radius)
            val walls = RadialWalls(body, face, ends, fit)
            return RadialEnds(face, replacement, ends, fit).moved(walls::join)
        }
    }
}
