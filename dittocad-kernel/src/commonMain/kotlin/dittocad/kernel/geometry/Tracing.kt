package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.numbers.Message
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.max

/**
 * The branches where [a] and [b] meet within [region], for surface pairs with no closed form. The region is divided
 * into cells: a cell farther from either surface than its half-diagonal holds no point of the curve, since a signed
 * distance changes no faster than position; a cell small enough that both surfaces are nearly flat in it, and whose
 * normals' spreads cannot close the angle between them, holds the curve only as arcs that cross it, and projecting its
 * centre onto both surfaces seeds them. Each seed not on a branch traced already starts one, marched both ways with
 * every piece's bend proven, until the branch closes or leaves the region. A surface with a border is met a little way
 * past it and no further ([Meeting.beyond]): out there it is no surface, only its slope at the border carried on, and
 * where its nearest point jumps to another part of the border ([Meeting.joined]) the curve ends short of the jump.
 *
 * The cells the curve crosses are found first, then asked for their seeds in turn. A branch is followed as soon as its
 * first seed is found, and a cell it runs through after that is not asked for one ([Branches]): a branch crosses dozens
 * of cells, each of which would find it again. Where a cell is left that the surfaces may touch in, the seeds on the
 * curves they touch along are told from the rest only once all are known, and every cell is asked for its seeds before
 * any branch is followed.
 */
internal fun tracedBranches(a: Surface, b: Surface, region: Aabb, going: () -> Boolean = { true }): SurfaceIntersection.Curves {
    RegionTraces.count()
    val meeting = Meeting(a, b)
    val cover = Cover(meeting, region, going)
    val cells = cover.cells()
    val crossed = cells.filterIsInstance<Found.Crossing>()
    if (crossed.size == cells.size) {
        val branches = Branches(meeting, region)
        val seeded = crossed.all { cell ->
            branches.runsThrough(cell.box.center, cell.box.size.length / 2) ||
                cover.seeds(cell).onEach { (it as? Found.Seed)?.let(branches::take) }.all { it is Found.Seed }
        }
        if (seeded) return SurfaceIntersection.Curves(branches.followed, emptyList())
    }
    val found = cells.flatMap { if (it is Found.Crossing) cover.seeds(it) else listOf(it) }
    val touches = touchesAmong(meeting, found.filterIsInstance<Found.Unresolved>().map { it.centre })
    // A touching point where the surfaces do not cross is all they share there.
    val crossingTouches = touches.filter { it.directions.isNotEmpty() }
    val touching = if (crossingTouches.isEmpty()) emptyList() else touchingBranches(meeting, crossingTouches, region)
    val onTouching = { seed: Found.Seed ->
        touching.any { branch -> branch.point(branch.parameter(seed.point)).distanceTo(seed.point) <= seed.radius }
    }
    val plain = Branches(meeting, region).also { found.filterIsInstance<Found.Seed>().filterNot(onTouching).forEach(it::take) }.followed
    return SurfaceIntersection.Curves(touching + plain, touches.map(Touch::point))
}

/** How many regions have been covered in cells to find every branch two surfaces meet in there ([tracedBranches]): counted work. */
internal object RegionTraces {
    @Volatile
    var covered = 0L
        private set

    fun count() {
        covered++
    }
}

/**
 * The one branch of the curve where [a] and [b] meet that passes nearest [near], followed through [region] from there
 * without covering the region in cells: as a file's edge between them is laid on the branch it stands for. Null where
 * no point of the curve is settled on near [near], or the branch cannot be followed from it.
 */
internal fun branchNear(a: Surface, b: Surface, near: Vec3, region: Aabb): IntersectionCurve? {
    val meeting = Meeting(a, b)
    val seed = meeting.nearest(near) ?: return null
    return Marcher(meeting, region).trace(seed)?.let { IntersectionCurve(a, b, it) }
}

/** The branches followed so far in one search of [region], each from the first seed found on it: they grow with the search and end with it. */
private class Branches(private val meeting: Meeting, private val region: Aabb) {
    private val traced = ArrayList<IntersectionCurve>()

    val followed: List<IntersectionCurve> get() = traced

    /** Follows the branch through [seed], unless one followed already passes it. */
    fun take(seed: Found.Seed) {
        if (traced.any { it.trace.passes(seed.point, seed.radius / 2 + it.errorBound) }) return
        Marcher(meeting, region).trace(seed.point)?.let { traced += IntersectionCurve(meeting.first, meeting.second, it) }
    }

    /**
     * Whether a branch followed already runs through the ball of [radius] about [centre], in and out again: the one arc
     * a cell there holds, where the surfaces are flat and cross, is that branch's, and a seed on it would start
     * nothing. A branch that ends within the ball may leave the rest of the arc to another.
     */
    fun runsThrough(centre: Vec3, radius: Double): Boolean = traced.any { curve ->
        curve.trace.passes(centre, radius - curve.errorBound) && (
            curve.trace.closed ||
                listOf(curve.trace.points.first(), curve.trace.points.last()).all { it.distanceTo(centre) > radius + curve.errorBound }
            )
    }
}

/**
 * What the cover finds in a cell: that the curve crosses it, a seed on the arc that does, or a smallest cell whose
 * normals never separate.
 */
private sealed interface Found {
    /** A cell [box] small enough that both surfaces are nearly flat in it and cross: it holds the curve only as an arc across it. */
    class Crossing(val box: Aabb) : Found

    /** A point of the curve, projected from the centre of a cell of half-diagonal [radius] that the curve crosses. */
    class Seed(val point: Vec3, val radius: Double) : Found

    /** A cell, as small as cells go, where the surfaces could not be shown to cross: a touching point lies in or near it. */
    class Unresolved(val centre: Vec3) : Found
}

/**
 * The points where the surfaces touch, one for each cluster of unresolved cells: the point of the first surface where
 * the second's distance has a critical point along it, found by Newton's method on the distance's slope along the
 * first surface, its second derivative there the second surface's less the first's curvature times its slope across.
 * A critical value off zero means the surfaces come close without touching there, which is not built yet.
 */
private fun touchesAmong(meeting: Meeting, centres: List<Vec3>): List<Touch> {
    val (a, b) = meeting.first to meeting.second
    val points = centres.mapNotNull { centre ->
        (0 until TOUCH_STEPS).fold(a.point(a.parameters(centre))) { p, _ ->
            val n = a.gradient(p)
            val g = b.gradient(p)
            val across = n.anyPerpendicular()
            val along = n cross across
            val hessian = b.hessian(p) + a.hessian(p) * -(g dot n)
            val (h11, h12, h22) = Triple(hessian.form(across), across dot (hessian * along), hessian.form(along))
            val (g1, g2) = (g dot across) to (g dot along)
            val determinant = h11 * h22 - h12 * h12
            val step = across * ((h22 * g1 - h12 * g2) / determinant) + along * ((h11 * g2 - h12 * g1) / determinant)
            (p - step).let { a.point(a.parameters(it)) }
        }.takeIf { abs(b.signedDistance(it)) <= TOUCHING_GAP * (1.0 + it.largestComponent) }
            ?: touching(centre)
    }
    val distinct = points.fold(emptyList<Vec3>()) { kept, p ->
        if (kept.any { it.distanceTo(p) <= SAME_TOUCH * (1.0 + p.largestComponent) }) kept else kept + p
    }
    return distinct.map { Touch(a, b, it) }
}

private const val TOUCH_STEPS = 12
private const val TOUCHING_GAP = 1e-12
private const val SAME_TOUCH = 1e-9

/**
 * How many cells the searches for where two surfaces meet have looked at since the kernel was loaded: what a test
 * counts that work by, whatever else the machine does. Read between two points of one thread's work.
 */
object TracingWork {
    var cells: Long = 0L
        internal set
}

private class Cover(private val meeting: Meeting, private val region: Aabb, private val going: () -> Boolean) {
    private val a = meeting.first
    private val b = meeting.second
    private val smallest = region.size.length * SMALLEST_CELL
    private val closing = region.size.length * CLOSING_CELL
    private val margin = region.size.length * PAST_BORDER
    private var visited = 0

    /** The cells of the region the curve crosses, and the smallest that it may touch in, none yet asked for a seed. */
    fun cells(): List<Found> = cell(region)

    /**
     * The seed of the arc across [crossing]: its centre brought onto both surfaces. Where that lands past a border by
     * less than the cell is wide, the curve may come back onto the surface within the cell, and its halves are asked.
     */
    fun seeds(crossing: Found.Crossing): List<Found> {
        val centre = crossing.box.center
        val radius = crossing.box.size.length / 2
        val on = meeting.nearest(centre)?.takeIf { it.distanceTo(centre) <= 2 * radius } ?: return emptyList()
        return when {
            followed(on) -> listOf(Found.Seed(on, radius))
            radius > smallest && meeting.beyond(on) <= 2 * radius ->
                halves(crossing.box).flatMap(::cell).flatMap { if (it is Found.Crossing) seeds(it) else listOf(it) }
            else -> emptyList()
        }
    }

    private fun cell(box: Aabb): List<Found> {
        whileWanted(going)
        visited += 1
        TracingWork.cells += 1
        if (visited > MAX_CELLS) fail(FailureKind.UNSUPPORTED_GEOMETRY, "two surfaces meet in too intricate a curve", listOf(box.center))
        val centre = box.center
        val radius = box.size.length / 2
        if (abs(a.signedDistance(centre)) > radius || abs(b.signedDistance(centre)) > radius) return emptyList()
        // Nor does it hold one a surface with a border reaches: the cell's every point is further past it than curves are followed.
        if (meeting.beyond(centre) > radius + margin) return emptyList()
        val ka = a.curvatureBound(centre, radius)
        val kb = b.curvatureBound(centre, radius)
        val flat = radius * max(ka, kb) <= FLAT
        val spread = PI * (ka + kb) * radius
        val angle = acos((a.gradient(centre) dot b.gradient(centre)).coerceIn(-1.0, 1.0))
        val crossing = flat && angle > spread && angle < PI - spread
        return when {
            crossing -> listOf(Found.Crossing(box))
            radius <= closing && (a.closesWithin(centre, radius) || b.closesWithin(centre, radius)) -> throughClosing(centre)
            // Past a border the surfaces touch nowhere: a point of either within the cell would leave its centre nearer the border.
            radius <= smallest -> listOfNotNull(Found.Unresolved(centre).takeIf { meeting.beyond(centre) <= radius })
            else -> halves(box).flatMap(::cell)
        }
    }

    /**
     * Whether a curve is followed as far as its point [p]: past a border no further than the margin, and not to within
     * [SEED_CLEAR] shortest steps of where a nearest point jumps, which is further than any walk stops short of the jump.
     */
    private fun followed(p: Vec3): Boolean = meeting.beyond(p).let { out ->
        out <= 0.0 || (out <= margin && clearOfJumps(p, meeting.tangentAt(p, a.gradient(p) cross b.gradient(p))))
    }

    private fun clearOfJumps(p: Vec3, along: Vec3): Boolean =
        listOf(along, -along).all { meeting.joined(p, p + it * (margin * NEAR_JUMP * SEED_CLEAR)) }

    /** The cell split across each side at least half as long as its longest, so cells stay near cubes. */
    private fun halves(box: Aabb): List<Aabb> {
        val size = box.size
        val longest = size.largestComponent
        val splits = listOf(size.x, size.y, size.z).map { it >= longest / 2 }
        return (0 until CORNERS).filter { corner -> (0..2).all { axis -> splits[axis] || (corner shr axis) and 1 == 0 } }.map { corner ->
            val low = (0..2).map { axis ->
                val (from, length) = component(box.min, axis) to component(size, axis)
                if (splits[axis]) from + length / 2 * ((corner shr axis) and 1) else from
            }
            val high = (0..2).map { axis ->
                val length = component(size, axis)
                low[axis] + if (splits[axis]) length / 2 else length
            }
            Aabb(Vec3(low[0], low[1], low[2]), Vec3(high[0], high[1], high[2]))
        }
    }

    private fun component(v: Vec3, axis: Int) = when (axis) {
        0 -> v.x
        1 -> v.y
        else -> v.z
    }

    /**
     * The surfaces meet at or beside a point one of them closes to, where it bends without bound: the nearer the
     * curve passes, the smaller the cells that show it crosses there, their number growing as one over how near. It
     * is refused where it passes within [CLOSING_CELL] of the region, before a search that would end no other way.
     */
    private fun throughClosing(near: Vec3): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a curve through the point a surface closes to, where its sides meet in one point, is not built yet",
        listOf(near),
    )

    private companion object {
        const val FLAT = 0.05
        const val SMALLEST_CELL = 1e-7

        /** The share of the region a cell is of, at most, where a curve is taken to pass through a point a surface closes to. */
        const val CLOSING_CELL = 1e-3

        /**
         * The most cells one search looks at before it is refused as too intricate. None of the kernel's tests looks at
         * more; two million, the limit before, were most of a minute of a delete on a file's solid before it was refused.
         */
        const val MAX_CELLS = 200_000
        const val CORNERS = 8
        const val SEED_CLEAR = 4
    }
}

/**
 * Walks a branch from a seed with steps whose bend is proven, both ways, until it closes or leaves the region. Past a
 * surface's border it leaves at [PAST_BORDER] of the region's size, or sooner where it can go no further: the nearest
 * point of a surface that comes round near itself, as a spring's coils do, jumps from one part of its border to
 * another out there, and the curve followed ends in mid air, within [NEAR_JUMP] of the margin of the jump.
 */
internal class Marcher(private val meeting: Meeting, region: Aabb) {
    private val a = meeting.first
    private val b = meeting.second
    private val reach = region.size.length
    private val margin = reach * PAST_BORDER
    private val bounds = Aabb(region.min - Vec3(reach, reach, reach) * MARGIN, region.max + Vec3(reach, reach, reach) * MARGIN)

    /** The branch through [seed], or null where it can be followed neither way: a seed past a border, where the curve ends. */
    fun trace(seed: Vec3): Trace? {
        val ahead = meeting.tangentAt(seed, a.gradient(seed) cross b.gradient(seed))
        val forward = walk(seed, ahead)
        if (forward.closed) return Trace(forward.points, meeting.tangents(forward.points, true), true, forward.curvatures)
        val backward = walk(seed, -ahead)
        val points = backward.points.drop(1).asReversed() + forward.points
        if (points.size < 2) return null
        return Trace(points, meeting.tangents(points, false), false, backward.curvatures.asReversed() + forward.curvatures)
    }

    /** A walk from [start] along [heading] until it leaves the region or reaches a point where [stop] holds: its points and steps' bends. */
    fun walkOut(start: Vec3, heading: Vec3, stop: (Vec3) -> Boolean): Pair<List<Vec3>, List<Double>> {
        val points = arrayListOf(start)
        val curvatures = arrayListOf<Double>()
        var ahead = heading
        repeat(MAX_STEPS) {
            val (next, curvature) = step(points.last(), ahead) ?: return points to curvatures
            points += next
            curvatures += curvature
            ahead = meeting.tangentAt(next, ahead)
            if (left(next, points[points.size - 2]) || stop(next)) return points to curvatures
        }
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "a curve where two surfaces meet does not close or leave its region", listOf(start))
    }

    /** A walk from a seed: its points, the curvature bound of each step, and whether it came back to the seed. */
    private class Walk(val points: List<Vec3>, val curvatures: List<Double>, val closed: Boolean)

    private fun walk(seed: Vec3, direction: Vec3): Walk {
        val points = arrayListOf(seed)
        val curvatures = arrayListOf<Double>()
        var heading = direction
        repeat(MAX_STEPS) {
            val here = points.last()
            val closingCurvature = closing(here, heading, seed, points.size)
            if (closingCurvature != null) return Walk(points, curvatures + closingCurvature, true)
            val (next, curvature) = step(here, heading) ?: return Walk(points, curvatures, false)
            points += next
            curvatures += curvature
            heading = meeting.tangentAt(next, heading)
            if (left(next, here)) return Walk(points, curvatures, false)
        }
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "a curve where two surfaces meet does not close or leave its region", listOf(seed))
    }

    /** The curvature bound of the step that closes the walk on [seed], if the seed lies within one step ahead. */
    private fun closing(here: Vec3, heading: Vec3, seed: Vec3, taken: Int): Double? {
        if (taken < MIN_LOOP_STEPS) return null
        val offset = seed - here
        val along = offset dot heading
        val aside = (offset - heading * along).length
        return meeting.pieceCurvature(here, seed)?.takeIf { along > 0.0 && aside <= along * CLOSING_SLANT }
    }

    /**
     * Whether a walk that has come to [p] from [from] has left where the curve is wanted: a surface by more than a
     * little past its border, or the region. A seed is the point of the curve nearest a cell's centre, which lies
     * outside a region much longer than it is wide; a walk from there has not left the region while it comes nearer.
     */
    private fun left(p: Vec3, from: Vec3): Boolean = meeting.beyond(p) > margin || outside(p).let { it > 0.0 && it >= outside(from) }

    /** How far [p] lies outside the bounds: nothing within them. */
    private fun outside(p: Vec3): Double = Vec3(
        max(max(bounds.min.x - p.x, p.x - bounds.max.x), 0.0),
        max(max(bounds.min.y - p.y, p.y - bounds.max.y), 0.0),
        max(max(bounds.min.z - p.z, p.z - bounds.max.z), 0.0),
    ).length

    /**
     * The longest step, halving from an eighth of the region, whose bend is proven and whose end turns little from here;
     * null where there is none past a surface's border, however short a step that matters there, and the curve ends.
     */
    private fun step(here: Vec3, heading: Vec3): Pair<Vec3, Double>? {
        val sine = meeting.crossingSine(here)
        val shortest = if (meeting.beyond(here) > reach * OFF_SURFACE) margin * NEAR_JUMP else 0.0
        return generateSequence(reach * FIRST_STEP) { it / 2 }.take(MAX_HALVINGS).takeWhile { it >= shortest }.filter { length ->
            length * (a.curvatureBound(here, length) + b.curvatureBound(here, length)) <= PIECE_BEND * sine
        }.firstNotNullOfOrNull { length ->
            meeting.projection(here + heading * length, heading)?.let { next ->
                meeting.pieceCurvature(here, next)?.takeIf {
                    (meeting.tangentAt(next, heading) dot heading) > TURN_LIMIT
                }?.let { next to it }
            }
        } ?: if (shortest > 0.0) null else meeting.lost(here, Message.of("no step along it from there, however short, was proven"))
    }

    private companion object {
        const val MARGIN = 0.02

        /** A point this far past a border, against the region's size, is off the surface and not on its border. */
        const val OFF_SURFACE = 1e-9
        const val MAX_STEPS = 200_000
        const val MIN_LOOP_STEPS = 3
        const val CLOSING_SLANT = 0.2
        const val FIRST_STEP = 0.125
        const val MAX_HALVINGS = 50
        const val TURN_LIMIT = 0.98
    }
}

/** How far past a surface's border a curve is followed, against the size of the region it is wanted in. */
internal const val PAST_BORDER = 0.02

/** The shortest step taken past a border, against how far past it a curve is followed: a walk ends this near a jump. */
private const val NEAR_JUMP = 1.0 / 64
