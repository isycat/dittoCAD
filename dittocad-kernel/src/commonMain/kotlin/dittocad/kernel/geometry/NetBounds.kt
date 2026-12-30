package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs

internal class NetBounds(net: List<List<Vec3>>) {
    private val origin = net.first().first()
    private val bands = run {
        val u = net.last().first() - origin
        val v = net.first().last() - origin
        val normal = (net.last().last() - origin) cross (u - v)
        listOf(normal, normal cross u, normal cross v).mapNotNull { direction ->
            direction.length.takeIf { it > 0.0 && it.isFinite() }?.let { Band(direction / it, net, origin) }
        }
    }

    fun misses(box: Aabb, plane: Plane?, margin: Double): Boolean = bands.any { band ->
        band.misses(box, origin, margin) || (plane != null && band.missesOnPlane(box, origin, plane, margin))
    }

    // Positive weights keep every surface point between the extreme control points along any axis.
    private class Band(private val axis: Vec3, net: List<List<Vec3>>, origin: Vec3) {
        private val low = net.minOf { row -> row.minOf { (it - origin) dot axis } }
        private val high = net.maxOf { row -> row.maxOf { (it - origin) dot axis } }
        private val back = -axis

        fun misses(box: Aabb, origin: Vec3, margin: Double): Boolean =
            box.reachAlong(origin, axis) + margin < low || box.reachAlong(origin, back) + margin < -high

        fun missesOnPlane(box: Aabb, origin: Vec3, plane: Plane, margin: Double): Boolean {
            val n = plane.frame.z
            val along = axis dot n
            val across = axis - n * along
            val shift = ((plane.frame.origin - origin) dot n) * along
            val slack = margin * (1.0 + abs(along))
            return box.reachAlong(origin, across) + shift + slack < low ||
                box.reachAlong(origin, -across) - shift + slack < -high
        }
    }
}
