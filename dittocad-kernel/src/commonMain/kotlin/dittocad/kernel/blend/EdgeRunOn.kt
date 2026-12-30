package dittocad.kernel.blend

import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/** The line [first] and [second], the surfaces beside an edge, go on to share past its end. */
internal class EdgeRunOn(private val first: Surface, private val second: Surface, private val fit: Tolerance) {
    /** The line's point across [travel] from [near]: Newton's steps for as long as each halves the miss; null where they lead to none. */
    fun pointBy(near: Vec3, travel: Vec3): Vec3? {
        var point = near
        var missed = Double.POSITIVE_INFINITY
        while (true) {
            val one = first.signedDistance(point)
            val other = second.signedDistance(point)
            val along = (point - near) dot travel
            val miss = maxOf(abs(one), abs(other), abs(along))
            if (miss == 0.0 || !(miss < missed / 2)) return point.takeIf { miss <= fit.linear }
            missed = miss
            val up = first.normalBy(point)
            val aside = second.normalBy(point)
            val turn = up dot (aside cross travel)
            if (abs(turn) <= fit.angular) return null
            point -= ((aside cross travel) * one + (travel cross up) * other + (up cross aside) * along) / turn
        }
    }

    /** The way the line runs at [at], on the side of [ahead]. */
    fun travel(at: Vec3, ahead: Vec3): Vec3 =
        (first.normalBy(at) cross second.normalBy(at)).normalized().let { if ((it dot ahead) < 0.0) -it else it }

    private fun Surface.normalBy(p: Vec3): Vec3 = normal(parameters(p))
}
