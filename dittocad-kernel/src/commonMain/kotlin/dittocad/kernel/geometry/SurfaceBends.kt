package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.LargestOf
import dittocad.kernel.math.Transform
import dittocad.kernel.math.ValueTest
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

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
    val identity = Any()

    fun clearOf(other: Surface, region: Aabb, reach: Double, fit: Tolerance): Boolean {
        if (!other.hasConvexDistance) return false
        val local = into?.let { Aabb.of(region.corners.map(it::point)) } ?: region
        val surface = into?.let { other.transformed(it) } ?: other
        // Cover the curve search past the spline border even where a trim reaches farther between edge samples.
        val margin = max(reach, region.size.length * PAST_BORDER) + fit.linear
        val check = OffsetClearance(surface, reading.distance, margin)
        val near = pieces.tree.overlapping(local, reading.reach + margin)
        return near.all { check.clear(pieces.root(it)) }
    }

    /** The points its net closes to, where the surface now lies. */
    val closings: List<Vec3> = into?.inverse()?.let { back -> ownClosings.map(back::point) } ?: ownClosings

    /** [p] where the pieces read it: taken back as the surface was moved. */
    private fun read(p: Vec3): Vec3 = into?.point(p) ?: p

    /**
     * A bound on the principal curvatures of the surface's points within [reach] of [p]: the most of the settled pieces
     * whose boxes come that near, proven; nothing where no point of the surface lies that near. One object for each
     * bound asked, searching the spans and, in each span near, its pieces.
     */
    fun bound(p: Vec3, reach: Double): Double = bound(p, reach, towardBase = false)

    fun bound(p: Vec3, reach: Double, towardBase: Boolean): Double {
        stillWanted()
        TracingWork.bendSearches++
        val at = read(p)
        return pieces.tree.largestOf(at, reach + reading.reach, Asked(at, reach, towardBase)).let { if (it > 0.0) it else 0.0 }
    }

    /**
     * A bound asked: of the spans near, each read as the most of its own pieces near, none of them halved that cannot
     * raise the most found in the spans read before it.
     */
    private inner class Asked(val p: Vec3, val reach: Double, towardBase: Boolean) :
        BendWalk(this@SurfaceBends.reading, this@SurfaceBends.pieces, towardBase),
        LargestOf {
        private var best = Double.NEGATIVE_INFINITY

        override fun holds(box: Aabb): Boolean {
            val near = reach + reading.reach
            return nearestSq(box, p) <= near * near
        }

        override fun of(index: Int): Double {
            if (holds(pieces.hulls[index])) best = most(root(index), p, reach, best)
            return best
        }
    }

    /**
     * Whether the bound [bound] takes holds for [fits], which holding for a bound holds for any smaller: a piece whose
     * own bound fits is not halved, and the first too sharp settled piece answers.
     */
    fun fits(p: Vec3, reach: Double, fits: ValueTest): Boolean = (reach + reading.reach).let { near ->
        stillWanted()
        val nearSq = near * near
        val q = read(p)
        val walk = BendWalk(reading, pieces)
        !pieces.tree.any(q, near, { false }) { at ->
            nearestSq(pieces.hulls[at], q) <= nearSq &&
                !walk.fitsIn(walk.root(at), q, reach, fits)
        }
    }

    /**
     * How the surface bends along a direction within m of the nearest of [directions], at its points within [reach] of
     * [p] ([BendAlong]): of its pieces that near, halved while one bends along its axis by more than [wanted], or its
     * normal turns along it by more than that over [PIECE_BEND], each piece's own bounds ([Along]); null where any
     * has no such bound, as about a point a side closes to, or the surface read offset has none any way there.
     */
    fun along(directions: List<Vec3>, p: Vec3, reach: Double, wanted: Double): BendAlong? {
        stillWanted()
        val found = AlongFound(into?.let { directions.map(it::direction) } ?: directions, wanted)
        val q = read(p)
        val walk = BendWalk(reading, pieces)
        val near = reach + reading.reach
        pieces.tree.any(q, near, { false }) { at ->
            nearestSq(pieces.hulls[at], q) <= near * near && !walk.alongIn(walk.root(at), q, reach, found)
        }
        val base = found.bend
        if (base == null || reading.distance == 0.0) return base
        return bound(p, reach).takeIf { it.isFinite() }?.let { BendAlong.Offset(base, abs(reading.distance), it) }
    }

    /**
     * Whether no point of the surface, as read, lies within [reach] of [p], proven: each piece that near is shown clear
     * by its box, or offset, by its box moved along its normal ([Offset.clear]), halved while it is wider than the reach
     * and not settled. False where any piece left is not shown clear.
     */
    fun clearOf(p: Vec3, reach: Double): Boolean = (reach + reading.reach).let { near ->
        stillWanted()
        val nearSq = near * near
        val q = read(p)
        val walk = BendWalk(reading, pieces)
        !pieces.tree.any(q, near, { false }) { at ->
            nearestSq(pieces.hulls[at], q) <= nearSq && !walk.clearIn(walk.root(at), q, reach)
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

    // Each query checks on entry, then at each new root and each new subdivision in Piece.halves.
    fun root(at: Int): Piece = roots[at] ?: run {
        stillWanted()
        piecing.root(spans[at]).also { roots[at] = it }
    }
}

private open class BendWalk(val reading: Offset, val pieces: SpanPieces, val towardBase: Boolean = false) {
    private var left = pieces.tree.leafSize

    // Poll once per leaf of cached work. Creating a root or a pair of children checks separately.
    private fun visit() {
        if (left == 0) {
            stillWanted()
            left = pieces.tree.leafSize
        }
        left--
    }

    fun root(index: Int): Piece {
        visit()
        return pieces.root(index)
    }

    fun halves(piece: Piece): Array<Piece> {
        visit()
        return piece.halves()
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
private fun BendWalk.most(piece: Piece, p: Vec3, reach: Double, best: Double): Double {
    val bend = if (towardBase) reading.towardBase(piece) else reading.bend(piece)
    return when {
        reading.clear(piece, p, reach) || bend <= best -> best
        reading.settled(piece) || piece.size <= reach -> bend
        else -> min(bend, mostOfHalves(piece, p, reach, best))
    }
}

/** The larger of [best] and the most of [piece]'s halves' settled pieces ([most]), the more sharply bent read first. */
private fun BendWalk.mostOfHalves(piece: Piece, p: Vec3, reach: Double, best: Double): Double {
    val halves = halves(piece)
    val sharper = if (halves[1].found > halves[0].found) 1 else 0
    return most(halves[1 - sharper], p, reach, most(halves[sharper], p, reach, best))
}

/**
 * Whether every settled piece of [piece] within [reach] of [p], as [reading] reads them, [fits]: one whose own bound
 * fits is not halved, nor one no wider than the reach, and of two halves the more sharply bent is asked first, which
 * fails soonest where either does.
 */
private fun BendWalk.fitsIn(piece: Piece, p: Vec3, reach: Double, fits: ValueTest): Boolean = when {
    reading.clear(piece, p, reach) || fits.holds(reading.bend(piece)) -> true
    reading.settled(piece) || piece.size <= reach -> false
    else -> {
        val halves = halves(piece)
        val sharper = if (halves[1].found > halves[0].found) 1 else 0
        fitsIn(halves[sharper], p, reach, fits) && fitsIn(halves[1 - sharper], p, reach, fits)
    }
}

/** Whether every point of [piece], as [reading] reads it, lies further than [reach] from [p] ([SurfaceBends.clearOf]). */
private fun BendWalk.clearIn(piece: Piece, p: Vec3, reach: Double): Boolean = when {
    reading.clear(piece, p, reach) -> true
    reading.settled(piece) || piece.size <= reach -> false
    else -> {
        halves(piece).all { clearIn(it, p, reach) }
    }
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
private fun BendWalk.alongIn(piece: Piece, p: Vec3, reach: Double, found: AlongFound): Boolean {
    if (reading.clear(piece, p, reach)) return true
    val along = piece.curvatures?.along
    val done = along == null || along.fits(found.wanted, found.wanted / PIECE_BEND) || along.settled(min(reading.flat, found.wanted))
    if (piece.fixed || piece.size <= reach || done) return found.take(along)
    return halves(piece).let { halves ->
        alongIn(halves[0], p, reach, found) && alongIn(halves[1], p, reach, found)
    }
}

/**
 * Whether the offset of [piece] lies further than [reach] from [p]: its points lie within the offset's distance of the
 * piece's box, and, its normals within their turn of the middle's, within that distance times the turn of the box moved
 * along the middle's normal. Offset towards its axis, a round tube's every piece lay within the distance of a point on
 * it, though the offset of a piece moves across the axis alone, and each search read the whole tube.
 */
private fun Offset.clear(piece: Piece, p: Vec3, reach: Double): Boolean {
    val outer = reach + this.reach
    if (nearestSq(piece.box, p) > outer * outer) return true
    val facing = piece.curvatures
    val normal = facing?.normal ?: return false
    val turned = reach + this.reach * facing.turn
    return nearestSq(piece.box, p - normal * distance) > turned * turned
}

/** Squared distance from the point of [box] nearest [p] to [p]: zero inside it. */
private fun nearestSq(box: Aabb, p: Vec3): Double {
    val x = maxOf(box.minX - p.x, 0.0, p.x - box.maxX)
    val y = maxOf(box.minY - p.y, 0.0, p.y - box.maxY)
    val z = maxOf(box.minZ - p.z, 0.0, p.z - box.maxZ)
    return x * x + y * y + z * z
}
