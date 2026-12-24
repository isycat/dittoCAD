package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import kotlin.math.PI
import kotlin.math.abs

internal class CoveredWedge private constructor(
    private val face: Face,
    private val cylinder: Cylinder,
    private val wall: Double,
    private val fit: Tolerance,
) {
    companion object {
        fun of(face: Face, wall: Double, fit: Tolerance): CoveredWedge? {
            val side = face.surface as? Cylinder ?: return null
            if (!face.forward || side.radius <= wall || face.loops.size != 1) return null
            val wedge = CoveredWedge(face, side, wall, fit)
            return wedge.takeIf { it.reachesMiddle() }
        }
    }

    private val axis = cylinder.frame.z
    private val ends = face.edges.filter { it.curve is Circle }
    private val rails = face.edges.filter { it.curve is Line }

    private fun reachesMiddle(): Boolean {
        if (ends.size != 2 || rails.size != 2 || face.edges.size != ends.size + rails.size) return false
        val straight = rails.all { ((it.curve as Line).direction cross axis).length <= fit.angular }
        return straight && ends.all { arc ->
            val circle = arc.curve as Circle
            val onAxis = cylinder.frame.offAxis(circle.frame.origin) <= fit.linear && (circle.frame.z cross axis).length <= fit.angular
            val reach = arc.midpoint.distanceTo(arc.startVertex.position)
            onAxis && abs(arc.end - arc.start) <= PI && reach + fit.linear < wall
        }
    }

    fun filled(core: Body, around: (Face) -> Set<Face> = core::facesBeside): Body? {
        val rim = core.facesMeeting(face.bounds, fit.linear).singleOrNull(::sameRim) ?: return null
        val adjacent = around(rim)
        val patch = adjacent + rim
        val flats = adjacent.all { it.surface is Plane && it.loops.size == 1 }
        if (!flats || adjacent.size != rim.edges.size || patch.size == core.faces.size) return null
        val caps = adjacent.filter { it.edges.any { edge -> edge.curve is Circle } }
        val sides = adjacent - caps.toSet()
        val straight = sides.all { it.edges.size == rim.edges.size && it.edges.all { edge -> edge.curve is Line } }
        val covered = straight && caps.size == ends.size && caps.all(::covered)
        val detached = adjacent.all { patch.containsAll(around(it)) }
        return if (covered && detached) carriedBody(core, patch.associateWith { emptyList() }, emptyList()) else null
    }

    private fun sameRim(rim: Face): Boolean {
        val tube = rim.surface as? Cylinder ?: return false
        if (!rim.forward || rim.loops.size != 1 || rim.edges.size != face.edges.size) return false
        val coaxial = cylinder.frame.offAxis(tube.frame.origin) <= fit.linear && (axis cross tube.frame.z).length <= fit.angular
        val sides = rim.edges.filter { it.curve is Line }
        val upright = sides.size == rails.size && sides.all { ((it.curve as Line).direction cross axis).length <= fit.angular }
        return coaxial && abs(tube.radius - cylinder.radius) <= fit.linear && upright
    }

    // Each half of a circular wedge lies in the convex hull of its half arc and the opposite corner.
    private fun covered(cap: Face): Boolean {
        val arc = cap.edges.singleOrNull { it.curve is Circle } ?: return false
        val legs = cap.edges.filter { it.curve is Line }
        if (legs.size != 2 || legs.size + 1 != cap.edges.size) return false
        val vertices = listOf(arc.startVertex, arc.endVertex)
        val corner = legs.flatMap { listOf(it.startVertex, it.endVertex) }.firstOrNull { it !in vertices } ?: return false
        val middle = ((arc.midpoint - ends.first().midpoint) cross axis).length <= fit.linear
        val aligned = ((cap.surface as Plane).frame.z cross axis).length <= fit.angular
        return middle && aligned && rails.all { rail ->
            val height = arc.midpoint dot axis
            val a = rail.startVertex.position dot axis
            val b = rail.endVertex.position dot axis
            val within = height in (minOf(a, b) - fit.linear)..(maxOf(a, b) + fit.linear)
            val close = ((corner.position - rail.midpoint) cross axis).length + fit.linear < wall
            within && close && vertices.any { ((it.position - rail.midpoint) cross axis).length <= fit.linear }
        }
    }
}
