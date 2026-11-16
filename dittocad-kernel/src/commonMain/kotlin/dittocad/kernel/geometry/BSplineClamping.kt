package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3

/*
 * Clamping a B-spline by knot insertion (Boehm's insertion; Piegl & Tiller, The NURBS Book, algorithm A5.1 and section
 * 12.2 on unclamping). A file may write a closed surface periodic, its knots running past its domain at both ends as a
 * uniform spline's do; the kernel reads closedness from its control points, which a clamped spline's end points give.
 */

/** A control point with its weight, as the four numbers a rational spline is inserted in: x·w, y·w, z·w and w. */
private typealias Weighted = DoubleArray

/** This surface clamped at the ends of its domain both ways, the same surface over the same parameters; itself where it is already. */
fun BSplineSurface.clamped(): BSplineSurface {
    if (isClamped(degreeU, knotsU) && isClamped(degreeV, knotsV)) return this
    val weighted = net.indices.map { i ->
        net[i].indices.map { j ->
            (weights?.get(i)?.get(j) ?: 1.0).let { w -> net[i][j].let { doubleArrayOf(it.x * w, it.y * w, it.z * w, w) } }
        }
    }
    // Along u each column of the net is a spline of its own; then along v each row of what that leaves.
    val columns = weighted.first().indices.map { j -> clamped(degreeU, knotsU, weighted.map { it[j] }) }
    val newKnotsU = columns.first().first
    val alongU = newKnotsU.size - degreeU - 1
    val rows = (0 until alongU).map { i -> clamped(degreeV, knotsV, columns.map { it.second[i] }) }
    val newNet = rows.map { (_, row) -> row.map { Vec3(it[0] / it[3], it[1] / it[3], it[2] / it[3]) } }
    val newWeights = weights?.let { rows.map { (_, row) -> row.map { it[3] } } }
    return BSplineSurface(degreeU, degreeV, newKnotsU, rows.first().first, newNet, newWeights)
}

/** Whether [knots] of [degree] are written [degree] + 1 times at both ends of the domain. */
private fun isClamped(degree: Int, knots: List<Double>): Boolean {
    val (from, to) = knots[degree] to knots[knots.size - degree - 1]
    return knots.take(degree + 1).all { it == from } && knots.takeLast(degree + 1).all { it == to }
}

/** The spline of [degree] over [knots] through [points], clamped at both ends of its domain: its knots and points. */
private fun clamped(degree: Int, knots: List<Double>, points: List<Weighted>): Pair<List<Double>, List<Weighted>> {
    val (startKnots, startPoints) = clampedAtStart(degree, knots, points)
    // The end is the start of the spline run backwards, its knots turned about nothing.
    val (backKnots, backPoints) = clampedAtStart(degree, startKnots.asReversed().map { -it }, startPoints.asReversed())
    return backKnots.asReversed().map { -it } to backPoints.asReversed()
}

/**
 * The spline clamped at the start of its domain: the domain's first knot inserted until it is written [degree] times,
 * where the spline passes through a control point, and the knots and points before that point dropped.
 */
private fun clampedAtStart(degree: Int, knots: List<Double>, points: List<Weighted>): Pair<List<Double>, List<Weighted>> {
    val from = knots[degree]
    var (k, p) = knots to points
    while (k.count { it == from } < degree) {
        val shares = Basis(degree, k).inserting(from)
        p = shares.indices.map { i ->
            val share = shares[i]
            DoubleArray(WEIGHTED) { c -> (if (i < p.size) p[i][c] * share else 0.0) + (if (i > 0) p[i - 1][c] * (1 - share) else 0.0) }
        }
        k = (k.filter { it <= from } + from + k.filter { it > from })
    }
    val first = k.indexOf(from)
    if (first == 0) return k to p
    return (listOf(from) + k.drop(first)) to p.drop(first - 1)
}

private const val WEIGHTED = 4

/** This surface with u and v swapped: the same points, its normal the other way. */
fun BSplineSurface.transposed(): BSplineSurface = BSplineSurface(
    degreeV,
    degreeU,
    knotsV,
    knotsU,
    net.first().indices.map { j -> net.map { it[j] } },
    weights?.let { w -> w.first().indices.map { j -> w.map { it[j] } } },
)

/**
 * This surface parted along v at [t], inside its domain: the part before and the part after, the same points over the
 * same parameters, each clamped where it was parted. The knot [t] is written as often as the degree along v first, so
 * the column of control points there is the curve the two share (Piegl & Tiller, The NURBS Book, A5.3 and section 5.3).
 */
fun BSplineSurface.partedAlongV(t: Double): Pair<BSplineSurface, BSplineSurface> {
    val rows = net.indices.map { i ->
        var (k, p) = knotsV to net[i].indices.map { j ->
            (weights?.get(i)?.get(j) ?: 1.0).let { w -> net[i][j].let { doubleArrayOf(it.x * w, it.y * w, it.z * w, w) } }
        }
        while (k.count { it == t } < degreeV) {
            val shares = Basis(degreeV, k).inserting(t)
            p = shares.indices.map { j ->
                val share = shares[j]
                DoubleArray(WEIGHTED) { c -> (if (j < p.size) p[j][c] * share else 0.0) + (if (j > 0) p[j - 1][c] * (1 - share) else 0.0) }
            }
            k = (k.filter { it <= t } + t + k.filter { it > t })
        }
        k to p
    }
    val knots = rows.first().first
    // The column at t: the last of the part before and the first of the part after.
    val shared = knots.indexOfFirst { it == t } - 1
    val before = knots.filter { it < t } + List(degreeV + 1) { t }
    val after = List(degreeV + 1) { t } + knots.filter { it > t }
    val part = { columns: IntRange, partKnots: List<Double> ->
        BSplineSurface(
            degreeU,
            degreeV,
            knotsU,
            partKnots,
            rows.map { (_, p) -> columns.map { j -> p[j].let { Vec3(it[0] / it[3], it[1] / it[3], it[2] / it[3]) } } },
            weights?.let { rows.map { (_, p) -> columns.map { j -> p[j][3] } } },
        )
    }
    val count = rows.first().second.size
    return part(0..shared, before) to part(shared until count, after)
}

/** The curve along u where v is [atStart] the start of the domain, else its end: the first or last column of the net. */
fun BSplineSurface.sideAlongU(atStart: Boolean): BSplineCurve {
    val j = if (atStart) 0 else net.first().lastIndex
    return BSplineCurve(degreeU, knotsU, net.map { it[j] }, weights?.map { it[j] })
}
