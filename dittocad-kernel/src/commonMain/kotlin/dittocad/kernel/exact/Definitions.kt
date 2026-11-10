package dittocad.kernel.exact

import dittocad.kernel.math.Vec3
import dittocad.numbers.Rational
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** A vector of exact rational coordinates. */
data class ExactVec(val x: Rational, val y: Rational, val z: Rational) {
    operator fun plus(other: ExactVec) = ExactVec(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: ExactVec) = ExactVec(x - other.x, y - other.y, z - other.z)

    operator fun times(scale: Rational) = ExactVec(x * scale, y * scale, z * scale)

    infix fun dot(other: ExactVec): Rational = x * other.x + y * other.y + z * other.z

    infix fun cross(other: ExactVec) = ExactVec(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)

    val isZero: Boolean get() = x.signum == 0 && y.signum == 0 && z.signum == 0

    /** The nearest doubles. */
    fun approximate(): Vec3 = Vec3(x.toDouble(), y.toDouble(), z.toDouble())

    companion object {
        val ZERO = ExactVec(Rational.ZERO, Rational.ZERO, Rational.ZERO)

        /** A double's own value, exactly: every double is a rational. */
        fun of(v: Vec3) = ExactVec(Rational.of(v.x), Rational.of(v.y), Rational.of(v.z))
    }
}

/**
 * A surface as the user defined it, exactly: what decisions about it are made on, while its doubles serve drawing, meshing
 * and the filters that settle most decisions before exact arithmetic is needed.
 */
sealed interface ExactSurface

/** The points p with `normal · (p − point) = 0`; [normal], not normalised, points as the plane's natural normal does. */
data class ExactPlane(val point: ExactVec, val normal: ExactVec) : ExactSurface {
    init {
        require(!normal.isZero) { "a plane's normal has a direction" }
    }
}

/** The points at the radius from the line through [point] along [axis], not normalised: `|(p − point) × axis|² = r² |axis|²`. */
data class ExactCylinder(val point: ExactVec, val axis: ExactVec, val radiusSquared: Rational) : ExactSurface {
    init {
        require(!axis.isZero) { "a cylinder's axis has a direction" }
        require(radiusSquared.signum > 0) { "a cylinder's radius is more than zero" }
    }
}

/** The points p with `|p − centre|² = r²`. */
data class ExactSphere(val centre: ExactVec, val radiusSquared: Rational) : ExactSurface {
    init {
        require(radiusSquared.signum > 0) { "a sphere's radius is more than zero" }
    }
}

/**
 * Whether doubles [actual] agree with the exact [expected], as a surface's doubles must with its definition: within a
 * few roundings of the model's size, which a surface built from the definition always is.
 */
internal fun agrees(actual: Double, expected: Double, scale: Double): Boolean = abs(actual - expected) <= AGREEMENT * max(1.0, scale)

/** The direction of [v] as a unit vector of doubles. */
internal fun ExactVec.direction(): Vec3 {
    val approximate = approximate()
    return approximate / sqrt(approximate dot approximate)
}

/** How far a surface's doubles may lie from its definition, relative to the model's size. */
private const val AGREEMENT = 1e-9
