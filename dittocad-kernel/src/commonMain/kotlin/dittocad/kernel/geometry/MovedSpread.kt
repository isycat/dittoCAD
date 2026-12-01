package dittocad.kernel.geometry

import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * A B-spline's spread of points, kept ([spreadAt]), each moved along the surface's normal, as an offset's points are:
 * the nearest to a point is found reading only the pieces whose control points' box, [pieces], comes within the nearest
 * yet and the distance moved, with no point of the surface worked out anew. A search of thousands of pieces reads a few.
 */
internal class MovedSpread(
    private val pieces: BoxTree,
    private val basisU: Basis,
    private val basisV: Basis,
    private val spreadAt: (Int, Int) -> BSplineSurface.Value,
) {
    /** The parameters of the nearest to [p] of the spread moved [by] along the normal; null for a surface of no pieces. */
    fun nearest(p: Vec3, by: Double): Vec2? {
        val reach = abs(by)
        val piece = pieces.nearestByGap(p) { at, _ ->
            MovedSeedWork.piecesRead++
            distance(nearestIn(at, p, by), p, by) + reach
        } ?: return null
        val seed = nearestIn(piece, p, by)
        return Vec2(basisU.samples[seed / basisV.samples.size], basisV.samples[seed % basisV.samples.size])
    }

    /** Which of piece [at]'s spread, moved [by], lies nearest [p]: its place in the spread, `[i * samples along v + j]`. */
    private fun nearestIn(at: Int, p: Vec3, by: Double): Int {
        var nearest = -1
        var least = Double.POSITIVE_INFINITY
        for (i in basisU.samplesOf(at / basisV.pieces.size)) {
            for (j in basisV.samplesOf(at % basisV.pieces.size)) {
                val d = distance(i * basisV.samples.size + j, p, by)
                if (d < least) {
                    nearest = i * basisV.samples.size + j
                    least = d
                }
            }
        }
        return nearest
    }

    /** How far [p] lies from the point of the spread at [k], `[i * samples along v + j]`, moved [by] along the normal: worked in numbers. */
    private fun distance(k: Int, p: Vec3, by: Double): Double {
        val value = spreadAt(k / basisV.samples.size, k % basisV.samples.size)
        val du = value.du
        val dv = value.dv
        val x = du.y * dv.z - du.z * dv.y
        val y = du.z * dv.x - du.x * dv.z
        val z = du.x * dv.y - du.y * dv.x
        val length = sqrt(x * x + y * y + z * z)
        val scale = if (length > 0.0) by / length else 0.0
        val ox = value.point.x + x * scale - p.x
        val oy = value.point.y + y * scale - p.y
        val oz = value.point.z + z * scale - p.z
        return sqrt(ox * ox + oy * oy + oz * oz)
    }
}

/** How many pieces of a surface the search for the nearest of its spread moved along the normal read ([MovedSpread]): counted work. */
object MovedSeedWork {
    var piecesRead: Long = 0L
        internal set
}
