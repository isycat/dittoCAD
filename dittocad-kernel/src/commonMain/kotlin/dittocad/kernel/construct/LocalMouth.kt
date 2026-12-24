package dittocad.kernel.construct

import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face

internal fun localMouth(opening: Face, thickness: Double, name: String, fit: Tolerance, reaches: (Aabb) -> Boolean): Pair<Body, Body>? {
    if (opening.surface !is Plane || !reaches(opening.bounds)) return null
    // A wall of overlap joins the cut at the opening to the rest of the cavity.
    val inner = opening.bounds.grown(thickness)
    val core = boxFromAabb(inner, "$name.in", fit) ?: return null
    val mouth = boxFromAabb(inner.grown(thickness), "$name.out", fit) ?: return null
    return core to mouth
}

internal fun boxFromAabb(box: Aabb, tag: String, fit: Tolerance): Body? {
    val sz = box.size
    if (sz.x <= fit.linear || sz.y <= fit.linear || sz.z <= fit.linear) return null
    val frame = Frame(box.min, Vec3.X, Vec3.Y)
    val poly = listOf(Vec2(0.0, 0.0), Vec2(sz.x, 0.0), Vec2(sz.x, sz.y), Vec2(0.0, sz.y))
    return Solids.extrude(Profile.polygon(poly), frame, sz.z, tag, fit).orNull()
}
