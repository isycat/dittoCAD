package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

internal class BarrelRoof private constructor(val flat: Face, val cap: Face, val side: Face, val end: Face) {
    fun tool(wall: Double, fit: Tolerance): Body? {
        val ball = cap.surface as Sphere
        val base = flat.surface as Plane
        val stop = end.surface as Plane
        val centre = ball.frame.origin
        val length = if (end.forward) -stop.signedDistance(centre) else stop.signedDistance(centre)
        val height = if (flat.forward) -base.signedDistance(centre) else base.signedDistance(centre)
        if (length <= wall || height <= wall || ball.radius <= height) return null
        val way = if (end.forward) stop.frame.z else -stop.frame.z
        val frame = Frame(centre, (way cross base.frame.z).normalized(), way)
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(section(ball.radius - wall, length), frame, axis, TWO_PI, cap.name.value, fit).orNull()
    }

    private fun section(radius: Double, length: Double): Profile {
        val pole = Vec2(0.0, -radius)
        val sides = listOf(
            Segment.ArcTo(Vec2(radius, 0.0), Vec2(0.0, 0.0), true),
            Segment.LineTo(Vec2(radius, length)),
            Segment.LineTo(Vec2(0.0, length)),
            Segment.LineTo(pole),
        )
        return Profile(ProfileLoop.Path(pole, sides))
    }

    private fun aligned(ball: Sphere, fit: Tolerance): Boolean {
        val tube = side.surface as Cylinder
        val base = flat.surface as Plane
        val stop = end.surface as Plane
        val axis = tube.frame.z
        return abs(tube.radius - ball.radius) <= fit.linear && tube.frame.offAxis(ball.frame.origin) <= fit.linear &&
            (axis cross stop.frame.z).length <= fit.angular && abs(axis dot base.frame.z) <= fit.angular
    }

    companion object {
        fun at(cap: Face, fit: Tolerance, incident: (Edge) -> List<Face>): BarrelRoof? {
            val ball = cap.surface as? Sphere ?: return null
            if (!cap.forward || cap.edges.size != 2) return null
            val adjoining = cap.edges.map { edge -> incident(edge).singleOrNull { it !== cap } ?: return null }
            val flat = adjoining.singleOrNull { it.surface is Plane } ?: return null
            val side = adjoining.singleOrNull { it.surface is Cylinder && it.forward } ?: return null
            val end = side.endAt(flat, cap, incident) ?: return null
            val roof = BarrelRoof(flat, cap, side, end)
            return roof.takeIf { it.aligned(ball, fit) }
        }

        private fun Face.endAt(flat: Face, cap: Face, incident: (Edge) -> List<Face>): Face? {
            val (rails, rims) = edges.partition { it.curve is Line }
            if (rails.size != 2 || !rails.all { flat in incident(it) }) return null
            if (rims.size != 2 || !rims.all { it.curve is Circle }) return null
            val stop = rims.singleOrNull { cap !in incident(it) }
            return stop?.let(incident)?.singleOrNull { it.surface is Plane && it !== flat }
        }
    }
}
