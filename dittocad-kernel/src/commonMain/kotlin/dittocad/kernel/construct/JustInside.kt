package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.beyond
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT

/**
 * The middle of [edge], one of this face's edges, or for a file's B-spline a point of it just inside the face there: past
 * its border such a surface runs on straight, and an edge along the border lies as often a hair past it as within it, so
 * the bend read on the edge itself may be the run-on's and not the face's.
 */
internal fun Face.justInside(edge: Edge, tolerance: Tolerance): Vec3 {
    val at = edge.midpoint
    val spline = surface as? BSplineSurface ?: return at
    val way = edge.curve.derivative((edge.start + edge.end) / 2.0)
    val left = (normalAt(at) cross way).takeIf { it.length > 0.0 }?.normalized() ?: return at
    val uses = loops.flatMap { it.coedges }.filter { it.edge === edge }.map { it.forward }.distinct()
    // The face's own side first; a seam has the face on both, and the other serves where the border bars the first.
    val sides = uses.map { forward -> if (forward) left else left * -1.0 }.let { own -> own + own.map { it * -1.0 } }
    val step = spline.beyond(at) * 2.0 + LOOSEST_FIT
    return sides.map { at + it * step }.firstOrNull { spline.beyond(it) <= tolerance.linear } ?: at
}
