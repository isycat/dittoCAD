package dittocad.kernel

import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Vec3
import kotlin.test.Test

/** The least and greatest eigenvalue of a symmetric matrix, which bound how a map onto a surface stretches and shrinks. */
class SymmetricEigenRangeTest {
    private fun assertRange(least: Double, greatest: Double, matrix: Matrix3, what: String) {
        val range = matrix.symmetricEigenRange()
        assertNear(least, range.start, 1e-7, "$what least:")
        assertNear(greatest, range.endInclusive, 1e-7, "$what greatest:")
    }

    @Test
    fun aDiagonalMatrixHasItsDiagonal() {
        assertRange(-2.0, 5.0, Matrix3(Vec3(3.0, 0.0, 0.0), Vec3(0.0, -2.0, 0.0), Vec3(0.0, 0.0, 5.0)), "a diagonal's")
    }

    /** `[[2, 1, 0], [1, 2, 0], [0, 0, 3]]` has the eigenvalues 1, 3 and 3. */
    @Test
    fun aMatrixWithARepeatedEigenvalue() {
        assertRange(1.0, 3.0, Matrix3(Vec3(2.0, 1.0, 0.0), Vec3(1.0, 2.0, 0.0), Vec3(0.0, 0.0, 3.0)), "a repeated one's")
    }

    /** A vector's outer product with itself has its length squared along it and nothing across: a cylinder's bending, turned any way. */
    @Test
    fun anOuterProductHasItsVectorsLengthSquared() {
        val along = Vec3(1.0, -2.0, 2.0)
        assertRange(0.0, 9.0, Matrix3.outer(along, along), "an outer product's")
        assertRange(-4.5, 0.0, Matrix3.outer(along, along) * -0.5, "its negative half's")
    }
}
