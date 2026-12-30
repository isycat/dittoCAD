package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.diagnostics.wanting
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.abs

/**
 * Where a B-spline surface meets a plane, a cylinder, a sphere, a cone or a torus within [region], traced in the spline's own parameters:
 * the quadric's implicit value along the spline times its weight squared is a polynomial F(u, v) over each span
 * ([SplineQuadricBends]), and the curve is where F is nought. A piece of a span whose Bernstein coefficients of F all
 * keep one sign holds none of it. A piece where those of F's derivative along one parameter keep one sign holds the
 * curve only as arcs across it, each a function of the other parameter, over the stretches of it where F's values on
 * the piece's two sides across differ in sign: no loop lies within it, and every arc is found from where F changes sign
 * on the piece's sides. The pieces are halved until every one is either. An arc's points are F's roots along the
 * monotone parameter, exact on the spline, and its bend is the piece's proven bound ([CrossingPiece]): no point of
 * space is searched for its nearest on the spline, and no cell of space is covered.
 *
 * Where the quadric comes within as far past the spline's border as a curve is followed there, the curve is traced on
 * past it the same way, over strips of the spline's slope carried on ([slopeStrips]), which are polynomial too. Where a
 * corner of the spline lies on the quadric and the two touch there, the pieces about it are halved to the smallest size
 * a cell of the region has, and a branch that comes to that corner ends at it; a corner no branch comes to is a point
 * the two share alone.
 *
 * Arcs are joined where they meet on a side two pieces share, into branches that end where they leave the region's
 * bounds, run as far past the border as curves are followed there, or come to such a corner. Null where the pair is not
 * a B-spline of positive weights and such a quadric, the spline closes round on itself or to a point, it is rational and
 * the quadric comes near its border, or some piece is neither of the two at the smallest size a cell of the region has,
 * as where the surfaces touch elsewhere: the pair is then traced in space ([tracedBranches]).
 */
internal fun splineQuadricBranches(
    a: Surface,
    b: Surface,
    region: Aabb,
    past: Double? = null,
    going: () -> Boolean = { true },
): SurfaceIntersection.Curves? {
    val bends = SplineQuadricBends.of(a, b) ?: return null
    val spline = a as? BSplineSurface ?: b as BSplineSurface
    val meeting = Meeting(a, b)
    val closed = closedOn(meeting, region)
    val corners = spline.cornerParameters().zip(spline.corners())
    if (closed.any { at -> corners.none { it.second == at } }) return null
    return tried {
        wanting(going) { InParameters(meeting, spline, bends, region, past, corners.filter { it.second in closed }).curves() }
    }.also {
        if (it == null) SplineQuadricWork.unsettled++ else SplineQuadricWork.settled++
    }
}

/** How many pairs were traced in a spline's parameters ([splineQuadricBranches]) and how many were left to be traced in space: counted work. */
internal object SplineQuadricWork {
    var borders = 0L
    var knots = 0L
    var settled = 0L
    var unsettled = 0L
}

/** A point of the curve: its parameters on the spline, its point, and the cross of the two surfaces' normals there, the way unsaid. */
private class ArcKnot(val uv: Vec2, val point: Vec3, val across: Vec3, val t: Double = 0.0)

/** Where an arc across a piece ends along its free parameter, and the side across it lies on, 0 or 1: none at the piece's own ends along s. */
private data class ArcEnd(val s: Double, val side: Int?)

/** An arc of the curve across one piece: its [knots], each piece between them bending by [bend] at most. */
private class Arc(val knots: List<ArcKnot>, val bend: Double)

/** One search of [region] for where [meeting]'s spline and quadric meet, in the spline's parameters ([splineQuadricBranches]). */
private class InParameters(
    private val meeting: Meeting,
    private val spline: BSplineSurface,
    private val bends: SplineQuadricBends,
    private val region: Aabb,
    past: Double?,
    /** The spline's corners that lie on the quadric where the two touch ([closedOn]), each with its parameters. */
    private val touching: List<Pair<Vec2, Vec3>>,
) {
    private val reach = region.size.length

    /** How far past the spline's border a curve is followed: as far as faces on it reach, and no further than a walk goes ([Marcher]). */
    private val outTo = (reach * PAST_BORDER).let { margin -> past?.let { minOf(margin, maxOf(it, margin * NEAR_JUMP)) } ?: margin }
    private val bounds = region.grown(reach * Marcher.MARGIN)
    private val smallest = reach * SMALLEST_CELL
    private val quadric = if (meeting.first === spline) meeting.second else meeting.first
    private val arcs = ArrayList<Arc>()

    /** The pieces at the corners the two touch at, each with its corner, that branches end in. */
    private val stops = ArrayList<Pair<ParameterSpan, Pair<Vec2, Vec3>>>()

    /** How near two ends' parameters are the same end ([Joined]). */
    private val sameEnd = (spline.spanU.endInclusive - spline.spanU.start + spline.spanV.endInclusive - spline.spanV.start) * SMALLEST_CELL

    /** The strips past the spline's border the curve is traced over, where the quadric comes near it. */
    private var strips: SlopeStrips? = null

    fun curves(): SurfaceIntersection.Curves? = try {
        traced()
    } finally {
        bends.letGoOfHalves()
    }

    private enum class Pass { TRACE, CHECK_REST, TRACE_ALL }

    private var pass = Pass.TRACE

    // A trace that needs the spatial search discards every knot. A second pass recomputes the splits without keeping their grids.
    private fun settled(spans: List<CrossingPiece>): Boolean {
        if (!spans.all(::settled)) return false
        if (pass == Pass.TRACE) return true
        arcs.clear()
        stops.clear()
        pass = Pass.TRACE_ALL
        return spans.all(::settled)
    }

    private fun traced(): SurfaceIntersection.Curves? {
        val branches = pieces()?.takeIf(::settled)?.let { Joined(arcs, spline, ::mayEnd).branches() }?.map(::ended)
        val found = branches?.map(::runs)?.takeIf { null !in it }?.flatMap { it.orEmpty() } ?: return null
        val reached = branches.flatMap { listOf(it.knots.first().point, it.knots.last().point) }
        return SurfaceIntersection.Curves(
            found.map { IntersectionCurve(meeting.first, meeting.second, it, meeting.drawn?.second) },
            touching.map { it.second }.filter { it !in reached },
        )
    }

    /**
     * The spans meeting the bounds, with the strips past the border where the quadric comes near it; null where a span
     * closes to a point, which bends without bound there and is traced in space, which tells the point, or the strips
     * are not made.
     */
    private fun pieces(): List<CrossingPiece>? {
        val spans = bends.spansMeeting(bounds).map(::besideTouching)
        return when {
            spans.any { it.patch.closingPoints().isNotEmpty() } -> null
            spans.all(::clearPastBorder) -> spans
            else -> pastBorder(spans)?.let { spans + it }
        }
    }

    /**
     * [span] with F divided by the square of its distance across from each side of the spline's border along which the
     * spline touches the quadric all along ([CrossingPiece.dividedAt]), as a round's border does the face it eases
     * into: where F and its slope across vanish along the side, its nought is the side itself, which holds no curve the
     * two cross along, and the pieces beside it are no longer told apart from nought by F's coefficients however small
     * they are halved. A branch that comes to such a side ends there ([mayEnd]).
     */
    private fun besideTouching(span: CrossingPiece): CrossingPiece {
        var piece = span
        val past = !spline.spanHolds(span.patch.span.let { Vec2(it.middleU, it.middleV) })
        for (side in borderSides) {
            if (side.end() != side.of(piece.patch.span)) continue
            (piece.dividedAt(side.acrossU, side.high, 2) ?: piece.dividedAt(side.acrossU, side.high, 1).takeIf { past })?.let {
                piece = it
                touched += piece.patch.span to side
            }
        }
        return piece
    }

    /** The sides of the spline that are borders: along the ways it does not close round. */
    private val borderSides = listOfNotNull(
        BorderSide(acrossU = true, high = false).takeIf { spline.periodU == null },
        BorderSide(acrossU = true, high = true).takeIf { spline.periodU == null },
        BorderSide(acrossU = false, high = false).takeIf { spline.periodV == null },
        BorderSide(acrossU = false, high = true).takeIf { spline.periodV == null },
    )

    /** The spans, each with its side of the spline's border, along which the spline touches the quadric ([besideTouching]). */
    private val touched = ArrayList<Pair<ParameterSpan, BorderSide>>()

    /** Where the side lies in the spline's parameters. */
    private fun BorderSide.end(): Double = when {
        acrossU && high -> spline.spanU.endInclusive
        acrossU -> spline.spanU.start
        high -> spline.spanV.endInclusive
        else -> spline.spanV.start
    }

    /** Where [span]'s own side on the same end as this one lies. */
    private fun BorderSide.of(span: ParameterSpan): Double = when {
        acrossU && high -> span.toU
        acrossU -> span.fromU
        high -> span.toV
        else -> span.fromV
    }

    /** Whether [uv] lies on a side along which the spline touches the quadric, within [same], beside a span that touches there. */
    private fun onTouched(uv: Vec2, same: Double): Boolean = touched.any { (span, side) ->
        val (across, along) = if (side.acrossU) uv.x to uv.y else uv.y to uv.x
        val (from, to) = if (side.acrossU) span.fromV to span.toV else span.fromU to span.toU
        abs(across - side.end()) <= same && along >= from - same && along <= to + same
    }

    /**
     * The pieces of the strips past the spline's border, along every side of it the spans meeting the bounds reach;
     * null where the spline is rational, whose slope carried on is no polynomial, or the strips are not made.
     */
    private fun pastBorder(spans: List<CrossingPiece>): List<CrossingPiece>? {
        if (spline.weights != null) return null
        val made = slopeStrips(spline, spans.map { it.patch }, borderSides, outTo) ?: return null
        strips = made
        val unitQuadric = quadric is Plane || quadric is Cylinder || quadric is Sphere || quadric is Torus
        return made.patches.filter { strip ->
            val hull = strip.hull()
            hull.overlaps(bounds) &&
                (!unitQuadric || abs(quadric.signedDistance(hull.center)) <= hull.size.length / 2 + Tolerance.DEFAULT.linear)
        }.map(bends::pieceOf).map(::besideTouching)
    }

    /**
     * Whether an arc's end that meets no other may end a branch: outside the bounds, on the far end of a strip past the
     * border, as far out as curves are followed there, or in a piece at a corner the two touch at. An end past the border
     * as far out as that in space ends a branch too, wherever it lies in its strip: each strip reaches that far at its
     * slowest point and further elsewhere, so a curve leaving one strip for the next past that distance may find the
     * next one ending short of it, where the spline's rates along its border change at a knot it keeps its tangent across.
     */
    private fun mayEnd(knot: ArcKnot, same: Double): Boolean =
        !bounds.contains(knot.point, 0.0) || strips?.atFarEnd(knot.uv.x, knot.uv.y, same) == true || stopOf(knot, same) != null ||
            onTouched(knot.uv, same) ||
            (strips != null && !spline.spanHolds(knot.uv) && spline.beyond(knot.point) >= outTo)

    private fun stopOf(knot: ArcKnot, same: Double): Pair<ParameterSpan, Pair<Vec2, Vec3>>? = stops.firstOrNull { (span, _) ->
        knot.uv.x >= span.fromU - same && knot.uv.x <= span.toU + same && knot.uv.y >= span.fromV - same && knot.uv.y <= span.toV + same
    }

    /** [branch] with each end that lies in a piece at a corner the two touch at carried on to that corner. */
    private fun ended(branch: Branch): Branch {
        if (branch.closed || stops.isEmpty()) return branch
        val first = stopOf(branch.knots.first(), sameEnd)?.second
        val last = stopOf(branch.knots.last(), sameEnd)?.second
        if (first == null && last == null) return branch
        val knots = listOfNotNull(first?.let { cornerKnot(it, branch.knots.first()) }) + branch.knots +
            listOfNotNull(last?.let { cornerKnot(it, branch.knots.last()) })
        val bends = listOfNotNull(first?.let { branch.bends.first() }) + branch.bends + listOfNotNull(last?.let { branch.bends.last() })
        return Branch(knots, bends, false)
    }

    // The corner as a knot, its way along the curve the knot beside's: where the two touch, their normals' cross is nought.
    private fun cornerKnot(corner: Pair<Vec2, Vec3>, beside: ArcKnot): ArcKnot = ArcKnot(corner.first, corner.second, beside.across)

    /**
     * Whether [knot] lies further past the spline's border than curves are followed there: from its foot on the border,
     * the point of the spline at its parameters brought within the spans, which past a border it lies out from square
     * to the border in the tangent plane there ([slopeStrips]).
     */
    private fun pastReach(knot: ArcKnot): Boolean {
        val foot = spline.footOf(knot.uv)
        return foot != knot.uv && knot.point.distanceTo(spline.point(foot)) > outTo
    }

    /**
     * Whether [knot], past the spline's border, lies off the slope carried on from the border point nearest it: where
     * that nearest point jumps to another stretch of the border, as across the gap between a thread's turns, a strip
     * carried on from one stretch holds no point of the surface.
     */
    private fun offTheSlope(knot: ArcKnot): Boolean =
        !spline.spanHolds(knot.uv) && abs(spline.signedDistance(knot.point)) > Tolerance.DEFAULT.linear

    /**
     * The spline's corners at the ends of the sides it touches the quadric along ([besideTouching]): they lie on it, and
     * the two touch there, so the curve may end at one, as at a corner of [touching]; but they are no points the two
     * share alone, for the side they touch along runs on from each.
     */
    private val sideCorners by lazy { spline.cornerParameters().filter { onTouched(it, sameEnd) }.map { it to spline.point(it) } }

    /** Whether [piece], no larger than the smallest cell, holds a corner the two touch at: a branch that comes to it ends there. */
    private fun stopsAt(piece: CrossingPiece): Boolean {
        if (piece.size > smallest) return false
        val corner = (touching + sideCorners).firstOrNull { piece.box.contains(it.second, smallest) } ?: return false
        stops += piece.patch.span to corner
        return true
    }

    /**
     * Whether no point of the quadric lies within [outTo] of [piece] where it is on the spline's border, so that no curve
     * runs on past the border there or lies wholly past it: the quadric is further from the middle of the piece's box
     * than half its diagonal and that. Else, on a rational spline, whose slope carried on is traced over no strips
     * ([pastBorder]), the piece is halved, to the smallest size a cell of the region has; on any other, the curve is
     * traced past the border instead, which costs a strip a span where halving to the smallest cells took the most of
     * a trace's work.
     */
    private fun clearPastBorder(piece: CrossingPiece): Boolean {
        stillWanted()
        val box = piece.patch.hull()
        return when {
            !onBorder(piece.patch.span) || !box.overlaps(bounds, outTo) -> true
            abs(quadric.signedDistance(box.center)) > box.size.length / 2 + outTo -> true
            spline.weights == null -> false
            else -> piece.size > smallest && piece.halves()?.all(::clearPastBorder) == true
        }
    }

    /** Whether [span] reaches a side of the spline that is a border: one along a way it does not close round. */
    private fun onBorder(span: ParameterSpan): Boolean =
        (spline.periodU == null && (span.fromU == spline.spanU.start || span.toU == spline.spanU.endInclusive)) ||
            (spline.periodV == null && (span.fromV == spline.spanV.start || span.toV == spline.spanV.endInclusive))

    /**
     * Whether [piece] and its halves are settled: each holds none of the curve, lies clear of the bounds, or holds it as
     * arcs across it, found. A piece whose curve needs more knots than its halves' together, as where its bound on the
     * bend is far above the curve's own, is halved too. Its halves are let go once it is settled: what they found is
     * kept as arcs, and a trace that held every piece it halved to its end held 350 MB in one pair of a collision search.
     */
    private fun settled(piece: CrossingPiece): Boolean {
        stillWanted()
        // A piece wholly on a cone's other nappe holds none of the cone; one that reaches both is halved.
        val nappe = if (piece.crossed && piece.box.overlaps(bounds)) bends.onNappe(piece) else false
        val monotone = if (nappe == true) monotone(piece) else null
        return when {
            nappe == false -> true
            // Past the border, F told of neither sign, or of one only: the slope carried on there at most touches the
            // quadric, as from a side the two touch along, and holds no curve that crosses the border; a search in
            // space leaves a cell past a border level with the other the same way.
            piece.oneSided && !spline.spanHolds(piece.patch.span.let { Vec2(it.middleU, it.middleV) }) -> true
            monotone != null -> settledMonotone(piece, monotone)
            piece.size > smallest -> divide(piece)
            else -> stopsAt(piece)
        }.also { piece.letGoOfHalves() }
    }

    private fun divide(piece: CrossingPiece): Boolean {
        if (lost(piece)) return false
        val strip = if (resolvable(piece)) null else narrowStrip(piece)
        return strip?.let(::settled) ?: (piece.halves()?.all(::settled) == true)
    }

    /**
     * Whether the curve crosses [piece], past the spline's border, and neither half tells where: F is told above nought at one
     * corner and below at another, and of one sign only in each half. Rounding hides the curve there however small the halves.
     */
    private fun lost(piece: CrossingPiece): Boolean =
        piece.toldAcross && !spline.spanHolds(piece.patch.span.let { Vec2(it.middleU, it.middleV) }) &&
            piece.halves()?.all { it.oneSided } == true

    // Near tangency, discard a whole empty strip before splitting a long run of the same root.
    private fun narrowStrip(piece: CrossingPiece): CrossingPiece? {
        val (u, v) = piece.patch.netLengths()
        if (minOf(u, v) <= smallest) return null
        return piece.splitAlong(u < v)?.singleOrNull { it.crossed }
    }

    private fun settledMonotone(piece: CrossingPiece, alongU: Boolean): Boolean {
        val c = if (alongU) transposed(piece.f) else piece.f
        val stretches = stretchesAcross(c, piece.rounding, smallest / piece.size) {
            val patch = piece.patch
            val span = patch.span
            val rates = patch.bounds(1)
            val speed = if (alongU) rates.of(0, 1) * (span.toV - span.fromV) else rates.of(1, 0) * (span.toU - span.fromU)
            smallest / maxOf(speed, piece.size)
        }
        if (stretches != null && stretches.isEmpty()) return true
        val needsHalving = !resolvable(piece) || ((pass != Pass.CHECK_REST || stretches == null) && worthHalving(piece))
        if (needsHalving) {
            return if (piece.size > smallest) divide(piece) else stopsAt(piece)
        }
        val drawn = stretches != null && arcsOf(piece, c, alongU, stretches)
        return drawn || stopsAt(piece) || settledAtSideCorner(piece)
    }

    private fun settledAtSideCorner(piece: CrossingPiece): Boolean =
        piece.size > smallest && sideCorners.any { piece.box.contains(it.second, 0.0) } && piece.halves()?.all(::settled) == true

    private fun resolvable(piece: CrossingPiece): Boolean = piece.bend.isFinite() && piece.bend * smallest * ARC_PER_CHORD <= PIECE_BEND

    /** Whether the knots [piece] needs are more than its halves need together, and the one between them. */
    private fun worthHalving(piece: CrossingPiece): Boolean {
        val needed = knotsNeeded(piece)
        val halves = if (needed > 1.0) piece.halves() else null
        if (halves == null) return false
        var sum = 1.0
        for (half in halves) {
            if (half.crossed) {
                sum += knotsNeeded(half)
                if (!(sum < needed)) return false
            }
        }
        return true
    }

    private fun knotsNeeded(piece: CrossingPiece): Double = if (piece.crossed) piece.size * piece.bend * ARC_PER_CHORD / PIECE_BEND else 0.0

    /**
     * The arcs of the curve across [piece], F's derivative along u keeping its sign where [alongU], along v where not:
     * each a function of the other parameter, over [stretches] where F's values on the two sides across differ in sign.
     */
    private fun arcsOf(piece: CrossingPiece, c: Array<DoubleArray>, alongU: Boolean, stretches: List<Pair<ArcEnd, ArcEnd>>): Boolean {
        if (stretches.isEmpty() || deferKnots(piece)) return true
        val found = stretches.map { (start, end) -> arc(piece, c, alongU, start, end) }
        return found.takeIf { null !in it }?.let {
            arcs += it.filterNotNull()
            true
        } ?: false
    }

    // When the estimated knot count exceeds the coefficient count, check the remaining spans before sampling the arc.
    private fun deferKnots(piece: CrossingPiece): Boolean {
        if (pass == Pass.TRACE && knotsNeeded(piece) > piece.f.size * piece.f.first().size) pass = Pass.CHECK_REST
        return pass == Pass.CHECK_REST
    }

    // Splitting only the free parameter keeps the arc's two ends and its root polynomial unchanged.
    private fun spansOf(piece: CrossingPiece, alongU: Boolean, from: Double, to: Double): List<Pair<Double, Double>> {
        val width = bounds.size.length
        if (piece.size <= width) return listOf(Pair(from, to))
        val spans = ArrayList<Pair<Double, Double>>()
        fun visit(patch: SpanPatch, low: Double, high: Double) {
            stillWanted()
            if (low >= to || high <= from || !patch.hull().overlaps(bounds)) return
            val middle = (low + high) / 2
            val (u, v) = patch.netLengths()
            val length = if (alongU) v else u
            if (length <= width || middle <= low || middle >= high) {
                val start = maxOf(low, from)
                val end = minOf(high, to)
                val previous = spans.lastOrNull()
                if (previous?.second == start) spans[spans.lastIndex] = previous.first to end else spans += start to end
            } else {
                val (first, last) = patch.halved(!alongU)
                visit(first, low, middle)
                visit(last, middle, high)
            }
        }
        visit(piece.patch, 0.0, 1.0)
        return spans
    }

    /**
     * The arc across a piece from [from] to [to] of the free parameter s, its knots spaced so that each piece of it is
     * proven to bend by no more than [PIECE_BEND] at the piece's bound, as a [Marcher]'s step is: its chord no longer
     * than that allows, its ends' tangents turned by no more than a step's, and its middle beside the chord's. The
     * point at each s is the root of F along the monotone parameter t, which [c] gives with s first.
     */
    private fun arc(piece: CrossingPiece, c: Array<DoubleArray>, alongU: Boolean, start: ArcEnd, end: ArcEnd): Arc? {
        val (from, to) = start.s to end.s
        // Each root sought first where the knots either side have theirs: Newton's steps from there take a few.
        val knotOn = { s: Double, side: Int?, near: Double? -> knotAt(piece, alongU, s, side?.toDouble() ?: rootAlong(c, s, near)) }
        val longest = minOf(PIECE_BEND / (piece.bend * ARC_PER_CHORD), reach * Marcher.FIRST_STEP)
        val knots = ArrayList<ArcKnot>()
        val (first, last) = knotOn(from, start.side, null) to knotOn(to, end.side, null)
        knots += first
        var failed = false
        for ((low, high) in spansOf(piece, alongU, from, to)) {
            val a = if (low == from) first else knotOn(low, null, null).also { knots += it }
            val b = if (high == to) last else knotOn(high, null, null)
            if (!fillArc(low to a, high to b, longest, knotOn, knots)) {
                failed = true
                break
            }
            if (high != to) knots += b
        }
        knots += last
        return completedArc(knots, piece.bend, failed)
    }

    private fun fillArc(
        start: Pair<Double, ArcKnot>,
        end: Pair<Double, ArcKnot>,
        longest: Double,
        knotOn: (Double, Int?, Double?) -> ArcKnot,
        knots: MutableList<ArcKnot>,
    ): Boolean {
        stillWanted()
        val (s0, k0) = start
        val (s1, k1) = end
        val middle = (s0 + s1) / 2
        val mid = if (middle > s0 && middle < s1) knotOn(middle, null, (k0.t + k1.t) / 2) else null
        return when {
            mid == null -> k0.point.distanceTo(k1.point) <= longest
            proven(k0, mid, k1, longest) -> true
            cannotSubdivide(k0, mid, k1) -> false
            !fillArc(start, middle to mid, longest, knotOn, knots) -> false
            else -> {
                knots += mid
                fillArc(middle to mid, end, longest, knotOn, knots)
            }
        }
    }

    private fun cannotSubdivide(k0: ArcKnot, mid: ArcKnot, k1: ArcKnot): Boolean {
        val span = maxOf(k0.point.distanceTo(k1.point), k0.point.distanceTo(mid.point), mid.point.distanceTo(k1.point))
        return span <= smallest || listOf(k0, mid, k1).any { it.across.length == 0.0 }
    }

    private fun completedArc(knots: List<ArcKnot>, bend: Double, failed: Boolean): Arc? =
        if (failed || knots.any { it.across.length == 0.0 }) null else Arc(knots, bend)

    /** The knot at [s] along [piece]'s free parameter and [t] along its monotone one. */
    private fun knotAt(piece: CrossingPiece, alongU: Boolean, s: Double, t: Double): ArcKnot {
        SplineQuadricWork.knots++
        val span = piece.patch.span
        val (x, y) = if (alongU) t to s else s to t
        val uv = Vec2(span.fromU + x * (span.toU - span.fromU), span.fromV + y * (span.toV - span.fromV))
        val d = piece.patch.pointAndSlopes(uv.x, uv.y)
        val point = d.point
        // Beside a side the two touch along their normals come together, and their cross with them: the way along the
        // curve is F's own level's there, from the slopes of F over the square of the distance to the side, which keep apart.
        val across = if (piece.touching) {
            val (alongX, alongY) = slopesAt(piece.f, x, y)
            d.dv * (alongX / (span.toU - span.fromU)) - d.du * (alongY / (span.toV - span.fromV))
        } else {
            (d.du cross d.dv) cross quadric.gradient(point)
        }
        return ArcKnot(uv, point, across, t)
    }

    /**
     * Whether the piece from [k0] to [k1], [mid] on the curve between, is proven as a step: its chord no longer than
     * [longest], the tangents at its ends turned by no more than [Marcher.TURN_LIMIT] allows, and [mid] no further from
     * the chord's middle than half the chord, as on an arc that bends that little.
     */
    private fun proven(k0: ArcKnot, mid: ArcKnot, k1: ArcKnot, longest: Double): Boolean {
        val chord = k1.point - k0.point
        if (chord.length > longest) return false
        val (t0, t1) = k0.across.normalized().let { if ((it dot chord) < 0.0) -it else it } to
            k1.across.normalized().let { if ((it dot chord) < 0.0) -it else it }
        return (t0 dot t1) > Marcher.TURN_LIMIT && mid.point.distanceTo((k0.point + k1.point) / 2.0) <= chord.length / 2
    }

    /** Each branch cut where it leaves the bounds, each cut end kept with the knot outside; those that never come into the region left out. */
    private fun runs(branch: Branch): List<Trace>? {
        val count = branch.knots.size
        val off = branch.knots.map(::offTheSlope)
        val inside = branch.knots.indices.map { k -> bounds.contains(branch.knots[k].point, 0.0) && !pastReach(branch.knots[k]) && !off[k] }
        if (branch.closed && inside.all { it }) return listOf(made(branch, (0 until count).toList(), true))
        // A closed branch that leaves the bounds is cut at a knot outside them, and run from there round to it.
        val start = if (branch.closed) inside.indexOfFirst { !it } else 0
        val order = if (branch.closed) (0..count).map { (start + it) % count } else (0 until count).toList()
        return stretchesInside(order.map { inside[it] }).mapNotNull { (from, to) ->
            // A knot off the slope carried on has no point of the curve: a stretch is not widened to it.
            order.subList(from, to + 1).dropWhile { off[it] }.dropLastWhile { off[it] }.takeIf { indices ->
                indices.size > 1 &&
                    indices.zipWithNext().any { (i, j) -> Aabb.of(listOf(branch.knots[i].point, branch.knots[j].point)).overlaps(region) }
            }?.let { made(branch, it, false) }
        }
    }

    /** The trace through the knots [indices] of [branch]. */
    private fun made(branch: Branch, indices: List<Int>, closed: Boolean): Trace {
        val knots = indices.map { branch.knots[it] }
        val bends = (if (closed) indices else indices.dropLast(1)).map { branch.bends[it] }
        val tangents = knots.indices.map { k ->
            val along = when {
                k < knots.lastIndex -> knots[k + 1].point - knots[k].point
                closed -> knots[0].point - knots[k].point
                else -> knots[k].point - knots[k - 1].point
            }
            knots[k].across.normalized().let { if ((it dot along) < 0.0) -it else it }
        }
        // Each knot's parameters on the spline, as the search in them found it, kept where the curve names the spline as
        // the surface drawn over them: a point of the curve between knots is stepped to from there, and an edge along it
        // is drawn on the spline through them, never searched for again. None past the spline's border.
        val drawn = knots.map { knot -> knot.uv.takeIf { spline.spanHolds(it) } }.takeIf { meeting.drawn?.second === spline }
        return Trace(knots.map { it.point }, tangents, closed, bends, drawn)
    }
}

/** A branch of arcs joined: its knots, each piece's bend, and whether it closes on itself. */
private class Branch(val knots: List<ArcKnot>, val bends: List<Double>, val closed: Boolean)

/**
 * [knots] without a knot where the one before it is, and [bends] without the piece of no length between them: an arc
 * that only clips a piece's corner may end where it starts.
 */
private fun withoutRepeats(knots: MutableList<ArcKnot>, bends: MutableList<Double>) {
    var k = 1
    while (k < knots.size && knots.size > 2) {
        if (knots[k].point != knots[k - 1].point) {
            k++
            continue
        }
        knots.removeAt(k)
        // The piece after the knot taken out now starts a knot sooner.
        if (k < bends.size) bends[k - 1] = maxOf(bends[k - 1], bends.removeAt(k)) else bends.removeAt(k - 1)
    }
}

/** Where each stretch of [inside] that is true starts and ends, each widened by one to the place outside it either side where there is one. */
private fun stretchesInside(inside: List<Boolean>): List<Pair<Int, Int>> {
    val cuts = ArrayList<Pair<Int, Int>>()
    var k = 0
    while (k < inside.size) {
        if (!inside[k]) {
            k++
            continue
        }
        val first = k
        while (k < inside.size && inside[k]) k++
        cuts += maxOf(first - 1, 0) to minOf(k, inside.size - 1)
    }
    return cuts
}

/**
 * The stretches of the free parameter s across a piece, F's coefficients [c] with s first and F monotone along t,
 * where F's values on the two sides across differ in sign: each stretch's ends, and the side across each lies on, none
 * at the piece's own ends along s. Null where a sign on a side is not told from the rounding [r] in a stretch [shortest] long.
 */
private inline fun stretchesAcross(
    c: Array<DoubleArray>,
    r: Double,
    shortest: Double,
    cornerStep: () -> Double,
): List<Pair<ArcEnd, ArcEnd>>? {
    val low = DoubleArray(c.size) { c[it][0] }
    val high = DoubleArray(c.size) { c[it][c[it].lastIndex] }
    val lowCorner = abs(low.first()) <= r || abs(low.last()) <= r
    val highCorner = abs(high.first()) <= r || abs(high.last()) <= r
    val step = if (lowCorner || highCorner) cornerStep() else shortest
    val (lows, highs) = roots(low, r, step, 0.0, 1.0) to roots(high, r, step, 0.0, 1.0)
    if (lows == null || highs == null) return null
    val ends =
        listOf(ArcEnd(0.0, null)) + (lows.map { ArcEnd(it, 0) } + highs.map { ArcEnd(it, 1) }).sortedBy { it.s } + listOf(ArcEnd(1.0, null))
    // Each isolated side root changes the sign, even when the value halfway to the next root rounds to zero.
    val acrossAtStart = startsBelow(low, r) != startsBelow(high, r)
    if ((1 until ends.size).any { ends[it].s <= ends[it - 1].s }) return null
    val start = if (acrossAtStart) 0 else 1
    return (start until ends.lastIndex step 2).map { ends[it] to ends[it + 1] }
}

private fun startsBelow(b: DoubleArray, r: Double): Boolean = (if (abs(b.first()) <= r) b[1] else b.first()) < 0.0

/**
 * The arcs joined where they meet: an arc's end on a piece's side is another's on the piece beside it, the root of F
 * on the same side found from each, the two within the rounding of the roots of each other. An end with no other there
 * ends the branch only where the trace may end. A pairing must be unique in both directions.
 */
private class Joined(private val arcs: List<Arc>, private val spline: BSplineSurface, private val mayEnd: (ArcKnot, Double) -> Boolean) {
    private class End(val arc: Int, val last: Boolean) {
        override fun equals(other: Any?) = other is End && other.arc == arc && other.last == last

        override fun hashCode() = arc * 2 + if (last) 1 else 0
    }

    private val sameEnd = (spline.spanU.endInclusive - spline.spanU.start + spline.spanV.endInclusive - spline.spanV.start) * SMALLEST_CELL
    private val ends = arcs.indices.flatMap { listOf(End(it, false), End(it, true)) }
    private val alongU = (spline.spanU.endInclusive - spline.spanU.start) * SMALLEST_CELL
    private val alongV = (spline.spanV.endInclusive - spline.spanV.start) * SMALLEST_CELL
    private val byU = ends.sortedBy { knotOf(it).uv.x }

    private fun knotOf(end: End): ArcKnot = arcs[end.arc].knots.let { if (end.last) it.last() else it.first() }

    // The branch check requires both ends to choose each other.
    private val partners: Map<End, End?> by lazy { ends.associateWith(::partnerOf) }

    /** The parameters an end may be met at: its own, and across each seam of a spline closed round, a turn on. */
    private val turns: List<Vec2> = listOf(Vec2(0.0, 0.0)) +
        listOfNotNull(spline.periodU).flatMap { listOf(Vec2(it, 0.0), Vec2(-it, 0.0)) } +
        listOfNotNull(spline.periodV).flatMap { listOf(Vec2(0.0, it), Vec2(0.0, -it)) }

    private fun candidates(end: End): List<End> = turns.flatMap { turn ->
        near(knotOf(end).uv + turn).filterNot { other -> other.arc == end.arc && (turn.length == 0.0 || other.last == end.last) }
    }.distinct()

    private fun exact(end: End, other: End): Boolean = turns.any { knotOf(end).uv + it == knotOf(other).uv }

    private fun partnerOf(end: End): End? {
        val found = candidates(end)
        if (found.size <= 1) return found.firstOrNull()
        // A short arc across a seam can have both ends within reach. Pair identical parameters first.
        val same = found.filter { exact(end, it) }
        if (same.isNotEmpty()) return same.singleOrNull() ?: throw Unjoined
        return found.singleOrNull { other -> candidates(other).none { exact(other, it) } } ?: throw Unjoined
    }

    /** Each coordinate of a knot is measured against its own parameter interval. */
    private fun near(at: Vec2): List<End> {
        val result = ArrayList<End>()
        val maxU = at.x + alongU
        var i = lowerBound(at.x - alongU)
        while (i < byU.size) {
            val end = byU[i]
            val uv = knotOf(end).uv
            if (uv.x > maxU) break
            if (abs(uv.y - at.y) <= alongV) result += end
            i++
        }
        return result
    }

    private fun lowerBound(u: Double): Int {
        var (low, high) = 0 to byU.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (knotOf(byU[middle]).uv.x < u) low = middle + 1 else high = middle
        }
        return low
    }

    /** Whether an end that meets no other may end a branch ([InParameters.mayEnd]). */
    private fun mayEnd(end: End): Boolean = mayEnd(knotOf(end), sameEnd)

    /** The branches, or null where ends are not told apart or one meets none where it may not end. */
    fun branches(): List<Branch>? = tried {
        partners.forEach { (end, other) ->
            if (other == null) check(mayEnd(end)) else check(partners[other] == end)
        }
        val used = BooleanArray(arcs.size)
        arcs.indices.mapNotNull { seed -> if (used[seed]) null else branchFrom(seed, used) }
    }

    /** Back from [seed]'s first end to the end its branch starts at, and whether the branch comes round to the seed again instead. */
    private fun startOf(seed: Int): Pair<End, Boolean> {
        var at = End(seed, false)
        while (true) {
            val other = partners[at] ?: return at to false
            if (other.arc == seed) return End(seed, false) to true
            at = End(other.arc, !other.last)
        }
    }

    private fun branchFrom(seed: Int, used: BooleanArray): Branch {
        val (first, closed) = startOf(seed)
        val knots = ArrayList<ArcKnot>()
        val bends = ArrayList<Double>()
        var entry = first
        while (true) {
            check(!used[entry.arc])
            used[entry.arc] = true
            val arc = arcs[entry.arc]
            val order = if (entry.last) arc.knots.asReversed() else arc.knots
            // The first knot of each arc after the first is the last one's end, found from the piece beside.
            knots += if (knots.isEmpty()) order else order.drop(1)
            repeat(arc.knots.size - 1) { bends += arc.bend }
            val next = partners[End(entry.arc, !entry.last)] ?: break
            if (closed && next.arc == seed) break
            entry = next
        }
        // A closed branch's last knot is its first again.
        if (closed) knots.removeAt(knots.lastIndex)
        withoutRepeats(knots, bends)
        return Branch(knots, bends, closed)
    }

    private object Unjoined : RuntimeException("arcs of a spline's pieces not told apart where they meet")
}

/**
 * The roots in ([from], [to]) of the polynomial of Bernstein coefficients [b] over that stretch: where it changes
 * sign, isolated by halving until one sign change is left among coefficients each told from nought past [r], then
 * halved to the last digit. Null where a stretch no longer than [shortest] is still not told.
 */
private fun roots(b: DoubleArray, r: Double, shortest: Double, from: Double, to: Double): List<Double>? {
    stillWanted()
    val changes = (1 until b.size).count { (b[it] < 0.0) != (b[it - 1] < 0.0) }
    val middle = (from + to) / 2
    return when {
        b.all { it > r } || b.all { it < -r } -> emptyList()
        changes == 1 && b.all { abs(it) > r } -> listOf(from + (to - from) * signChange(b))
        from == 0.0 && atCorner(b, 0, r, shortest / (to - from)) -> emptyList()
        to == 1.0 && atCorner(b, b.lastIndex, r, shortest / (to - from)) -> emptyList()
        middle <= from || middle >= to || to - from <= shortest -> null
        else -> bothHalves(halvedLine(b), r, shortest, from, to)
    }
}

// The first two Bernstein weights have ratio n s / (1 - s). Past the corner step the second alone beats the first.
private fun atCorner(b: DoubleArray, end: Int, r: Double, step: Double): Boolean {
    if (abs(b[end]) > r) return false
    val sign = if (b[b.lastIndex - end] > 0.0) 1.0 else -1.0
    val rest = if (end == 0) 1..b.lastIndex else 0 until b.lastIndex
    if (rest.any { sign * b[it] <= r }) return false
    val beside = if (end == 0) 1 else b.lastIndex - 1
    return (sign * b[beside] - r) * b.lastIndex * step > (r - sign * b[end]) * (1.0 - step)
}

/**
 * The roots of both halves ([roots]), the second searched only once the first is told: a polynomial nought along all
 * of a side is told in neither, and searching both before asking halved it four million times.
 */
private fun bothHalves(halves: Pair<DoubleArray, DoubleArray>, r: Double, shortest: Double, from: Double, to: Double): List<Double>? {
    val middle = (from + to) / 2
    val first = roots(halves.first, r, shortest, from, middle) ?: return null
    return roots(halves.second, r, shortest, middle, to)?.let { first + it }
}

/**
 * Where in nought to one the polynomial of Bernstein coefficients [b], of unlike signs at its ends, changes sign, to the
 * last digit, sought first [near]: Newton's steps kept within the stretch known to hold the change, which is halved
 * instead where a step would leave it or would not shrink the step before it by half (Press et al., Numerical Recipes,
 * rtsafe).
 */
private fun signChange(b: DoubleArray, near: Double? = null): Double {
    val work = DoubleArray(b.size)
    var low = 0.0
    var high = 1.0
    val lowNegative = b.first() < 0.0
    var x = near?.takeIf { it > low && it < high } ?: ((low + high) / 2)
    var step = high - low
    var before = step
    while (true) {
        stillWanted()
        valueAndSlope(b, x, work)
        val value = work[0]
        val slope = work[1]
        if (!value.isFinite() || value == 0.0) return x
        val prevLow = low
        val prevHigh = high
        if ((value < 0.0) == lowNegative) low = x else high = x
        val middle = (low + high) / 2
        if (bracketDone(low, high, prevLow, prevHigh, middle)) return x
        val newton = x - value / slope
        val next = if (newton > low && newton < high && abs(2 * value) <= abs(before * slope)) newton else middle
        before = step
        step = abs(next - x)
        if (!next.isFinite() || next == x) return x
        x = next
    }
}

private fun bracketDone(low: Double, high: Double, prevLow: Double, prevHigh: Double, middle: Double): Boolean =
    !middle.isFinite() || middle <= low || middle >= high || (low == prevLow && high == prevHigh)

/**
 * The value at [x] of the polynomial of Bernstein coefficients [b] over nought to one, into [work]'s first number, and
 * its slope there into its second, by de Casteljau's steps in [work].
 */
private fun valueAndSlope(b: DoubleArray, x: Double, work: DoubleArray) {
    b.copyInto(work)
    for (step in work.lastIndex downTo 2) {
        for (k in 0 until step) work[k] += (work[k + 1] - work[k]) * x
    }
    val slope = (b.size - 1) * (work[1] - work[0])
    work[0] += (work[1] - work[0]) * x
    work[1] = slope
}

/** The root along t of F at s, F's coefficients [c] with s first and F monotone along t: halved to the last digit, or the nearer end where F keeps one sign. */
private fun rootAlong(c: Array<DoubleArray>, s: Double, near: Double?): Double {
    val column = DoubleArray(c.size)
    val line = DoubleArray(c.first().size) { j ->
        for (i in c.indices) column[i] = c[i][j]
        valueIn(column, s)
    }
    val (first, last) = line.first() to line.last()
    if ((first < 0.0) == (last < 0.0)) return if (abs(first) <= abs(last)) 0.0 else 1.0
    return signChange(line, near)
}

/** The slopes along each parameter, over nought to one, of the polynomial of Bernstein coefficients [f] at [x], [y]. */
private fun slopesAt(f: Array<DoubleArray>, x: Double, y: Double): Pair<Double, Double> {
    val work = DoubleArray(maxOf(f.size, f.first().size))
    val alongV = DoubleArray(f.size)
    val column = DoubleArray(f.size)
    val line = DoubleArray(f.first().size)
    for (i in f.indices) {
        valueAndSlope(f[i], y, line)
        alongV[i] = line[1]
        column[i] = line[0]
    }
    valueAndSlope(column, x, work)
    return work[1] to valueAt(alongV, x)
}

/** The value at [x] of the polynomial of Bernstein coefficients [b] over nought to one, by de Casteljau's steps. */
private fun valueAt(b: DoubleArray, x: Double): Double = valueIn(b.copyOf(), x)

/** [valueAt], worked in [work] itself, which it changes. */
private fun valueIn(work: DoubleArray, x: Double): Double {
    for (step in work.lastIndex downTo 1) {
        for (k in 0 until step) work[k] += (work[k + 1] - work[k]) * x
    }
    return work[0]
}

/** The Bernstein coefficients of a polynomial's two halves at its middle, by de Casteljau's steps. */
private fun halvedLine(b: DoubleArray): Pair<DoubleArray, DoubleArray> {
    val (low, high) = DoubleArray(b.size) to DoubleArray(b.size)
    val work = b.copyOf()
    for (k in b.indices) {
        low[k] = work[0]
        val last = b.size - 1 - k
        high[last] = work[last]
        for (n in 0 until last) work[n] = (work[n] + work[n + 1]) / 2
    }
    return low to high
}

private fun transposed(f: Array<DoubleArray>): Array<DoubleArray> = Array(f.first().size) { j -> DoubleArray(f.size) { i -> f[i][j] } }

/** Whether F's coefficients' differences along u keep one sign past their rounding (true), those along v (false), or neither (null). */
private fun monotone(piece: CrossingPiece): Boolean? {
    val f = piece.f
    val r = 2 * piece.rounding
    return when {
        monotoneAlongU(f, r) -> true
        monotoneAlongV(f, r) -> false
        else -> null
    }
}

private fun monotoneAlongU(f: Array<DoubleArray>, r: Double): Boolean {
    var positive = true
    var negative = true
    for (i in 0 until f.lastIndex) {
        val row = f[i]
        val next = f[i + 1]
        for (j in row.indices) {
            val d = next[j] - row[j]
            if (d <= r) positive = false
            if (d >= -r) negative = false
            if (!positive && !negative) return false
        }
    }
    return positive || negative
}

private fun monotoneAlongV(f: Array<DoubleArray>, r: Double): Boolean {
    var positive = true
    var negative = true
    for (i in f.indices) {
        val row = f[i]
        for (j in 0 until row.lastIndex) {
            val d = row[j + 1] - row[j]
            if (d <= r) positive = false
            if (d >= -r) negative = false
            if (!positive && !negative) return false
        }
    }
    return positive || negative
}

/** [uv] brought within the spline's spans along each way it does not close round: its foot on the border, where it lies past it. */
private fun BSplineSurface.footOf(uv: Vec2): Vec2 = Vec2(
    if (periodU == null) uv.x.coerceIn(spanU.start, spanU.endInclusive) else uv.x,
    if (periodV == null) uv.y.coerceIn(spanV.start, spanV.endInclusive) else uv.y,
)

/** Whether [uv] lies within the spline's spans, not past its border. */
private fun BSplineSurface.spanHolds(uv: Vec2): Boolean = footOf(uv) == uv
