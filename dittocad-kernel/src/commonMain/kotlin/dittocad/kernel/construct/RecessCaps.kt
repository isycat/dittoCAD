package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.edgesMeeting
import kotlin.math.abs

internal class RecessCaps(private val original: Body, private val wall: Double, private val fit: Tolerance) {
    fun trim(cavity: Body, caps: List<Face>): Body = caps.fold(cavity) { core, source ->
        val cap = inside(core, source)
        cap?.let { JoinedRecesses(original, wall, fit).repair(core, it) } ?: core
    }

    private fun supported(edge: Edge) = edge.curve is Line || edge.curve is BSplineCurve

    private fun inside(core: Body, source: Face): Face? = source.loops.firstNotNullOfOrNull { loop ->
        val edge = loop.coedges.firstOrNull()?.edge?.takeIf(::supported)
        edge?.let { innerPlane(core, source, it) }
    }

    private fun innerPlane(core: Body, source: Face, edge: Edge): Face? {
        val normal = source.normalAtMiddleOf(edge)
        val p = edge.midpoint - normal * wall
        return core.edgesMeeting(Aabb(p, p), fit.linear).firstNotNullOfOrNull { rim ->
            if (rim.distanceTo(p) > fit.linear) return@firstNotNullOfOrNull null
            core.facesOn(rim).singleOrNull { face ->
                val plane = face.surface as? Plane
                val flat = plane != null && face.loops.size > 1 && abs(plane.signedDistance(p)) <= fit.linear
                flat && face.normalAt(p).distanceTo(normal) <= fit.angular
            }
        }
    }
}
