package dittocad.kernel.topology

import dittocad.kernel.check.EIGHT_POINT
import dittocad.kernel.check.FOUR_POINT
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.math.abs

class SolidIndex(solids: List<PlacedSolid>) {
    internal val solids = solids.filterNot { it.body.isEmpty }
    internal val boxes = BoxTree(this.solids.map { it.bounds })
}

// Both solids answer the same line in their own frames; rigid placement leaves its parameters unchanged.
class PlacedSolid(val body: Body, val at: Transform) {
    private val back = at.inverse()
    internal val bounds get() = at.placed(body.extent)

    internal fun placed(by: Transform) = PlacedSolid(body, by after at)

    internal fun contains(point: Vec3, tolerance: Tolerance) =
        bounds.contains(point, tolerance.linear) && body.locate(back.point(point), tolerance) == Containment.INSIDE

    internal fun spans(origin: Vec3, direction: Vec3, tolerance: Tolerance) =
        body.insideSpans(back.point(origin), back.direction(direction), tolerance)

    internal fun cuts(box: Aabb, axis: Vec3): List<Double> {
        val local = back.placed(box)
        val along = back.direction(axis)
        val shift = at.translation dot axis
        return body.faceTree.overlapping(local, 0.0).flatMap { index ->
            val face = body.faces[index]
            val span = face.spanAlong(along)
            if (span == null) {
                val placed = at.placed(face.extent)
                listOf(placed.min dot axis, placed.max dot axis)
            } else {
                listOf(span.start + shift, span.endInclusive + shift)
            }
        }
    }
}

class PlacedOverlap(private val tolerance: Tolerance = Tolerance.DEFAULT, private val wanted: () -> Boolean = { true }) {
    fun volume(first: SolidIndex, second: SolidIndex, at: Transform, otherAt: Transform): Outcome<Double>? {
        var total = 0.0
        var failure: Outcome.Failed? = null
        first.boxes.overlapping(second.boxes, 0.0, otherAt.inverse() after at) { i, j ->
            when (val result = volume(first.solids[i].placed(at), second.solids[j].placed(otherAt))) {
                is Outcome.Done -> total += result.value
                is Outcome.Failed -> failure = result
                null -> return@overlapping true
            }
            failure != null
        }
        return if (wanted()) failure ?: Outcome.Done(total) else null
    }

    fun volume(a: PlacedSolid, b: PlacedSolid): Outcome<Double>? = outcomeOf {
        val box = a.bounds.intersection(b.bounds)
        if (box.maxX <= box.minX || box.maxY <= box.minY || box.maxZ <= box.minZ) return@outcomeOf 0.0
        val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z).sortedByDescending { box.size dot it }
        val (along, across, up) = axes
        val heights = levels(a, b, box, up)
        val widths = levels(a, b, box, across)
        val areaError = tolerance.linear * (box.size dot along)
        val result = integral(heights, areaError * (box.size dot across)) { z ->
            integral(widths, areaError) { y ->
                val p = up * z + across * y
                length(a, b, p, along)
            }
        }
        if (!wanted()) return null
        result ?: fail(FailureKind.UNCLASSIFIABLE_REGION, "The overlap could not be measured at the model resolution.")
    }

    private fun levels(a: PlacedSolid, b: PlacedSolid, box: Aabb, axis: Vec3): List<Double> {
        val low = box.min dot axis
        val high = box.max dot axis
        val inside = (a.cuts(box, axis) + b.cuts(box, axis)).filter { it > low + tolerance.linear && it < high - tolerance.linear }
        return listOf(low) + inside.distinct().sorted() + high
    }

    private fun length(a: PlacedSolid, b: PlacedSolid, p: Vec3, along: Vec3): Double? {
        val first = a.spans(p, along, tolerance) ?: return null
        if (first.isEmpty()) return 0.0
        val second = b.spans(p, along, tolerance) ?: return null
        return first.sumOf { one ->
            second.sumOf { other ->
                maxOf(0.0, minOf(one.endInclusive, other.endInclusive) - maxOf(one.start, other.start))
            }
        }
    }

    private fun integral(levels: List<Double>, error: Double, value: (Double) -> Double?): Double? =
        levels.zipWithNext().sumOf { (low, high) ->
            // The cubic change of variable has zero slope at either end, removing square roots at silhouettes.
            val width = high - low
            val allowed = error / (levels.size - 1)
            integrate(0.0, 1.0, allowed, tolerance.linear / width) { t ->
                val at = low + width * t * t * (3.0 - 2.0 * t)
                val derivative = width * 6.0 * t * (1.0 - t)
                value(at)?.let { it * derivative }
            } ?: return null
        }

    private fun integrate(low: Double, high: Double, error: Double, resolution: Double, value: (Double) -> Double?): Double? {
        if (!wanted()) return null
        val half = (high - low) / 2
        val middle = low + half
        val coarse = ruled(FOUR_POINT, middle, half, value)
        val fine = ruled(EIGHT_POINT, middle, half, value)
        val settled = fine != null && coarse != null && abs(fine - coarse) <= error
        val smallest = half <= resolution || middle == low || middle == high
        if (settled || smallest) return fine
        return listOf(low to middle, middle to high).sumOf { (from, to) ->
            integrate(from, to, error / 2, resolution, value) ?: return null
        }
    }

    private fun ruled(rule: List<Pair<Double, Double>>, middle: Double, half: Double, value: (Double) -> Double?): Double? =
        half * rule.sumOf { (node, weight) ->
            val left = value(middle - half * node) ?: return null
            val right = value(middle + half * node) ?: return null
            weight * (left + right)
        }
}
