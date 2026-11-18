package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.abs

/**
 * Whether the surface is ruled: a straight line between its two rows one way, of one span and degree one. A line of it
 * through any point of a face leaves the face at its boundary both ways, so the face lies within its edges' box.
 */
internal val BSplineSurface.ruled: Boolean
    get() = (degreeV == 1 && net.first().size == 2) || (degreeU == 1 && net.size == 2)

/**
 * Whether [a] and [b] are one surface swept straight: each a profile along u carried straight along v, the same
 * profile however each is parameterised or where its rows start, carried the same way. Where both reach they are one
 * surface, however far each is carried: two shims stacked one on another, each its own height of one wall a file writes
 * as a B-spline, met along their walls and no curve was found where they cross, since they do not (RC buggy, 2026-11-18).
 */
internal fun sameSweep(a: BSplineSurface, b: BSplineSurface, tolerance: Tolerance): Boolean {
    val along = a.sweptAlong(tolerance) ?: return false
    val otherAlong = b.sweptAlong(tolerance) ?: return false
    if ((along cross otherAlong).length > SAME_WAY) return false
    val (profile, otherProfile) = a.profile(along) to b.profile(along)
    return profile.liesOn(otherProfile, tolerance) && otherProfile.liesOn(profile, tolerance)
}

/** The way the surface's profile along u is carried, straight and alike all along it; null where it is not so swept. */
private fun BSplineSurface.sweptAlong(tolerance: Tolerance): Vec3? {
    if (degreeV != 1 || net.first().size != 2) return null
    val along = net.map { it[1] - it[0] }.maxBy { it.length }.takeIf { it.length > tolerance.linear }?.normalized() ?: return null
    val straight = net.all { row -> flat(row[1] - row[0], along).length <= tolerance.linear }
    val alike = weights?.all { abs(it[0] - it[1]) <= WEIGHT_ALIKE * it[0] } ?: true
    return along.takeIf { straight && alike }
}

/** The surface's first row, the profile it carries, flattened square to [along]: the curve every line of it crosses. */
private fun BSplineSurface.profile(along: Vec3): BSplineCurve =
    BSplineCurve(degreeU, knotsU, net.map { flat(it[0], along) }, weights?.map { it[0] })

/** Whether points spread along each piece of this curve all lie on [other]. */
private fun BSplineCurve.liesOn(other: BSplineCurve, tolerance: Tolerance): Boolean = knots.distinct().zipWithNext().all { (from, to) ->
    (0 until SAMPLES_PER_PIECE).all { i ->
        val p = point(from + (to - from) * (i + HALF) / SAMPLES_PER_PIECE)
        other.point(other.parameter(p)).distanceTo(p) <= tolerance.linear
    }
}

/** [step] with its part along unit [along] taken out. */
private fun flat(step: Vec3, along: Vec3): Vec3 = step - along * (step dot along)

/** The most the sine between two sweeps' ways may be for them to be one way. */
private const val SAME_WAY = 1e-9

/** The share two weights may differ by and be one. */
private const val WEIGHT_ALIKE = 1e-9

/** How many points of each piece of a profile are looked for on the other. */
private const val SAMPLES_PER_PIECE = 4

private const val HALF = 0.5
