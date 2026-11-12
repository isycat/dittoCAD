package dittocad.viewport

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
     * Paints [stroke], number [code] of its order, in [color], as [halves] says: squared off at its start and end where
     * its caps are, the whole line, or where its side is not zero, the half on the side of the plane it lies along that
     * the side points out of. That half lies wholly on the plane's side of the line the plane shows as, along that
     * line, even for a piece of the stroke that runs towards the eye and shows as hardly more than a point.
     */
    fun paint(stroke: Stroke, color: Int, out: Out, halves: Halves, code: Int) {
        val side = halves.side
        val capsFrom = halves.capsFrom
        val capsTo = halves.capsTo
        if (!ends(stroke)) return
        val dx = bx - ax
        val dy = by - ay
        val length = lengthOf(dx, dy)
        // Where the stroke is painted by halves, the way out of the plane on the screen.
        var towardX = (side.x * view.right.x + side.y * view.right.y + side.z * view.right.z).toFloat()
        var towardY = -(side.x * view.up.x + side.y * view.up.y + side.z * view.up.z).toFloat()
        val towardLength = lengthOf(towardX, towardY)
        val halves = towardLength > 0f
        var alongX: Float
        var alongY: Float
        if (halves) {
            towardX /= towardLength
            towardY /= towardLength
            // Along the plane's line, the way the stroke runs.
            alongX = -towardY
            alongY = towardX
            if (alongX * dx + alongY * dy < 0f) {
                alongX = -alongX
                alongY = -alongY
            }
        } else {
            if (length < SHORTEST) return
            alongX = dx / length
            alongY = dy / length
        }
        val h = half.toFloat()
        val startX = if (capsFrom) ax - alongX * h else ax
        val startY = if (capsFrom) ay - alongY * h else ay
        val endX = if (capsTo) bx + alongX * h else bx
        val endY = if (capsTo) by + alongY * h else by
        val acrossX = -alongY
        val acrossY = alongX
        val rows = when {
            !halves -> whole
            acrossX * towardX + acrossY * towardY > 0f -> positive
            else -> negative
        }
        for (row in 0 until rows.offsets.size - 1) {
            if (rows.offsets[row] == rows.offsets[row + 1]) continue
            val near = rows.offsets[row].toFloat()
            val far = rows.offsets[row + 1].toFloat()
            val nearColor = withAlpha(color, rows.opacity[row])
            val farColor = withAlpha(color, rows.opacity[row + 1])
            val nearAlpha = rows.opacity[row].toFloat()
            val farAlpha = rows.opacity[row + 1].toFloat()
            val source = -1 - code
            // One band of the line, between two rows of corners, as two triangles.
            out.corner(startX + acrossX * near, startY + acrossY * near, nearColor, source, nearAlpha)
            out.corner(startX + acrossX * far, startY + acrossY * far, farColor, source, farAlpha)
            out.corner(endX + acrossX * far, endY + acrossY * far, farColor, source, farAlpha)
            out.triangle(0)
            out.corner(startX + acrossX * near, startY + acrossY * near, nearColor, source, nearAlpha)
            out.corner(endX + acrossX * far, endY + acrossY * far, farColor, source, farAlpha)
            out.corner(endX + acrossX * near, endY + acrossY * near, nearColor, source, nearAlpha)
            out.triangle(0)
        }
    }

    /** A line's rows of corners from one side to the other: how far across each is, and how opaque. */
    private class Rows(val offsets: DoubleArray, val opacity: DoubleArray)

    // The ends of the stroke last given to [ends] on the screen, in pixels.
    private var ax = 0f
    private var ay = 0f
    private var bx = 0f
    private var by = 0f

    /**
     * Puts the part of [stroke] in front of the eye's near plane on the screen, in [ax], [ay], [bx] and [by]; false
     * where none of it is in front, or all of it is off one side of the image, where none of the line can show.
     */
    private fun ends(stroke: Stroke): Boolean {
        val from = stroke.from
        val to = stroke.to
        val depthFrom = view.depthOf(from.x, from.y, from.z)
        val depthTo = view.depthOf(to.x, to.y, to.z)
        val seesFrom = depthFrom > view.near
        val seesTo = depthTo > view.near
        if (!seesFrom && !seesTo) return false
        if (seesFrom && seesTo) {
            ax = view.pixelX(from.x, from.y, from.z, depthFrom)
            ay = view.pixelY(from.x, from.y, from.z, depthFrom)
            bx = view.pixelX(to.x, to.y, to.z, depthTo)
            by = view.pixelY(to.x, to.y, to.z, depthTo)
        } else {
            val fraction = (view.near - depthFrom) / (depthTo - depthFrom)
            val cutX = from.x + (to.x - from.x) * fraction
            val cutY = from.y + (to.y - from.y) * fraction
            val cutZ = from.z + (to.z - from.z) * fraction
            val cutDepth = view.depthOf(cutX, cutY, cutZ)
            if (seesFrom) {
                ax = view.pixelX(from.x, from.y, from.z, depthFrom)
                ay = view.pixelY(from.x, from.y, from.z, depthFrom)
                bx = view.pixelX(cutX, cutY, cutZ, cutDepth)
                by = view.pixelY(cutX, cutY, cutZ, cutDepth)
            } else {
                ax = view.pixelX(cutX, cutY, cutZ, cutDepth)
                ay = view.pixelY(cutX, cutY, cutZ, cutDepth)
                bx = view.pixelX(to.x, to.y, to.z, depthTo)
                by = view.pixelY(to.x, to.y, to.z, depthTo)
            }
        }
        // As far as a line's side and its square end can reach past its ends.
        val reach = (outer + half).toFloat()
        return !beyond(ax, bx, view.width, reach) && !beyond(ay, by, view.height, reach)
    }

    /** Whether two coordinates across the image, [size] wide that way, are both more than [reach] off the same side. */
    private fun beyond(p: Float, q: Float, size: Float, reach: Float): Boolean = maxOf(p, q) < -reach || minOf(p, q) > size + reach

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
