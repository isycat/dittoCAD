package dittocad.kernel.math

/** A 3 × 3 matrix by its rows, for second derivatives of fields in model space. */
data class Matrix3(val row0: Vec3, val row1: Vec3, val row2: Vec3) {
    operator fun times(v: Vec3) = Vec3(row0 dot v, row1 dot v, row2 dot v)

    operator fun plus(other: Matrix3) = Matrix3(row0 + other.row0, row1 + other.row1, row2 + other.row2)

    operator fun times(scale: Double) = Matrix3(row0 * scale, row1 * scale, row2 * scale)

    /** The quadratic form `vᵀ M v`. */
    fun form(v: Vec3): Double = v dot times(v)

    companion object {
        val ZERO = Matrix3(Vec3.ZERO, Vec3.ZERO, Vec3.ZERO)
        val IDENTITY = Matrix3(Vec3.X, Vec3.Y, Vec3.Z)

        /** The outer product `a bᵀ`. */
        fun outer(a: Vec3, b: Vec3) = Matrix3(b * a.x, b * a.y, b * a.z)
    }
}
