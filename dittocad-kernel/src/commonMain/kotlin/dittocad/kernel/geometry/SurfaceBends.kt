package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.LargestOf
import dittocad.kernel.math.Vec3
import kotlin.math.min
import kotlin.math.sqrt

/**
 * How sharply a B-spline surface bends, proven: its knot spans' patches, [pieces], each a tree of pieces with a bound on
 * the principal curvatures of their points ([Piece]), as [reading] reads them, and the points its net closes to, a side of it brought to one
 * point. A piece is halved only when a search reaching it asks more than its own bound answers: most of a large surface
 * no trace comes near, and halving it all up front cost seconds a span about a spindle's point. What is read holds
 * nothing of the surface: a copy of it a thread traces on reads it as its own ([BSplineSurface.shapeRead]). Offset by
 * a distance along the normal, the same pieces are read as the offset's ([offset]).
 */
internal class SurfaceBends private constructor(private val pieces: SpanPieces, private val reading: Offset, val closings: List<Vec3>) {
    /**
     * A bound on the principal curvatures of the surface's points within [reach] of [p]: the most of the settled pieces
     * whose boxes come that near, proven; nothing where no point of the surface lies that near. One object for each
     * bound asked, searching the spans and, in each span near, its pieces.
     */
    fun bound(p: Vec3, reach: Double): Double {
        TracingWork.bendSearches++
        return pieces.tree.largestOf(p, reach + reading.reach, Asked(p, reach)).let { if (it > 0.0) it else 0.0 }
    }

    /**
     * A bound asked: of the spans near, each read as the most of its own pieces near, none of them halved that cannot
     * raise the most found in the spans read before it.
     */
    private inner class Asked(val p: Vec3, val reach: Double) : LargestOf {
        private var best = Double.NEGATIVE_INFINITY

        override fun holds(box: Aabb): Boolean = nearest(box, p) <= reach + reading.reach

        override fun of(index: Int): Double = most(reading, pieces.root(index), p, reach, best).also { best = it }
    }

    /**
     * Whether the bound [bound] takes holds for [fits], which holding for a bound holds for any smaller: a piece whose
     * own bound fits is not halved, and the first too sharp settled piece answers.
     */
    fun fits(p: Vec3, reach: Double, fits: (Double) -> Boolean): Boolean = (reach + reading.reach).let { near ->
        !pieces.tree.any(p, near, { false }) { at ->
            nearest(pieces.hulls[at], p) <= near &&
                !fitsIn(reading, pieces.root(at), p, reach, fits)
        }
    }

    /** Whether a point the net closes to lies within [CLOSING_CLEAR] times [reach] of [p]. */
    fun closesWithin(p: Vec3, reach: Double): Boolean = closings.any { it.distanceTo(p) <= CLOSING_CLEAR * reach }

    /**
     * The bends of the surface offset by [by] along its normal ([Offset]), read of the same pieces: each principal
     * curvature as offset, rising with it, at an end of its bounds; each piece's points lie within the distance of its box, and its pieces are halved until its bend as offset is near what is found on
     * them as offset.
     */
    fun offset(by: Double): SurfaceBends = SurfaceBends(pieces, Offset(pieces.piecing, by), closings)

    companion object {
        /** The bends of [surface], proven, span by span. */
        fun of(surface: BSplineSurface): SurfaceBends {
            val spans = surface.spanPatches()
            val closings = ArrayList<Vec3>()
            spans.forEach {
                it.closingPoints(surface.edgeFit).forEach { point ->
                    if (closings.none { it.distanceTo(point) <= surface.edgeFit }) {
                        closings +=
                            point
                    }
                }
            }
            val piecing = Piecing(surface.edgeFit, 1.0 / surface.hull.size.length)
            return SurfaceBends(SpanPieces(spans, piecing), Offset(piecing, 0.0), closings)
        }

        /** How many times a search's reach a point the net closes to lies clear of it, for the bend to be measured and not without bound. */
        private const val CLOSING_CLEAR = 2.0
    }
}

/**
 * A surface's knot spans' patches, [spans], each a tree of pieces ([Piece]) made as [piecing] says, its root made the
 * first time a search reaches the span: by whichever thread reaches it first, each the same. The spans' hulls are held
 * in a tree, the few near a point found without measuring to every one.
 */
private class SpanPieces(private val spans: List<SpanPatch>, val piecing: Piecing) {
    val hulls = spans.map { it.hull() }
    val tree = BoxTree(hulls)
    private val roots = arrayOfNulls<Piece>(spans.size)

    fun root(at: Int): Piece = roots[at] ?: run {
        stillWanted()
        piecing.root(spans[at]).also { roots[at] = it }
    }
}

/**
 * The larger of [best] and the most of [piece]'s settled pieces within [reach] of [p], as [reading] reads them: none
 * that cannot raise it is halved, nor any no wider than the reach, whose bound then holds over little more than the
 * reach's own, even where it has none: halved on to the precision about a side that closes to a point, pieces were made
 * all along the side (cup, 2.4 million pieces and 3 GB in a minute's face moves); no more than its own bend is taken of any piece, its
 * bound holding for all its points; and of two halves the more sharply bent is read first, so that the other is passed
 * over where it cannot raise what that one found: about a point a side closes to, whose pieces have no bound, the first
 * piece read answers.
 */
private fun most(reading: Offset, piece: Piece, p: Vec3, reach: Double, best: Double): Double {
    val bend = reading.bend(piece)
    return when {
        reading.clear(piece, p, reach) || bend <= best -> best
        reading.settled(piece) || piece.size <= reach -> bend
        else -> min(bend, mostOfHalves(reading, piece, p, reach, best))
    }
}

/** The larger of [best] and the most of [piece]'s halves' settled pieces ([most]), the more sharply bent read first. */
private fun mostOfHalves(reading: Offset, piece: Piece, p: Vec3, reach: Double, best: Double): Double {
    val halves = piece.halves()
    val sharper = if (halves[1].found > halves[0].found) 1 else 0
    return most(reading, halves[1 - sharper], p, reach, most(reading, halves[sharper], p, reach, best))
}

/**
 * Whether every settled piece of [piece] within [reach] of [p], as [reading] reads them, [fits]: one whose own bound
 * fits is not halved, nor one no wider than the reach, and of two halves the more sharply bent is asked first, which
 * fails soonest where either does.
 */
private fun fitsIn(reading: Offset, piece: Piece, p: Vec3, reach: Double, fits: (Double) -> Boolean): Boolean = when {
    reading.clear(piece, p, reach) || fits(reading.bend(piece)) -> true
    reading.settled(piece) || piece.size <= reach -> false
    else -> piece.halves().let { halves ->
        val sharper = if (halves[1].found > halves[0].found) 1 else 0
        fitsIn(reading, halves[sharper], p, reach, fits) && fitsIn(reading, halves[1 - sharper], p, reach, fits)
    }
}

/**
 * Whether the offset of [piece] lies further than [reach] from [p]: its points lie within the offset's distance of the
 * piece's box, and, its normals within their turn of the middle's, within that distance times the turn of the box moved
 * along the middle's normal. Offset towards its axis, a round tube's every piece lay within the distance of a point on
 * it, though the offset of a piece moves across the axis alone, and each search read the whole tube.
 */
private fun Offset.clear(piece: Piece, p: Vec3, reach: Double): Boolean {
    if (nearest(piece.box, p) > reach + this.reach) return true
    val facing = piece.curvatures ?: return false
    val normal = facing.normal ?: return false
    return nearest(piece.box, p - normal * distance) > reach + this.reach * facing.turn
}

/** How far the point of [box] nearest [p] lies from it: nothing inside it. */
private fun nearest(box: Aabb, p: Vec3): Double {
    val x = maxOf(box.min.x - p.x, 0.0, p.x - box.max.x)
    val y = maxOf(box.min.y - p.y, 0.0, p.y - box.max.y)
    val z = maxOf(box.min.z - p.z, 0.0, p.z - box.max.z)
    return sqrt(x * x + y * y + z * z)
}
