package dittocad.kernel.construct

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs

internal fun ShiftMove.roundJoint(edge: Edge, faces: Pair<Face, Face>, ends: Pair<Vec3, Vec3>, fit: Tolerance): Circle? {
    val old = edge.curve as? Circle ?: return null
    if (edge.isClosed || faces.first.name !in resized || faces.second.name !in resized) return null
    val pair = surfaceOf(faces.first) to surfaceOf(faces.second)
    return commonSection(old, pair, ends, fit).takeIf { forwardOf(faces.first) == forwardOf(faces.second) }
}

internal fun commonSection(old: Circle, surfaces: Pair<Surface, Surface>, ends: Pair<Vec3, Vec3>, fit: Tolerance): Circle? {
    val (a, b) = surfaces
    val pipe = (a as? Pipe) ?: (b as? Pipe) ?: return null
    val cylinder = (b as? Cylinder) ?: (a as? Cylinder) ?: return null
    return pipe.ringAt(old, cylinder, ends, fit)
}

private fun Pipe.ringAt(old: Circle, cylinder: Cylinder, ends: Pair<Vec3, Vec3>, tolerance: Tolerance): Circle? {
    val ellipse = spine as? Ellipse ?: return null
    val linear = minOf(tolerance.linear, Tolerance.DEFAULT.linear)
    val angular = minOf(tolerance.angular, Tolerance.DEFAULT.angular)
    val axis = cylinder.frame.z
    if (varies || radius != cylinder.radius || !ellipse.regularAt(radius)) return null
    val at = ellipse.parameter(ends.first)
    val centre = ellipse.point(at)
    val direction = ellipse.derivative(at).normalized()
    val spread = (axis cross direction).length
    val offset = ((centre - cylinder.frame.origin) cross axis).length
    val aligned = (old.frame.z cross axis).length <= angular && spread <= angular
    val normal = if ((direction dot old.frame.z) < 0.0) -direction else direction
    val ring = Circle(Frame.fromZ(centre, normal), radius)
    // Projecting the ring to the plane square to the axis moves each radius by at most radius times the sine.
    return ring.takeIf {
        aligned && offset + spread * radius <= linear && ends.toList().all { point ->
            ring.point(ring.parameter(point)).distanceTo(point) <= linear
        }
    }
}

// Inside the ellipse's smallest radius of curvature the foot on its spine is unique.
private fun Ellipse.regularAt(radius: Double): Boolean {
    val short = minOf(abs(major), abs(minor))
    val long = maxOf(abs(major), abs(minor))
    return radius > 0.0 && radius + Tolerance.DEFAULT.linear < short * (short / long)
}
