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
        val ratios = row.indices.map { j -> surface.ratio(index, j) }
        return (ratios.max() / ratios.min() - 1.0) * (row.max() - row.min())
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
        val span = net.first().zip(net.last()) { a, b -> abs(a - b) }
        val extreme = span.indices.maxBy { span[it] }
        if (span[extreme] <= tolerance.linear) return null
        val path = estimate(surface, net, extreme)
        val ordered = path.all { it.error.isFinite() } && path.zipWithNext().all { (a, b) -> a.fraction <= b.fraction }
        return if (ordered) 2 * path.maxOf(Row::error) + tolerance.linear else null
    }

    fun excess(surface: BSplineSurface): Double? {
        val u = if (surface.periodU == null) excess(Net(surface, false)) else null
        val v = if (surface.periodV == null) excess(Net(surface, true)) else null
        return listOfNotNull(u, v).minOrNull()
    }

    private fun extremes(edge: Edge): List<Double> {
        val points = edge.curve.outermost(listOf(axis), edge.start, edge.end)
        return points.map { along(edge.curve.point(it)) } + along(edge.startVertex.position) + along(edge.endVertex.position)
    }

    private fun span(face: Face): Pair<Double, Double> {
        val zero = origin dot axis
        val known = face.spanAlong(axis)
        if (known != null) return (known.start - zero) to (known.endInclusive - zero)
        val box = -face.extent.reachAlong(origin, -axis) to face.extent.reachAlong(origin, axis)
        val error = (face.surface as? BSplineSurface)?.let { excess(it) }
        if (error == null || face.edges.isEmpty()) return box
        val rim = face.edges.flatMap(::extremes)
        val slack = error + face.reach
        return maxOf(box.first, rim.min() - slack) to minOf(box.second, rim.max() + slack)
    }

    fun of(lump: Body): Pair<Double, Double> {
        val spans = lump.faces.map(::span)
        return spans.minOf { it.first } to spans.maxOf { it.second }
    }

    private fun refined(
        boxes: List<Pair<Double, Double>>,
        order: List<Int>,
        selected: Set<Int>,
        project: (Int) -> Pair<Double, Double>,
    ): List<Pair<Double, Double>> {
        val before = order.runningFold(Double.NEGATIVE_INFINITY) { furthest, i -> maxOf(furthest, boxes[i].second) }
        val behind = order.runningFold(Double.NEGATIVE_INFINITY) { far, i ->
            if (i in selected) maxOf(far, boxes[i].second) else far
        }
        val ahead = order.asReversed().runningFold(Double.POSITIVE_INFINITY) { closest, i ->
            if (i in selected) boxes[i].first else closest
        }.asReversed()
        val uncertain = order.filterIndexed { place, i ->
            val adjacent = order.getOrNull(place + 1)?.let { boxes[it].first } ?: Double.POSITIVE_INFINITY
            val lower = if (i in selected) before[place] else behind[place]
            val upper = if (i in selected) adjacent else ahead[place + 1]
            boxes[i].first <= lower || boxes[i].second >= upper
        }.toSet()
        if (uncertain.isEmpty()) return boxes
        return boxes.mapIndexed { i, box ->
            if (i !in uncertain) return@mapIndexed box
            val (from, to) = project(i)
            val low = maxOf(from, box.first)
            val high = minOf(to, box.second)
            if (low <= high) low to high else box
        }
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
