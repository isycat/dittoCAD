package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb

/**
 * A box holding this surface over `[uLow, uHigh] x [vLow, vHigh]`, from the control points of the surface clipped to
 * that rectangle by knot insertion; null where the surface closes round a period.
 */
internal fun BSplineSurface.boxOver(uLow: Double, uHigh: Double, vLow: Double, vHigh: Double): Aabb? {
    if (periodU != null || periodV != null) return null
    val fromU = basisU.from
    val toU = basisU.to
    val fromV = basisV.from
    val toV = basisV.to
    val u0 = uLow.coerceIn(fromU, toU)
    val u1 = uHigh.coerceIn(fromU, toU)
    val v0 = vLow.coerceIn(fromV, toV)
    val v1 = vHigh.coerceIn(fromV, toV)
    val wholeU = u0 <= fromU && u1 >= toU
    val wholeV = v0 <= fromV && v1 >= toV
    return when {
        u1 < u0 || v1 < v0 -> null
        wholeU && wholeV -> hull
        else -> clippedBox(u0, u1, v0, v1)
    }
}

private fun BSplineSurface.clippedBox(u0: Double, u1: Double, v0: Double, v1: Double): Aabb? {
    val piecesU = basisU.pieces
    val piecesV = basisV.pieces
    if (piecesU.isEmpty() || piecesV.isEmpty()) return null
    val rawU0 = piecesU[minOf(firstPieceAtLeast(piecesU, knotsU, u0), piecesU.lastIndex)]
    val rawU1 = piecesU[maxOf(lastPieceAtMost(piecesU, knotsU, u1), 0)]
    val spanUFirst = minOf(rawU0, rawU1)
    val spanULast = maxOf(rawU0, rawU1)
    val rawV0 = piecesV[minOf(firstPieceAtLeast(piecesV, knotsV, v0), piecesV.lastIndex)]
    val rawV1 = piecesV[maxOf(lastPieceAtMost(piecesV, knotsV, v1), 0)]
    val spanVFirst = minOf(rawV0, rawV1)
    val spanVLast = maxOf(rawV0, rawV1)
    val rowStart = spanUFirst - degreeU
    val colStart = spanVFirst - degreeV
    val rows = spanULast - rowStart + 1
    val cols = spanVLast - colStart + 1
    SplineWork.boxControls += rows.toLong() * cols.toLong()
    val scratch = boxClipScratch.get()
    val uKnotsLen = spanULast + degreeU + 2 - rowStart
    val vKnotsLen = spanVLast + degreeV + 2 - colStart
    val maxRowsU = rows + 2 * degreeU
    val maxRowsV = cols + 2 * degreeV
    val stride = 2 + 2
    scratch.ensure(maxOf(maxRowsU * cols, maxRowsV * maxRowsU) * stride, maxOf(uKnotsLen + 2 * degreeU, vKnotsLen + 2 * degreeV))
    liftPatch(scratch.gridA, rowStart, rows, colStart, cols)
    copyKnots(knotsU, rowStart, uKnotsLen, scratch.knotsA)
    scratch.begin(rows, uKnotsLen)
    scratch.clipRows(cols, degreeU, u0, u1)
    val clippedU = scratch.lastRow - scratch.firstRow + 1
    scratch.transposeClipped(cols, clippedU)
    copyKnots(knotsV, colStart, vKnotsLen, scratch.knotsA)
    scratch.begin(cols, vKnotsLen)
    scratch.clipRows(clippedU, degreeV, v0, v1)
    return scratch.homogeneousBox(clippedU)
}

private fun BSplineSurface.liftPatch(out: DoubleArray, rowStart: Int, rows: Int, colStart: Int, cols: Int) {
    val stride = 2 + 2
    val wOffset = 2 + 1
    for (r in 0 until rows) {
        val row = net[rowStart + r]
        val wRow = weights?.get(rowStart + r)
        val rowBase = r * cols * stride
        for (c in 0 until cols) {
            val p = row[colStart + c]
            val w = wRow?.get(colStart + c) ?: 1.0
            val idx = rowBase + c * stride
            out[idx] = p.x * w
            out[idx + 1] = p.y * w
            out[idx + 2] = p.z * w
            out[idx + wOffset] = w
        }
    }
}

private fun copyKnots(knots: List<Double>, start: Int, count: Int, out: DoubleArray) {
    for (i in 0 until count) out[i] = knots[start + i]
}

private class BoxClipScratch {
    var gridA = DoubleArray(0)
    var gridB = DoubleArray(0)
    var knotsA = DoubleArray(0)
    var knotsB = DoubleArray(0)
    var activeGrid = gridA
    var firstRow = 0
    var lastRow = 0
    private var srcGrid = gridA
    private var dstGrid = gridB
    private var srcKnots = knotsA
    private var dstKnots = knotsB
    private var rows = 0
    private var knotCount = 0

    fun ensure(gridSize: Int, knotsSize: Int) {
        if (gridA.size < gridSize) {
            gridA = DoubleArray(gridSize)
            gridB = DoubleArray(gridSize)
        }
        if (knotsA.size < knotsSize) {
            knotsA = DoubleArray(knotsSize)
            knotsB = DoubleArray(knotsSize)
        }
    }

    fun begin(startRows: Int, startKnots: Int) {
        srcGrid = gridA
        dstGrid = gridB
        srcKnots = knotsA
        dstKnots = knotsB
        rows = startRows
        knotCount = startKnots
    }

    fun clipRows(cols: Int, degree: Int, low: Double, high: Double) {
        for (step in 0 until 2) {
            val target = if (step == 0) low else high
            val need = (degree - countEqual(srcKnots, knotCount, target)).coerceAtLeast(0)
            repeat(need) { insertKnot(cols, degree, target) }
        }
        activeGrid = srcGrid
        firstRow = (lastIndexOf(srcKnots, knotCount, low) - degree).coerceIn(0, rows - 1)
        lastRow = if (low == high) firstRow else (firstIndexOf(srcKnots, knotCount, high) - 1).coerceIn(firstRow, rows - 1)
    }

    private fun insertKnot(cols: Int, degree: Int, target: Double) {
        val span = lastAtMost(srcKnots, knotCount, target).coerceIn(degree, rows - 1)
        val stride = 2 + 2
        val rowWidth = cols * stride
        val lowKeep = (span - degree + 1).coerceAtLeast(0)
        srcGrid.copyInto(dstGrid, 0, 0, lowKeep * rowWidth)
        for (i in lowKeep..span) {
            val denom = srcKnots[i + degree] - srcKnots[i]
            val share = if (denom > 0.0) (target - srcKnots[i]) / denom else 0.0
            val keep = 1.0 - share
            val prevBase = (i - 1) * rowWidth
            val currBase = i * rowWidth
            for (k in 0 until rowWidth) dstGrid[currBase + k] = srcGrid[prevBase + k] * keep + srcGrid[currBase + k] * share
        }
        if (span + 1 <= rows) {
            srcGrid.copyInto(dstGrid, (span + 1) * rowWidth, span * rowWidth, rows * rowWidth)
        }
        srcKnots.copyInto(dstKnots, 0, 0, span + 1)
        dstKnots[span + 1] = target
        srcKnots.copyInto(dstKnots, span + 2, span + 1, knotCount)
        rows++
        knotCount++
        val tmpGrid = srcGrid
        srcGrid = dstGrid
        dstGrid = tmpGrid
        val tmpKnots = srcKnots
        srcKnots = dstKnots
        dstKnots = tmpKnots
    }

    fun transposeClipped(cols: Int, clippedRows: Int) {
        val stride = 2 + 2
        val wOffset = 2 + 1
        val src = activeGrid
        val dst = if (src === gridA) gridB else gridA
        for (c in 0 until cols) {
            for (r in 0 until clippedRows) {
                val srcIdx = ((firstRow + r) * cols + c) * stride
                val dstIdx = (c * clippedRows + r) * stride
                dst[dstIdx] = src[srcIdx]
                dst[dstIdx + 1] = src[srcIdx + 1]
                dst[dstIdx + 2] = src[srcIdx + 2]
                dst[dstIdx + wOffset] = src[srcIdx + wOffset]
            }
        }
        if (dst !== gridA) dst.copyInto(gridA, 0, 0, cols * clippedRows * stride)
    }

    fun homogeneousBox(cols: Int): Aabb {
        val stride = 2 + 2
        val wOffset = 2 + 1
        val grid = activeGrid
        var minX = Double.POSITIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var minZ = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        var maxZ = Double.NEGATIVE_INFINITY
        for (r in firstRow..lastRow) {
            val rowBase = r * cols * stride
            for (c in 0 until cols) {
                val idx = rowBase + c * stride
                val w = grid[idx + wOffset]
                val x = grid[idx] / w
                val y = grid[idx + 1] / w
                val z = grid[idx + 2] / w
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
}

private fun countEqual(knots: DoubleArray, count: Int, target: Double): Int {
    var hits = 0
    for (i in 0 until count) if (knots[i] == target) hits++
    return hits
}

private fun lastIndexOf(knots: DoubleArray, count: Int, target: Double): Int {
    for (i in count - 1 downTo 0) if (knots[i] == target) return i
    return -1
}

private fun firstIndexOf(knots: DoubleArray, count: Int, target: Double): Int {
    for (i in 0 until count) if (knots[i] == target) return i
    return -1
}

private fun lastAtMost(knots: DoubleArray, count: Int, target: Double): Int {
    for (i in count - 1 downTo 0) if (knots[i] <= target) return i
    return -1
}

private val boxClipScratch = perThread { BoxClipScratch() }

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
