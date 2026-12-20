package dittocad.kernel.blend

import kotlin.math.abs

internal class SheetControl(val x: Double, val y: Double, val z: Double, val w: Double)

// Project to chord position and height minus depth. Positive Jacobian on the narrowing strip excludes a fold.
internal class SheetProjection(grid: List<List<SheetControl>>) {
    private class Section(row: List<SheetControl>) {
        private val edge = row.last()
        private val mid = row[1]
        val d = edge.y
        val f = edge.z - edge.x
        val h = (mid.z - mid.x - f) / 2.0
        val q = (1.0 - mid.w) / 2.0
    }

    private val rows = grid.map(::Section)

    private fun ratio(value: (Section) -> Double) = rows.maxOf { row ->
        if (row.d > 0.0) abs(value(row)) / row.d else 0.0
    }

    private fun rate(value: (Section) -> Double) = rows.zipWithNext { a, b -> value(b) - value(a) }

    private fun regular(): Boolean {
        val widths = rows.dropLast(1).all { it.d > 0.0 } && rows.last().d >= 0.0
        val either = rows.last().let { it.d > 0.0 || (it.h == 0.0 && it.q == 0.0) }
        return widths && either && rate(Section::d).all { it <= 0.0 }
    }

    // At chord parameter t, homogeneous coordinates are (f + k h, d t, 1 - k q) with k = 1 - t squared.
    fun oneToOne(): Boolean {
        if (!regular()) return false
        val weight = 1.0 - 2.0 * maxOf(0.0, rows.maxOf(Section::q))
        val rise = minOf(rate(Section::f).min(), rate { it.f + it.h }.min())
        val f = rows.maxOf { abs(it.f) }
        val h = rows.maxOf { abs(it.h) }
        val contraction = -2.0 * rate(Section::d).min() * (ratio(Section::h) + f * ratio(Section::q))
        val angle = rate(Section::q).maxOf { abs(it) } * (f + 2.0 * h)
        return weight > 0.0 && rise * weight > contraction + angle
    }
}
