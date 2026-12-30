package dittocad.kernel.geometry

import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.nextUp
import kotlin.math.sqrt

/**
 * A B-spline's spread of points, kept ([spreadAt]), each moved along the surface's normal, as an offset's points are:
 * the nearest to a point is found reading only the pieces whose control points' box, [pieces], comes within the nearest
 * yet and the distance moved, with no point of the surface worked out anew. A search of thousands of pieces reads a few.
 */
internal class MovedSpread(
    private val pieces: BoxTree,
    basisU: Basis,
    basisV: Basis,
    private val spreadAt: (Int, Int) -> BSplineSurface.Value,
) {
    private val rows = SpreadRows(basisU, basisV, ::moved) { _, _ -> 0.0 }

    private fun moved(i: Int, j: Int, by: Double): Vec3 {
        MovedSeedWork.pointsMoved++
        val value = spreadAt(i, j)
        val u = value.du
        val v = value.dv
        val cx = u.y * v.z - u.z * v.y
        val cy = u.z * v.x - u.x * v.z
        val cz = u.x * v.y - u.y * v.x
        val length = sqrt(cx * cx + cy * cy + cz * cz)
        val scale = if (length > 0.0) by / length else 0.0
        val pt = value.point
        return Vec3(pt.x + cx * scale, pt.y + cy * scale, pt.z + cz * scale)
    }

    fun nearest(p: Vec3, by: Double): Vec2? {
        val reach = abs(by)
        var ceiling = Double.POSITIVE_INFINITY
        val piece = pieces.nearestByGap(p) { at, _ ->
            MovedSeedWork.piecesRead++
            val distance = rows.least(at, p, ceiling, by) + reach
            // Keep ties after the addition of reach and the squaring of the row bound.
            if (distance < ceiling) ceiling = distance.nextUp()
            distance
        } ?: return null
        return rows.nearest(piece, p, ceiling, by).first
    }
}

/** How many pieces of a surface the search for the nearest of its spread moved along the normal read ([MovedSpread]): counted work. */
object MovedSeedWork {
    var pointsMoved: Long = 0L
        internal set

    var piecesRead: Long = 0L
        internal set
}
