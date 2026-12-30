package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.spanAlong
import kotlin.math.abs

// Each row's projected controls interpolate the two outer rows, in order, within a measured error.
internal class StripProjection(private val origin: Vec3, private val axis: Vec3, private val tolerance: Tolerance) {
    private fun along(p: Vec3) = (p - origin) dot axis

    private class Row(val fraction: Double, val error: Double)

    private class Net(private val surface: BSplineSurface, private val across: Boolean) {
        val rows = if (across) surface.net.first().indices else surface.net.indices
        val columns = if (across) surface.net.indices else surface.net.first().indices

        fun point(i: Int, j: Int): Vec3 = if (across) surface.net[j][i] else surface.net[i][j]

        fun ratio(i: Int, j: Int): Double {
            val w = surface.weights ?: return 1.0
            return if (across) w[j][i] / w[j][0] else w[i][j] / w[0][j]
        }

        fun clamped(): Boolean {
            val knots = if (across) surface.knotsV else surface.knotsU
            val degree = if (across) surface.degreeV else surface.degreeU
            return knots[degree] == knots.first() && knots[knots.lastIndex - degree] == knots.last()
        }
    }

    private fun weightError(surface: Net, index: Int, row: List<Double>): Double {
        var minR = Double.POSITIVE_INFINITY
        var maxR = Double.NEGATIVE_INFINITY
        var minV = Double.POSITIVE_INFINITY
        var maxV = Double.NEGATIVE_INFINITY
        for (j in row.indices) {
            val r = surface.ratio(index, j)
            if (r < minR) minR = r
            if (r > maxR) maxR = r
            val v = row[j]
            if (v < minV) minV = v
            if (v > maxV) maxV = v
        }
        return (maxR / minR - 1.0) * (maxV - minV)
    }

    private fun estimate(surface: Net, net: List<List<Double>>, extreme: Int): List<Row> {
        val first = net.first()
        val last = net.last()
        val delta = last[extreme] - first[extreme]
        return net.mapIndexed { i, row ->
            val t = (row[extreme] - first[extreme]) / delta
            val residual = row.indices.maxOf { j -> abs(row[j] - first[j] - t * (last[j] - first[j])) }
            Row(t, residual + weightError(surface, i, row))
        }
    }

    private fun regular(net: Net, i: Int): Boolean = net.columns.any { net.point(i, it).distanceTo(net.point(i, 0)) > tolerance.linear }

    // Fixing the other parameter, a positive rational basis preserves the order of the interpolants.
    private fun excess(surface: Net): Double? {
        if (!surface.clamped() || !regular(surface, 0) || !regular(surface, surface.rows.last)) return null
        val net = surface.rows.map { i -> surface.columns.map { j -> along(surface.point(i, j)) } }
        val firstRow = net.first()
        val lastRow = net.last()
        var extreme = 0
        var maxSpan = -1.0
        for (j in firstRow.indices) {
            val diff = abs(firstRow[j] - lastRow[j])
            if (diff > maxSpan) {
                maxSpan = diff
                extreme = j
            }
        }
        if (maxSpan <= tolerance.linear) return null
        val path = estimate(surface, net, extreme)
        var maxError = Double.NEGATIVE_INFINITY
        for (i in path.indices) {
            val err = path[i].error
            if (!err.isFinite() || (i > 0 && path[i - 1].fraction > path[i].fraction)) return null
            if (err > maxError) maxError = err
        }
        return 2 * maxError + tolerance.linear
    }

    fun excess(surface: BSplineSurface): Double? {
        val u = if (surface.periodU == null) excess(Net(surface, false)) else null
        val v = if (surface.periodV == null) excess(Net(surface, true)) else null
        return listOfNotNull(u, v).minOrNull()
    }

    private fun span(face: Face): Pair<Double, Double> {
        val zero = origin dot axis
        val known = face.spanAlong(axis)
        if (known != null) return (known.start - zero) to (known.endInclusive - zero)
        val box = -face.extent.reachAlong(origin, -axis) to face.extent.reachAlong(origin, axis)
        val error = (face.surface as? BSplineSurface)?.let { excess(it) }
        if (error == null || face.edges.isEmpty()) return box
        val (rimMin, rimMax) = rimBounds(face.edges)
        val slack = error + face.reach
        return maxOf(box.first, rimMin - slack) to minOf(box.second, rimMax + slack)
    }

    private fun rimBounds(edges: List<Edge>): Pair<Double, Double> {
        var minVal = Double.POSITIVE_INFINITY
        var maxVal = Double.NEGATIVE_INFINITY
        val axisList = listOf(axis)
        for (edge in edges) {
            val s = along(edge.startVertex.position)
            val e = along(edge.endVertex.position)
            minVal = minOf(minVal, minOf(s, e))
            maxVal = maxOf(maxVal, maxOf(s, e))
            for (t in edge.curve.outermost(axisList, edge.start, edge.end)) {
                val v = along(edge.curve.point(t))
                if (v < minVal) minVal = v
                if (v > maxVal) maxVal = v
            }
        }
        return minVal to maxVal
    }

    fun of(lump: Body): Pair<Double, Double> {
        var low = Double.POSITIVE_INFINITY
        var high = Double.NEGATIVE_INFINITY
        for (face in lump.faces) {
            val (a, b) = span(face)
            if (a < low) low = a
            if (b > high) high = b
        }
        return low to high
    }

    private fun refined(
        boxes: List<Pair<Double, Double>>,
        order: List<Int>,
        selected: Set<Int>,
        project: (Int) -> Pair<Double, Double>,
    ): List<Pair<Double, Double>> {
        val uncertain = uncertainFlags(boxes, order, selected)
        if (uncertain == null) return boxes
        return boxes.mapIndexed { i, box ->
            if (!uncertain[i]) return@mapIndexed box
            val (from, to) = project(i)
            val low = maxOf(from, box.first)
            val high = minOf(to, box.second)
            if (low <= high) low to high else box
        }
    }

    private fun uncertainFlags(boxes: List<Pair<Double, Double>>, order: List<Int>, selected: Set<Int>): BooleanArray? {
        val n = order.size
        val before = DoubleArray(n + 1)
        val behind = DoubleArray(n + 1)
        val ahead = DoubleArray(n + 1)
        before[0] = Double.NEGATIVE_INFINITY
        behind[0] = Double.NEGATIVE_INFINITY
        ahead[n] = Double.POSITIVE_INFINITY
        for (place in 0 until n) {
            val i = order[place]
            val hi = boxes[i].second
            before[place + 1] = maxOf(before[place], hi)
            behind[place + 1] = if (i in selected) maxOf(behind[place], hi) else behind[place]
        }
        for (place in n - 1 downTo 0) {
            val i = order[place]
            ahead[place] = if (i in selected) boxes[i].first else ahead[place + 1]
        }
        val uncertain = BooleanArray(boxes.size)
        var anyUncertain = false
        for (place in 0 until n) {
            val i = order[place]
            val adjacent = if (place + 1 < n) boxes[order[place + 1]].first else Double.POSITIVE_INFINITY
            val lower = if (i in selected) before[place] else behind[place]
            val upper = if (i in selected) adjacent else ahead[place + 1]
            if (boxes[i].first <= lower || boxes[i].second >= upper) {
                uncertain[i] = true
                anyUncertain = true
            }
        }
        return if (anyUncertain) uncertain else null
    }

    fun reaches(
        lumps: List<Body>,
        pieces: List<Wedge>,
        on: List<List<Int>>,
        beside: List<Vec3>,
        stopsAt: (Wedge, Vertex) -> Boolean,
    ): List<Pair<Double, Double>> {
        val wedge = pieces.first()
        val boxes = lumps.map { lump -> lump.box.corners.map(::along).let { it.min() to it.max() } }
        // A lump another of a corner's fillets runs through is that fillet's to cut, and may lie beside this one's.
        val wanted = on.flatten().toSet()
        val others = lumps.indices.filter { index ->
            index !in wanted && beside.any { lumps[index].bounds.contains(it, tolerance.linear) }
        }.toSet()
        val spans = spaces(boxes, boxes.indices.filterNot { it in others }, wanted) { of(lumps[it]) }
        return pieces.indices.flatMap { piece -> on[piece].map { pieces[piece] to it } }.map { (piece, index) ->
            val (from, to, before, after) = spans.getValue(index)
            if (before <= 0.0 || after <= 0.0) {
                fail(
                    FailureKind.UNSUPPORTED_GEOMETRY,
                    "a blend past pieces of the body that lie side by side along its edge is not built yet",
                    listOf(wedge.edge.midpoint),
                    listOf(wedge.first.name, wedge.second.name),
                )
            }
            // Where the edge runs on into an arc blended with it, the arc's own cutter takes over at the edge's end.
            val ends = listOf(piece.edge.startVertex, piece.edge.endVertex).sortedBy { along(it.position) }
            val (first, last) = ends.map { end -> along(end.position).takeIf { stopsAt(piece, end) } }
            (first ?: (from - minOf(before, wedge.size))) to (last ?: (to + minOf(after, wedge.size)))
        }
    }

    data class Span(val from: Double, val to: Double, val before: Double, val after: Double)

    fun spaces(
        boxes: List<Pair<Double, Double>>,
        indices: List<Int>,
        selected: Set<Int>,
        project: (Int) -> Pair<Double, Double>,
    ): Map<Int, Span> {
        val earlier = indices.sortedBy { boxes[it].first }
        val spans = refined(boxes, earlier, selected, project)
        val order = if (spans === boxes) earlier else earlier.sortedBy { spans[it].first }
        // The next start is the nearest on the right. A long piece on the left can cover shorter ones after it.
        val behind = order.runningFold(Double.NEGATIVE_INFINITY) { furthest, i -> maxOf(furthest, spans[i].second) }
        return order.mapIndexedNotNull { i, index ->
            if (index !in selected) return@mapIndexedNotNull null
            val (from, to) = spans[index]
            val next = order.getOrNull(i + 1)?.let { spans[it].first } ?: Double.POSITIVE_INFINITY
            index to Span(from, to, (from - behind[i]) / 2, (next - to) / 2)
        }.toMap()
    }
}
