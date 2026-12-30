package dittocad.kernel.boolean

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import kotlin.math.abs

/**
 * Whether [a] and [b], on two planes or on two cylinders, lie on one surface wherever both faces reach: their normals or
 * axes are parallel as a shared face's must be ([PARALLEL]), and each surface keeps within the linear tolerance
 * of the other all over the box both faces share. Surfaces parted by a tilt finer than the angular tolerance resolves,
 * as a file's faces fitted apart are, cross far off the faces, and the crossing there is no curve of either: near the
 * faces they are one. Surfaces that cross or part by more inside that box are not, and meet in their section. The
 * meeting of faces ([sameSurface]) and the side of a piece lying on the other solid's face ([Booleans]) both ask this,
 * so a face taken as shared is always cut where the other ends.
 */
internal fun flushWhereBothReach(a: Face, b: Face, tolerance: Tolerance): Boolean {
    if (!a.extent.overlaps(b.extent, tolerance.linear)) return false
    val first = a.surface
    val second = b.surface
    return when {
        first is Plane && second is Plane -> flushPlanes(first, second, shared(a, b, tolerance), tolerance.linear)
        first is Cylinder && second is Cylinder -> flushCylinders(first, second, shared(a, b, tolerance), tolerance.linear)
        else -> false
    }
}

private fun shared(a: Face, b: Face, tolerance: Tolerance): Aabb = a.extent.intersection(b.extent).grown(tolerance.linear)

/** How nearly the normals of two faces taken as one surface agree, either way. */
internal const val PARALLEL = 1.0 - 1e-9

// Across a plane the distance to another is affine, so over the shadow of a box on it it is greatest at a corner's shadow.
private fun flushPlanes(a: Plane, b: Plane, box: Aabb, linear: Double): Boolean {
    fun off(on: Plane, from: Plane) = box.corners.maxOf { corner ->
        abs(from.signedDistance(corner - on.frame.z * on.signedDistance(corner)))
    }
    return abs(a.frame.z dot b.frame.z) >= PARALLEL && off(a, b) <= linear && off(b, a) <= linear
}

/**
 * Along one axis the distance to another line is convex, so over the box it is greatest at one of the two ends of the
 * stretch the box spans along it. A point's distances to two axes differ by no more than either axis's distance from the
 * other's foot of the point, and a cylinder's section across the other's axis is wider by the square of their parting.
 */
private fun flushCylinders(a: Cylinder, b: Cylinder, box: Aabb, linear: Double): Boolean {
    val parting = (a.frame.z cross b.frame.z).length
    fun apart(on: Cylinder, from: Cylinder): Double {
        val along = box.corners.map { (it - on.frame.origin) dot on.frame.z }
        return listOf(along.min(), along.max()).maxOf { t -> offAxis(on.frame.origin + on.frame.z * t, from) }
    }
    val apart = maxOf(apart(a, b), apart(b, a)) + abs(a.radius - b.radius) + maxOf(a.radius, b.radius) * parting * parting
    return abs(a.frame.z dot b.frame.z) >= PARALLEL && apart <= linear
}

private fun offAxis(p: Vec3, cylinder: Cylinder): Double = ((p - cylinder.frame.origin) cross cylinder.frame.z).length
