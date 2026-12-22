package dittocad.kernel.construct

import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

// At a split the edge runs from its retained end up to the first of two crossings, even within one file fit.
internal fun retainedCrossing(edge: Edge, corner: Vertex, pipe: Pipe, found: Vec3): Vec3? {
    val curve = edge.curve
    val t = edge.takeUnless { it.isClosed }?.passing(found, Tolerance.DEFAULT.linear) ?: return null
    val far = if (corner === edge.startVertex) edge.end else edge.start
    val side = pipe.signedDistance(curve.point(far))
    val slope = pipe.gradient(found) dot curve.derivative(t)
    if (side * slope * (far - t) >= 0.0) return null
    return edge.before(pipe, found, far, side)
}

private fun Edge.before(pipe: Pipe, found: Vec3, far: Double, side: Double): Vec3? {
    val roots = curveSurfaceContact(curve, start, end, pipe, Tolerance.DEFAULT).parameters
    if (roots.size != 2) return null
    val (first, last) = if (far == start) roots else roots.asReversed()
    if (curve.point(last).distanceTo(found) > Tolerance.DEFAULT.linear) return null
    val at = curve.point(first)
    val rise = pipe.gradient(at) dot curve.derivative(first)
    return at.takeIf { side * rise * (far - first) > 0.0 && abs(pipe.signedDistance(at)) <= Tolerance.DEFAULT.linear }
}
