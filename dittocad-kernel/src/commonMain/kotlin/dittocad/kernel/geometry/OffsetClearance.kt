package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs

internal val Surface.hasConvexDistance: Boolean get() = this is Plane || this is Cylinder || this is Sphere

// Convex distance is largest at a box corner and bounded below by each supporting plane.
internal class OffsetClearance(private val other: Surface, private val distance: Double, private val margin: Double) {
    fun clear(piece: Piece): Boolean {
        val bend = piece.curvatures ?: return false
        val normal = bend.normal ?: return false
        val shift = normal * distance
        val centre = piece.box.center + shift
        return if (other.signedDistance(centre) > margin) {
            val at = other.parameters(centre)
            val axis = other.normal(at)
            val gap = (centre - other.point(at)) dot axis
            gap > margin + width(piece.box, axis) + deviation(axis, normal, bend.turn)
        } else {
            val reach = abs(distance) * bend.turn + margin
            piece.box.corners.all { other.signedDistance(it + shift) < -reach }
        }
    }

    // The part of a unit normal's change along its original direction is half the squared change.
    private fun deviation(axis: Vec3, normal: Vec3, turn: Double): Double {
        val across = (axis cross normal).length * turn
        val along = abs(axis dot normal) * turn * turn / 2.0
        return abs(distance) * minOf(turn, across + along)
    }

    private fun width(box: Aabb, axis: Vec3): Double {
        val size = box.size
        return (abs(axis.x) * size.x + abs(axis.y) * size.y + abs(axis.z) * size.z) / 2.0
    }
}
