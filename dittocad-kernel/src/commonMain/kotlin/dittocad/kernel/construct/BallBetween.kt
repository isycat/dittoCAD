package dittocad.kernel.construct

import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.gradient
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sign

/**
 * A ball rolling between the surfaces [a] and [b], touching both: where it stands beside a point, and of which radius it
 * passes through one. Found to [nearly], in millimetres.
 */
internal class BallBetween(private val a: Surface, private val b: Surface, private val nearly: Double) {
    /** Where the ball's [centre] stands, and how it [moves] for each millimetre its radius grows by. */
    class Stand(val centre: Vec3, val moves: Vec3)

    /** The ball of [radius] standing nearest [near], on the side of each surface [near] is; null where none is found there. */
    fun standing(near: Vec3, radius: Double): Stand? {
        val (besideA, besideB) = sign(a.signedDistance(near)) to sign(b.signedDistance(near))
        var centre = near
        var last = Double.POSITIVE_INFINITY
        while (true) {
            val (alongA, alongB) = a.gradient(centre) to b.gradient(centre)
            val step = shortest(
                alongA,
                alongB,
                besideA * radius - a.signedDistance(centre),
                besideB * radius - b.signedDistance(centre),
            ) ?: return null
            centre += step
            if (step.length <= nearly) return shortest(alongA, alongB, besideA, besideB)?.let { Stand(centre, it) }
            // A ball that stands near closes in by far more than half each time: one that creeps stands nowhere near.
            if (!(step.length + step.length < last)) return null
            last = step.length
        }
    }

    /** How far off the ball of [radius] the point [p] lies, its centre sought the way [inward] from it; null where none stands there. */
    fun off(p: Vec3, inward: Vec3, radius: Double): Double? =
        standing(p + inward * radius, radius)?.let { abs(it.centre.distanceTo(p) - radius) }

    /** The radius of the ball that passes through [p], its centre [inward] from it, sought from [about]; null where none does. */
    fun radiusThrough(p: Vec3, inward: Vec3, about: Double): Double? {
        var radius = about
        var last = Double.POSITIVE_INFINITY
        while (true) {
            val stand = standing(p + inward * radius, radius) ?: return null
            val out = stand.centre - p
            val rate = (out.normalized() dot stand.moves) - 1.0
            val step = (radius - out.length) / rate
            radius += step
            if (abs(step) <= nearly) return radius
            if (!(abs(step) < last) || radius <= 0.0) return null
            last = abs(step)
        }
    }

    /** The shortest way that goes [byA] along [alongA] and [byB] along [alongB]; null where the two run alike. */
    private fun shortest(alongA: Vec3, alongB: Vec3, byA: Double, byB: Double): Vec3? {
        val (aa, ab, bb) = Triple(alongA dot alongA, alongA dot alongB, alongB dot alongB)
        val apart = aa * bb - ab * ab
        return if (apart > 0.0) alongA * ((byA * bb - byB * ab) / apart) + alongB * ((byB * aa - byA * ab) / apart) else null
    }
}
