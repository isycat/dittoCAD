package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.ulp

/**
 * How the surface bends along a direction that turns by at most m from the nearest of [directions], within [reach] of
 * [p], read no finer than a bend of [wanted] asks ([BendAlong]). A plane bends along none; a cylinder or a cone along
 * its lines not at all and across them inwards, by the sine of the direction's angle off them squared; a sphere the
 * same every way; a B-spline, and the offset of one, by its pieces' bends along their axes ([SurfaceBends.along]); any
 * other surface by as much as it bends at all there, either way.
 */
internal fun Surface.bendAlong(directions: List<Vec3>, p: Vec3, reach: Double, wanted: Double = 0.0): BendAlong = when (this) {
    is Plane -> BendAlong.Flat
    is Cylinder -> BendAlong.Lined(directions.maxOf { lineAngle(it, frame.z) }, 1.0 / radius)
    is Cone -> coneAlong(directions, p, reach) ?: BendAlong.Any(curvatureBound(p, reach))
    is Sphere -> BendAlong.Round(1.0 / radius)
    is Torus -> torusAlong(directions, p, reach) ?: BendAlong.Any(curvatureBound(p, reach))
    is BSplineSurface -> bends.along(directions, p, reach, wanted) ?: BendAlong.Any(curvatureBound(p, reach))
    is OffsetSurface -> bends.along(directions, p, reach, wanted) ?: BendAlong.Any(curvatureBound(p, reach))
    else -> BendAlong.Any(curvatureBound(p, reach))
}

private fun Torus.torusAlong(directions: List<Vec3>, p: Vec3, reach: Double): BendAlong? {
    val tangent = frame.z cross (p - frame.origin)
    val distance = tangent.length
    if (major <= minor || distance <= reach) return null
    val near = maxOf(major - minor, distance - reach)
    val far = minOf(major + minor, distance + reach)
    if (near > far) return null
    val angle = directions.maxOf { atan2((it cross tangent).length, abs(it dot tangent)) } + asin(reach / distance)
    // The azimuthal curvature (R/ρ - 1)/r decreases with distance ρ from the axis.
    val around = maxOf(abs(major - near) / near, abs(major - far) / far) / minor
    return BendAlong.Ring(angle, around, 1.0 / minor)
}

/** The angle between [direction] and the line along [line], either way along it. */
private fun lineAngle(direction: Vec3, line: Vec3): Double = acos(min(1.0, abs(direction dot line) / (direction.length * line.length)))

// The chord between unit generators is the chord between their radial directions scaled by the radial share.
private fun Cone.coneAlong(directions: List<Vec3>, p: Vec3, reach: Double): BendAlong? {
    val offset = p - frame.origin
    val x = offset dot frame.x
    val y = offset dot frame.y
    val out = hypot(x, y)
    val nearest = out - reach
    if (!(nearest > 0.0)) return null
    val around = (frame.x * x + frame.y * y) / out
    val line = around * slope + frame.z
    val length = hypot(1.0, slope)
    val turned = 2 * asin(abs(slope) / length * sin(asin(reach / out) / 2))
    val offLine = directions.maxOf { atan2((it cross line).length, abs(it dot line)) }
    return BendAlong.Lined(offLine + turned, 1.0 / (nearest * length))
}

/**
 * How a surface bends along a unit direction at most m off the directions it was asked about: its normal curvature,
 * signed along its own normal, between [low] and [high], and its normal's turn along it at most [turning].
 */
internal sealed class BendAlong {
    abstract fun low(m: Double): Double

    abstract fun high(m: Double): Double

    abstract fun turning(m: Double): Double

    /** A plane's: none. */
    object Flat : BendAlong() {
        override fun low(m: Double) = 0.0

        override fun high(m: Double) = 0.0

        override fun turning(m: Double) = 0.0
    }

    // Resolve the tangent along the two principal directions, with at most sin(angle + m) across the ring.
    class Ring(private val angle: Double, private val around: Double, private val across: Double) : BendAlong() {
        private fun sine(m: Double) = sin(min(PI / 2, angle + m))

        override fun low(m: Double) = -high(m)

        override fun high(m: Double) = (around + maxOf(0.0, across - around) * sine(m).let { it * it }) * ROUNDED

        override fun turning(m: Double) = hypot(around, across * sine(m)) * ROUNDED
    }

    /** A sphere's, its normal outward: inwards by [bend] every way. */
    class Round(private val bend: Double) : BendAlong() {
        override fun low(m: Double) = -bend

        override fun high(m: Double) = -bend

        override fun turning(m: Double) = bend
    }

    /**
     * A surface of lines bending round them by no more than [bend], its normal outward, the direction within [angle]
     * of them: inwards by the sine of the angle off them squared times the bend, its normal turning by the sine.
     */
    class Lined(private val angle: Double, private val bend: Double) : BendAlong() {
        private fun sine(m: Double) = sin(min(PI / 2, angle + m))

        override fun low(m: Double) = -sine(m).let { it * it } * bend * ROUNDED

        override fun high(m: Double) = 0.0

        override fun turning(m: Double) = sine(m) * bend * ROUNDED
    }

    /** As much as the surface bends at all, [bend], either way along any direction. */
    class Any(private val bend: Double) : BendAlong() {
        override fun low(m: Double) = -bend

        override fun high(m: Double) = bend

        override fun turning(m: Double) = bend
    }

    /** A B-spline's: the least and most of its pieces' ([Along]), each at its own angle [offs] off its axis. */
    class Pieces(private val pieces: List<Along>, private val offs: DoubleArray) : BendAlong() {
        // Counted loops, where a range's minOf or maxOf made an iterator each call (PERF-38).
        override fun low(m: Double): Double {
            var least = pieces[0].let { it.low(it.tilt(offs[0] + m)) }
            for (i in 1 until pieces.size) least = minOf(least, pieces[i].let { it.low(it.tilt(offs[i] + m)) })
            return least
        }

        override fun high(m: Double): Double {
            var most = pieces[0].let { it.high(it.tilt(offs[0] + m)) }
            for (i in 1 until pieces.size) most = maxOf(most, pieces[i].let { it.high(it.tilt(offs[i] + m)) })
            return most
        }

        override fun turning(m: Double): Double {
            var most = pieces[0].let { it.turning(it.tilt(offs[0] + m)) }
            for (i in 1 until pieces.size) most = maxOf(most, pieces[i].let { it.turning(it.tilt(offs[i] + m)) })
            return most
        }
    }

    /**
     * That of a surface [apart] along the normal of the one that bends as [base], bending itself by no more than [bend] any way.
     * The two share tangents and normals. With S the base's turn of the normal and T the offset's, T = S ∓ d S T at a
     * distance d, so along a unit t the offset's normal turns by |T t| ≤ (1 + d |T|) |S t|, and t·T t lies within
     * d |S t| |T t| of t·S t.
     */
    class Offset(private val base: BendAlong, private val apart: Double, private val bend: Double) : BendAlong() {
        private fun strays(m: Double) = apart * base.turning(m) * turning(m) * ROUNDED

        override fun low(m: Double) = maxOf(-bend, base.low(m) - strays(m))

        override fun high(m: Double) = minOf(bend, base.high(m) + strays(m))

        override fun turning(m: Double) = minOf(bend, base.turning(m) * (1.0 + apart * bend) * ROUNDED)
    }

    /** The same along the other normal. */
    fun flipped(): BendAlong = when (this) {
        is Flat -> this
        else -> Flipped(this)
    }

    private class Flipped(private val bend: BendAlong) : BendAlong() {
        override fun low(m: Double) = -bend.high(m)

        override fun high(m: Double) = -bend.low(m)

        override fun turning(m: Double) = bend.turning(m)
    }
}

/** How much a bound worked in floating point is taken larger, for the rounding of the sums it was worked from. */
private val ROUNDED = 1.0 + 64 * 1.0.ulp
