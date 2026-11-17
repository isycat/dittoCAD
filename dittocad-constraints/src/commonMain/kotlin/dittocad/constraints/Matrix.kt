package dittocad.constraints

import kotlin.math.abs
import kotlin.math.sqrt

/** A dense matrix stored by rows: a sketch is solved a piece at a time, and a piece is tens of rows and columns. */
internal class Matrix(val rows: Int, val columns: Int, entry: (row: Int, column: Int) -> Double = { _, _ -> 0.0 }) {
    private val values = DoubleArray(rows * columns) { entry(it / columns, it % columns) }

    operator fun get(row: Int, column: Int): Double = values[row * columns + column]

    operator fun set(row: Int, column: Int, value: Double) {
        values[row * columns + column] = value
    }

    fun row(row: Int): DoubleArray = DoubleArray(columns) { this[row, it] }
}

/** One row of a Jacobian, kept sparse: the [columns] it has entries in and its [values] there. */
internal class SparseRow(val columns: IntArray, val values: DoubleArray)

/**
 * Solves `(Jᵀ J + λ I) x = -Jᵀ r` for a Levenberg–Marquardt step over [unknowns] columns, by Gaussian elimination with
 * partial pivoting; `Jᵀ J` is summed from [rows] as they are, each row only where it has entries.
 */
internal fun dampedStep(rows: List<SparseRow>, residuals: DoubleArray, unknowns: Int, damping: Double): DoubleArray =
    solveAugmented(normalOf(rows, residuals, unknowns, damping))

/**
 * As [dampedStep], by a Cholesky factoring of `Jᵀ J + λ I` that skips, row by row, the columns before its first entry:
 * a sketch's unknowns are each read by few relations, so the work goes as the band the entries lie in, not as the
 * cube of the unknowns. A pivot that comes to nothing leaves its unknown where it is, as elimination does.
 */
internal fun sparseDampedStep(rows: List<SparseRow>, residuals: DoubleArray, unknowns: Int, damping: Double): DoubleArray {
    val normal = normalOf(rows, residuals, unknowns, damping)
    val n = unknowns
    val first = IntArray(n) { i -> (0..i).first { normal[i, it] != 0.0 || it == i } }
    val factor = choleskyOf(normal, first)
    // Forward, then back: L y = b, Lᵀ x = y, an unknown whose pivot came to nothing left at nothing.
    val y = DoubleArray(n)
    for (i in 0 until n) {
        var sum = normal[i, n]
        for (k in first[i] until i) sum -= factor[i, k] * y[k]
        y[i] = if (factor[i, i] == 0.0) 0.0 else sum / factor[i, i]
    }
    val x = DoubleArray(n)
    for (i in n - 1 downTo 0) {
        if (factor[i, i] == 0.0) continue
        x[i] = y[i] / factor[i, i]
        for (k in first[i] until i) y[k] -= factor[i, k] * x[i]
    }
    return x
}

/** The lower factor of [normal]'s square part, each row from its [first] entry; a pivot that comes to nothing is nothing. */
private fun choleskyOf(normal: Matrix, first: IntArray): Matrix {
    val n = normal.rows
    val factor = Matrix(n, n)
    for (i in 0 until n) {
        for (j in first[i]..i) {
            val sum = normal[i, j] - (maxOf(first[i], first[j]) until j).sumOf { factor[i, it] * factor[j, it] }
            factor[i, j] = entryOf(sum, if (i == j) null else factor[j, j])
        }
    }
    return factor
}

/** An entry of a Cholesky factor, from what is left of the normal's: off the diagonal over its column's [pivot], else its root. */
private fun entryOf(sum: Double, pivot: Double?): Double = when {
    pivot != null -> if (pivot == 0.0) 0.0 else sum / pivot
    sum < SINGULAR -> 0.0
    else -> sqrt(sum)
}

/** `Jᵀ J + λ I`, with `-Jᵀ r` beside it, summed from [rows] as they are, each row only where it has entries. */
private fun normalOf(rows: List<SparseRow>, residuals: DoubleArray, unknowns: Int, damping: Double): Matrix {
    val normal = Matrix(unknowns, unknowns + 1) { i, j -> if (i == j) damping else 0.0 }
    rows.forEachIndexed { index, row ->
        for (a in row.columns.indices) {
            val i = row.columns[a]
            normal[i, unknowns] = normal[i, unknowns] - row.values[a] * residuals[index]
            for (b in row.columns.indices) {
                val j = row.columns[b]
                normal[i, j] = normal[i, j] + row.values[a] * row.values[b]
            }
        }
    }
    return normal
}

/** Solves `(Jᵀ J + λ I) x = -Jᵀ r` for a Levenberg–Marquardt step from a dense [jacobian]. */
internal fun dampedStep(jacobian: Matrix, residuals: DoubleArray, damping: Double): DoubleArray {
    val rows = (0 until jacobian.rows).map { row ->
        val columns = (0 until jacobian.columns).filter { jacobian[row, it] != 0.0 }.toIntArray()
        SparseRow(columns, DoubleArray(columns.size) { jacobian[row, columns[it]] })
    }
    return dampedStep(rows, residuals, jacobian.columns, damping)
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
 * The rows of [matrix] that add rank to the rows before them, by Gram–Schmidt with re-orthogonalisation, and the
 * orthonormal [basis] of the space they span, one vector for each.
 */
internal class RowSpace(val independent: List<Int>, val basis: List<DoubleArray>) {
    /**
     * Entry ([a], [b]) of the projection onto the null space: how far moving coordinate [b] the relations allow moves
     * [a]. On the diagonal, a coordinate the relations hold has none, one they leave free has one.
     */
    fun nullProjection(a: Int, b: Int): Double = (if (a == b) 1.0 else 0.0) - basis.sumOf { it[a] * it[b] }
}

internal fun rowSpace(matrix: Matrix, relativeTolerance: Double = RANK_TOLERANCE): RowSpace {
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
    return RowSpace(independent, basis)
}

/** The rows of [matrix] that add rank to the rows before them: the rank is their count. */
internal fun independentRows(matrix: Matrix, relativeTolerance: Double = RANK_TOLERANCE): List<Int> =
    rowSpace(matrix, relativeTolerance).independent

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
    val dot = vector.indices.sumOf { vector[it] * unit[it] }
    for (i in vector.indices) vector[i] -= dot * unit[i]
}

internal fun norm(vector: DoubleArray): Double = sqrt(vector.sumOf { it * it })

private const val SINGULAR = 1e-14
private const val RANK_TOLERANCE = 1e-7
private const val NULL_TOLERANCE = 1e-6
