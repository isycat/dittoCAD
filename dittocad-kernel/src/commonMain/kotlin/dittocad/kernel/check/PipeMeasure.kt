package dittocad.kernel.check

import dittocad.kernel.geometry.Pipe
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.ulp

// The frame's twist is parallel to the ring derivative. Only the spine's bend changes the area across a ring.
internal fun Pipe.ringIntegral(base: Double, uv: Vec2, forward: Boolean): Integrals? {
    val frame = fixedRing(uv.x) ?: return null
    val speed = frame.velocity.length
    val bend = frame.turned.curvature * radius
    // A folded ring needs the absolute value of the area on each side of the fold.
    if (!frame.regular(radius, speed, bend)) return null
    val at = (base + uv.y) / 2
    val c = cos(at)
    val s = sin(at)
    val middle = frame.toward * c + frame.across * s
    val side = frame.across * c - frame.toward * s
    val ring = RingMoments((uv.y - base) / 2, -(bend dot middle), -(bend dot side))
    return ring.integrals(frame.centre, middle, side, radius, forward)?.times(radius * speed)
}

// Compare every coefficient of du cross dv with speed times (1 - bend dot normal) times dv's length and the normal.
private fun Pipe.Ring.regular(radius: Double, speed: Double, bend: Vec3): Boolean {
    val least = speed * (1.0 - bend.length)
    if (!(radius > 0.0 && least > 0.0 && speed.isFinite())) return false
    val x = toward
    val y = across
    val dx = turned.toward * radius
    val dy = turned.across * radius
    val a = -speed * (bend dot x)
    val b = -speed * (bend dot y)
    val linear = (velocity cross y).distanceTo(x * speed) + (x cross velocity).distanceTo(y * speed)
    val square = (dx cross y).distanceTo(x * a) + (x cross dy).distanceTo(y * b)
    val mixed = ((dy cross y) + (x cross dx)).distanceTo(x * b + y * a)
    return linear + square + mixed <= least * AGREED
}

// Use the original rule if rounding at the scale of the terms can exceed the requested precision of their sum.
private fun resolves(value: Double, scale: Double): Boolean =
    value.isFinite() && (scale == 0.0 || (scale.isFinite() && scale.ulp <= AGREED * abs(value)))

// About the middle of the arc, odd powers of sine vanish. The area weight is 1 + a cos(t) + b sin(t).
private class RingMoments(half: Double, a: Double, b: Double) {
    private val weight = abs(2 * half) * (1.0 + abs(a) + abs(b))
    private val sine = sin(half)
    private val cosine = cos(half)
    private val first = 2 * sine
    private val second = half + sine * cosine
    private val third = first * (1.0 - sine * sine / 3)
    private val fourth = (3 * second + first * cosine * cosine * cosine) / 4

    private val area = 2 * half + a * first
    private val c = first + a * second
    private val s = b * (2 * half - second)
    private val cc = second + a * third
    private val cs = b * (first - third)
    private val ccc = third + a * fourth
    private val ccs = b * (second - fourth)

    fun integrals(origin: Vec3, x: Vec3, y: Vec3, radius: Double, forward: Boolean): Integrals? {
        if (!resolves(area, weight)) return null
        val facing = x * c + y * s
        val volume = ((origin dot facing) + radius * area) / SPACE_DIMENSIONS
        if (!resolves(volume, weight * (origin.length + radius) / SPACE_DIMENSIONS)) return null
        val moment = Vec3(
            moment(origin.x, radius, x.x, y.x, facing.x),
            moment(origin.y, radius, x.y, y.y, facing.y),
            moment(origin.z, radius, x.z, y.z, facing.z),
        )
        val sign = if (forward) 1.0 else -1.0
        val surfaceMoment = origin * area + facing * radius
        val reach = origin.length + radius
        val resolved = resolves(facing.length, weight) && resolves(surfaceMoment.length, weight * reach) &&
            resolves(moment.length, weight * reach * reach / 2)
        return if (resolved) Integrals(volume, area * sign, moment, surfaceMoment * sign, facing = facing) else null
    }

    // The volume moment uses half the square of the coordinate times the corresponding normal component.
    private fun moment(origin: Double, radius: Double, x: Double, y: Double, facing: Double): Double {
        val square = x * x * cc + 2 * x * y * cs + y * y * (area - cc)
        val cube = x * x * (x * ccc + 3 * y * ccs) + y * y * (3 * x * (c - ccc) + y * (s - ccs))
        return (origin * origin * facing + radius * (2 * origin * square + radius * cube)) / 2
    }
}
