package dittocad.kernel.topology

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3

/** The faces whose [Face.box] satisfies [near], in the body's order. */
internal fun Body.facesWhere(near: (Aabb) -> Boolean): List<Face> = faceLevelsHeld.value.where(near) { holds(it) }.sortedWith(inBodyOrder)

/** The least and greatest signed distances of any point in this box from the plane at [origin] with unit [normal]. */
internal fun Aabb.signedDistanceRange(origin: Vec3, normal: Vec3): Pair<Double, Double> {
    val loX = if (normal.x >= 0.0) minX else maxX
    val hiX = if (normal.x >= 0.0) maxX else minX
    val loY = if (normal.y >= 0.0) minY else maxY
    val hiY = if (normal.y >= 0.0) maxY else minY
    val loZ = if (normal.z >= 0.0) minZ else maxZ
    val hiZ = if (normal.z >= 0.0) maxZ else minZ
    val lo = (loX - origin.x) * normal.x + (loY - origin.y) * normal.y + (loZ - origin.z) * normal.z
    val hi = (hiX - origin.x) * normal.x + (hiY - origin.y) * normal.y + (hiZ - origin.z) * normal.z
    return lo to hi
}

/** A box holding every point of [cylinder] that lies inside this body's [box]. */
internal fun Body.cylinderBox(cylinder: Cylinder): Aabb {
    val (lo, hi) = box.signedDistanceRange(cylinder.frame.origin, cylinder.frame.z)
    val start = cylinder.frame.origin + cylinder.frame.z * lo
    val end = cylinder.frame.origin + cylinder.frame.z * hi
    return Aabb.of(listOf(start, end)).grown(cylinder.radius)
}
