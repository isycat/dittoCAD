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

    // From one side of the line to the other: the offsets of its rows of corners, and their opacity; for the whole line,
    // and for each half, from its middle out.
    private val whole = Rows(doubleArrayOf(outer, solid, -solid, -outer), doubleArrayOf(0.0, 1.0, 1.0, 0.0))
    private val positive = Rows(doubleArrayOf(outer, solid, 0.0), doubleArrayOf(0.0, 1.0, 1.0))
    private val negative = Rows(doubleArrayOf(0.0, -solid, -outer), doubleArrayOf(1.0, 1.0, 0.0))

    /**
     * Paints [stroke] in [color], squared off at its start and end as [capsFrom] and [capsTo] say: the whole line, or where [side]
     * is not zero, the half on the side of the plane it lies along that [side] points out of. That half lies wholly on the plane's side of the line the plane shows as, along that line,
     * even for a piece of the stroke that runs towards the eye and shows as hardly more than a point.
     */
    fun paint(
        stroke: Stroke,
        color: Int,
        out: Out,
        side: Vec3 = Vec3.ZERO,
        capsFrom: Boolean = stroke.capsFrom,
        capsTo: Boolean = stroke.capsTo,
    ) {
        val (from, to) = visiblePart(stroke) ?: return
        val (ax, ay) = view.pixel(from)
        val (bx, by) = view.pixel(to)
        val length = lengthOf(bx - ax, by - ay)
        val toward = ((side dot view.right).toFloat() to -(side dot view.up).toFloat()).let { (x, y) ->
            lengthOf(x, y).takeIf { it > 0f }?.let { x / it to y / it }
        }
        val along = when {
            // Along the plane's line, the way the stroke runs.
            toward != null -> (-toward.second to toward.first).let { (x, y) ->
                if (x * (bx - ax) + y * (by - ay) < 0f) -x to -y else x to y
            }
            length < SHORTEST -> return
            else -> (bx - ax) / length to (by - ay) / length
        }
        val start = if (capsFrom) ax - along.first * half.toFloat() to ay - along.second * half.toFloat() else ax to ay
        val end = if (capsTo) bx + along.first * half.toFloat() to by + along.second * half.toFloat() else bx to by
        val across = -along.second to along.first
        val line = Line(start, end, across, color)
        val rows = when {
            toward == null -> whole
            across.first * toward.first + across.second * toward.second > 0f -> positive
            else -> negative
        }
        for (row in 0 until rows.offsets.size - 1) {
            if (rows.offsets[row] != rows.offsets[row + 1]) band(line, rows, row, out)
        }
    }

    /** A line's rows of corners from one side to the other: how far across each is, and how opaque. */
    private class Rows(val offsets: DoubleArray, val opacity: DoubleArray)

    /** A line in pixels: where it starts and ends, the unit vector across it, and its colour. */
    private class Line(val start: Pair<Float, Float>, val end: Pair<Float, Float>, val across: Pair<Float, Float>, val color: Int)

    /** One band of [line], between [rows]' [row] and [row] + 1, as two triangles. */
    private fun band(line: Line, rows: Rows, row: Int, out: Out) {
        fun corner(at: Pair<Float, Float>, which: Int) = out.corner(
            at.first + line.across.first * rows.offsets[which].toFloat(),
            at.second + line.across.second * rows.offsets[which].toFloat(),
            withAlpha(line.color, rows.opacity[which]),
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
    private companion object {
        // Over how many pixels a line's sides fade out.
        const val FADE = 1.0

        // A stroke shorter than this, in pixels, is too short to show.
        const val SHORTEST = 1e-3f
    }
}

/** The colour [stroke] is painted in with [look]: the edges' own, marked as the most marked of its faces is. */
internal fun colorOf(stroke: Stroke, look: Look): Int {
    val base = look.edges.argb()
    var mark: Mark? = null
    for (face in stroke.faces) {
        val marked = look.marks.getOrNull(face) ?: continue
        if (mark == null || marked.weight > mark.weight) mark = marked
    }
    return mark?.let { blend(base, it) } ?: base
}
