package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.LargestOf
import dittocad.kernel.math.Transform
import dittocad.kernel.math.ValueTest
import dittocad.kernel.math.Vec3
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * How sharply a B-spline surface bends, proven: its knot spans' patches, [pieces], each a tree of pieces with a bound on
 * the principal curvatures of their points ([Piece]), as [reading] reads them, and the points its net closes to, a side of it brought to one
 * point. A piece is halved only when a search reaching it asks more than its own bound answers: most of a large surface
 * no trace comes near, and halving it all up front cost seconds a span about a spindle's point. What is read holds
 * nothing of the surface: a copy of it a thread traces on reads it as its own ([BSplineSurface.shapeRead]). Offset by
 * a distance along the normal, the same pieces are read as the offset's ([offset]). Moved without stretching, the same
 * pieces are read as the moved surface's, each point asked taken back by [into] ([placed]): a solid moved, or a copy of
 * one placed against it, bends as it did.
 */
internal class SurfaceBends private constructor(
    private val pieces: SpanPieces,
    private val reading: Offset,
    private val ownClosings: List<Vec3>,
    private val into: Transform? = null,
) {
    /** The points its net closes to, where the surface now lies. */
    val closings: List<Vec3> = into?.inverse()?.let { back -> ownClosings.map(back::point) } ?: ownClosings

    /** [p] where the pieces read it: taken back as the surface was moved. */
    private fun read(p: Vec3): Vec3 = into?.point(p) ?: p

    /**
     * A bound on the principal curvatures of the surface's points within [reach] of [p]: the most of the settled pieces
     * whose boxes come that near, proven; nothing where no point of the surface lies that near. One object for each
     * bound asked, searching the spans and, in each span near, its pieces.
     */
    fun bound(p: Vec3, reach: Double): Double {
        TracingWork.bendSearches++
        val at = read(p)
        return pieces.tree.largestOf(at, reach + reading.reach, Asked(at, reach)).let { if (it > 0.0) it else 0.0 }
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
    fun fits(p: Vec3, reach: Double, fits: ValueTest): Boolean = (reach + reading.reach).let { near ->
        val q = read(p)
        !pieces.tree.any(q, near, { false }) { at ->
            nearest(pieces.hulls[at], q) <= near &&
                !fitsIn(reading, pieces.root(at), q, reach, fits)
        }
    }

    /**
     * How the surface bends along a direction within m of the nearest of [directions], at its points within [reach] of
     * [p] ([BendAlong]): of its pieces that near, halved while one bends along its axis by more than [wanted], or its
     * normal turns along it by more than that over [PIECE_BEND], each piece's own bounds ([Along]); null where any
     * has no such bound, as about a point a side closes to, or the surface is read offset.
     */
    fun along(directions: List<Vec3>, p: Vec3, reach: Double, wanted: Double): BendAlong? {
        if (reading.distance != 0.0) return null
        val found = AlongFound(into?.let { directions.map(it::direction) } ?: directions, wanted)
        val q = read(p)
        pieces.tree.any(q, reach, { false }) { at ->
            nearest(pieces.hulls[at], q) <= reach && !alongIn(reading, pieces.root(at), q, reach, found)
        }
        return found.bend
    }

    /**
     * Whether no point of the surface, as read, lies within [reach] of [p], proven: each piece that near is shown clear
     * by its box, or offset, by its box moved along its normal ([Offset.clear]), halved while it is wider than the reach
     * and not settled. False where any piece left is not shown clear.
     */
    fun clearOf(p: Vec3, reach: Double): Boolean = (reach + reading.reach).let { near ->
        val q = read(p)
        !pieces.tree.any(q, near, { false }) { at ->
            nearest(pieces.hulls[at], q) <= near && !clearIn(reading, pieces.root(at), q, reach)
        }
    }

    /** Whether a point the net closes to lies within [CLOSING_CLEAR] times [reach] of [p]. */
    fun closesWithin(p: Vec3, reach: Double): Boolean = closings.any { it.distanceTo(p) <= CLOSING_CLEAR * reach }

    /**
     * The bends of the surface offset by [by] along its normal ([Offset]), read of the same pieces: each principal
     * curvature as offset, rising with it, at an end of its bounds; each piece's points lie within the distance of its box, and its pieces are halved until its bend as offset is near what is found on
     * them as offset.
     */
    fun offset(by: Double): SurfaceBends = SurfaceBends(pieces, Offset(pieces.piecing, by), ownClosings, into)

    /**
     * The bends of the surface moved by [move], read of the same pieces, or null where the move reflects it: moved
     * rigidly, bends and distances are the same about each point moved.
     */
    fun placed(move: Transform): SurfaceBends? = move.takeUnless { it.reflects }?.inverse()?.let { back ->
        SurfaceBends(pieces, reading, ownClosings, into?.let { it after back } ?: back)
    }

    companion object {
        /** The bends of [surface], proven, span by span. */
        fun of(surface: BSplineSurface): SurfaceBends {
            val spans = surface.spans
            val closings = ArrayList<Vec3>()
            spans.forEach {
                it.closingPoints().forEach { point ->
                    if (closings.none { it.distanceTo(point) <= Tolerance.DEFAULT.linear }) closings += point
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
private fun fitsIn(reading: Offset, piece: Piece, p: Vec3, reach: Double, fits: ValueTest): Boolean = when {
    reading.clear(piece, p, reach) || fits.holds(reading.bend(piece)) -> true
    reading.settled(piece) || piece.size <= reach -> false
    else -> piece.halves().let { halves ->
        val sharper = if (halves[1].found > halves[0].found) 1 else 0
        fitsIn(reading, halves[sharper], p, reach, fits) && fitsIn(reading, halves[1 - sharper], p, reach, fits)
    }
}

/** Whether every point of [piece], as [reading] reads it, lies further than [reach] from [p] ([SurfaceBends.clearOf]). */
private fun clearIn(reading: Offset, piece: Piece, p: Vec3, reach: Double): Boolean = when {
    reading.clear(piece, p, reach) -> true
    reading.settled(piece) || piece.size <= reach -> false
    else -> piece.halves().all { clearIn(reading, it, p, reach) }
}

/** The settled pieces read so far, each with its angle off a direction within m of any of [directions]; null once one has no such bound. */
private class AlongFound(private val directions: List<Vec3>, val wanted: Double) {
    private val pieces = ArrayList<Along>()
    private var offs = DoubleArray(pieces.size)
    private var none = false

    val bend: BendAlong? get() = if (none) {
        null
    } else if (pieces.isEmpty()) {
        BendAlong.Flat
    } else {
        BendAlong.Pieces(pieces, if (offs.size == pieces.size) offs else offs.copyOf(pieces.size))
    }

    /** Takes [along] in; false where it is none, and nothing more need be read. */
    fun take(along: Along?): Boolean {
        if (along == null) {
            none = true
            return false
        }
        if (offs.size == pieces.size) offs = offs.copyOf(maxOf(1, 2 * pieces.size))
        var off = Double.NEGATIVE_INFINITY
        for (i in directions.indices) off = max(off, along.off(directions[i]))
        offs[pieces.size] = off
        pieces.add(along)
        return true
    }
}

/**
 * Whether every piece of [piece] within [reach] of [p], read as [found] takes them, has a bound along a direction:
 * each halved until its bound along its axis is what [found] wants or less and its normal's turning along it no more
 * than that over [PIECE_BEND], as keeps the sine the arc leaves at least half its own, settled ([Along.settled]), no wider than the reach, or halved no further.
 * Settled as near as the surface's flat bend only where that is no more than [found] wants: a pleat's piece 6 mm wide
 * bent along its fold's axis by 0.14 per mm, under the 0.17 of the surface's flat bend, was not halved for steps that
 * asked a thousandth of that, and the steps along the pleat came out a micron long.
 */
private fun alongIn(reading: Offset, piece: Piece, p: Vec3, reach: Double, found: AlongFound): Boolean {
    if (reading.clear(piece, p, reach)) return true
    val along = piece.curvatures?.along
    val done = along == null || along.fits(found.wanted, found.wanted / PIECE_BEND) || along.settled(min(reading.flat, found.wanted))
    if (piece.fixed || piece.size <= reach || done) return found.take(along)
    return piece.halves().let { halves ->
        alongIn(reading, halves[0], p, reach, found) && alongIn(reading, halves[1], p, reach, found)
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
