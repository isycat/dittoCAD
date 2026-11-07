package dittocad.constraints

import kotlin.math.abs
import kotlin.math.sqrt

/** A dense matrix stored by rows. Sizes here are tens of rows and columns, so dense storage is the simple choice. */
internal class Matrix(val rows: Int, val columns: Int) {
    private val values = DoubleArray(rows * columns)

    operator fun get(row: Int, column: Int): Double = values[row * columns + column]

    operator fun set(row: Int, column: Int, value: Double) {
        values[row * columns + column] = value
    }

    fun row(row: Int): DoubleArray = DoubleArray(columns) { this[row, it] }
}

/** Solves `(Jᵀ J + λ I) x = -Jᵀ r` for a Levenberg–Marquardt step, by Gaussian elimination with partial pivoting. */
internal fun dampedStep(jacobian: Matrix, residuals: DoubleArray, damping: Double): DoubleArray {
    val n = jacobian.columns
    val normal = Matrix(n, n + 1)
    for (i in 0 until n) {
        for (j in 0 until n) {
            var sum = 0.0
            for (k in 0 until jacobian.rows) sum += jacobian[k, i] * jacobian[k, j]
            normal[i, j] = sum + if (i == j) damping else 0.0
        }
        var rhs = 0.0
        for (k in 0 until jacobian.rows) rhs -= jacobian[k, i] * residuals[k]
        normal[i, n] = rhs
    }
    return solveAugmented(normal)
}

private fun solveAugmented(system: Matrix): DoubleArray {
    val n = system.rows
    for (pivot in 0 until n) {
        swapRows(system, pivot, (pivot until n).maxBy { abs(system[it, pivot]) })
        if (abs(system[pivot, pivot]) >= SINGULAR) eliminate(system, pivot)
    }
    return DoubleArray(n) { if (abs(system[it, it]) < SINGULAR) 0.0 else system[it, n] / system[it, it] }
}

private fun swapRows(system: Matrix, a: Int, b: Int) {
    if (a == b) return
    for (column in 0 until system.columns) {
        val held = system[a, column]
        system[a, column] = system[b, column]
        system[b, column] = held
    }
}

/** Clears column [pivot] from every row but the pivot row. */
private fun eliminate(system: Matrix, pivot: Int) {
    val lead = system[pivot, pivot]
    for (row in 0 until system.rows) {
        val factor = if (row == pivot) 0.0 else system[row, pivot] / lead
        if (factor == 0.0) continue
        for (column in pivot until system.columns) system[row, column] -= factor * system[pivot, column]
    }
}

/**
 * The rows of [matrix] that add rank to the rows before them, by Gram–Schmidt with re-orthogonalisation: the rank is
 * their count, and a row that adds none depends on those before it.
 */
internal fun independentRows(matrix: Matrix, relativeTolerance: Double = RANK_TOLERANCE): List<Int> {
    val basis = ArrayList<DoubleArray>()
    val independent = ArrayList<Int>()
    for (row in 0 until matrix.rows) {
        val vector = matrix.row(row)
        val length = norm(vector)
        if (length == 0.0) continue
        repeat(2) { for (b in basis) subtractProjection(vector, b) }
        val remaining = norm(vector)
        if (remaining > relativeTolerance * length) {
            basis += DoubleArray(vector.size) { vector[it] / remaining }
            independent += row
        }
    }
    return independent
}

/** An orthonormal basis of the null space of [matrix]: the directions the constrained parameters can still move in. */
internal fun nullSpace(matrix: Matrix): List<DoubleArray> {
    val rowBasis = ArrayList<DoubleArray>()
    for (row in independentRows(matrix)) {
        val vector = matrix.row(row)
        repeat(2) { for (b in rowBasis) subtractProjection(vector, b) }
        val length = norm(vector)
        rowBasis += DoubleArray(vector.size) { vector[it] / length }
    }
    val free = ArrayList<DoubleArray>()
    for (axis in 0 until matrix.columns) {
        val vector = DoubleArray(matrix.columns) { if (it == axis) 1.0 else 0.0 }
        repeat(2) { for (b in rowBasis + free) subtractProjection(vector, b) }
        val length = norm(vector)
        if (length > NULL_TOLERANCE) free += DoubleArray(vector.size) { vector[it] / length }
    }
    return free
}

private fun subtractProjection(vector: DoubleArray, unit: DoubleArray) {
    var dot = 0.0
    for (i in vector.indices) dot += vector[i] * unit[i]
    for (i in vector.indices) vector[i] -= dot * unit[i]
}

internal fun norm(vector: DoubleArray): Double {
    var sum = 0.0
    for (value in vector) sum += value * value
    return sqrt(sum)
}

private const val SINGULAR = 1e-14
private const val RANK_TOLERANCE = 1e-7
private const val NULL_TOLERANCE = 1e-6
