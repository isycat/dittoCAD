package dittocad.kernel.exact

import dittocad.numbers.Rational

/**
 * A conic in the plane, `(x, y, 1) A (x, y, 1)ᵀ = 0`, by its symmetric matrix of exact rationals: [xx] x² + 2 [xy] xy + [yy] y²
 * + 2 [x] x + 2 [y] y + [one].
 */
internal data class Conic(val xx: Rational, val xy: Rational, val yy: Rational, val x: Rational, val y: Rational, val one: Rational) {
    val rows: List<List<Rational>> get() = listOf(listOf(xx, xy, x), listOf(xy, yy, y), listOf(x, y, one))

    operator fun plus(other: Conic) = Conic(xx + other.xx, xy + other.xy, yy + other.yy, x + other.x, y + other.y, one + other.one)

    operator fun times(scale: Rational) = Conic(xx * scale, xy * scale, yy * scale, x * scale, y * scale, one * scale)

    /** The value at the point ([px], [py]). */
    fun at(px: Rational, py: Rational): Rational = xx * px * px + TWO * xy * px * py + yy * py * py + TWO * (x * px + y * py) + one

    /** Half the gradient at ([px], [py]): the rates along x and along y, halved. */
    fun halfGradient(px: Rational, py: Rational): Pair<Rational, Rational> = (xx * px + xy * py + x) to (xy * px + yy * py + y)

    /** Half the second derivative along the direction ([dx], [dy]). */
    fun halfBend(dx: Rational, dy: Rational): Rational = xx * dx * dx + TWO * xy * dx * dy + yy * dy * dy
}

/** The determinant of a 3 × 3 matrix by its rows. */
internal fun determinant(m: List<List<Rational>>): Rational = m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) -
    m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) +
    m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0])

/**
 * The coefficients, constant first, of the cubic `det(a + λ b)`: its roots are the pencil's degenerate conics, and a
 * repeated root means the two conics meet with multiplicity, at a point where they touch.
 */
internal fun pencilCubic(a: Conic, b: Conic): List<Rational> {
    val (ra, rb) = a.rows to b.rows
    // The determinant is linear in each column: the λ term takes one column from b, the λ² term two.
    fun withColumnOf(base: List<List<Rational>>, from: List<List<Rational>>, column: Int) =
        base.mapIndexed { r, row -> row.mapIndexed { i, value -> if (i == column) from[r][i] else value } }
    val once = (0..2).fold(Rational.ZERO) { sum, column -> sum + determinant(withColumnOf(ra, rb, column)) }
    val twice = (0..2).fold(Rational.ZERO) { sum, column -> sum + determinant(withColumnOf(rb, ra, column)) }
    return listOf(determinant(ra), once, twice, determinant(rb))
}

/** The discriminant of the cubic with [coefficients] constant first: zero exactly when it has a repeated root. */
internal fun cubicDiscriminant(coefficients: List<Rational>): Rational {
    val (d, c, b, a) = coefficients
    return EIGHTEEN * a * b * c * d - FOUR * b * b * b * d + b * b * c * c - FOUR * a * c * c * c - TWENTY_SEVEN * a * a * d * d
}

/**
 * The repeated root of a cubic, constant first, whose discriminant is zero: a rational, since the cubic's coefficients are.
 * A triple root where `b² = 3ac`, else the double root `(9ad − bc) / (2(b² − 3ac))`.
 */
internal fun repeatedRoot(coefficients: List<Rational>): Rational {
    val (d, c, b, a) = coefficients
    val spread = b * b - THREE * a * c
    return if (spread.signum == 0) -b / (THREE * a) else (NINE * a * d - b * c) / (TWO * spread)
}

/** The rank of a symmetric 3 × 3 matrix, exactly. */
internal fun rank(m: List<List<Rational>>): Int = when {
    determinant(m).signum != 0 -> FULL_RANK
    minors(m).any { it.signum != 0 } -> 2
    m.flatten().any { it.signum != 0 } -> 1
    else -> 0
}

/** The 2 × 2 minors of a 3 × 3 matrix. */
private fun minors(m: List<List<Rational>>): List<Rational> = (0..2).flatMap { r1 ->
    (r1 + 1..2).flatMap { r2 ->
        (0..2).flatMap { c1 -> (c1 + 1..2).map { c2 -> m[r1][c1] * m[r2][c2] - m[r1][c2] * m[r2][c1] } }
    }
}

/** The kernel of a 3 × 3 matrix of rank two: the cross product of two independent rows. */
internal fun kernelOfRankTwo(m: List<List<Rational>>): ExactVec {
    val rows = m.map { ExactVec(it[0], it[1], it[2]) }
    return listOf(rows[0] cross rows[1], rows[0] cross rows[2], rows[1] cross rows[2]).first { !it.isZero }
}

private val TWO = Rational.of(2)

// The whole numbers in the cubic's discriminant, 18abcd − 4b³d + b²c² − 4ac³ − 27a²d², and in its repeated root.
private val THREE = Rational.of(3)
private val FOUR = Rational.of(4)
private val NINE = Rational.of(9)
private val EIGHTEEN = Rational.of(18)
private val TWENTY_SEVEN = Rational.of(27)

/** The rank of a 3 × 3 matrix with a determinant. */
private const val FULL_RANK = 3
