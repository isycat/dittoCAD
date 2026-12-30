package dittocad.kernel.math

import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sqrt

/** A 3 × 3 matrix by its rows, for second derivatives of fields in model space. */
data class Matrix3(val row0: Vec3, val row1: Vec3, val row2: Vec3) {
    operator fun times(v: Vec3) = Vec3(row0 dot v, row1 dot v, row2 dot v)

    operator fun plus(other: Matrix3) = Matrix3(row0 + other.row0, row1 + other.row1, row2 + other.row2)

    operator fun times(scale: Double) = Matrix3(row0 * scale, row1 * scale, row2 * scale)

    /** The quadratic form `vᵀ M v`. */
    fun form(v: Vec3): Double = v.x * (row0 dot v) + v.y * (row1 dot v) + v.z * (row2 dot v)

    /**
     * The least and the greatest eigenvalue of a matrix that is its own transpose, by the closed form for three by
     * three: the roots of its characteristic cubic lie at three angles a third of a turn apart.
     */
    fun symmetricEigenRange(): ClosedFloatingPointRange<Double> {
        val off = row0.y * row0.y + row0.z * row0.z + row1.z * row1.z
        val d0 = row0.x
        val d1 = row1.y
        val d2 = row2.z
        if (off == 0.0) return minOf(d0, d1, d2)..maxOf(d0, d1, d2)
        val axes = 3.0
        val mean = (d0 + d1 + d2) / axes
        val a = d0 - mean
        val b = d1 - mean
        val c = d2 - mean
        val spread = sqrt((a * a + b * b + c * c + 2.0 * off) / SIX)
        val determinant = a * (b * c - row1.z * row1.z) - row0.y * (row0.y * c - row1.z * row0.z) + row0.z * (row0.y * row1.z - b * row0.z)
        val angle = acos((determinant / (2.0 * spread * spread * spread)).coerceIn(-1.0, 1.0)) / axes
        return mean + 2.0 * spread * cos(angle + 2.0 * PI / axes)..mean + 2.0 * spread * cos(angle)
    }

    companion object {
        val ZERO = Matrix3(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO)
        val IDENTITY = Matrix3(Vec3.X, Vec3.Y, Vec3.Z)

        private const val SIX = 6.0

        /** The outer product `a bᵀ`. */
        fun outer(a: Vec3, b: Vec3) = Matrix3(b * a.x, b * a.y, b * a.z)
    }
}
