package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3

/*
 * Clamping a B-spline by knot insertion (Boehm's insertion; Piegl & Tiller, The NURBS Book, algorithm A5.1 and section
 * 12.2 on unclamping). A file may write a closed surface periodic, its knots running past its domain at both ends as a
 * uniform spline's do; the kernel reads closedness from its control points, which a clamped spline's end points give.
 */

/** A control point with its weight, as the four numbers a rational spline is inserted in: x·w, y·w, z·w and w. */
private typealias Weighted = DoubleArray

/** A sequence of Boehm knot-insertion share vectors for one knot vector, computed once and applied across every row or column. */
private class ClampPlan(val knots: List<Double>, val steps: List<DoubleArray>, val dropBefore: Int) {
    fun apply(points: List<Weighted>): List<Weighted> {
        var p = points
        for (s in steps.indices) {
            val shares = steps[s]
            val next = ArrayList<Weighted>(shares.size)
            for (i in shares.indices) {
                next.add(blendPoint(if (i > 0) p[i - 1] else null, if (i < p.size) p[i] else null, shares[i]))
            }
            p = next
        }
        return if (dropBefore == 0) p else p.subList(dropBefore, p.size)
    }

    private fun blendPoint(prev: Weighted?, cur: Weighted?, share: Double): Weighted {
        val oneMinus = 1.0 - share
        val out = DoubleArray(WEIGHTED)
        for (c in 0 until WEIGHTED) {
            out[c] = (if (cur != null) cur[c] * share else 0.0) + (if (prev != null) prev[c] * oneMinus else 0.0)
        }
        return out
    }
}

/** This surface clamped at the ends of its domain both ways, the same surface over the same parameters; itself where it is already. */
fun BSplineSurface.clamped(): BSplineSurface {
    if (isClamped(degreeU, knotsU) && isClamped(degreeV, knotsV)) return this
    val weighted = net.indices.map { i ->
        net[i].indices.map { j ->
            val w = weights?.get(i)?.get(j) ?: 1.0
            val p = net[i][j]
            doubleArrayOf(p.x * w, p.y * w, p.z * w, w)
        }
    }
    // Along u each column shares one knot vector, then along v each row shares one: build each clamping plan once.
    val planUStart = planClampAtStart(degreeU, knotsU)
    val planUEnd = planClampAtStart(degreeU, planUStart.knots.asReversed().map { -it })
    val newKnotsU = planUEnd.knots.asReversed().map { -it }
    val columns = weighted.first().indices.map { j ->
        val col = weighted.map { it[j] }
        planUEnd.apply(planUStart.apply(col).asReversed()).asReversed()
    }
    val alongU = newKnotsU.size - degreeU - 1
    val planVStart = planClampAtStart(degreeV, knotsV)
    val planVEnd = planClampAtStart(degreeV, planVStart.knots.asReversed().map { -it })
    val newKnotsV = planVEnd.knots.asReversed().map { -it }
    val rows = (0 until alongU).map { i ->
        val row = columns.map { it[i] }
        planVEnd.apply(planVStart.apply(row).asReversed()).asReversed()
    }
    val newNet = rows.map { row -> row.map { Vec3(it[0] / it[3], it[1] / it[3], it[2] / it[3]) } }
    val newWeights = weights?.let { rows.map { row -> row.map { it[3] } } }
    return BSplineSurface(degreeU, degreeV, newKnotsU, newKnotsV, newNet, newWeights)
}

/** Whether [knots] of [degree] are written [degree] + 1 times at both ends of the domain. */
internal fun isClamped(degree: Int, knots: List<Double>): Boolean =
    knots.size > degree && knots[0] == knots[degree] && knots[knots.size - degree - 1] == knots.last()

/** Plans the Boehm insertions needed to clamp [knots] at the start of its domain. */
private fun planClampAtStart(degree: Int, knots: List<Double>): ClampPlan {
    val from = knots[degree]
    var k = knots
    val steps = mutableListOf<DoubleArray>()
    while (countSorted(k, from) < degree) {
        ClampingWork.basisBuilt++
        steps.add(Basis(degree, k).inserting(from).toDoubleArray())
        k = insertIntoSorted(k, from)
    }
    val first = k.indexOf(from)
    if (first == 0) return ClampPlan(k, steps, 0)
    val trimmed = ArrayList<Double>(k.size - first + 1)
    trimmed.add(from)
    for (i in first until k.size) trimmed.add(k[i])
    return ClampPlan(trimmed, steps, first - 1)
}

private fun countSorted(knots: List<Double>, target: Double): Int {
    var low = 0
    var high = knots.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (knots[mid] < target) low = mid + 1 else high = mid
    }
    var count = 0
    var i = low
    while (i < knots.size && knots[i] == target) {
        count++
        i++
    }
    return count
}

private fun insertIntoSorted(knots: List<Double>, value: Double): List<Double> {
    var low = 0
    var high = knots.size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (knots[mid] <= value) low = mid + 1 else high = mid
    }
    val out = ArrayList<Double>(knots.size + 1)
    for (i in 0 until low) out.add(knots[i])
    out.add(value)
    for (i in low until knots.size) out.add(knots[i])
    return out
}

private const val WEIGHTED = 4

/** Counted [Basis] constructions inside [BSplineSurface.clamped] and [BSplineSurface.partedAlongV]. */
internal object ClampingWork {
    var basisBuilt: Long = 0L
}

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
    var k = knotsV
    val steps = mutableListOf<DoubleArray>()
    while (countSorted(k, t) < degreeV) {
        ClampingWork.basisBuilt++
        steps.add(Basis(degreeV, k).inserting(t).toDoubleArray())
        k = insertIntoSorted(k, t)
    }
    val plan = ClampPlan(k, steps, 0)
    val rows = net.indices.map { i ->
        val weighted = net[i].indices.map { j ->
            val w = weights?.get(i)?.get(j) ?: 1.0
            val p = net[i][j]
            doubleArrayOf(p.x * w, p.y * w, p.z * w, w)
        }
        plan.apply(weighted)
    }
    val knots = plan.knots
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
            rows.map { p -> columns.map { j -> p[j].let { Vec3(it[0] / it[3], it[1] / it[3], it[2] / it[3]) } } },
            weights?.let { rows.map { p -> columns.map { j -> p[j][3] } } },
        )
    }
    val count = rows.first().size
    return part(0..shared, before) to part(shared until count, after)
}

/** The curve along u where v is [atStart] the start of the domain, else its end: the first or last column of the net. */
fun BSplineSurface.sideAlongU(atStart: Boolean): BSplineCurve {
    val j = if (atStart) 0 else net.first().lastIndex
    return BSplineCurve(degreeU, knotsU, net.map { it[j] }, weights?.map { it[j] })
}
