package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import kotlin.math.abs

internal class ExtrudedProfile(private val up: Vec3, private val height: Double, private val tolerance: Tolerance) {
    private val epsilon = tolerance.linear

    fun matches(shape: BSplineSurface, curve: BSplineCurve): Boolean {
        if (shape.weights != null) return false
        val alongU = shape.degreeU == curve.degree && shape.degreeV == 1
        val alongV = shape.degreeV == curve.degree && shape.degreeU == 1
        if (!alongU && !alongV) return false
        val knots = if (alongU) shape.knotsU else shape.knotsV
        val rows = if (alongU) shape.net else shape.net.first().indices.map { j -> shape.net.map { it[j] } }
        return matches(curve, rows, knots) || matches(curve, rows.asReversed(), knots.asReversed())
    }

    private fun matches(curve: BSplineCurve, rows: List<List<Vec3>>, knots: List<Double>): Boolean {
        if (curve.knots.size != knots.size || curve.points.size != rows.size) return false
        val normalized = curve.knots.zip(knots).all { (u, t) ->
            val along = (u - curve.from) / (curve.to - curve.from)
            val across = (t - knots.first()) / (knots.last() - knots.first())
            abs(along - across) <= tolerance.angular
        }
        return normalized && curve.points.zip(rows).all { (p, row) ->
            val low = minOf((row.first() - p) dot up, (row.last() - p) dot up)
            val high = maxOf((row.first() - p) dot up, (row.last() - p) dot up)
            low <= epsilon && high >= height - epsilon && row.all { ((it - p) cross up).length <= epsilon }
        }
    }
}
