package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2

/**
 * A B-spline surface at its spread of parameters ([Basis.samples] each way) and what is laid out round them: how far
 * each point's neighbours lie ([Beside]), the parts of the surface beside each ([SpreadFans]), the boxes of its
 * pieces' rows and columns ([SpreadRows]) and how far a piece's points lie from the spread ([PieceCovers]). All of it
 * is the shape alone, worked out by whichever thread asks first, the same numbers whichever: a surface and its copies
 * share one ([ShapeRead]). Each of a collision search's workers searched its own copy of each surface, and each laid all
 * of this out again.
 */
internal class SpreadShape(basisU: Basis, basisV: Basis, private val evaluate: (Vec2) -> BSplineSurface.Value) {
    private val alongU = basisU.samples.toDoubleArray()
    private val alongV = basisV.samples.toDoubleArray()

    // Each made once by whichever thread asks first: one made at once by two is the same, and either is kept.
    private val known = arrayOfNulls<BSplineSurface.Value>(alongU.size * alongV.size)

    /** The surface at the [i]-th of the spread along u and the [j]-th along v, kept once worked out. */
    fun valueAt(i: Int, j: Int): BSplineSurface.Value {
        val at = i * alongV.size + j
        return known[at] ?: evaluate(Vec2(alongU[i], alongV[j])).also { known[at] = it }
    }

    private val beside by lazy(LazyThreadSafetyMode.PUBLICATION) { Beside(alongU.size, alongV.size) { i, j -> valueAt(i, j).point } }

    val fans by lazy(LazyThreadSafetyMode.PUBLICATION) {
        SpreadFans(basisU, basisV) { i, j, rows, columns ->
            valueAt(i, j).let { layFan(it.point, it.du, it.dv) { take -> beside.eachInTurn(i, j, rows, columns, take) } }
        }
    }

    val rows by lazy(LazyThreadSafetyMode.PUBLICATION) {
        SpreadRows(basisU, basisV, { i, j, _ -> valueAt(i, j).point }, beside::reach)
    }

    /**
     * How far a point of each piece may lie from the nearest of the spread of points, or of the lines, a search starts
     * from: a gap of that spread along u and one along v, where half of each would reach the nearest, measured between
     * neighbours of the spread.
     */
    val covers by lazy(LazyThreadSafetyMode.PUBLICATION) { PieceCovers(basisU, basisV) { i, j -> valueAt(i, j).point } }
}
