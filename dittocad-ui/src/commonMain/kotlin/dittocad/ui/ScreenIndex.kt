package dittocad.ui

import androidx.compose.ui.geometry.Offset
import dittocad.kernel.math.Vec3
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Where [aim] draws [vertices] and the pieces of [edges] on the screen, sorted into square cells: so the pointer asks
 * after only what is drawn near it, not after everything there is (the Wabeco file has tens of thousands of each). Made
 * once for an aim, which is made once for a camera, and asked as often as the pointer moves. What it answers is a
 * superset, in the order given, of what is within reach: the caller measures each exactly as before. The cells are flat
 * arrays filled in two passes, counting and then placing, so making it after the view turns costs no frame's worth of
 * maps and boxed numbers.
 */
internal class ScreenIndex(val aim: Aim, vertices: List<Vec3>, edges: List<List<Vec3>>) {
    // The image's cells, with a ring of cells round it holding what lies off its edges.
    private val columns = cell(aim.size.first.toFloat()) + 1 + 2 * MARGIN
    private val rows = cell(aim.size.second.toFloat()) + 1 + 2 * MARGIN
    private val vertexCells = Cells()
    private val edgeCells = Cells()

    // Edges with a piece not wholly in front of the eye, or drawn across more cells than any pointer needs: always asked
    // after.
    private val everywhere = ArrayList<Int>()

    init {
        val drawn = vertices.map(::pixelOf)
        for (pass in 0..1) {
            drawn.forEachIndexed { index, at -> at?.let { vertexCells.mark(cellIndexOf(cell(it.x), cell(it.y)), index, pass) } }
            vertexCells.endPass(pass)
        }
        val pieces = edges.map { points -> points.map(::pixelOf) }
        for (pass in 0..1) {
            pieces.forEachIndexed { index, points -> place(index, points, pass) }
            edgeCells.endPass(pass)
        }
    }

    /** The indices of the vertices drawn within [reach] pixels of [pixel], and perhaps some further, in order. */
    fun verticesNear(pixel: Offset, reach: Float): IntArray = near(vertexCells, pixel, reach, emptyList())

    /** The indices of the edges with a piece drawn within [reach] pixels of [pixel], and perhaps some further, in order. */
    fun edgesNear(pixel: Offset, reach: Float): IntArray = near(edgeCells, pixel, reach, everywhere)

    private fun near(cells: Cells, pixel: Offset, reach: Float, always: List<Int>): IntArray {
        val found = HashSet<Int>(always)
        val (left, right) = clampColumn(cell(pixel.x - reach)) to clampColumn(cell(pixel.x + reach))
        val (top, bottom) = clampRow(cell(pixel.y - reach)) to clampRow(cell(pixel.y + reach))
        for (x in left..right) for (y in top..bottom) cells.forEachIn(cellIndexOf(x, y)) { found += it }
        return found.toIntArray().apply { sort() }
    }

    /**
     * Marks [edge], whose points are drawn at [points], in every cell its pieces' boxes on the screen cover, as [pass]
     * counts or places. A piece's nearest point to a ray through the pointer is on the piece, and so drawn on the
     * piece's line on the screen, within its box: never in a cell left out.
     */
    private fun place(edge: Int, points: List<Offset?>, pass: Int) {
        if (points.size < 2) return
        val drawn = points.filterNotNull().takeIf { it.size == points.size }
        if (drawn == null || drawn.zipWithNext().any { (a, b) -> cellsCovered(a, b) > MOST_CELLS }) {
            if (pass == 0) everywhere += edge
            return
        }
        // Each cell once an edge where its pieces cross it one after another.
        var last = -1
        drawn.zipWithNext().forEach { (a, b) -> last = mark(edge, a, b, pass, last) }
    }

    /** Marks [edge] in the cells the piece from [a] to [b] covers, as [pass] counts or places; the last cell marked. */
    private fun mark(edge: Int, a: Offset, b: Offset, pass: Int, after: Int): Int {
        var last = after
        val rowsCovered = clampRow(cell(min(a.y, b.y)))..clampRow(cell(max(a.y, b.y)))
        for (x in clampColumn(cell(min(a.x, b.x)))..clampColumn(cell(max(a.x, b.x)))) {
            rowsCovered.forEach { y ->
                val index = cellIndexOf(x, y)
                if (index != last) edgeCells.mark(index, edge, pass)
                last = index
            }
        }
        return last
    }

    private fun cellsCovered(a: Offset, b: Offset): Long =
        (cell(max(a.x, b.x)) - cell(min(a.x, b.x)) + 1L) * (cell(max(a.y, b.y)) - cell(min(a.y, b.y)) + 1L)

    private fun pixelOf(point: Vec3): Offset? =
        aim.camera.project(point, aim.size.first, aim.size.second)?.pixel?.let { Offset(it.x.toFloat(), it.y.toFloat()) }

    private fun cell(at: Float): Int = floor(at / CELL).toInt()

    private fun clampColumn(column: Int) = column.coerceIn(-MARGIN, columns - 1 - MARGIN)

    private fun clampRow(row: Int) = row.coerceIn(-MARGIN, rows - 1 - MARGIN)

    private fun cellIndexOf(column: Int, row: Int): Int = (clampRow(row) + MARGIN) * columns + clampColumn(column) + MARGIN

    /**
     * What each cell holds, in one flat array: pass 0 counts each cell's entries, pass 1 places them after their
     * cell's start. What lies past the ring round the image is kept in the ring's cells.
     */
    private inner class Cells {
        private val starts = IntArray(columns * rows + 1)
        private var entries = IntArray(0)
        private val filled = IntArray(columns * rows)

        fun mark(cell: Int, entry: Int, pass: Int) {
            if (pass == 0) {
                starts[cell + 1]++
            } else {
                entries[starts[cell] + filled[cell]++] = entry
            }
        }

        fun endPass(pass: Int) {
            if (pass != 0) return
            for (cell in 1 until starts.size) starts[cell] += starts[cell - 1]
            entries = IntArray(starts.last())
        }

        fun forEachIn(cell: Int, each: (Int) -> Unit) {
            for (at in starts[cell] until starts[cell] + filled[cell]) each(entries[at])
        }
    }

    private companion object {
        // A cell's side in pixels: a few times the reach of a pick.
        const val CELL = 32f

        // Cells round the image, holding what is drawn off it.
        const val MARGIN = 1

        // A piece drawn across more cells than this, as one seen end-on from near, is asked after wherever the pointer is.
        const val MOST_CELLS = 4096L
    }
}
