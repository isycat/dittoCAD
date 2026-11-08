package dittocad.viewport

import dittocad.kernel.math.Vec3
import kotlin.math.max

/**
 * Paints strokes as lines [Look.lineWidth] pixels wide. The middle of each line is solid and its sides fade to
 * nothing over a pixel, so a line is smooth at any angle without multisampling. A line is squared off at an edge's
 * own ends, and butted where a stroke was split, so the pieces of one edge meet without overlapping.
 */
internal class StrokePainter(private val view: View, private val look: Look) {
    private val half = look.lineWidth / 2
    private val solid = max(0.0, half - FADE / 2)
    private val outer = half + FADE / 2

    // From one side of the line to the other: the offsets of its four rows of corners, and their opacity.
    private val offsets = doubleArrayOf(outer, solid, -solid, -outer)
    private val opacity = doubleArrayOf(0.0, 1.0, 1.0, 0.0)

    fun paint(stroke: Stroke, out: Out) {
        val (from, to) = visiblePart(stroke) ?: return
        val (ax, ay) = view.pixel(from)
        val (bx, by) = view.pixel(to)
        val length = lengthOf(bx - ax, by - ay)
        if (length < SHORTEST) return
        val along = Pair((bx - ax) / length, (by - ay) / length)
        val start = if (stroke.capsFrom) ax - along.first * half.toFloat() to ay - along.second * half.toFloat() else ax to ay
        val end = if (stroke.capsTo) bx + along.first * half.toFloat() to by + along.second * half.toFloat() else bx to by
        val line = Line(start, end, -along.second to along.first, colorOf(stroke))
        for (row in 0 until offsets.size - 1) {
            if (offsets[row] != offsets[row + 1]) band(line, row, out)
        }
    }

    /** A line in pixels: where it starts and ends, the unit vector across it, and its colour. */
    private class Line(val start: Pair<Float, Float>, val end: Pair<Float, Float>, val across: Pair<Float, Float>, val color: Int)

    /** One band of [line], between rows [row] and [row] + 1, as two triangles. */
    private fun band(line: Line, row: Int, out: Out) {
        fun corner(at: Pair<Float, Float>, which: Int) = out.corner(
            at.first + line.across.first * offsets[which].toFloat(),
            at.second + line.across.second * offsets[which].toFloat(),
            withAlpha(line.color, opacity[which]),
        )
        corner(line.start, row)
        corner(line.start, row + 1)
        corner(line.end, row + 1)
        out.triangle(0)
        corner(line.start, row)
        corner(line.end, row + 1)
        corner(line.end, row)
        out.triangle(0)
    }

    /** The part of [stroke] in front of the eye's near plane, or null where none of it is. */
    private fun visiblePart(stroke: Stroke): Pair<Vec3, Vec3>? {
        val (from, to) = stroke.from to stroke.to
        val (seesFrom, seesTo) = view.sees(from) to view.sees(to)
        if (!seesFrom && !seesTo) return null
        if (seesFrom && seesTo) return from to to
        val depthFrom = (from - view.eye) dot view.forward
        val depthTo = (to - view.eye) dot view.forward
        val cut = from + (to - from) * ((view.near - depthFrom) / (depthTo - depthFrom))
        return if (seesFrom) from to cut else cut to to
    }

    /** The edges' colour, tinted by the strongest mark on the faces the stroke bounds. */
    private fun colorOf(stroke: Stroke): Int {
        val mark = stroke.faces.asList().mapNotNull { look.marks.getOrNull(it) }.maxByOrNull { it.weight }
        val base = look.edges.argb()
        return mark?.let { blend(base, it) } ?: base
    }

    private companion object {
        // Over how many pixels a line's sides fade out.
        const val FADE = 1.0

        // A stroke shorter than this, in pixels, is too short to show.
        const val SHORTEST = 1e-3f
    }
}
