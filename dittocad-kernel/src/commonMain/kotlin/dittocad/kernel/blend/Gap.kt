package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body

/** How two rims' rings lie to each other: apart, touching and no more, or passing through each other. */
internal enum class Gap { APART, TOUCHING, THROUGH }

/**
 * How two rims' rings lie to each other, read off the rings' own circles with nothing intersected: apart where
 * their boxes are, or, about parallel axes, where the axes are further apart than the two rings reach from them
 * together or one ring ends along the axes before the other begins; touching where the nearer of those holds
 * exactly; else through each other, as rings about axes that are not parallel are taken to be where their boxes
 * meet.
 */
internal fun gapBetween(a: Wedge, ringOfA: Body, b: Wedge, ringOfB: Body, tolerance: Tolerance): Gap {
    if (!ringOfA.bounds.overlaps(ringOfB.bounds, tolerance.linear)) return Gap.APART
    val (first, second) = (a.edge.curve as Circle).frame to (b.edge.curve as Circle).frame
    if ((first.z cross second.z).length > tolerance.angular) return Gap.THROUGH
    val reach = { ring: Body -> ring.edges.mapNotNull { (it.curve as? Circle)?.radius }.max() }
    val along = { ring: Body -> ring.vertices.map { (it.position - first.origin) dot first.z }.let { it.min() to it.max() } }
    val (spanOfA, spanOfB) = along(ringOfA) to along(ringOfB)
    // The most room between the two: across the axes, or along them.
    val room = maxOf(
        ((second.origin - first.origin) cross first.z).length - reach(ringOfA) - reach(ringOfB),
        spanOfB.first - spanOfA.second,
        spanOfA.first - spanOfB.second,
    )
    return when {
        room > tolerance.linear -> Gap.APART
        room >= -tolerance.linear -> Gap.TOUCHING
        else -> Gap.THROUGH
    }
}
