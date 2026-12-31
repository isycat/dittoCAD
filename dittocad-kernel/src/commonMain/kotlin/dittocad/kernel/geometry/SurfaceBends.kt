package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.IndexTest
import dittocad.kernel.math.Transform
import dittocad.kernel.math.ValueTest
import dittocad.kernel.math.Vec2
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
    internal val into: Transform? = null,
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

    /** A proven bound on the principal curvatures of the surface over the parameter box [low]..[high]. */
    fun boundOver(low: Vec2, high: Vec2, reach: Double): Double {
        stillWanted()
        TracingWork.bendSearches++
        return BendWalk(reading, pieces).mostInSpans(PatchWindow(low, high, reach))
    }

    fun bound(p: Vec3, reach: Double, towardBase: Boolean): Double {
        stillWanted()
        TracingWork.bendSearches++
        val at = read(p)
        val scratch = boundScratch.get().takeUnless { it.busy }
        if (scratch == null) {
            val walk = Bound().apply { reset(reading, pieces, towardBase, at, reach) }
            pieces.lookup.any(walk.at, walk.near, walk)
            return if (walk.best > 0.0) walk.best else 0.0
        }
        scratch.busy = true
        try {
            val record = !towardBase && reading.distance == 0.0
            val walk = scratch.walk
            if (record) {
                scratch.window.reset()
                scratch.safe.reset()
                scratch.spanSafe.reset()
                walk.reset(reading, pieces, towardBase, at, reach, scratch)
                val stopped = pieces.lookup.searchBounds(walk.at, walk.near, walk, scratch.window)
                val result = if (walk.best > 0.0) walk.best else 0.0
                if (!stopped && result.isFinite()) walk.recordCovering(identity, scratch.window, result)
                return result
            }
            walk.reset(reading, pieces, towardBase, at, reach)
            pieces.lookup.any(walk.at, walk.near, walk)
            return if (walk.best > 0.0) walk.best else 0.0
        } finally {
            scratch.busy = false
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
        !pieces.lookup.any(q, near) { at ->
            pieces.hulls[at].contains(q, near) && nearestSq(pieces.hulls[at], q) <= nearSq &&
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
    fun offset(by: Double, nearBounds: Boolean = false): SurfaceBends =
        SurfaceBends(pieces, Offset(pieces.piecing, by, nearBounds), ownClosings, into)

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
            return SurfaceBends(SpanPieces(spans, surface.breaksU, surface.breaksV, piecing), Offset(piecing, 0.0), closings)
        }

        /** How many times a search's reach a point the net closes to lies clear of it, for the bend to be measured and not without bound. */
        private const val CLOSING_CLEAR = 2.0
    }
}

/** A proven upper bound covering [p] within [reach] from a recent search on this thread, or [Double.NaN]. */
internal fun SurfaceBends.coveringBound(p: Vec3, reach: Double): Double =
    coveringBends.get()[identity]?.covering(into?.point(p) ?: p, reach) ?: Double.NaN

private class BoundScratch {
    val window = BoxBounds()
    val safe = BoxBounds()
    val spanSafe = BoxBounds()
    val walk = Bound()
    var busy = false
}

private val boundScratch = perThread { BoundScratch() }

private class Bound :
    BendWalk(),
    IndexTest {
    var at: Vec3 = Vec3.ZERO
        private set
    var reach: Double = 0.0
        private set
    var near: Double = 0.0
        private set
    var best = Double.NEGATIVE_INFINITY
        private set
    var coarse = 0.0
        private set
    var spanSafe: BoxBounds? = null
        private set

    fun reset(reading: Offset, pieces: SpanPieces, towardBase: Boolean, at: Vec3, reach: Double, scratch: BoundScratch? = null) {
        resetWalk(reading, pieces, towardBase, scratch?.safe)
        this.at = at
        this.reach = reach
        this.near = reach + reading.reach
        this.best = Double.NEGATIVE_INFINITY
        this.coarse = 0.0
        this.spanSafe = scratch?.spanSafe
    }

    override fun of(index: Int): Boolean {
        val box = pieces.hulls[index]
        val sq = nearestSq(box, at)
        if (box.contains(at, near) && sq <= near * near) {
            val rootPiece = root(index)
            if (spanSafe != null) coarse = max(coarse, reading.bend(rootPiece))
            best = most(rootPiece, at, reach, best)
        } else {
            safe?.let { if (!it.tighten(box, at, reading.reach)) it.invalidate() }
            spanSafe?.let { if (!it.tighten(box, at, reading.reach)) it.invalidate() }
        }
        return best == Double.POSITIVE_INFINITY
    }

    fun recordCovering(identity: Any, window: BoxBounds, result: Double) {
        val fine = safe ?: return
        val span = spanSafe ?: return
        fine.intersectPadded(window, reading.reach)
        span.intersectPadded(window, reading.reach)
        val addFine = fine.nonEmpty
        val addCoarse = coarse.isFinite() && span.nonEmpty && (!addFine || span.extendsBeyond(fine))
        if (!addFine && !addCoarse) return
        val cache = coveringBends.get()
        val boxes = cache[identity] ?: CoveringBoxes(MEETINGS_KEPT).also { cache[identity] = it }
        if (addFine) boxes.add(fine, result)
        if (addCoarse) boxes.add(span, max(result, coarse))
    }
}

/**
 * A surface's knot spans' patches, [spans], each a tree of pieces ([Piece]) made as [piecing] says, its root made the
 * first time a search reaches the span: by whichever thread reaches it first, each the same. The spans' hulls are held
 * in a tree, the few near a point found without measuring to every one.
 */
private class SpanPieces(private val spans: List<SpanPatch>, val breaksU: List<Double>, val breaksV: List<Double>, val piecing: Piecing) {
    val hulls = spans.map { it.hull() }
    val tree = BoxTree(hulls)
    val lookup = BendLookup.Spans(tree, hulls)
    private val roots = arrayOfNulls<Piece>(spans.size)

    // Each query checks on entry, then at each new root and each new subdivision in Piece.halves.
    fun root(at: Int): Piece = roots[at] ?: run {
        stillWanted()
        piecing.root(spans[at]).also { roots[at] = it }
    }
}

private open class BendWalk() {
    lateinit var reading: Offset
        private set
    lateinit var pieces: SpanPieces
        private set
    var towardBase: Boolean = false
        private set
    private var left = 0
    var safe: BoxBounds? = null
        private set

    constructor(reading: Offset, pieces: SpanPieces, towardBase: Boolean = false) : this() {
        resetWalk(reading, pieces, towardBase, safe = null)
    }

    protected fun resetWalk(reading: Offset, pieces: SpanPieces, towardBase: Boolean, safe: BoxBounds?) {
        this.reading = reading
        this.pieces = pieces
        this.towardBase = towardBase
        this.left = pieces.tree.leafSize
        this.safe = safe
    }

    fun tightenPiece(piece: Piece, p: Vec3) {
        val target = safe ?: return
        if (target.tighten(piece.box, p, reading.reach)) return
        val facing = if (reading.distance == 0.0) null else piece.curvatures
        val normal = facing?.normal
        if (normal == null || !target.tighten(piece.box, p, reading.reach * facing.turn, normal * reading.distance)) {
            target.invalidate()
        }
    }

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
    if (bend <= best) return best
    if (reading.clear(piece, p, reach)) {
        tightenPiece(piece, p)
        return best
    }
    return if (piece.size <= reach || reading.settledNear(piece, bend)) bend else min(bend, mostOfHalves(piece, p, reach, best))
}

/** The larger of [best] and the most of [piece]'s halves' settled pieces ([most]), the more sharply bent read first. */
private fun BendWalk.mostOfHalves(piece: Piece, p: Vec3, reach: Double, best: Double): Double {
    val halves = halves(piece)
    val sharper = if (halves[1].found > halves[0].found) 1 else 0
    val first = if (reading.clear(halves[sharper], p, reach)) 1 - sharper else sharper
    return most(halves[1 - first], p, reach, most(halves[first], p, reach, best))
}

/**
 * Whether every settled piece of [piece] within [reach] of [p], as [reading] reads them, [fits]: one whose own bound
 * fits is not halved, nor one no wider than the reach, and of two halves the more sharply bent is asked first, which
 * fails soonest where either does.
 */
private fun BendWalk.fitsIn(piece: Piece, p: Vec3, reach: Double, fits: ValueTest): Boolean {
    if (reading.clear(piece, p, reach)) return true
    val bend = reading.bend(piece)
    return when {
        fits.holds(bend) -> true
        piece.size <= reach || reading.settledNear(piece, bend) -> false
        else -> {
            val halves = halves(piece)
            val sharper = if (halves[1].found > halves[0].found) 1 else 0
            fitsIn(halves[sharper], p, reach, fits) && fitsIn(halves[1 - sharper], p, reach, fits)
        }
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
    val outside = nearestSq(piece.box, p) > outer * outer
    if (outside || distance == 0.0) return outside
    val facing = piece.curvatures
    val normal = facing?.normal ?: return false
    val turned = reach + this.reach * facing.turn
    return nearestSq(piece.box, p - normal * distance) > turned * turned
}

private val emptyDoubles = DoubleArray(0)

private class CoveringBoxes(private val maxSlots: Int) {
    private val lowYOffset = 1
    private val lowZOffset = 2
    private val highXOffset = 3
    private val highYOffset = 4
    private val highZOffset = 5
    private val bendOffset = 6
    private val slotWidth = 7
    private var data = emptyDoubles
    private var capacity = 0
    private var count = 0
    private var next = 0

    fun add(box: BoxBounds, value: Double) {
        for (i in 0 until count) {
            val base = i * slotWidth
            val kept = data[base + bendOffset]
            val subsumed = kept <= value && slotContains(base, box)
            val replaces = value <= kept && boxContainsSlot(box, base)
            if (subsumed || replaces) {
                if (replaces) store(base, box, value)
                return
            }
        }
        val slot = if (count < maxSlots) {
            if (count == capacity) grow()
            count++
        } else {
            next.also { next = (next + 1) % maxSlots }
        }
        store(slot * slotWidth, box, value)
    }

    private fun grow() {
        val nextCap = minOf(maxSlots, maxOf(1, capacity * 2))
        data = data.copyOf(nextCap * slotWidth)
        capacity = nextCap
    }

    private fun slotContains(base: Int, box: BoxBounds): Boolean =
        data[base] <= box.lowX && data[base + highXOffset] >= box.highX && data[base + lowYOffset] <= box.lowY &&
            data[base + highYOffset] >= box.highY && data[base + lowZOffset] <= box.lowZ && data[base + highZOffset] >= box.highZ

    private fun boxContainsSlot(box: BoxBounds, base: Int): Boolean =
        box.lowX <= data[base] && box.highX >= data[base + highXOffset] && box.lowY <= data[base + lowYOffset] &&
            box.highY >= data[base + highYOffset] && box.lowZ <= data[base + lowZOffset] && box.highZ >= data[base + highZOffset]

    private fun store(base: Int, box: BoxBounds, value: Double) {
        data[base] = box.lowX
        data[base + lowYOffset] = box.lowY
        data[base + lowZOffset] = box.lowZ
        data[base + highXOffset] = box.highX
        data[base + highYOffset] = box.highY
        data[base + highZOffset] = box.highZ
        data[base + bendOffset] = value
    }

    fun covering(p: Vec3, reach: Double): Double {
        var best = Double.POSITIVE_INFINITY
        var base = 0
        for (i in 0 until count) {
            val b = data[base + bendOffset]
            if (b < best && slotCovers(base, p, reach)) best = b
            base += slotWidth
        }
        return if (best.isFinite()) best else Double.NaN
    }

    private fun slotCovers(base: Int, p: Vec3, reach: Double): Boolean {
        val inX = p.x - reach > data[base] && p.x + reach < data[base + highXOffset]
        val inY = p.y - reach > data[base + lowYOffset] && p.y + reach < data[base + highYOffset]
        val inZ = p.z - reach > data[base + lowZOffset] && p.z + reach < data[base + highZOffset]
        return inX && inY && inZ
    }
}

private val coveringBends = perThread { Recent<Any, CoveringBoxes>(MEETINGS_KEPT) }

/** Squared distance from the point of [box] nearest [p] to [p]: zero inside it. */
private fun nearestSq(box: Aabb, p: Vec3): Double {
    val x = maxOf(box.minX - p.x, 0.0, p.x - box.maxX)
    val y = maxOf(box.minY - p.y, 0.0, p.y - box.maxY)
    val z = maxOf(box.minZ - p.z, 0.0, p.z - box.maxZ)
    return x * x + y * y + z * z
}

private class PatchWindow(val low: Vec2, val high: Vec2, val reach: Double) {
    val du = high.x - low.x
    val dv = high.y - low.y

    fun overlaps(span: ParameterSpan): Boolean {
        val uHit = if (du > 0.0) span.fromU < high.x && span.toU > low.x else span.fromU <= high.x && span.toU >= low.x
        val vHit = if (dv > 0.0) span.fromV < high.y && span.toV > low.y else span.fromV <= high.y && span.toV >= low.y
        return uHit && vHit
    }

    fun contains(span: ParameterSpan): Boolean = span.fromU >= low.x && span.toU <= high.x && span.fromV >= low.y && span.toV <= high.y

    fun narrow(span: ParameterSpan, size: Double): Boolean = size <= reach ||
        (du > 0.0 && dv > 0.0 && span.toU - span.fromU <= du && span.toV - span.fromV <= dv)
}

private fun BendWalk.mostInSpans(window: PatchWindow): Double {
    var best = 0.0
    val columns = pieces.breaksV.size - 1
    for (u in spanStart(pieces.breaksU, window.low.x)..spanEnd(pieces.breaksU, window.high.x)) {
        for (v in spanStart(pieces.breaksV, window.low.y)..spanEnd(pieces.breaksV, window.high.y)) {
            best = mostOver(root(u * columns + v), window, best)
            if (best == Double.POSITIVE_INFINITY) return best
        }
    }
    return best
}

private fun spanStart(breaks: List<Double>, low: Double): Int {
    var lo = 0
    var hi = breaks.size - 2
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (breaks[mid + 1] <= low) lo = mid + 1 else hi = mid
    }
    return lo
}

private fun spanEnd(breaks: List<Double>, high: Double): Int {
    var lo = 0
    var hi = breaks.size - 2
    while (lo < hi) {
        val mid = (lo + hi + 1) ushr 1
        if (breaks[mid] >= high) hi = mid - 1 else lo = mid
    }
    return lo
}

private fun BendWalk.mostOver(piece: Piece, window: PatchWindow, best: Double): Double {
    if (!window.overlaps(piece.span)) return best
    val bend = reading.bend(piece)
    return when {
        bend <= best -> best
        piece.fixed || window.narrow(piece.span, piece.size) -> bend
        reading.settled(piece) && (bend.isFinite() || window.contains(piece.span)) -> bend
        else -> min(bend, mostOverHalves(piece, window, best))
    }
}

private fun BendWalk.mostOverHalves(piece: Piece, window: PatchWindow, best: Double): Double {
    val halves = halves(piece)
    val sharper = if (reading.bend(halves[1]) > reading.bend(halves[0])) 1 else 0
    return mostOver(halves[1 - sharper], window, mostOver(halves[sharper], window, best))
}
