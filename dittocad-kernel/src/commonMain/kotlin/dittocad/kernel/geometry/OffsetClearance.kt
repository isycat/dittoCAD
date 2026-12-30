package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

internal val Surface.hasConvexDistance: Boolean get() = this is Plane || this is Cylinder || this is Sphere

// Convex distance is largest at a box corner and bounded below by each supporting plane.
internal class OffsetClearance(private val other: Surface, private val distance: Double, private val margin: Double) {
    fun clear(piece: Piece): Boolean {
        val bend = piece.curvatures ?: return false
        val normal = bend.normal ?: return false
        val box = piece.box
        val half = 0.5
        val sx = normal.x * distance
        val sy = normal.y * distance
        val sz = normal.z * distance
        val cx = (box.minX + box.maxX) * half + sx
        val cy = (box.minY + box.maxY) * half + sy
        val cz = (box.minZ + box.maxZ) * half + sz
        val dist = signedDistanceAt(cx, cy, cz)
        return if (dist > margin) {
            clearOutside(box, normal, bend.turn, dist)
        } else {
            val reach = abs(distance) * bend.turn + margin
            cornersInside(box, sx, sy, sz, -reach)
        }
    }

    private fun clearOutside(box: Aabb, normal: Vec3, turn: Double, dist: Double): Boolean {
        val half = 0.5
        val cx = (box.minX + box.maxX) * half + normal.x * distance
        val cy = (box.minY + box.maxY) * half + normal.y * distance
        val cz = (box.minZ + box.maxZ) * half + normal.z * distance
        return when (other) {
            is Plane -> {
                val n = other.frame.z
                dist > margin + width(box, n.x, n.y, n.z) + deviation(n.x, n.y, n.z, normal, turn)
            }
            is Sphere -> {
                val ox = cx - other.frame.origin.x
                val oy = cy - other.frame.origin.y
                val oz = cz - other.frame.origin.z
                val len = sqrt(ox * ox + oy * oy + oz * oz)
                val ax = ox / len
                val ay = oy / len
                val az = oz / len
                dist > margin + width(box, ax, ay, az) + deviation(ax, ay, az, normal, turn)
            }
            is Cylinder -> {
                val fz = other.frame.z
                val ox = cx - other.frame.origin.x
                val oy = cy - other.frame.origin.y
                val oz = cz - other.frame.origin.z
                val along = ox * fz.x + oy * fz.y + oz * fz.z
                val rx = ox - fz.x * along
                val ry = oy - fz.y * along
                val rz = oz - fz.z * along
                val rlen = sqrt(rx * rx + ry * ry + rz * rz)
                val ax = rx / rlen
                val ay = ry / rlen
                val az = rz / rlen
                dist > margin + width(box, ax, ay, az) + deviation(ax, ay, az, normal, turn)
            }
            else -> {
                val centre = Vec3(cx, cy, cz)
                val at = other.parameters(centre)
                val axis = other.normal(at)
                val gap = (centre - other.point(at)) dot axis
                gap > margin + width(box, axis.x, axis.y, axis.z) + deviation(axis.x, axis.y, axis.z, normal, turn)
            }
        }
    }

    private fun cornersInside(box: Aabb, sx: Double, sy: Double, sz: Double, limit: Double): Boolean {
        val corners = 8
        val xBit = 1
        val yBit = 2
        val zBit = 4
        for (mask in 0 until corners) {
            val x = (if (mask and xBit == 0) box.minX else box.maxX) + sx
            val y = (if (mask and yBit == 0) box.minY else box.maxY) + sy
            val z = (if (mask and zBit == 0) box.minZ else box.maxZ) + sz
            if (signedDistanceAt(x, y, z) >= limit) return false
        }
        return true
    }

    private fun signedDistanceAt(x: Double, y: Double, z: Double): Double = when (other) {
        is Plane -> other.signedDistance(x, y, z)
        is Cylinder -> other.signedDistance(x, y, z)
        is Sphere -> other.signedDistance(x, y, z)
        else -> other.signedDistance(Vec3(x, y, z))
    }

    // The part of a unit normal's change along its original direction is half the squared change.
    private fun deviation(ax: Double, ay: Double, az: Double, normal: Vec3, turn: Double): Double {
        val cx = ay * normal.z - az * normal.y
        val cy = az * normal.x - ax * normal.z
        val cz = ax * normal.y - ay * normal.x
        val across = sqrt(cx * cx + cy * cy + cz * cz) * turn
        val half = 0.5
        val along = abs(ax * normal.x + ay * normal.y + az * normal.z) * turn * turn * half
        return abs(distance) * minOf(turn, across + along)
    }

    private fun width(box: Aabb, ax: Double, ay: Double, az: Double): Double {
        val half = 0.5
        return (abs(ax) * (box.maxX - box.minX) + abs(ay) * (box.maxY - box.minY) + abs(az) * (box.maxZ - box.minZ)) * half
    }
}
