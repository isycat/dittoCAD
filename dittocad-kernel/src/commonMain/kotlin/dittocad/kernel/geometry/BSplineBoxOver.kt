package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb

/**
 * A box holding this surface over `[uLow, uHigh] x [vLow, vHigh]`, from the control points of the surface clipped to
 * that rectangle by knot insertion; null where the surface closes round a period.
 */
internal fun BSplineSurface.boxOver(uLow: Double, uHigh: Double, vLow: Double, vHigh: Double): Aabb? {
    if (periodU != null || periodV != null) return null
    val u0 = uLow.coerceIn(spanU.start, spanU.endInclusive)
    val u1 = uHigh.coerceIn(spanU.start, spanU.endInclusive)
    val v0 = vLow.coerceIn(spanV.start, spanV.endInclusive)
    val v1 = vHigh.coerceIn(spanV.start, spanV.endInclusive)
    val wholeU = u0 <= spanU.start && u1 >= spanU.endInclusive
    val wholeV = v0 <= spanV.start && v1 >= spanV.endInclusive
    return when {
        u1 < u0 || v1 < v0 -> null
        wholeU && wholeV -> hull
        else -> clippedBox(u0, u1, v0, v1)
    }
}

private fun BSplineSurface.clippedBox(u0: Double, u1: Double, v0: Double, v1: Double): Aabb? {
    val spansU = activeSpanRange(basisU.pieces, knotsU, u0, u1) ?: return null
    val spansV = activeSpanRange(basisV.pieces, knotsV, v0, v1) ?: return null
    val rowStart = spansU.first - degreeU
    val colStart = spansV.first - degreeV
    val rows = spansU.last - rowStart + 1
    val cols = spansV.last - colStart + 1
    SplineWork.boxControls += rows.toLong() * cols.toLong()
    val lifted = liftPatch(rowStart, rows, colStart, cols)
    val clippedU = clipAlongRows(lifted, knotsU.subList(rowStart, spansU.last + degreeU + 2), degreeU, u0, u1)
    val transposed = List(cols) { c -> List(clippedU.size) { r -> clippedU[r][c] } }
    val clippedV = clipAlongRows(transposed, knotsV.subList(colStart, spansV.last + degreeV + 2), degreeV, v0, v1)
    return homogeneousBox(clippedV)
}

private class WeightedPoint(val x: Double, val y: Double, val z: Double, val w: Double)

private fun BSplineSurface.liftPatch(rowStart: Int, rows: Int, colStart: Int, cols: Int): List<List<WeightedPoint>> = List(rows) { r ->
    val row = net[rowStart + r]
    val wRow = weights?.get(rowStart + r)
    List(cols) { c ->
        val p = row[colStart + c]
        val w = wRow?.get(colStart + c) ?: 1.0
        WeightedPoint(p.x * w, p.y * w, p.z * w, w)
    }
}

private fun clipAlongRows(
    rows: List<List<WeightedPoint>>,
    startKnots: List<Double>,
    degree: Int,
    low: Double,
    high: Double,
): List<List<WeightedPoint>> {
    var knots = startKnots
    var grid = rows
    for (target in listOf(low, high)) {
        repeat((degree - knots.count { it == target }).coerceAtLeast(0)) {
            val (nextGrid, nextKnots) = insertRowKnot(grid, knots, degree, target)
            grid = nextGrid
            knots = nextKnots
        }
    }
    val first = (knots.lastIndexOf(low) - degree).coerceIn(0, grid.lastIndex)
    if (low == high) return listOf(grid[first])
    val last = (knots.indexOf(high) - 1).coerceIn(first, grid.lastIndex)
    return grid.subList(first, last + 1)
}

private fun insertRowKnot(
    grid: List<List<WeightedPoint>>,
    knots: List<Double>,
    degree: Int,
    target: Double,
): Pair<List<List<WeightedPoint>>, List<Double>> {
    val span = knots.indexOfLast { it <= target }.coerceIn(degree, grid.size - 1)
    val nextGrid = List(grid.size + 1) { i ->
        when {
            i <= span - degree -> grid[i]
            i > span -> grid[i - 1]
            else -> {
                val denom = knots[i + degree] - knots[i]
                val share = if (denom > 0.0) (target - knots[i]) / denom else 0.0
                blendRows(grid[i - 1], grid[i], share)
            }
        }
    }
    return nextGrid to (knots.take(span + 1) + target + knots.drop(span + 1))
}

private fun blendRows(prev: List<WeightedPoint>, next: List<WeightedPoint>, share: Double): List<WeightedPoint> {
    val keep = 1.0 - share
    return List(prev.size) { c ->
        val a = prev[c]
        val b = next[c]
        WeightedPoint(a.x * keep + b.x * share, a.y * keep + b.y * share, a.z * keep + b.z * share, a.w * keep + b.w * share)
    }
}

private fun homogeneousBox(grid: List<List<WeightedPoint>>): Aabb {
    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var minZ = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    var maxZ = Double.NEGATIVE_INFINITY
    for (col in grid) {
        for (h in col) {
            val x = h.x / h.w
            val y = h.y / h.w
            val z = h.z / h.w
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
        }
    }
    return Aabb(minX, minY, minZ, maxX, maxY, maxZ)
}

private fun activeSpanRange(pieces: List<Int>, knots: List<Double>, low: Double, high: Double): IntRange? {
    if (pieces.isEmpty()) return null
    val first = firstPieceAtLeast(pieces, knots, low)
    val last = lastPieceAtMost(pieces, knots, high)
    val from = pieces[minOf(first, pieces.lastIndex)]
    val to = pieces[maxOf(last, 0)]
    return minOf(from, to)..maxOf(from, to)
}

private fun firstPieceAtLeast(pieces: List<Int>, knots: List<Double>, value: Double): Int {
    var lo = 0
    var hi = pieces.size
    while (lo < hi) {
        val mid = (lo + hi).ushr(1)
        if (knots[pieces[mid] + 1] >= value) hi = mid else lo = mid + 1
    }
    return lo
}

private fun lastPieceAtMost(pieces: List<Int>, knots: List<Double>, value: Double): Int {
    var lo = 0
    var hi = pieces.size
    while (lo < hi) {
        val mid = (lo + hi).ushr(1)
        if (knots[pieces[mid]] <= value) lo = mid + 1 else hi = mid
    }
    return lo - 1
}
