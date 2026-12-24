package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal class CylinderSteps(
    private val open: Set<FaceName>,
    private val thickness: Double,
    private val fit: Tolerance,
    private val incident: (Edge) -> List<Face>,
) {
    fun tool(face: Face, name: String): Body? {
        if (face.name in open || face.surface !is Plane || face.loops.size != 1) return null
        val edge = face.edges.singleOrNull { it.curve !is Line } ?: return null
        if (edge.curve !is BSplineCurve && edge.curve !is Ellipse) return null
        val side = incident(edge).singleOrNull { it !== face && it.forward && it.name !in open } ?: return null
        val cylinder = side.surface as? Cylinder ?: return null
        val frame = section(face, edge, cylinder) ?: return null
        return clip(frame, cylinder, name)
    }

    private class Strip(val frame: Frame, val width: Double, val length: Double)

    private fun section(face: Face, seam: Edge, cylinder: Cylinder): Strip? {
        val lines = face.edges.filter { it !== seam }
        val end = lines.singleOrNull { !it.touches(seam) } ?: return null
        val sides = lines.filter { it !== end }
        val delta = end.endVertex.position - end.startVertex.position
        val normal = face.normalAt(seam.midpoint)
        val u = delta.normalized() cross normal
        val across = if (((seam.midpoint - end.midpoint) dot u) > 0.0) u else -u
        val aligned = sides.all { ((it.curve as Line).direction.normalized() cross across).length <= fit.angular }
        if (sides.size != 2 || !aligned || !inside(face, seam, cylinder)) return null
        val along = normal cross across
        val origin = end.midpoint - along * (delta.length / 2.0)
        val frame = Frame(origin, across, along)
        return width(frame, delta.length, cylinder)?.let { Strip(frame, it, delta.length) }
    }

    private fun inside(face: Face, edge: Edge, cylinder: Cylinder): Boolean {
        val use = face.loops.single().coedges.single { it.edge === edge }
        val way = edge.curve.derivative((edge.start + edge.end) / 2.0)
        val at = edge.midpoint
        val normal = cylinder.normal(cylinder.parameters(at))
        val inside = face.normalAt(at) cross (if (use.forward) way else -way)
        return (inside dot normal) > fit.angular * way.length
    }

    private fun Edge.touches(edge: Edge): Boolean = listOf(startVertex, endVertex).any { it === edge.startVertex || it === edge.endVertex }

    private fun width(frame: Frame, length: Double, cylinder: Cylinder): Double? {
        val axis = cylinder.frame.z
        val inner = cylinder.radius - thickness
        val projected = frame.x - axis * (frame.x dot axis)
        if (inner <= fit.linear || abs(frame.y dot axis) > fit.angular || projected.length <= fit.angular) return null
        val radial = -projected.normalized()
        val p = frame.origin - cylinder.frame.origin
        val a = p dot frame.y
        val b = a + length
        val far = max(abs(a), abs(b))
        val near = if (a * b <= 0.0) 0.0 else min(abs(a), abs(b))
        val run = p dot radial
        val drift = thickness * abs(frame.z dot radial) + fit.linear
        if (far >= inner || drift >= sqrt(inner * inner - far * far)) return null
        // The far end of the tool stays inside the inner cylinder for the whole width of the ledge.
        return (run / projected.length).takeIf { run - drift > sqrt(inner * inner - near * near) }
    }

    private fun clip(strip: Strip, cylinder: Cylinder, name: String): Body? {
        val w = strip.width
        val h = strip.length
        val path = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(w, 0.0), Vec2(w, h), Vec2(0.0, h)))
        val base = strip.frame.copy(origin = strip.frame.origin - strip.frame.z * thickness)
        val tool = Solids.extrude(path, base, thickness, name, fit).orNull() ?: return null
        val axis = cylinder.frame.z
        val centre = (tool.bounds.center - cylinder.frame.origin) dot axis
        val half = (tool.bounds.size dot Vec3(abs(axis.x), abs(axis.y), abs(axis.z))) / 2.0 + thickness
        val frame = cylinder.frame.copy(origin = cylinder.frame.origin + axis * (centre - half))
        val hole = Solids.extrude(Profile.circle(cylinder.radius - thickness), frame, 2 * half, "$name.core", fit).orNull() ?: return null
        return cutCavity(tool, hole, fit)
    }
}
