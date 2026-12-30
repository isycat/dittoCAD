package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.ValueTest
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.hasHolding
import dittocad.kernel.remembered
import dittocad.numbers.Message
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.nextUp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.ulp

/**
 * The branches where [a] and [b] meet within [region], for surface pairs with no closed form. The region is divided
 * into cells: a cell farther from either surface than its farthest corner holds no point of the curve, since a signed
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
internal fun tracedBranches(
    a: Surface,
    b: Surface,
    region: Aabb,
    going: () -> Boolean = { true },
    past: Double? = null,
    wanted: Wanted? = null,
    ends: List<Vec3> = emptyList(),
    followedPast: Double = 0.0,
    onFiltered: () -> Unit = {},
): SurfaceIntersection.Curves {
    RegionTraces.count()
    val meeting = Meeting(a, b)
    // What the walks halved of the spline's pieces for their bends is theirs: none of it is held once they are done.
    return try {
        traced(meeting, region, going, Sought(past, wanted, ends, followedPast, onFiltered))
    } finally {
        meeting.splineQuadricHeld.takeIf { it.isInitialized() }?.value?.letGoOfHalves()
    }
}

/**
 * What a search asks besides its region: how far [past] a surface's border it looks, the curves [wanted], points it
 * knows a curve ends at, [ends], and how far past a border a branch found is [followedPast].
 */
private class Sought(val past: Double?, val wanted: Wanted?, val ends: List<Vec3>, val followedPast: Double, val onFiltered: () -> Unit)

// Rounding can put the centre on a face of the box. Its far corner then lies beyond half the diagonal.
private fun Aabb.reachFrom(centre: Vec3): Double {
    val dx = max(centre.x - minX, maxX - centre.x)
    val dy = max(centre.y - minY, maxY - centre.y)
    val dz = max(centre.z - minZ, maxZ - centre.z)
    return sqrt(dx * dx + dy * dy + dz * dz)
}

private fun traced(meeting: Meeting, region: Aabb, going: () -> Boolean, sought: Sought): SurfaceIntersection.Curves {
    val (past, wanted, followedPast) = Triple(sought.past, sought.wanted, sought.followedPast)
    val closed = closedOn(meeting, region) + sought.ends
    val levels = LevelCurves(meeting, region, region.size.length * SMALLEST_CELL, region.size.length * SMALLEST_CELL * LEVEL_WITH, closed)
    val branches = Branches(meeting, region, closed, followedPast)
    val section = if (closed.isEmpty()) ConeExit.of(meeting, region, branches) else null
    val cover = Cover(meeting, region, going, levels, closed, past, wanted, section)
    val cells = cover.cells()
    if (cover.filtered) sought.onFiltered()
    section?.complete?.let { return SurfaceIntersection.Curves(listOf(it)) }
    val crossed = cells.filterIsInstance<Found.Crossing>()
    // Where the surfaces may touch is known of the cells before any is asked for a seed: the curves they touch along
    // are followed first, and a cell a branch runs through is asked for none.
    val first = Touched(meeting, cells, region)
    cover.passed = branches::passes
    val seeded = crossed.all { cell ->
        val centre = cell.box.center
        val radius = cell.box.reachFrom(centre)
        branches.runsThrough(centre, radius) || first.runsThrough(centre, radius) ||
            cover.seeds(cell).onEach { (it as? Found.Seed)?.takeUnless(first::holds)?.let(branches::take) }.all { it is Found.Seed }
    }
    if (seeded) return first.with(branches.followed, levels.curves, closed)
    // A cell asked for its seed left one where the surfaces may touch: what touches is told only with those known too.
    cover.passed = { false }
    val found = cells.flatMap { if (it is Found.Crossing) cover.seeds(it) else listOf(it) }
    val all = Touched(meeting, found, region)
    val seeds = found.filterIsInstance<Found.Seed>().filterNot(all::holds)
    return all.with(Branches(meeting, region, closed, followedPast).also { seeds.forEach(it::take) }.followed, levels.curves, closed)
}

/** Where the surfaces touch among the cells [found] that could not be shown to cross, and the curves they touch along in [region]. */
private class Touched(meeting: Meeting, found: List<Found>, region: Aabb) {
    private val touches = touchesAt(meeting, found.filterIsInstance<Found.Unresolved>().map { it.point(meeting) })

    // A touching point where the surfaces do not cross is all they share there.
    private val along = touches.filter { it.directions.isNotEmpty() }.takeIf { it.isNotEmpty() }
        ?.let { touchingBranches(meeting, it, region) }.orEmpty()

    /**
     * Whether [seed] lies on a curve the surfaces touch along, which is followed as one of those: beside one, or nearer
     * its touching point than its caps reach, where the curve runs nowhere else.
     */
    fun holds(seed: Found.Seed): Boolean = along.any { it.passesWithin(seed.point, seed.radius) || it.nearTouch(seed.point) }

    /**
     * Whether the one arc a crossing cell's ball of [radius] about [centre] holds is on a curve the surfaces touch along:
     * one runs through the ball, in and out again ([TouchingBranch.runsThrough]), or all the ball lies nearer its
     * touching point than its cap reaches, where every point of their curve is on a cap ([TouchingBranch.nearTouch]).
     * Such a cell is asked for no seed, which [holds] would only drop.
     */
    fun runsThrough(centre: Vec3, radius: Double): Boolean = along.any { it.runsThrough(centre, radius) || it.nearTouch(centre, radius) }

    /**
     * All the surfaces share: these with the [plain] branches and the [level] curves they touch along, and the points of
     * [closed] none comes to.
     */
    fun with(plain: List<IntersectionCurve>, level: List<IntersectionCurve>, closed: List<Vec3>) =
        SurfaceIntersection.Curves(along + plain + level, touches.map(Touch::point) + alone(closed, plain + level), level)
}

/**
 * The points a B-spline closes to, its side brought to one point, its corners where the surface it is met with touches
 * it, and the points that surface bends without bound at, as a cone's apex, that lie on the other within the smallest
 * cell of [region]: no cell about such a point shows the surfaces to cross, and a branch that heads for it ends at it
 * ([Marcher]). At a corner where they touch, as a seal's plane rests on a spline's, the curve comes in with the
 * surfaces turning level, its steps shrinking with their angle, and no step reaches the corner.
 */
internal fun closedOn(meeting: Meeting, region: Aabb): List<Vec3> {
    val near = region.size.length * SMALLEST_CELL
    return meeting.drawn?.let { (formed, surface) ->
        val spline = surface as? BSplineSurface
        val own = spline?.bends?.closings?.filter { abs(formed.signedDistance(it)) <= near }.orEmpty()
        val corners = spline?.corners()?.filter { corner ->
            region.contains(corner, near) && abs(formed.signedDistance(corner)) <= near && meeting.crossingSine(corner) <= TOUCHING_SINE &&
                own.none { it.distanceTo(corner) <= near }
        }.orEmpty()
        own + corners + formed.pointsBentWithoutBound().filter { region.contains(it, near) && abs(surface.signedDistance(it)) <= near }
    } ?: closedPoles(meeting, region, near)
}

private fun closedPoles(meeting: Meeting, region: Aabb, near: Double): List<Vec3> {
    fun polesOf(surface: Surface, other: Surface): List<Vec3> {
        val spline = surface as? BSplineSurface
        val own = if (spline != null && spline.mayCloseAtBorder()) {
            spline.bends.closings.filter { region.contains(it, near) && abs(other.signedDistance(it)) <= near }
        } else {
            emptyList()
        }
        val singular = surface.pointsBentWithoutBound().filter { region.contains(it, near) && abs(other.signedDistance(it)) <= near }
        return own + singular
    }
    return (polesOf(meeting.first, meeting.second) + polesOf(meeting.second, meeting.first)).fold(emptyList()) { kept, p ->
        if (kept.any { it.distanceTo(p) <= near }) kept else kept + p
    }
}

private fun BSplineSurface.mayCloseAtBorder(): Boolean {
    val precision = Tolerance.DEFAULT.linear
    fun collapsed(count: Int, at: (Int) -> Vec3): Boolean = (1 until count).any { i -> at(i - 1).distanceTo(at(i)) <= precision }
    val rows = net.size
    val cols = net.first().size
    return collapsed(cols) { net.first()[it] } ||
        collapsed(cols) { net.last()[it] } ||
        collapsed(rows) { net[it].first() } ||
        collapsed(rows) { net[it].last() }
}

/** The corners of a B-spline's span, along each way it does not close round. */
internal fun BSplineSurface.corners(): List<Vec3> = cornerParameters().map(::point)

/** The parameters of a B-spline's corners ([corners]). */
internal fun BSplineSurface.cornerParameters(): List<Vec2> {
    if (periodU != null || periodV != null) return emptyList()
    return listOf(spanU.start, spanU.endInclusive).flatMap { u -> listOf(spanV.start, spanV.endInclusive).map { v -> Vec2(u, v) } }
}

/** Those of [closed] that none of [curves] ends at: a point a surface closes to that no curve comes to is all the surfaces share there. */
private fun alone(closed: List<Vec3>, curves: List<IntersectionCurve>): List<Vec3> =
    closed.filter { at -> curves.none { at == it.trace.points.first() || at == it.trace.points.last() } }

/**
 * A function within a cell, its [value] at the centre, its unit [normal] there and how far it may [stray], at most,
 * from changing at the rate of one along that normal anywhere in the cell.
 */
internal class NearlyLinear(val value: Double, val normal: Vec3, val stray: Double)

private fun Cell.apartFrom(other: Cell, box: Aabb, near: Double, flat: Double): Boolean {
    if (surface !is Cone && other.surface !is Cone) return false
    // A crossing or level cell is flat and its centre lies within its radius of both surfaces.
    val limit = near + minOf(flatRadius(flat), other.flatRadius(flat))
    if (max(abs(distance), abs(other.distance)) <= limit) return false
    val a = band(limit)
    val b = other.band(limit)
    return a != null && b != null && a.apartFrom(b, box, centre)
}

private fun DistanceBand.apartFrom(other: DistanceBand, box: Aabb, centre: Vec3): Boolean {
    // A rounded midpoint can lie nearer one side of the cell than the other.
    val reach = Vec3(
        max(centre.x - box.minX, box.maxX - centre.x),
        max(centre.y - box.minY, box.maxY - centre.y),
        max(centre.z - box.minZ, box.maxZ - centre.z),
    )
    return misses(reach) || other.misses(reach) || apart(other, reach)
}

// A crossing cell has radius times bend at most flat. Its centre cannot be farther from the axis than this ball reaches.
private fun Cell.flatRadius(flat: Double): Double = when (val wall = surface) {
    is Torus -> flat * wall.minor
    is Cylinder -> flat * wall.radius
    is Cone -> {
        val scale = flat * sqrt(1.0 + wall.slope * wall.slope)
        (wall.frame.offAxis(centre) + radius) * scale / (1.0 + scale)
    }
    else -> Double.POSITIVE_INFINITY
}

private class DistanceBand(val low: Double, val high: Double, val normal: Vec3) {
    fun misses(reach: Vec3) = outside(low, high, normal, reach)

    fun apart(other: DistanceBand, reach: Vec3): Boolean = if ((normal dot other.normal) >= 0.0) {
        outside(low - other.high, high - other.low, normal - other.normal, reach)
    } else {
        outside(low + other.low, high + other.high, normal + other.normal, reach)
    }

    private fun outside(least: Double, most: Double, slope: Vec3, reach: Vec3): Boolean {
        val spread = abs(slope.x) * reach.x + abs(slope.y) * reach.y + abs(slope.z) * reach.z
        return least > spread || most < -spread
    }
}

// A length exceeds its tangent by between zero and the squared displacement divided by twice the length.
private fun Cell.band(near: Double): DistanceBand? = when (val wall = surface) {
    is Plane -> DistanceBand(distance - near, distance + near, normal)
    is Cylinder -> radialBand(wall.frame.offAxis(centre), 1.0, near)
    is Cone -> {
        // The signed distance uses the radius at this height, with its sign. Keep the search across the apex.
        val at = wall.radius + wall.slope * ((centre - wall.frame.origin) dot wall.frame.z)
        val scale = hypot(wall.slope, 1.0)
        if (at <= abs(wall.slope) * radius + near * scale) null else radialBand(wall.frame.offAxis(centre), scale, near)
    }
    is Torus -> tubeBand(wall, near)
    else -> null
}

private fun Cell.radialBand(radial: Double, scale: Double, near: Double): DistanceBand? = if (radial > radius + near) {
    DistanceBand(distance - near, distance + near + radius * radius / (2 * radial * scale), normal)
} else {
    null
}

private fun Cell.tubeBand(wall: Torus, near: Double): DistanceBand? {
    val radial = wall.frame.offAxis(centre)
    val tube = hypot(radial - wall.major, (centre - wall.frame.origin) dot wall.frame.z)
    if (wall.major <= wall.minor || radial <= radius + near || tube <= radius + near) return null
    // Inside the core circle the radial excess lowers the tube distance, by at most that excess.
    val lower = if (radial < wall.major) radius * radius / (2 * radial) else 0.0
    // The distance to the centre's nearest point on that circle bounds the tube distance above.
    return DistanceBand(distance - near - lower, distance + near + radius * radius / (2 * tube), normal)
}

/** The share of the region a cell is of, at least: one smaller that still shows no crossing is left as it is. */
internal const val SMALLEST_CELL = 1e-7

/** How many of the smallest cells off the other surface a patch may lie, all of it, and be level with it. */
private const val LEVEL_WITH = 16.0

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
 * without covering the region in cells: as a file's edge between them is laid on the branch it stands for. A branch
 * that heads for one of [ends], points where the two touch that the caller knows the curve ends at, ends there, as at
 * a point a surface closes to: the steps towards it shrink with the angle the two cross at and none reaches it. It is
 * followed [past] a border further than a search would go, as far as points it must reach lie out there. Null where
 * no point of the curve is settled on near [near], or the branch cannot be followed from it.
 * Within [halvesWithin] of a border the walk can take the same short steps as on the drawn surface.
 */
internal fun branchNear(
    a: Surface,
    b: Surface,
    near: Vec3,
    region: Aabb,
    ends: List<Vec3> = emptyList(),
    past: Double = 0.0,
    halvesWithin: Double = 0.0,
): IntersectionCurve? {
    val meeting = Meeting(a, b)
    val seed = meeting.nearest(near) ?: return null
    TracingWork.followed++
    return Marcher(meeting, region, closedOn(meeting, region) + ends, past, halvesWithin).trace(seed)?.let {
        IntersectionCurve(a, b, it, meeting.drawnOn, meeting.twinOn)
    }
}

/**
 * The point of the curve nearest [near], by Newton's method with least-norm steps, or null where it does not settle.
 * Each step's point is found on a spline surface from the last step's: Newton's method follows one sheet of each
 * distance from where it starts, and searching each surface's whole spread again at every step, as each step
 * of every knot of every trace did, was most of the collision search's work on the RC buggy.
 */
internal fun Meeting.nearest(near: Vec3): Vec3? = nearestOnSheets(near, null, null)?.point

/**
 * The one branch of the curve where [a] and [b] meet through [seed], a point of both on the sheets it names, followed
 * from there without covering the region in cells and from those sheets, with no search for the seed's nearest points
 * again: a caller that has shown the seed's sheets are the ones it wants keeps to them. Each way it ends where it
 * closes, at one of the seed's ends, or out of the region ([Marcher.traceWhole]); null where it stops short of all of them.
 */
internal fun branchFrom(a: Surface, b: Surface, seed: Seed, region: Aabb): IntersectionCurve? {
    val meeting = Meeting(a, b)
    TracingWork.followed++
    return Marcher(meeting, region, closedOn(meeting, region) + seed.ends, seed.past).traceWhole(seed.at)?.let {
        IntersectionCurve(a, b, it, meeting.drawnOn, meeting.twinOn)
    }
}

/**
 * [drawn], a curve where two surfaces meet, on [a] and [b], those surfaces run on past where a file drew them: its
 * stretch on the drawn surfaces, walked on at an end that leaves them as far as a walk goes in [region], ending at any
 * of [ends] ([Marcher.walkOut]). Within their drawn borders the surfaces run on are the drawn ones, and the stretch
 * there is not traced again.
 */
internal fun ranOn(drawn: IntersectionCurve, a: Surface, b: Surface, region: Aabb, ends: List<Vec3>): IntersectionCurve {
    val (points, tangents) = drawn.trace.let { it.points to it.tangents }
    val onDrawn = { p: Vec3 -> a.pastDrawn(p) == 0.0 && b.pastDrawn(p) == 0.0 }
    val (from, to) = points.indexOfFirst(onDrawn) to points.indexOfLast(onDrawn)
    if (drawn.trace.closed || from < 0 || to <= from) return drawn
    val meeting = Meeting(a, b)
    val marcher = Marcher(meeting, region, closedOn(meeting, region) + ends, drawnBorders = true)
    val out = { at: Int, way: Double, leaves: Boolean ->
        if (leaves) marcher.walkOut(points[at], tangents[at] * way) { false } else WalkedOut(listOf(points[at]), emptyList())
    }
    val (before, after) = out(from, -1.0, from > 0) to out(to, 1.0, to < points.size - 1)
    val knots = before.points.asReversed() + points.subList(from + 1, to + 1) + after.points.drop(1)
    val bends = before.bends.asReversed() + (from until to).map(drawn.trace.numbers::curvatureOf) + after.bends
    return IntersectionCurve(a, b, Trace(knots, meeting.tangents(knots, false), false, bends))
}

/**
 * How far [p] lies past the border a file drew a B-spline to, where it is run on past it ([BSplineSurface.ranOnFrom]),
 * measured along it: out there each of its lines goes on straight, as [beyond] has a border's slope carried on. Run on,
 * the surface keeps the drawn one's parameters. Nothing for any other surface.
 */
private fun Surface.pastDrawn(p: Vec3): Double {
    val drawn = splineBase?.ranOnFrom ?: return 0.0
    val uv = parameters(p)
    val within = Vec2(uv.x.coerceIn(drawn.spanU), uv.y.coerceIn(drawn.spanV))
    return if (within == uv) 0.0 else point(uv).distanceTo(point(within))
}

/** The branches followed so far in one search of [region], each from the first seed found on it: they grow with the search and end with it. */
internal class Branches(
    private val meeting: Meeting,
    private val region: Aabb,
    private val closed: List<Vec3>,
    private val past: Double = 0.0,
) {
    private val traced = ArrayList<IntersectionCurve>()

    val followed: List<IntersectionCurve> get() = traced

    private var first: Pair<Found.Seed, IntersectionCurve>? = null

    // A provisional trace is used only if the ordinary search selects its seed.
    fun prepare(seed: Found.Seed): IntersectionCurve? = follow(seed)?.also { first = seed to it }

    private fun follow(seed: Found.Seed): IntersectionCurve? {
        val trace = Marcher(meeting, region, closed, past).trace(seed.point) ?: return null
        return IntersectionCurve(meeting.first, meeting.second, trace, meeting.drawnOn, meeting.twinOn)
    }

    /**
     * Follows the branch through [seed], unless one followed already passes it. A branch followed before that ended
     * short of the seed, as one does a little sooner past a border than the next, is all on the new one, which stands
     * for both.
     */
    fun take(seed: Found.Seed): Boolean {
        if (passes(seed)) return true
        val made = first?.takeIf { it.first === seed }?.second ?: follow(seed) ?: return false
        traced.removeAll { old ->
            val knots = old.trace.points
            listOf(knots.first(), knots[knots.size / 2], knots.last()).all { made.trace.passes(it, made.errorBound + old.errorBound) }
        }
        traced += made
        return true
    }

    /** Whether a branch followed already passes [seed], which would start nothing new. */
    fun passes(seed: Found.Seed): Boolean = traced.any { it.trace.passes(seed.point, seed.radius / 2 + it.errorBound) }

    /**
     * Whether a branch followed already runs through the ball of [radius] about [centre], in and out again: the one arc
     * a cell there holds, where the surfaces are flat and cross, is that branch's, and a seed on it would start
     * nothing. A branch that ends within the ball may leave the rest of the arc to another.
     */
    fun runsThrough(centre: Vec3, radius: Double): Boolean = traced.any { curve ->
        val trace = curve.trace
        val numbers = trace.numbers
        val along = numbers.along
        val runs = trace.chords.holding(centre, radius).any { index ->
            trace.pieces[index].chordDistance(centre) + sagitta(numbers.curvatureOf(index), along[index + 1] - along[index]) <= radius
        }
        runs && (
            trace.closed ||
                listOf(trace.points.first(), trace.points.last()).all { it.distanceTo(centre) > radius + curve.errorBound }
            )
    }
}

private fun stretches(breaks: List<Double>, span: Int, each: Int): List<Pair<Double, Double>> {
    val from = breaks[span]
    val to = breaks[span + 1]
    return (0..each).map { from + (to - from) * it / each }.zipWithNext()
}

/**
 * What the cover finds in a cell: that the curve crosses it, a seed on the arc that does, or a smallest cell whose
 * normals never separate.
 */
internal sealed interface Found {
    /**
     * A cell [box] small enough that both surfaces are nearly flat in it and cross: it holds the curve only as an arc
     * across it. [seeded] finds the seed of that arc where the cell was found some way that gives it more cheaply.
     */
    class Crossing(val box: Aabb, val seeded: (() -> List<Found>?)? = null) : Found

    /** A point of the curve, projected from the centre of a cell of reach [radius] that the curve crosses. */
    class Seed(val point: Vec3, val radius: Double) : Found

    /** A cell, as small as cells go, where the surfaces could not be shown to cross: a touching point lies in or near it. */
    class Unresolved(val centre: Vec3, private val settled: Vec3? = null) : Found {
        fun point(meeting: Meeting): Vec3 = settled ?: pointOfTouch(meeting, centre)
    }
}

/**
 * The points where the surfaces touch, one for each cluster of unresolved cells: the point of the first surface where
 * the second's distance has a critical point along it, found by Newton's method on the distance's slope along the
 * first surface, its second derivative there the second surface's less the first's curvature times its slope across.
 * A critical value off zero means the surfaces come close without touching there, which is not built yet.
 */
internal fun touchesAmong(meeting: Meeting, centres: List<Vec3>): List<Touch> =
    touchesAt(meeting, centres.map { pointOfTouch(meeting, it) })

private fun pointOfTouch(meeting: Meeting, centre: Vec3): Vec3 {
    val (a, b) = meeting.first to meeting.second
    return (0 until TOUCH_STEPS).fold(a.point(a.parameters(centre))) { p, _ ->
        val n = a.gradient(p)
        val g = b.gradient(p)
        val across = n.anyPerpendicular()
        val along = n cross across
        val hessian = b.hessian(p) + a.hessian(p) * -(g dot n)
        val (h11, h12, h22) = Triple(hessian.form(across), across dot (hessian * along), hessian.form(along))
        val (g1, g2) = (g dot across) to (g dot along)
        val determinant = h11 * h22 - h12 * h12
        val step = across * ((h22 * g1 - h12 * g2) / determinant) + along * ((h11 * g2 - h12 * g1) / determinant)
        // A step that is no number, where the slopes' rates cancel, leads nowhere: the point stays.
        (p - step).takeIf { it.isFinite }?.let { a.point(a.parameters(it)) } ?: p
    }.takeIf { abs(b.signedDistance(it)) <= TOUCHING_GAP * (1.0 + it.largestComponent) }
        ?: touching(centre)
}

private fun touchesAt(meeting: Meeting, points: List<Vec3>): List<Touch> {
    val distinct = points.fold(emptyList<Vec3>()) { kept, p ->
        if (kept.any { it.distanceTo(p) <= SAME_TOUCH * (1.0 + p.largestComponent) }) kept else kept + p
    }
    return distinct.map { Touch(meeting.first, meeting.second, it) }
}

private const val TOUCH_STEPS = 12
private const val TOUCHING_GAP = 1e-12

internal fun Aabb.touchGap(): Double {
    val largest = maxOf(min.largestComponent, max.largestComponent)
    return (TOUCHING_GAP * (1.0 + largest).nextUp()).nextUp()
}

private const val SAME_TOUCH = 1e-9

/**
 * How many cells the searches for where two surfaces meet have looked at since the kernel was loaded: what a test
 * counts that work by, whatever else the machine does. Read between two points of one thread's work.
 */
object TracingWork {
    var cells: Long = 0L
        internal set

    var cornerSlots: Long = 0L
        internal set

    /** How many meetings were followed through points known on the curve, with no search of their region ([meetingThrough]). */
    var followedThrough: Long = 0L
        internal set

    /** How many stretches of traced curves were searched for their extremes along an axis ([IntersectionCurve.extremes]). */
    var extremeSearches: Long = 0L
        internal set

    /** How many shells about a patch's middle were asked how sharply a surface bends within them ([Cover.turnWithin]). */
    var shells: Long = 0L
        internal set

    /** How many pieces of B-spline spans were bounded for how sharply they bend ([Piece]). */
    var pieces: Long = 0L
        internal set

    /** How many times a curve leaving a point where two surfaces touch was solved for where it lies a distance out ([Cap]). */
    var capPoints: Long = 0L
        internal set

    /** How many branches were followed alone from a point of them ([branchNear]), not found by searching a region. */
    var followed: Long = 0L
        internal set

    /** How many walks' last steps to a point a surface closes to were tried, each asking where the curve lies on the way ([Marcher]). */
    var arrivals: Long = 0L
        internal set

    /** How many steps walks along where two surfaces meet began ([Marcher]): each first asks whether the work is still wanted. */
    var walkSteps: Long = 0L
        internal set

    /** How many surface pairs' intersections were worked out, not found among those the thread worked out lately. */
    var meetings: Long = 0L
        internal set

    /** How many cells the curve was taken to cross were asked for a seed on its arc there ([Cover.seeds]). */
    var seeds: Long = 0L
        internal set

    /** How many spans of a tube's spine were asked whether they keep clear of another tube's spine ([TubeSpacing]). */
    var spacingSpans: Long = 0L
        internal set

    /** How many boxes of two tubes' spines' parameters were bounded to show they share only where they touch ([touchingOnlyAt]). */
    var touchBoxes: Long = 0L
        internal set

    /** How many patches of faces' parameters were halved in to rule out loops of where two faces meet ([followedBranches]). */
    var patches: Long = 0L
        internal set

    /** How many pieces of lines between patches were searched for the other surface ([followedBranches]). */
    var linePieces: Long = 0L
        internal set

    /** How many meetings of two faces were followed from their stops ([followedBranches]), and how many were searched as before after all. */
    var followedMeetings: Long = 0L
        internal set
    var unfollowed: Long = 0L
        internal set

    /** How many lengths of a step along a curve were tried ([Marcher]), and how many bounds of a B-spline's bend were searched for. */
    var stepLengths: Long = 0L
        internal set
    var bendSearches: Long = 0L
        internal set

    /** How many times a surface's gradient was taken where curves meet ([Meeting]): a step's proof, tangent and crossing angle ask it. */
    var gradients: Long = 0L
        internal set

    /** How many points of traced curves were found by projecting onto both surfaces ([IntersectionCurve.point]), not kept from before. */
    var curvePoints: Long = 0L
        internal set

    /** How many closed branches were traced along a cylinder's lines or a torus's circles ([turningBranches]). */
    var rulingRings: Long = 0L
        internal set
}

private fun Meeting.coverSheets(): Pair<Surface, Surface>? {
    drawn?.let { return it }
    if (first.splineBase == null || second.splineBase == null) return null
    return if (first is OffsetSurface && second is BSplineSurface && second.isStripAcross(first.base)) {
        first to second
    } else {
        second to first
    }
}

// A ruled strip covers the crossing in one span across its width, without the offset's extra reach.
private fun BSplineSurface.isStripAcross(base: BSplineSurface): Boolean {
    val alongU = breaksU.size - 1
    val alongV = breaksV.size - 1
    val ruled = (degreeU == 1 && alongU == 1) || (degreeV == 1 && alongV == 1)
    return ruled && alongU.toLong() * alongV <= (base.breaksU.size - 1L) * (base.breaksV.size - 1)
}

private fun patchBendFrom(surface: Surface): ((Double, Double, Double, Double, Double) -> Double)? = when (surface) {
    is BSplineSurface -> { lowU, lowV, highU, highV, reach -> surface.bends.boundOver(Vec2(lowU, lowV), Vec2(highU, highV), reach) }
    is OffsetSurface -> { lowU, lowV, highU, highV, reach -> surface.bends.boundOver(Vec2(lowU, lowV), Vec2(highU, highV), reach) }
    else -> null
}

private fun borderPatchBend(
    surface: Surface,
    at: (Double) -> Vec2,
    carried: (Vec2, Double) -> Double?,
): ((Double, Double, Double, Double, Double) -> Double)? = patchBendFrom(surface)?.let { own ->
    { lowU, lowV, highU, highV, reach ->
        val midU = (lowU + highU) * HALF
        val midV = (lowV + highV) * HALF
        val along = if (midV > reach) carried(at(midU), reach) else null
        val a = at(lowU)
        val b = at(highU)
        along ?: own(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y), reach)
    }
}

private class SpanEnds(breaks: List<Double>, degree: Int, spans: List<Int>) {
    private val width = maxOf(2, degree)
    private val offsets = spans.withIndex().associate { it.value to it.index * width }
    val ends = StretchEnds(spans.flatMap { span -> stretches(breaks, span, width) })

    fun of(span: Int): IntRange = offsets.getValue(span).let { it until it + width }
}

private class FormedHint(val centre: Vec3, val uv: Vec2, val dist: Double, val onHull: Boolean = false)

private class BendBall(val centre: Vec3, val radius: Double, val bend: Double, val outer: BendBall? = null) {
    fun covering(at: Vec3, reach: Double, nested: Boolean = false): BendBall? = when {
        nested || at.distanceTo(centre) + reach <= radius -> this
        outer != null && at.distanceTo(outer.centre) + reach <= outer.radius -> outer
        else -> null
    }

    fun withOuter(parent: BendBall?, childReach: Double): BendBall = BendBall(
        centre,
        radius,
        bend,
        parent?.takeIf { it.radius > childReach }?.let { BendBall(it.centre, it.radius, it.bend) },
    )
}

/** Inherited search bounds passed from a splitting patch to its two halves. */
private class PatchParent(
    val midU: Double,
    val midV: Double,
    val centre: Vec3,
    val sought: Double,
    val hint: FormedHint? = null,
    val ownBend: BendBall? = null,
    val formedBend: BendBall? = null,
)

/** Reusable scalar scratch for checking one patch, so pruned and crossing patches allocate no wrapper objects. */
private class PatchWork {
    var lowU = 0.0
    var lowV = 0.0
    var highU = 0.0
    var highV = 0.0
    var midU = 0.0
    var midV = 0.0
    var centre: Vec3 = Vec3.ZERO
    var signed = 0.0
    var beyond = 0.0
    var uv: Vec2? = null
    var dist = 0.0
    var onHull = false
    var reach = 0.0
    var radius = 0.0
    var bend = 0.0
    var formedBend = 0.0
    var angle = 0.0
    var flatCrossing = false
    var level = false
    var monotonicFormed = false
    var coveringBend: BendBall? = null
    var coveringFormedBend: BendBall? = null
}

// A foot reaching the box projection attains the distance bound even if the offset folds elsewhere.
private fun OffsetSurface.footOnHull(centre: Vec3, parent: FormedHint): Vec2? {
    if (!parent.onHull || hull.contains(centre)) return null
    val closest = hull.closestTo(centre)
    return followed(closest, parent.uv).takeIf { point(it) == closest }
}

private fun Aabb.closestTo(p: Vec3): Vec3 = Vec3(
    p.x.coerceIn(minX, maxX),
    p.y.coerceIn(minY, maxY),
    p.z.coerceIn(minZ, maxZ),
)

/**
 * What a patch is of: its points over two parameters, none where it has none, its normals, how it bends within a
 * reach of parameters given where those say so sooner than their point does, and the seed of the arc across a patch
 * about parameters given, of a reach given. Without a seed a patch lies past a border, where nothing touches and
 * the seed is the one [carried] gives, or found as any cell's is.
 */
private class Sheet(
    val point: (Double, Double) -> Vec3?,
    val normal: (Double, Double) -> Vec3,
    val bend: ((Vec3, Double, Double, Double) -> Double)? = null,
    val seed: ((Vec2, Double) -> List<Found>)? = null,
    val carried: ((Vec2, Double) -> List<Found>?)? = null,
    val patchBend: ((Double, Double, Double, Double, Double) -> Double)? = null,
)

/**
 * The shortest step over a sheet past a border from its parameters [st] down the distance of [formed], the sheet's
 * slopes there read from its points [reach] either side; null where the sheet has no point there or the distance
 * no slope along it.
 */
private fun slid(formed: Surface, point: (Double, Double) -> Vec3?, st: Vec2, reach: Double): Vec2? {
    if (!st.isFinite) return null
    val p = point(st.x, st.y) ?: return null
    val out = point(st.x, st.y + reach) ?: return null
    val ahead = point(st.x + reach, st.y) ?: return null
    val behind = point(st.x - reach, st.y) ?: return null
    val offX = out.x - p.x
    val offY = out.y - p.y
    val offZ = out.z - p.z
    val alongX = (ahead.x - behind.x) * HALF
    val alongY = (ahead.y - behind.y) * HALF
    val alongZ = (ahead.z - behind.z) * HALF
    val grad = formed.gradient(p)
    val slopeX = grad.x * alongX + grad.y * alongY + grad.z * alongZ
    val slopeY = grad.x * offX + grad.y * offY + grad.z * offZ
    val e = alongX * alongX + alongY * alongY + alongZ * alongZ
    val f = alongX * offX + alongY * offY + alongZ * offZ
    val g = offX * offX + offY * offY + offZ * offZ
    val shortX = g * slopeX - f * slopeY
    val shortY = e * slopeY - f * slopeX
    val steep = slopeX * shortX + slopeY * shortY
    return if (steep > 0.0) {
        val scale = formed.signedDistance(p) / steep * reach
        Vec2(st.x - shortX * scale, st.y - shortY * scale)
    } else {
        null
    }
}

/** How a B-spline bends within a reach of a point of a sheet of it: proven, piece by piece of its spans ([SurfaceBends.bound]). */
private fun bendFrom(surface: Surface): ((Vec3, Double, Double, Double) -> Double)? =
    (surface as? BSplineSurface)?.let { own -> { centre, _, _, reach -> own.bends.bound(centre, reach) } }

/** How the B-spline [surface] carried straight on past its side at [uv] bends within a reach given of that point of the side. */
private fun carriedPast(surface: Surface, uv: Vec2): ((Double) -> Double?)? = (surface as? BSplineSurface)?.let { own ->
    { reach -> own.sideBends.carriedNear(uv, own.point(uv), reach) }
}

private const val FLAT = 0.05

/** How many times smaller than the last a level patch is before it is asked again for a curve the surfaces touch along. */
private const val LEVEL_RETRY = 16.0

private val CUBE_DIAGONAL = sqrt(3.0)

private class Corners(val low: Vec3, val high: Vec3, val lowHigh: Vec3, val highLow: Vec3, val side: PatchParent? = null) {
    fun furthestFrom(centre: Vec3): Double =
        maxOf(low.distanceTo(centre), high.distanceTo(centre), lowHigh.distanceTo(centre), highLow.distanceTo(centre))
}

private fun cornersOf(sheet: Sheet, lowU: Double, lowV: Double, highU: Double, highV: Double): Corners? {
    val a = sheet.point(lowU, lowV) ?: return null
    val b = sheet.point(highU, highV) ?: return null
    val c = sheet.point(lowU, highV) ?: return null
    val d = sheet.point(highU, lowV) ?: return null
    return Corners(a, b, c, d)
}

private fun surfacePoint(surface: Surface, u: Double, v: Double): Vec3 = when (surface) {
    is BSplineSurface -> surface.pointAt(u, v)
    is OffsetSurface -> surface.point(u, v)
    else -> surface.point(Vec2(u, v))
}

private fun wrappedIn(period: Double?, span: ClosedFloatingPointRange<Double>, raw: Double): Double? {
    val value = period?.let { wrapped(raw, span.start, it) } ?: raw
    return value.takeIf { it in span }
}

private fun cube(centre: Vec3, radius: Double): Aabb =
    (Vec3(1.0, 1.0, 1.0) * (radius / CUBE_DIAGONAL)).let { Aabb(centre - it, centre + it) }

// The normals' spreads cannot close the angle between two nearly flat surfaces that cross.
private fun crosses(normalA: Vec3, normalB: Vec3, ka: Double, kb: Double, radius: Double): Boolean {
    val spread = PI * (ka + kb) * radius
    val angle = acos((normalA dot normalB).coerceIn(-1.0, 1.0))
    return radius * max(ka, kb) <= FLAT && angle > spread && angle < PI - spread
}

/** The reach below which a level patch or cell's halves are sought again: its own where it was sought, else [sought]. */
private fun soughtBelow(level: Boolean, reach: Double, sought: Double): Double = if (seeks(level, reach, sought)) reach else sought

/** Whether a patch of [sheet] is [level] and drawn over the other surface's parameters, as a curve they touch along is followed from. */
private fun drawn(level: Boolean, sheet: Sheet): Boolean = level && sheet.seed != null

private fun seeks(level: Boolean, reach: Double, sought: Double): Boolean = level && reach * LEVEL_RETRY <= sought

/**
 * Whether surfaces that run side by side through a flat cell of [radius], their distances from its centre and
 * their normals there, stay apart all through it.
 */
private fun apart(first: Cell, second: Cell): Boolean {
    val radius = first.radius
    val bend = first.bend + second.bend
    val normalA = first.normal
    val normalB = second.normal
    val sense = if ((normalA dot normalB) >= 0.0) 1.0 else -1.0
    val dx = normalA.x - normalB.x * sense
    val dy = normalA.y - normalB.y * sense
    val dz = normalA.z - normalB.z * sense
    val slope = sqrt(dx * dx + dy * dy + dz * dz)
    val turn = bend / (1.0 - 2 * bend * radius)
    return abs(first.distance - second.distance * sense) > slope * radius + turn * radius * radius * HALF
}

/**
 * Whether a cell holds no point of both surfaces, told by where two of their distances,
 * each nearly linear in it, vanish together ([meetBeyond]).
 */
private fun meetsNowhere(first: Cell, second: Cell, squares: TubePair.Reading?): Boolean {
    val radius = first.radius
    val linearA = linearCell(first)
    val linearB = linearCell(second)
    val level = squares?.linear(radius)
    val abClear = linearA != null && linearB != null && meetBeyond(linearA, linearB, radius)
    val alClear = linearA != null && level != null && meetBeyond(linearA, level, radius)
    val blClear = linearB != null && level != null && meetBeyond(linearB, level, radius)
    return abClear || alClear || blClear
}

private fun linearCell(cell: Cell): NearlyLinear? {
    val bend = cell.bend
    val radius = cell.radius
    val product = bend * radius
    if (product > FLAT) return null
    return NearlyLinear(cell.distance, cell.normal, bend / (1.0 - 2 * product) * radius * radius * HALF)
}

/**
 * Whether two functions nearly linear in a cell of [radius] ([NearlyLinear]) vanish together nowhere in it.
 */
private fun meetBeyond(one: NearlyLinear, other: NearlyLinear, radius: Double): Boolean {
    val a = one.value
    val b = other.value
    val cosine = one.normal dot other.normal
    val sine = sqrt(max(0.0, 1.0 - cosine * cosine))
    if (sine <= 0.0) return false
    val nearest = sqrt(max(0.0, a * a + b * b - 2 * cosine * a * b)) / sine
    return nearest - (one.stray + other.stray) / sine > radius
}

private class Cover(
    private val meeting: Meeting,
    private val region: Aabb,
    private val going: () -> Boolean,
    private val levels: LevelCurves,
    private val closed: List<Vec3>,
    past: Double? = null,
    private val wanted: Wanted? = null,
    private val section: ConeExit? = null,
) {
    private val a = meeting.first
    private val b = meeting.second
    private val smallest = region.size.length * SMALLEST_CELL

    // Terminal cells reach the level margin or have no representable midpoint on their longest side.
    private val nearestCell = max(smallest * LEVEL_WITH, max(region.min.largestComponent, region.max.largestComponent).ulp * CUBE_DIAGONAL)
    private val closing = region.size.length * CLOSING_CELL
    private val drawnClosing = region.size.length * CLOSING_PATCH
    private val margin = region.size.length * PAST_BORDER

    /**
     * How far past a border a cell may lie, all of it, and be searched: as far as curves are followed, or no further
     * than the faces they are wanted on reach, where that is given. A branch that comes nearer is found from a cell
     * nearer and followed out to the margin all the same; one that comes no nearer lies on neither face.
     */
    private val soughtPast = past?.let { minOf(margin, maxOf(it, margin * NEAR_JUMP)) } ?: margin
    private var visited = 0
    var filtered = false
    private val walks = Marcher(meeting, region)
    private val coneBox = when {
        closed.isNotEmpty() -> null
        a is Cone && b is Pipe -> reachableContact(b)
        b is Cone && a is Pipe -> reachableContact(a)
        else -> null
    }
    private val tubes = TubePair.of(a, b)
    private val pipes = listOf(a, b).filterIsInstance<Pipe>()
    private val signedAndGap = DoubleArray(2)
    private val framedScratch = DoubleArray(Framed.SIZE)
    private val patchWork = PatchWork()
    private var seedU = 0.0
    private var seedV = 0.0

    /** Where two tubes' spines keep too far apart for them to meet, found once for the region. */
    private val spacing by lazy { tubes?.spacing(region, smallest) }

    /** Whether a seed lies on a branch followed already, which no one need ask whether it is followed as far as. */
    var passed: (Found.Seed) -> Boolean = { false }

    /**
     * The cells of the region the curve crosses, and the smallest that it may touch in, none yet asked for a seed. Two
     * splines are met over one sheet's parameters: a search in space fills cells along every millimetre of a curve
     * as small as the sharpest bend anywhere within reach asks, as along a thread's flank beside its crest's rounding,
     * where a patch of the flank itself bends no more than the flank does.
     */
    fun cells(): List<Found> = meeting.coverSheets()?.let { (formed, surface) -> overParameters(formed, surface) }
        ?: cell(region)

    /**
     * The cells where [formed] crosses [surface], found over the surface's own parameters: a cell is a patch of them,
     * its middle a point of the surface, so no nearest point of it is searched for, and the other's distance from it
     * has a closed form where [formed] answers by a formula. The patch reaches no further from its middle than its corners lie
     * and as much again as it bends over that far; where it bends more than [TRUSTED] over its reach it is left only
     * for a surface [FAR] times its reach off.
     * The patches start as the pieces between the B-spline's knots, each in as many as its degree each way. Past each
     * border the surface is its border's points carried straight on across it, as far as curves are sought there: a
     * patch out there is one of a border's parameter and the distance past it.
     */
    private fun coverBox(formed: Surface): Aabb? {
        val hull = when (formed) {
            is BSplineSurface -> formed.hull.takeIf { formed.hasPositiveWeights() }
            is OffsetSurface -> formed.hull.takeIf { formed.base.hasPositiveWeights() }
            else -> null
        } ?: return region
        val clipped = region.intersection(hull.grown(soughtPast + smallest + Tolerance.DEFAULT.linear))
        return clipped.takeIf { it.minX <= it.maxX && it.minY <= it.maxY && it.minZ <= it.maxZ }
    }

    private fun overParameters(formed: Surface, surface: Surface): List<Found> {
        val base = checkNotNull(surface.splineBase)
        val box = coverBox(formed) ?: return emptyList()
        val apart = (surface as? OffsetSurface)?.distance?.let(::abs) ?: 0.0
        val positive = base.hasPositiveWeights()
        val columns = base.breaksV.size - 1
        fun spans(margin: Double): List<Int> = if (positive) {
            base.pieceTree.overlapping(box, margin)
        } else {
            List((base.breaksU.size - 1) * columns) { it }
        }
        val inside = spans(apart + smallest + Tolerance.DEFAULT.linear)
        val outside = spans(apart + soughtPast + smallest + Tolerance.DEFAULT.linear)
        val found = ArrayList<Found>()
        if (inside.isNotEmpty()) {
            val seed = { from: Vec2, radius: Double -> seeded(formed, surface, from, radius) }
            val pointOf: (Double, Double) -> Vec3 = when (surface) {
                is BSplineSurface -> surface::pointAt
                is OffsetSurface -> surface::point
                else -> { u, v -> surface.point(Vec2(u, v)) }
            }
            val normalOf: (Double, Double) -> Vec3 = when (surface) {
                is BSplineSurface -> surface::normalAt
                is OffsetSurface -> surface::normal
                else -> { u, v -> surface.normal(Vec2(u, v)) }
            }
            val sheet = Sheet(pointOf, normalOf, bendFrom(surface), seed, patchBend = patchBendFrom(surface))
            val strip = if (positive) PlaneStrip.of(formed, surface, inside, smallest) else null
            val patches = Patches(formed, surface, sheet, found, strip)
            visitInside(base, pointOf, patches, inside, columns)
        }
        borderPatches(formed, surface, base, outside, found)
        return found
    }

    private fun visitInside(base: BSplineSurface, pointOf: (Double, Double) -> Vec3, patches: Patches, inside: List<Int>, columns: Int) {
        val row = inside.groupBy({ it / columns }, { it % columns })
        val u = SpanEnds(base.breaksU, base.degreeU, row.keys.toList())
        val v = SpanEnds(base.breaksV, base.degreeV, row.values.flatten().distinct().sorted())
        val net = CornerRows(pointOf, u.ends, v.ends)
        for ((span, near) in row) net.visit(u.of(span), near.map(v::of), patches)
    }

    // Only the two rows bordering this strip can be shared with a later patch.
    private class CornerRows(private val pointOf: (Double, Double) -> Vec3, private val u: StretchEnds, private val v: StretchEnds) {
        private val points = arrayOfNulls<Vec3>(2 * v.count).also { TracingWork.cornerSlots += it.size }
        private val rows = IntArray(points.size) { -1 }

        private fun corner(i: Int, j: Int): Vec3 {
            val slot = (i and 1) * v.count + j
            if (rows[slot] == i) return checkNotNull(points[slot])
            val point = pointOf(u[i], v[j])
            points[slot] = point
            rows[slot] = i
            return point
        }

        fun visit(rows: IntRange, columns: List<IntRange>, patches: Patches) {
            for (a in rows) {
                for (column in columns) {
                    for (b in column) visit(a, b, patches)
                }
            }
        }

        private fun visit(a: Int, b: Int, patches: Patches) {
            val i = u.from[a]
            val j = u.to[a]
            val k = v.from[b]
            val l = v.to[b]
            val corners = Corners(corner(i, k), corner(j, l), corner(i, l), corner(j, k))
            patches.visit(u[i], v[k], u[j], v[l], corners)
        }
    }

    private fun borderPatches(formed: Surface, surface: Surface, base: BSplineSurface, near: List<Int>, found: MutableList<Found>) {
        val columns = base.breaksV.size - 1
        fun border(sheet: Sheet, breaks: List<Double>, degree: Int, selected: (Int) -> Int?) {
            val edge = Patches(formed, surface, sheet, found)
            for (index in near) {
                val span = selected(index) ?: continue
                for ((from, to) in stretches(breaks, span, maxOf(2, degree))) {
                    edge.visit(from, 0.0, to, soughtPast)
                }
            }
        }
        if (base.periodU == null) {
            fun side(u: Double, way: Double, at: Int) {
                val sheet = past(formed, surface, { v -> Vec2(u, v) }) { (du, dv) -> du * way to dv }
                border(sheet, base.breaksV, base.degreeV) { if (it / columns == at) it % columns else null }
            }
            side(base.spanU.start, -1.0, 0)
            side(base.spanU.endInclusive, 1.0, base.breaksU.size - 2)
        }
        if (base.periodV == null) {
            fun side(v: Double, way: Double, at: Int) {
                val sheet = past(formed, surface, { u -> Vec2(u, v) }) { (du, dv) -> dv * way to du }
                border(sheet, base.breaksU, base.degreeU) { if (it % columns == at) it / columns else null }
            }
            side(base.spanV.start, -1.0, 0)
            side(base.spanV.endInclusive, 1.0, columns - 1)
        }
    }

    /**
     * The surface past the border whose parameters are [at]: each point of the border carried straight on across it,
     * within the surface's slope there, by the sheet's second parameter. [slopes] gives the slope leading off the
     * surface and the border's own. A border drawn into one point carries nothing on, nor does one where
     * the slope leading off it is no more than its point's rounding, as beside a point the surface closes to.
     */
    private fun past(formed: Surface, surface: Surface, at: (Double) -> Vec2, slopes: (Pair<Vec3, Vec3>) -> Pair<Vec3, Vec3>): Sheet {
        // Each point of the border, and the way off it, is asked for again by every patch out from it: worked out once.
        val leading = LinkedHashMap<Double, Pair<Vec3, Vec3>?>()
        val normals = LinkedHashMap<Double, Vec3>()
        val point = { s: Double, t: Double ->
            leading.remembered(s) {
                val uv = at(s)
                val (off, along) = slopes(surface.derivatives(uv))
                val from = surface.point(uv)
                // A border drawn into one point has its own slope only as rounding leaves it, which says no way along it.
                (along dot along).takeIf { along.length > from.largestComponent * LEADING_OFF }
                    ?.let { off - along * ((off dot along) / it) }
                    ?.takeIf { it.length > from.largestComponent * LEADING_OFF }
                    ?.let { from to it.normalized() }
            }?.let { (from, way) -> from + way * t }
        }
        return Sheet(
            point = point,
            normal = { s, _ -> normals.getOrPut(s) { surface.normal(at(s)) } },
            bend = bendFrom(surface)?.let { own ->
                // A patch further out than it reaches is of the side carried straight on alone, which bends as the side does.
                { centre, s, t, reach -> carriedPast(surface, at(s)).takeIf { t > reach }?.invoke(reach) ?: own(centre, s, t, reach) }
            },
            carried = { from, radius ->
                carried(formed, point, from, radius) { seed, st ->
                    (surface as? BSplineSurface)?.parametersNear(seed, at(st.x), st.y + smallest)
                }
            },
            patchBend = borderPatchBend(surface, at) { uv, reach -> carriedPast(surface, uv)?.invoke(reach) },
        )
    }

    /**
     * The seed of the arc across a patch past a border, about the sheet's parameters [from]: the point of the sheet on
     * [formed] that shortest steps over the sheet down the other's distance come to. A point of the sheet is the
     * surface's own out there, so no nearest point of either is searched for on the way, and [known] is told whose
     * border's point it is carried on from. None where that lies out of the cell, where a branch followed already
     * passes it, or where no step from it is proven and a walk would end where it starts ([Marcher.ends]): beside
     * where a border's bend draws its lines together every patch holds such a seed. Null where the steps leave the
     * sheet or do not settle, or come to rest before the border or further out than curves are followed: the seed is
     * then found as any cell's is.
     */
    private fun carried(
        formed: Surface,
        point: (Double, Double) -> Vec3?,
        from: Vec2,
        radius: Double,
        known: (Vec3, Vec2) -> Unit,
    ): List<Found>? {
        val reach = radius * SLOPE_REACH
        var at: Vec2? = from
        for (step in 0 until SEED_STEPS) {
            at = at?.let { slid(formed, point, it, reach) } ?: break
        }
        val seed = at?.let { point(it.x, it.y) }?.takeIf { abs(formed.signedDistance(it)) <= smallest }
        val start = point(from.x, from.y)
        return when {
            at == null || seed == null || start == null -> null
            seed.distanceTo(start) > 2 * radius -> emptyList()
            at.y in 0.0..soughtPast -> listOfNotNull(
                Found.Seed(seed, radius).takeIf { passed(it) || known(seed, at).let { !walks.ends(seed) && followed(seed) } },
            )
            else -> null
        }
    }

    // Each crossing goes straight to the result, once, in the order the halves are visited.
    private inner class Patches(
        private val formed: Surface,
        private val surface: Surface,
        private val sheet: Sheet,
        private val found: MutableList<Found>,
        private val strip: PlaneStrip? = null,
    ) {
        private var splitCorners: Corners? = null

        fun visit(
            lowU: Double,
            lowV: Double,
            highU: Double,
            highV: Double,
            known: Corners? = null,
            sought: Double = Double.POSITIVE_INFINITY,
            parent: PatchParent? = null,
        ) {
            if (strip?.clear(Vec2(lowU, lowV), Vec2(highU, highV)) == true) return
            val at = known ?: cornersOf(sheet, lowU, lowV, highU, highV) ?: return
            val midU = (lowU + highU) * HALF
            val midV = (lowV + highV) * HALF
            val centre = sheet.point(midU, midV) ?: return
            patchWork.lowU = lowU
            patchWork.lowV = lowV
            patchWork.highU = highU
            patchWork.highV = highV
            patchWork.midU = midU
            patchWork.midV = midV
            patchWork.centre = centre
            patchWork.reach = at.furthestFrom(centre)
            if (!checkPatch(formed, surface, sheet, centre, parent)) return
            val crossing = when {
                outside(centre) > 0.0 -> null
                patchWork.flatCrossing -> Found.Crossing(
                    cube(centre, patchWork.radius),
                    seedOf(formed, sheet, Vec2(midU, midV), patchWork.radius),
                )
                else -> turnedCrossing(formed, sheet, centre)
            }
            if (crossing != null) {
                found += crossing
            } else {
                splitCorners = at
                refine(sought, parent)
            }
        }

        // A seam, level curve or second spline can leave local nearest parameters for a later patch.
        private var settleFirst = meeting.drawn != null && surface is BSplineSurface && surface.periodU == null && surface.periodV == null

        private fun unresolved(centre: Vec3): Found.Unresolved {
            val point = if (settleFirst) pointOfTouch(meeting, centre) else null
            settleFirst = false
            return Found.Unresolved(centre, point)
        }

        private fun refine(sought: Double, parent: PatchParent?) {
            val lowU = patchWork.lowU
            val lowV = patchWork.lowV
            val highU = patchWork.highU
            val highV = patchWork.highV
            val centre = patchWork.centre
            val reach = patchWork.reach
            val level = drawn(patchWork.level, sheet)
            if (sheet.seed != null && aboutClosing(surface, formed, centre, reach)) return
            if (patchWork.level && alongBorder(lowU, lowV, highU, highV)) return
            if (level) settleFirst = false
            val middle = if (level && seeks(true, reach, sought)) Vec2(patchWork.midU, patchWork.midV) else null
            if (touchingOnly(level, centre, reach, sought, middle)) return
            val resolved = reach > smallest && split(lowU, lowV, highU, highV, nextParent(level, sought, parent))
            if (!resolved && sheet.seed != null) found += unresolved(centre)
        }

        private fun nextParent(level: Boolean, sought: Double, parent: PatchParent?): PatchParent {
            val centre = patchWork.centre
            val reach = patchWork.reach
            val nextHint = patchWork.uv?.let { FormedHint(centre, it, patchWork.dist, patchWork.onHull) }
            val nextBend = if (patchWork.bend.isFinite()) {
                BendBall(centre, reach, patchWork.bend).withOuter(parent?.ownBend, reach)
            } else {
                patchWork.coveringBend
            }
            val nextFormed = if (patchWork.monotonicFormed && patchWork.formedBend.isFinite()) {
                BendBall(centre, patchWork.radius, patchWork.formedBend).withOuter(parent?.formedBend, patchWork.radius)
            } else {
                patchWork.coveringFormedBend
            }
            return PatchParent(patchWork.midU, patchWork.midV, centre, soughtBelow(level, reach, sought), nextHint, nextBend, nextFormed)
        }

        private fun alongBorder(lowU: Double, lowV: Double, highU: Double, highV: Double): Boolean {
            if (sheet.seed == null) return true
            val base = checkNotNull(surface.splineBase)
            val onU = base.periodU == null && (lowU <= base.spanU.start || highU >= base.spanU.endInclusive)
            val onV = base.periodV == null && (lowV <= base.spanV.start || highV >= base.spanV.endInclusive)
            return onU || onV
        }

        private fun pointAt(side: PatchParent?, u: Double, v: Double): Vec3? =
            if (side != null && side.midU == u && side.midV == v) side.centre else sheet.point(u, v)

        private fun split(lowU: Double, lowV: Double, highU: Double, highV: Double, parent: PatchParent): Boolean {
            val at = checkNotNull(splitCorners)
            val level = at.low.distanceTo(at.highLow) + at.lowHigh.distanceTo(at.high)
            val upright = at.low.distanceTo(at.lowHigh) + at.highLow.distanceTo(at.high)
            val across = level >= upright
            val fromU = if (across) parent.midU else lowU
            val fromV = if (across) lowV else parent.midV
            val toU = if (across) parent.midU else highU
            val toV = if (across) highV else parent.midV
            val sameLow = fromU == lowU && fromV == lowV
            val sameHigh = toU == highU && toV == highV
            if (sameLow || sameHigh) return false
            val a = pointAt(at.side, fromU, fromV)
            val b = pointAt(at.side, toU, toV)
            val sought = parent.sought
            if (a == null || b == null) {
                visit(lowU, lowV, toU, toV, null, sought, parent)
                visit(fromU, fromV, highU, highV, null, sought, parent)
            } else if (across) {
                visit(lowU, lowV, toU, toV, Corners(at.low, b, at.lowHigh, a, parent), sought, parent)
                visit(fromU, fromV, highU, highV, Corners(a, at.high, b, at.highLow, parent), sought, parent)
            } else {
                visit(lowU, lowV, toU, toV, Corners(at.low, b, a, at.highLow, parent), sought, parent)
                visit(fromU, fromV, highU, highV, Corners(a, at.high, at.lowHigh, b, parent), sought, parent)
            }
            return true
        }
    }

    private fun readFormed(formed: Surface, centre: Vec3, far: Double, hint: FormedHint?): Boolean = when (formed) {
        is BSplineSurface -> readFormedSpline(formed, centre, far, hint)
        is OffsetSurface -> readFormedOffset(formed, centre, far, hint)
        else -> {
            val signed = formed.signedDistance(centre)
            patchWork.signed = signed
            patchWork.beyond = if (abs(signed) > far) 0.0 else formed.beyond(centre)
            patchWork.uv = null
            true
        }
    }

    private fun readFormedSpline(formed: BSplineSurface, centre: Vec3, far: Double, hint: FormedHint?): Boolean {
        val maxDist = hypot(far, far + soughtPast) + Tolerance.DEFAULT.linear
        if (hint != null && hint.dist - centre.distanceTo(hint.centre) > maxDist) return false
        val uv = formed.parametersWithin(centre, maxDist, hint?.uv) ?: return false
        formed.signedAndGapInto(centre, uv, signedAndGap)
        patchWork.signed = signedAndGap[0]
        patchWork.dist = signedAndGap[1]
        patchWork.beyond = formed.beyond(centre, uv)
        patchWork.uv = uv
        patchWork.onHull = false
        return true
    }

    private fun readFormedOffset(formed: OffsetSurface, centre: Vec3, far: Double, hint: FormedHint?): Boolean {
        val maxDist = hypot(far, far + soughtPast) + Tolerance.DEFAULT.linear
        if (hint != null && hint.dist - centre.distanceTo(hint.centre) > maxDist) return false
        if (!formed.base.pieceTree.hasHolding(centre, maxDist + abs(formed.distance))) return false
        val warm = hint?.let { formed.footOnHull(centre, it) }
        val uv = warm ?: formed.parameters(centre)
        val foot = formed.point(uv)
        val dx = centre.x - foot.x
        val dy = centre.y - foot.y
        val dz = centre.z - foot.z
        val normal = formed.normal(uv)
        val hull = formed.hull
        val onHull = warm != null || (
            formed.base.weights == null &&
                foot.x == centre.x.coerceIn(hull.minX, hull.maxX) &&
                foot.y == centre.y.coerceIn(hull.minY, hull.maxY) &&
                foot.z == centre.z.coerceIn(hull.minZ, hull.maxZ)
            )
        patchWork.signed = dx * normal.x + dy * normal.y + dz * normal.z
        patchWork.dist = sqrt(dx * dx + dy * dy + dz * dz)
        patchWork.beyond = formed.beyond(centre, uv)
        patchWork.uv = uv
        patchWork.onHull = onHull
        return true
    }

    private fun checkPatch(formed: Surface, surface: Surface, sheet: Sheet, centre: Vec3, parent: PatchParent?): Boolean {
        val reach = patchWork.reach
        count(centre)
        val far = reach * FAR
        val out = outside(centre)
        if (out > far || wantedClear(centre, far, surface, formed) || !readFormed(formed, centre, far, parent?.hint)) return false
        val gap = abs(patchWork.signed)
        val clear = if (gap > far) gap else maxOf(gap, out, patchWork.beyond - soughtPast)
        patchWork.monotonicFormed = formed is OffsetSurface || (formed is BSplineSurface && patchWork.beyond == 0.0)
        return resolvePatchBend(surface, sheet, centre, clear, parent) &&
            finishPatchCheck(formed, surface, sheet, gap, parent)
    }

    private fun patchCurvature(surface: Surface, sheet: Sheet, centre: Vec3, reach: Double): Double =
        sheet.patchBend?.invoke(patchWork.lowU, patchWork.lowV, patchWork.highU, patchWork.highV, reach)
            ?: sheet.bend?.invoke(centre, patchWork.midU, patchWork.midV, reach)
            ?: surface.curvatureBound(centre, reach)

    private fun resolvePatchBend(surface: Surface, sheet: Sheet, centre: Vec3, clear: Double, parent: PatchParent?): Boolean {
        val reach = patchWork.reach
        val far = reach * FAR
        val covering = parent?.ownBend?.covering(centre, reach, sheet.seed != null && sheet.patchBend != null)
        val quickRadius = covering?.let { if (it.bend * reach <= TRUSTED) reach * (1.0 + it.bend * reach) else far }
        if (quickRadius != null && clear > quickRadius) return false
        val bend = if (clear > far) {
            Double.POSITIVE_INFINITY
        } else {
            val fresh = patchCurvature(surface, sheet, centre, reach)
            if (covering != null) minOf(covering.bend, fresh) else fresh
        }
        val radius = if (bend * reach <= TRUSTED) reach * (1.0 + bend * reach) else far
        if (clear > radius) return false
        patchWork.bend = bend
        patchWork.radius = radius
        patchWork.coveringBend = covering
        return true
    }

    private fun finishPatchCheck(formed: Surface, surface: Surface, sheet: Sheet, gap: Double, parent: PatchParent?): Boolean {
        val centre = patchWork.centre
        val radius = patchWork.radius
        val bend = patchWork.bend
        val normalSurface = sheet.normal(patchWork.midU, patchWork.midV)
        val normalFormed = formedGradientAt(formed, centre, patchWork.uv)
        val angle = acos((normalSurface dot normalFormed).coerceIn(-1.0, 1.0))
        val coveringFormed = if (patchWork.monotonicFormed) parent?.formedBend?.covering(centre, radius) else null
        if (coveringFormed != null && gap > sin(angle) * radius + (bend + coveringFormed.bend) * radius * radius) return false
        val formedBend = formed.bendAbout(centre, radius)
        val turn = bend + formedBend
        val spread = PI * turn * radius
        // The other's distance changes over the patch by no more than its slope along the patch and the patch's bend allow.
        val change = sin(angle) * radius + turn * radius * radius
        if (gap > change || wantedClear(centre, radius, surface, formed)) return false
        patchWork.formedBend = formedBend
        patchWork.coveringFormedBend = coveringFormed
        patchWork.angle = angle
        patchWork.flatCrossing = radius * turn <= FLAT && angle > spread && angle < PI - spread
        patchWork.level = gap + change <= smallest * LEVEL_WITH
        return true
    }

    private fun formedGradientAt(formed: Surface, centre: Vec3, uv: Vec2?): Vec3 = when {
        uv == null -> formed.gradient(centre)
        formed is BSplineSurface -> {
            TracingWork.gradients++
            formed.distanceGradient(centre, uv = uv)
        }
        formed is OffsetSurface -> {
            TracingWork.gradients++
            formed.normal(uv)
        }
        else -> formed.gradient(centre)
    }

    private fun wantedClear(centre: Vec3, far: Double, surface: Surface, formed: Surface): Boolean = wanted != null && (
        wanted.holdsNone(Cell(centre, far, surface, 0.0, Vec3.ZERO, Double.POSITIVE_INFINITY)) ||
            wanted.holdsNone(Cell(centre, far, formed, 0.0, Vec3.ZERO, Double.POSITIVE_INFINITY))
        ).also { if (it) filtered = true }

    private fun turnedCrossing(formed: Surface, sheet: Sheet, centre: Vec3): Found? {
        val bend = patchWork.bend
        val formedBend = patchWork.formedBend
        val midU = patchWork.midU
        val midV = patchWork.midV
        val radius = patchWork.radius
        val angle = patchWork.angle
        val halfSpread = PI * (bend + formedBend) * radius * HALF
        val blocked = formed.splineBase == null ||
            (sheet.seed != null && (angle <= halfSpread || angle >= PI - halfSpread))
        if (blocked) return null
        // Whether normals that turn by so much all told stay apart: each further turn only brings them nearer, so a sum
        // that does not is not taken on, and the other surface's turn is not asked where its own already does not.
        val apart = { turn: Double -> (PI * turn).let { spread -> angle > spread && angle < PI - spread } }
        val own = sheet.bend?.let { bending ->
            turnWithin(radius, bend * radius, apart, minOuter = sheet.seed != null, exactOuter = false) {
                bending(centre, midU, midV, it)
            }
        } ?: (bend * radius)
        val other = own.takeIf(apart)?.let {
            turnWithin(
                radius,
                formedBend * radius,
                { apart(own + it) },
                minOuter = true,
                exactOuter = true,
            ) { formed.bendAbout(centre, it) }
        }
        val found = other?.takeIf { apart(own + it) }?.let {
            seedOf(formed, sheet, Vec2(midU, midV), radius)?.invoke()?.takeIf { all -> all.any { it is Found.Seed } }
        } ?: return null
        return Found.Crossing(cube(centre, radius)) { found }
    }

    /**
     * How far a surface's normal turns within [radius] of a point, at most [whole], the sharpest bend within the
     * whole radius times it: summed over shells out from the point, [TURN_SHELLS] of them halving inwards, each as
     * sharply as the surface bends within its outer reach ([within]), the innermost from the point itself. Summed no
     * further once the normals it is asked for no longer stay [apart] by it: the sum only grows.
     */
    private fun turnWithin(
        radius: Double,
        whole: Double,
        apart: (Double) -> Boolean,
        minOuter: Boolean = false,
        exactOuter: Boolean = false,
        within: (Double) -> Double,
    ): Double {
        var inner = radius / (1 shl TURN_SHELLS)
        TracingWork.shells++
        var rate = within(inner)
        var turn = rate * inner
        val outerHalf = if (minOuter) whole * HALF else 0.0
        val halfRadius = radius * HALF
        while (inner < radius && turn < whole && apart(turn)) {
            // Curvature bounds over concentric balls are non-decreasing with radius; when minOuter holds, the final
            // half-radius shell [radius/2..radius] has rate at least whole/radius, adding at least whole / 2.
            val least = if (minOuter && inner < halfRadius) {
                turn + rate * (halfRadius - inner) + outerHalf
            } else {
                turn + rate * (radius - inner)
            }
            if (least >= whole || !apart(least)) return minOf(least, whole)
            val outer = inner * 2
            if (exactOuter && outer >= radius) {
                turn += whole * ((outer - inner) / radius)
                inner = outer
                break
            }
            TracingWork.shells++
            rate = within(outer)
            turn += rate * (outer - inner)
            inner = outer
        }
        return minOf(turn, whole)
    }

    private fun seedOf(formed: Surface, sheet: Sheet, middle: Vec2, radius: Double): (() -> List<Found>?)? = when {
        // A seed past the border of another spline is followed no further than any is ([followed]).
        sheet.seed != null && formed.splineBase != null ->
            { -> sheet.seed.invoke(middle, radius).filter { it !is Found.Seed || followed(it.point) }.takeIf { it.isNotEmpty() } }
        sheet.seed != null -> { -> sheet.seed.invoke(middle, radius).takeIf { it.isNotEmpty() } }
        sheet.carried != null -> { -> sheet.carried.invoke(middle, radius) }
        else -> null
    }

    /**
     * Whether a patch about [centre] of [reach] lies about a point [surface] closes to that lies on the other: what the
     * surfaces share there is a branch's end, or the point alone. About such a point off the other the cut is refused,
     * as it is about one [formed] closes to where that is another spline, whose points it closes to are not among those
     * a formula's curve is followed to.
     */
    private fun aboutClosing(surface: Surface, formed: Surface, centre: Vec3, reach: Double): Boolean = when {
        reach <= closing && closed.any { it.distanceTo(centre) <= closing } -> true
        reach > drawnClosing -> false
        surface.closesWithin(centre, drawnClosing) -> throughClosing(centre)
        formed.splineBase != null && formed.closesWithin(centre, drawnClosing) -> throughClosing(centre)
        else -> false
    }

    private fun readTangents(surface: Surface, u: Double, v: Double) {
        if (surface is BSplineSurface) {
            surface.framed(u, v, framedScratch, keep = true)
        } else {
            val (du, dv) = surface.derivatives(Vec2(u, v))
            framedScratch[Framed.ALONG_U] = du.x
            framedScratch[Framed.ALONG_U + 1] = du.y
            framedScratch[Framed.ALONG_U + 2] = du.z
            framedScratch[Framed.ALONG_V] = dv.x
            framedScratch[Framed.ALONG_V + 1] = dv.y
            framedScratch[Framed.ALONG_V + 2] = dv.z
        }
    }

    /**
     * The seed of the arc across a patch about [from]: the point of [surface] on [formed] that steps down the other's
     * distance over the surface's parameters come to, where they stay on the surface and within the cell. Each step is
     * the shortest on the surface, not in its parameters: one of those may span a thread's every turn and the other a
     * flank's width, and the shortest step in them runs turns away along the thread.
     */
    private fun seeded(formed: Surface, surface: Surface, from: Vec2, radius: Double): List<Found> {
        val base = checkNotNull(surface.splineBase)
        val start = surfacePoint(surface, from.x, from.y)
        seedU = from.x
        seedV = from.y
        var point = start
        var gap = formed.signedDistance(point)
        var steps = 0
        while (steps++ < SEED_STEPS && abs(gap) > smallest * SMALLEST_CELL) {
            val prevU = seedU
            val prevV = seedV
            if (!stepSeed(formed, surface, base, point, gap)) return emptyList()
            if (seedU == prevU && seedV == prevV) break
            point = surfacePoint(surface, seedU, seedV)
            gap = formed.signedDistance(point)
        }
        val found = abs(gap) <= smallest && point.distanceTo(start) <= 2 * radius
        return listOfNotNull(Found.Seed(point, radius).takeIf { found })
    }

    private fun stepSeed(formed: Surface, surface: Surface, base: BSplineSurface, point: Vec3, gap: Double): Boolean {
        if (!seedU.isFinite() || !seedV.isFinite()) return false
        readTangents(surface, seedU, seedV)
        val dux = framedScratch[Framed.ALONG_U]
        val duy = framedScratch[Framed.ALONG_U + 1]
        val duz = framedScratch[Framed.ALONG_U + 2]
        val dvx = framedScratch[Framed.ALONG_V]
        val dvy = framedScratch[Framed.ALONG_V + 1]
        val dvz = framedScratch[Framed.ALONG_V + 2]
        val grad = formed.gradient(point)
        val slopeU = grad.x * dux + grad.y * duy + grad.z * duz
        val slopeV = grad.x * dvx + grad.y * dvy + grad.z * dvz
        val along = dux * dux + duy * duy + duz * duz
        val skew = dux * dvx + duy * dvy + duz * dvz
        val across = dvx * dvx + dvy * dvy + dvz * dvz
        val shortU = across * slopeU - skew * slopeV
        val shortV = along * slopeV - skew * slopeU
        val steep = slopeU * shortU + slopeV * shortV
        if (steep <= 0.0) return false
        val scale = gap / steep
        val nextU = wrappedIn(base.periodU, base.spanU, seedU - shortU * scale)
        val nextV = wrappedIn(base.periodV, base.spanV, seedV - shortV * scale)
        return if (nextU != null && nextV != null) {
            seedU = nextU
            seedV = nextV
            true
        } else {
            false
        }
    }

    /** How far [p] lies outside the region: nothing within it. */
    private fun outside(p: Vec3): Double {
        val dx = max(max(region.minX - p.x, p.x - region.maxX), 0.0)
        val dy = max(max(region.minY - p.y, p.y - region.maxY), 0.0)
        val dz = max(max(region.minZ - p.z, p.z - region.maxZ), 0.0)
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun count(at: Vec3) {
        whileWanted(going)
        visited += 1
        TracingWork.cells += 1
        if (visited > MAX_CELLS) fail(FailureKind.UNSUPPORTED_GEOMETRY, "two surfaces meet in too intricate a curve", listOf(at))
    }

    /**
     * The seed of the arc across [crossing]: its centre brought onto both surfaces. Where that lands past a border by
     * less than the cell is wide, the curve may come back onto the surface within the cell, and its halves are asked.
     */
    fun seeds(crossing: Found.Crossing): List<Found> {
        TracingWork.seeds += 1
        crossing.seeded?.invoke()?.let { return it }
        val centre = crossing.box.center
        val radius = crossing.box.reachFrom(centre)
        val on = meeting.nearest(centre)?.takeIf { it.distanceTo(centre) <= 2 * radius } ?: return emptyList()
        return when {
            followed(on) -> listOf(Found.Seed(on, radius))
            radius > smallest && meeting.beyond(on) <= 2 * radius ->
                halves(crossing.box)?.flatMap(::cell)?.flatMap { if (it is Found.Crossing) seeds(it) else listOf(it) }
                    ?: lastSeeds(crossing.box)
            else -> emptyList()
        }
    }

    /**
     * What [box] holds of the curve. A cell level with both surfaces all over is asked for a curve they touch along no
     * oftener than once each [LEVEL_RETRY] times smaller, [sought] being the radius of the last such cell about it that held none.
     */
    private fun cell(box: Aabb, sought: Double = Double.POSITIVE_INFINITY): List<Found> =
        if (section?.complete != null || coneBox?.withinReachOf(box) == false) emptyList() else inspect(box, sought)

    // Flat cells can seed a branch up to twice their reach away. Unresolved cells can project their centres farther.
    private fun reachableContact(pipe: Pipe): Aabb? {
        val reach = (FLAT.nextUp() * pipe.radius).nextUp()
        val search = region.grown(2 * reach + region.touchGap())
        val gap = max(smallest, search.touchGap())
        return coneSearch(a, b, search, gap)?.takeIf { region.contains(it.min) && region.contains(it.max) }
    }

    // Every descendant's reach is at most this box's diagonal.
    private fun Aabb.withinReachOf(box: Aabb): Boolean {
        val longest = maxOf(box.maxX - box.minX, box.maxY - box.minY, box.maxZ - box.minZ)
        return overlaps(box, 2 * CUBE_DIAGONAL * longest)
    }

    private fun inspect(box: Aabb, sought: Double): List<Found> {
        count(box.center)
        val centre = box.center
        val radius = box.reachFrom(centre)
        // Nor either where a tube's stored path tells that it lies clear.
        val toA = if (pipes.any { it.clearOf(centre, radius) }) Double.POSITIVE_INFINITY else a.signedDistance(centre)
        // The second surface is not asked where the first lies clear of the cell already.
        val toB = if (abs(toA) > radius) Double.POSITIVE_INFINITY else b.signedDistance(centre)
        if (abs(toA) > radius || abs(toB) > radius) return emptyList()
        val ka = a.bendAbout(centre, radius)
        val kb = b.bendAbout(centre, radius)
        val normalA = a.gradient(centre)
        val normalB = b.gradient(centre)
        val first = Cell(centre, radius, a, toA, normalA, ka)
        val second = Cell(centre, radius, b, toB, normalB, kb)
        if (leftOut(first, second)) return emptyList()
        return inspectCells(box, first, second, sought)
    }

    private fun inspectCells(box: Aabb, first: Cell, second: Cell, sought: Double): List<Found> {
        val centre = first.centre
        val radius = first.radius
        val toA = first.distance
        val toB = second.distance
        val normalA = first.normal
        val normalB = second.normal
        val ka = first.bend
        val kb = second.bend
        val flat = radius * max(ka, kb) <= FLAT
        // Two tubes are told apart, or crossing, by how their spines' squared distances differ where they lie close beside each other.
        val squares = tubes?.at(centre, radius)
        val crossing = crossing(first, second, squares)
        val level = flat && level(first, second)
        return when {
            squares?.clear == true || spacing?.holdsNone(centre, radius) == true -> emptyList()
            meetsNowhere(first, second, squares) -> emptyList()
            crossing -> listOf(section?.start(box, ::seeds) ?: Found.Crossing(box))
            flat && apart(first, second) -> emptyList()
            aboutClosedCell(centre, radius) -> emptyList()
            // Level with each other all over and along where they touch: it holds no crossing.
            touchingOnly(level, centre, radius, sought) -> emptyList()
            // Past a border the surfaces touch nowhere: a point of either within the cell would leave its centre nearer the border.
            radius <= smallest -> unresolved(centre, radius)
            !flat && tubes == null && first.apartFrom(second, box, nearestCell, FLAT) -> emptyList()
            else -> smallerCells(box, first, soughtBelow(level, radius, sought))
        }
    }

    private fun smallerCells(box: Aabb, first: Cell, sought: Double): List<Found> = halves(box)?.flatMap { cell(it, sought) }
        ?: if (meeting.beyond(first.centre) <= first.radius) lastSeeds(box) else emptyList()

    private fun aboutClosedCell(centre: Vec3, radius: Double): Boolean = when {
        radius > closing -> false
        closed.any { it.distanceTo(centre) <= 2 * radius } -> true
        a.closesWithin(centre, radius) || b.closesWithin(centre, radius) -> throughClosing(centre)
        else -> false
    }

    /**
     * Whether the cell, seen from [first] and [second], holds no point of the curve sought: it lies all further past a
     * surface's border than curves are sought, or holds no point of a face the curves are wanted on ([wanted]).
     */
    private fun leftOut(first: Cell, second: Cell): Boolean = meeting.beyond(first.centre) > first.radius + soughtPast ||
        (wanted?.let { it.holdsNone(first) || it.holdsNone(second) } == true).also { if (it) filtered = true }

    private fun crossing(first: Cell, second: Cell, squares: TubePair.Reading?): Boolean {
        val radius = first.radius
        if (crosses(first.normal, second.normal, first.bend, second.bend, radius)) return true
        val level = squares?.normal ?: return false
        return crosses(first.normal, level, first.bend, squares.bendOfLevel, radius) ||
            crosses(second.normal, level, second.bend, squares.bendOfLevel, radius)
    }

    /**
     * Whether a patch or cell about [centre] of [reach], [level] with the other surface all over, holds nothing but a
     * curve the two touch along: one followed already, or one followed now from it, sought only where [sought], the
     * reach of the last level one about it that held none, is [LEVEL_RETRY] times its own or more. A patch drawn over
     * the other surface's parameters gives its centre's, [near].
     */
    private fun touchingOnly(level: Boolean, centre: Vec3, reach: Double, sought: Double, near: Vec2? = null): Boolean =
        level && (levels.passes(centre, reach) || (seeks(level, reach, sought) && levels.found(centre, reach, near)))

    /**
     * Whether surfaces that run side by side through a flat cell lie level with each other all over it, no
     * more than [LEVEL_WITH] of the smallest cells apart anywhere in it, as [apart] bounds how far that is.
     */
    private fun level(first: Cell, second: Cell): Boolean {
        val radius = first.radius
        val bend = first.bend + second.bend
        val normalA = first.normal
        val normalB = second.normal
        val sense = if ((normalA dot normalB) >= 0.0) 1.0 else -1.0
        val dx = normalA.x - normalB.x * sense
        val dy = normalA.y - normalB.y * sense
        val dz = normalA.z - normalB.z * sense
        val slope = sqrt(dx * dx + dy * dy + dz * dz)
        val turn = bend / (1.0 - 2 * bend * radius)
        return abs(first.distance - second.distance * sense) + slope * radius + turn * radius * radius * HALF <= smallest * LEVEL_WITH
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

    private fun lastSeeds(box: Aabb): List<Found> {
        val corners = box.corners
        if (a.misses(corners) || b.misses(corners)) return emptyList()
        val near = corners.minBy { abs(a.signedDistance(it)) + abs(b.signedDistance(it)) }
        return listOf(Found.Unresolved(near))
    }

    private fun unresolved(centre: Vec3, radius: Double): List<Found> =
        listOfNotNull(Found.Unresolved(centre).takeIf { meeting.beyond(centre) <= radius })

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
        /** How many shells, each half as wide as the next out, a patch's turn is summed over, the innermost from its middle. */
        const val TURN_SHELLS = 6

        /** The share of the region a cell is of, at most, where a curve is taken to pass through a point a surface closes to. */
        const val CLOSING_CELL = 1e-3

        /** That share for a patch of a surface's own parameters: halved towards the point, their number grows as its logarithm. */
        const val CLOSING_PATCH = 1e-5

        /**
         * The most cells one search looks at before it is refused as too intricate. None of the kernel's tests looks at
         * more; two million, the limit before, were most of a minute of a delete on a file's solid before it was refused.
         */
        const val MAX_CELLS = 200_000

        /** The least slope leading off a border, as a share of its point's size, that says which way that is. */
        const val LEADING_OFF = 1e-9
        const val SEED_CLEAR = 4

        /** The most a patch may bend over its reach, as an angle, for its reach to be taken from its corners. */
        const val TRUSTED = 0.5

        /** How many times a patch's reach off its middle a plane lies clear of it, however it bends. */
        const val FAR = 2.0
        const val SEED_STEPS = 12
        const val SLOPE_REACH = 1e-3
    }
}

private const val CORNERS = 8

private fun BSplineSurface.hasPositiveWeights(): Boolean {
    if (weights == null) return true
    return shapeRead.positiveWeights ?: weights.all { row -> row.all { it > 0.0 } }.also { shapeRead.positiveWeights = it }
}

// A convex distance lies above each tangent plane and below the largest corner value.
private fun Surface.misses(corners: List<Vec3>): Boolean {
    if (!hasConvexDistance) return false
    if (corners.all { signedDistance(it) < 0.0 }) return true
    if (corners.any { signedDistance(it) <= 0.0 }) return false
    return corners.any { at ->
        val gap = signedDistance(at)
        val normal = gradient(at)
        corners.all { gap + (normal dot (it - at)) > 0.0 }
    }
}

// Split long sides at a shared interior coordinate. Adjacent floating-point values have none.
private fun halves(box: Aabb): List<Aabb>? {
    val mid = box.center
    val split = splitAxes(box, mid)
    if (split == 0) return null
    val out = ArrayList<Aabb>(CORNERS)
    for (high in 0 until CORNERS) {
        if (high and split != high) continue
        val low = split xor high
        out += Aabb(
            if (high and 1 != 0) mid.x else box.minX,
            if (high shr 1 and 1 != 0) mid.y else box.minY,
            if (high shr 2 and 1 != 0) mid.z else box.minZ,
            if (low and 1 != 0) mid.x else box.maxX,
            if (low shr 1 and 1 != 0) mid.y else box.maxY,
            if (low shr 2 and 1 != 0) mid.z else box.maxZ,
        )
    }
    return out
}

private fun splitAxes(box: Aabb, mid: Vec3): Int {
    val size = box.size
    val half = size.largestComponent / 2
    val x = if (size.x >= half && mid.x > box.minX && mid.x < box.maxX) 1 else 0
    val y = if (size.y >= half && mid.y > box.minY && mid.y < box.maxY) 1 else 0
    val z = if (size.z >= half && mid.z > box.minZ && mid.z < box.maxZ) 1 else 0
    return x or (y shl 1) or (z shl 2)
}

/**
 * Walks a branch from a seed with steps whose bend is proven, both ways, until it closes or leaves the region. Past a
 * surface's border it leaves at [PAST_BORDER] of the region's size, or sooner where it can go no further: the nearest
 * point of a surface that comes round near itself, as a spring's coils do, jumps from one part of its border to
 * another out there, and the curve followed ends in mid air, within [NEAR_JUMP] of the margin of the jump. A caller
 * whose points of the curve lie further out than that, as a moved edge's corners on a B-spline round carried on past
 * its end, has it followed that much further.
 */
internal class Marcher(
    private val meeting: Meeting,
    private val region: Aabb,
    private val closed: List<Vec3> = emptyList(),
    past: Double = 0.0,
    private val halvesWithin: Double = 0.0,
    /** Whether past where a file drew a surface run on the walk steps as past a border ([pastDrawn]). */
    private val drawnBorders: Boolean = false,
) {
    private val a = meeting.first
    private val b = meeting.second
    private val reach = region.size.length
    private val margin = reach * PAST_BORDER
    private val leaves = margin + past
    private val bounds = Aabb(region.min - Vec3(reach, reach, reach) * MARGIN, region.max + Vec3(reach, reach, reach) * MARGIN)

    // The length of the walk's last step: the next tries twice it first ([step]).
    private var stepped = Double.POSITIVE_INFINITY

    // How many of the walk's last steps were of one length, no longer than a point lies off a surface unseen.
    private var crept = 0

    // Reused across steps of one walk to avoid per-step Pair, boxed Double, and StepFrom allocations.
    private val asked = StepFrom()
    private var stepCurvature = 0.0
    private var stepLength = 0.0

    /** The branch through [seed], or null where it can be followed neither way: a seed past a border, where the curve ends. */
    fun trace(seed: Vec3): Trace? = trace(OnSheets(seed), wholly = false)

    /**
     * The branch through [seed], on the sheets it stands on, where each way it is followed to its end: round to the seed,
     * to one of the points it is known to end at, out of the region, or past a border as far as any walk goes there.
     * Null where a walk stops at a crease short of all of them: the branch is then known only in part.
     */
    fun traceWhole(seed: OnSheets): Trace? = trace(seed, wholly = true)

    private fun trace(seed: OnSheets, wholly: Boolean): Trace? {
        val at = seed.point
        val ahead = meeting.tangentAt(at, a.gradient(at) cross b.gradient(at))
        val forward = walk(seed, ahead)
        if (forward.closed) return Trace(forward.points, forward.tangents, true, forward.curvatures, forward.drawn, forward.twin)
        val backward = walk(seed, -ahead)
        val points = backward.points.drop(1).asReversed() + forward.points
        val unfinished = wholly && (forward.stopped || backward.stopped)
        if (points.size < 2 || unfinished) return null
        // At a point a surface closes to the surfaces' normals do not say which way the curve runs: the walk that came to it does.
        // Between them each point's tangent is the heading its walk took there: found on the way, not searched for again.
        val between = backward.tangents.drop(1).asReversed().map { -it } + forward.tangents
        val tangents = listOfNotNull(backward.arrived?.let { -it }) + between + listOfNotNull(forward.arrived)
        val drawn = backward.drawn.drop(1).asReversed() + forward.drawn
        val twin = backward.twin?.let { back -> forward.twin?.let { back.drop(1).asReversed() + it } }
        return Trace(points, tangents, false, backward.curvatures.asReversed() + forward.curvatures, drawn, twin)
    }

    /** The parameters [on] gives the point on the surface drawn over them ([Meeting.drawn]), where there is one and they are known. */
    private fun drawnOf(on: OnSheets): Vec2? = if (meeting.twinned) {
        on.first
    } else {
        meeting.drawn?.second?.let {
            if (it ===
                a
            ) {
                on.first
            } else {
                on.second
            }
        }
    }

    /** The parameters [on] gives the point on the second surface, where both are B-splines ([Meeting.twinned]). */
    private fun twinOf(on: OnSheets): Vec2? = on.second

    /**
     * A walk from [start] along [heading] until it leaves the region, reaches a point where [stop] holds, or comes to
     * one of the points a surface closes to it was given, as [walk] does ([arrival]): its points, steps' bends, and the
     * way it arrived at such a point, which the surfaces' normals there do not tell.
     */
    fun walkOut(start: Vec3, heading: Vec3, stop: (Vec3) -> Boolean): WalkedOut {
        val points = arrayListOf(start)
        val curvatures = arrayListOf<Double>()
        var ahead = heading
        var on = OnSheets(start)
        stepped = Double.POSITIVE_INFINITY
        crept = 0
        missedAt.fill(Double.POSITIVE_INFINITY)
        repeat(MAX_STEPS) {
            stillWanted()
            TracingWork.walkSteps++
            arrival(on, ahead)?.let { return WalkedOut(points + it.point, curvatures + it.bend, it.heading) }
            val reached = step(on, ahead) ?: return WalkedOut(points, curvatures)
            val next = reached.point
            on = reached
            points += next
            curvatures += stepCurvature
            ahead = meeting.tangentAt(reached, ahead)
            if (left(reached, points[points.size - 2]) || stop(next)) return WalkedOut(points, curvatures)
        }
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "a curve where two surfaces meet does not close or leave its region", listOf(start))
    }

    /**
     * A walk from a seed: its points, the unit [tangents] at them the way it went, the curvature bound of each step,
     * whether it came back to the seed, and the way it [arrived] where it ended at a point a surface closes to, which
     * has no tangent among them.
     */
    private class Walk(
        val points: List<Vec3>,
        val drawn: List<Vec2?>,
        val tangents: List<Vec3>,
        val curvatures: List<Double>,
        val closed: Boolean,
        val arrived: Vec3? = null,
        /** The knots' parameters on the second surface, where both are B-splines ([Meeting.twinned]). */
        val twin: List<Vec2?>? = null,
        /** Whether the walk stopped at a crease of a surface, short of its borders: the branch may go on past it as another. */
        val stopped: Boolean = false,
    )

    /** The last step of a walk, to [point], a point a surface closes to: its measured [bend] and the way it arrives. */
    private class Arrival(val point: Vec3, val bend: Double, val heading: Vec3)

    /**
     * The step from [here] that ends the walk at a point a surface closes to, where the walk heads for one: the arc
     * from here, leaving along [heading], that comes to the point. Towards such a point a surface bends without bound
     * and no step is proven but ever shorter ones, their number growing as one over how near they come; the curve's own
     * bend there is measured instead, as that arc's and [MEASURED] times as much, where the point lies no further than
     * a walk's longest step, the arc turns the tangent by no more than any piece may, and the curve at each of
     * [BETWEEN] lies no further off the chord than such an arc does. A point that failed is asked again only once the
     * walk has come half as near again ([missedAt]): towards a point the curve does not reach, where the surfaces touch
     * short of it, the walk creeps on in ever shorter steps, and each failed arrival searched both sheets for each of
     * [BETWEEN], several times the steps' own work.
     */
    private fun arrival(on: OnSheets, heading: Vec3): Arrival? {
        for (index in closed.indices) arrivalAt(index, on, heading)?.let { return it }
        return null
    }

    private fun arrivalAt(index: Int, on: OnSheets, heading: Vec3): Arrival? {
        val here = on.point
        val point = closed[index]
        val cx = point.x - here.x
        val cy = point.y - here.y
        val cz = point.z - here.z
        val along = cx * heading.x + cy * heading.y + cz * heading.z
        val lenSq = cx * cx + cy * cy + cz * cz
        val len = sqrt(lenSq)
        val ax = cx - heading.x * along
        val ay = cy - heading.y * along
        val az = cz - heading.z * along
        val bend = MEASURED * 2 * sqrt(ax * ax + ay * ay + az * az) / lenSq
        val near = along > 0.0 && len <= reach * FIRST_STEP && len <= missedAt[index] * HALF
        if (!near || bend * len * ARC_PER_CHORD > PIECE_BEND) return null
        val way = Vec3(cx / len, cy / len, cz / len)
        val chord = Vec3(cx, cy, cz)
        TracingWork.arrivals++
        val reached = BETWEEN.all { share ->
            val aim = here + chord * share
            val found = meeting.projectionOnSheets(aim, way, on)?.point
            found != null && found.distanceTo(aim) <= sagitta(bend, len) + reach * OFF_SURFACE
        }
        if (!reached) {
            missedAt[index] = len
            return null
        }
        return Arrival(point, bend, arrivalHeading(point, way * (2 * (way dot heading)) - heading))
    }

    // Where two offsets touch, the centre path ends in their common tangent plane.
    private fun arrivalHeading(point: Vec3, estimated: Vec3): Vec3 {
        if (a !is OffsetSurface || b !is OffsetSurface) return estimated
        val first = a.gradient(point)
        val second = b.gradient(point)
        if ((first cross second).length > TOUCHING_SINE * first.length * second.length) return estimated
        val along = (first cross estimated) cross first
        return if (along.length > 0.0) along.normalized() else estimated
    }

    // How near the walk was to each of [closed] when an arrival there last failed: none has yet, each walk anew.
    private val missedAt = DoubleArray(closed.size)

    private fun walk(start: OnSheets, direction: Vec3): Walk {
        val seed = start.point
        val points = arrayListOf(seed)
        val curvatures = arrayListOf<Double>()
        val tangents = arrayListOf(direction)
        var heading = direction
        var on = start
        val drawn = arrayListOf(drawnOf(on))
        val twin = if (meeting.twinned) arrayListOf(twinOf(on)) else null
        stepped = Double.POSITIVE_INFINITY
        crept = 0
        missedAt.fill(Double.POSITIVE_INFINITY)
        repeat(MAX_STEPS) {
            stillWanted()
            TracingWork.walkSteps++
            val here = points.last()
            val ended = closing(here, heading, seed, points.size)?.let { Walk(points, drawn, tangents, curvatures + it, true, twin = twin) }
                ?: arrival(on, heading)?.let {
                    Walk(
                        points + it.point,
                        drawn + null,
                        tangents,
                        curvatures + it.bend,
                        false,
                        it.heading,
                        twin?.let { all ->
                            all + null
                        },
                    )
                }
            if (ended != null) return ended
            val reached = step(on, heading)
                ?: return Walk(points, drawn, tangents, curvatures, false, twin = twin, stopped = !pastBorder(on))
            val next = reached.point
            on = reached
            drawn += drawnOf(reached)
            twin?.add(twinOf(reached))
            points += next
            curvatures += stepCurvature
            heading = meeting.tangentAt(reached, heading)
            tangents += heading
            if (left(reached, here)) return Walk(points, drawn, tangents, curvatures, false, twin = twin)
        }
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "a curve where two surfaces meet does not close or leave its region", listOf(seed))
    }

    /**
     * Whether [here] lies past a surface's border, where a walk ends where no step of [NEAR_JUMP] of the margin is proven
     * ([step]): the branch is known out there no further than that. Short of a border a walk stops only at a crease.
     */
    private fun pastBorder(at: OnSheets): Boolean =
        maxOf(a.beyondOn(at.point, at.first), b.beyondOn(at.point, at.second)) > reach * OFF_SURFACE

    private fun Surface.beyondOn(p: Vec3, uv: Vec2?): Double = when {
        this is Pipe && spine is BSplineCurve -> spine.pastRing(p)
        uv != null && beyond(p, uv) == 0.0 -> 0.0
        else -> beyond(p)
    }

    // Past an end ring the distance to the end ball can vanish off the pipe.
    private fun BSplineCurve.pastRing(p: Vec3): Double {
        val at = parameter(p)
        val tangent = when (at) {
            from -> -derivative(at)
            to -> derivative(at)
            else -> return 0.0
        }
        if (tangent.length == 0.0 || point(from).distanceTo(point(to)) == 0.0) return 0.0
        return maxOf(0.0, (p - point(at)) dot tangent.normalized())
    }

    /** The curvature bound of the step that closes the walk on [seed], if the seed lies within one step ahead. */
    private fun closing(here: Vec3, heading: Vec3, seed: Vec3, taken: Int): Double? {
        if (taken < MIN_LOOP_STEPS) return null
        val ox = seed.x - here.x
        val oy = seed.y - here.y
        val oz = seed.z - here.z
        val along = ox * heading.x + oy * heading.y + oz * heading.z
        val ax = ox - heading.x * along
        val ay = oy - heading.y * along
        val az = oz - heading.z * along
        val limit = along * CLOSING_SLANT
        // Only a seed ahead, within the slant, is asked whether the piece to it is proven: a seed behind the walk or
        // off to its side is no closing however the curve bends, and the bound over a long piece is costly to read.
        return if (along > 0.0 && ax * ax + ay * ay + az * az <= limit * limit) meeting.pieceCurvature(here, seed) else null
    }

    /**
     * Whether a walk that has come to [p] from [from] has left where the curve is wanted: a surface by more than a
     * little past its border, or the region. A seed is the point of the curve nearest a cell's centre, which lies
     * outside a region much longer than it is wide; a walk from there has not left the region while it comes nearer.
     * Out of the region a walk ends where the surfaces come near touching: they may touch out there where no cell of the
     * region looks, as two equal fillets whose spines cross do below the face they share, and no step reaches the point.
     */
    private fun left(at: OnSheets, from: Vec3): Boolean = at.point.let { p ->
        maxOf(a.beyondOn(p, at.first), b.beyondOn(p, at.second)) > leaves || outside(p).let { it > 0.0 && it >= outside(from) } ||
            (!region.contains(p, 0.0) && meeting.crossingSine(at) < NEARLY_TOUCHING)
    }

    /** How far [p] lies outside the bounds: nothing within them. */
    private fun outside(p: Vec3): Double {
        val dx = max(max(bounds.minX - p.x, p.x - bounds.maxX), 0.0)
        val dy = max(max(bounds.minY - p.y, p.y - bounds.maxY), 0.0)
        val dz = max(max(bounds.minZ - p.z, p.z - bounds.maxZ), 0.0)
        return if (dx == 0.0 && dy == 0.0 && dz == 0.0) 0.0 else sqrt(dx * dx + dy * dy + dz * dz)
    }

    /**
     * The longest step, halving from twice the walk's step before (an eighth of the region at first, and the lengths
     * above it after where none from there is), whose bend is proven and whose end turns little from here;
     * past a surface's border none shorter than [NEAR_JUMP] of the margin, that step itself the last tried, and null
     * where there is none, and the curve ends.
     * One that comes to a crease of either surface ends there too, as a B-spline's piece does at its crease
     * ([creased]): no step across it is proven, and none is wanted, for each side is another surface.
     */
    private fun step(from: OnSheets, heading: Vec3): OnSheets? {
        val here = from.point
        val sine = meeting.crossingSine(from)
        val outA = a.beyondOn(here, from.first)
        val outB = b.beyondOn(here, from.second)
        // Within [halvesWithin] past a border, where a caller wants the walk to reach a point, steps halve as inside. Past
        // where a file drew a surface run on, where asked, the walk steps as past a border: its lines carried on straight
        // bend no more there, and a curve crossing there at 0.05° tried 70,000 ever shorter steps before it was lost.
        val out = maxOf(outA, outB).let { if (it > 0.0 || !drawnBorders) it else maxOf(a.pastDrawn(here), b.pastDrawn(here)) }
        val shortest = if (out > maxOf(reach * OFF_SURFACE, halvesWithin)) margin * NEAR_JUMP else 0.0
        // Past a border the halvings end on the shortest step itself: a seed out there is followed where that step is
        // proven ([ends]), and the halvings alone stop short of it by up to half again. Tried in a loop of numbers: a
        // sequence of lengths boxed each, 0.7 GB of the RC buggy's collision search. One test of a spline's bend serves
        // every length tried, each a lambda made anew before.
        asked.reset(from, heading, sine, outA, outB)
        // From twice the step before, not from an eighth of the region each time: a walk whose steps are short tries
        // a length or two a step, not dozens. A walk on two faces of an RC buggy's front suspension, crossing at five
        // ten-thousandths of a degree, took 98,295 steps of about a ten-millionth of its region, each tried at some
        // twenty lengths from the top, two million in all, and the collision search stood on that pair for minutes
        // (2026-12-10). Where none from there is proven, the lengths above it are tried as before.
        val top = reach * FIRST_STEP
        val start = minOf(top, 2 * stepped)
        (tried(start, shortest, 0.0) ?: tried(top, 0.0, start))?.let { found ->
            crept = when {
                stepLength > reach * OFF_SURFACE -> 0
                stepLength == stepped -> crept + 1
                else -> 1
            }
            stepped = stepLength
            return found
        }
        return if (shortest > 0.0 || creased(here, heading)) {
            null
        } else {
            meeting.lost(here, Message.of("no step along it from there, however short, was proven"))
        }
    }

    /**
     * The longest step [asked] from [first] down, halving, whose bend is proven, with its length in [stepLength]: none
     * shorter than [MAX_HALVINGS] halvings of an eighth of the region, nor, once as many steps in a row were of one such
     * length, than a point lies off a surface unseen; past a border none shorter than [shortest], that itself the last
     * tried; none as short as [above], where the lengths below it were tried already.
     */
    private fun tried(first: Double, shortest: Double, above: Double): OnSheets? {
        val from = asked.at
        val heading = asked.ends[0]
        val here = from.point
        // Beside a fold no longer step is ever proven, where past a near touch the steps shorten and then grow again.
        val least = reach * if (crept < MAX_HALVINGS) FIRST_STEP / (1L shl MAX_HALVINGS) else OFF_SURFACE
        var length = first
        var last = false
        while (length > above) {
            stillWanted()
            if (length <= least || length <= shortest) {
                if (shortest <= 0.0 || last) break
                length = shortest
                last = true
            }
            TracingWork.stepLengths++
            val next = if (shortEnough(here, length, asked)) proven(from, heading, length) else null
            if (next != null) {
                stepLength = length
                return next
            }
            length /= 2
        }
        return null
    }

    /**
     * The step of [length] from [from] along [heading], recording its bend in [stepCurvature], where it is proven: a
     * projection that lands back where the walk stands, as onto a crease it cannot pass, is no step. Each step goes on
     * from the parameters the last had, along the sheet of each surface the walk is on.
     */
    private fun proven(from: OnSheets, heading: Vec3, length: Double): OnSheets? {
        val here = from.point
        val target = Vec3(here.x + heading.x * length, here.y + heading.y * length, here.z + heading.z * length)
        val next = meeting.projectionOnSheets(target, heading, from) ?: return null
        val ahead = (next.point.x - here.x) * heading.x + (next.point.y - here.y) * heading.y + (next.point.z - here.z) * heading.z
        val curvature = if (ahead > 0.0) meeting.pieceCurvature(from, next) else null
        return if (curvature != null && (meeting.tangentAt(next, heading) dot heading) > TURN_LIMIT) {
            stepCurvature = curvature
            next
        } else {
            null
        }
    }

    /**
     * Whether a step of [length] from [here] bends little enough to be proven, as [from] says the surfaces cross and lie
     * past their borders there. Where neither is a tube, a B-spline is asked only whether its bend fits beside the
     * other's, which a step too long is told by the first point of it too sharp ([fitsAbout]): the answer is the same.
     */
    private fun shortEnough(here: Vec3, length: Double, from: StepFrom): Boolean {
        val sine = from.sine
        // The step's proof reads the curve within its chord of the step's middle, so within half as much again of here.
        val together = together(length, from)
        if (together == true) return true
        val wanted = PIECE_BEND / (length * ARC_PER_CHORD)
        val quadric =
            sine < NEARLY_TOUCHING && meeting.splineQuadric?.let { it.bend(here, here, length + length / 2, wanted) <= wanted } == true
        return quadric || (together ?: (sharpestFit(here, length, from) || alongFits(length, from)))
    }

    /**
     * Whether the two surfaces' relative bend proves the step where they are nearly flush and inside both borders
     * ([Meeting.turnTogether]): true where it does, false where the sharpest bends cannot either, null where unknown.
     */
    private fun together(length: Double, from: StepFrom): Boolean? = when {
        from.sine >= NEARLY_TOUCHING || from.outA > 0.0 || from.outB > 0.0 -> null
        meeting.turnTogether(from.at, from.ends.first(), length * ARC_PER_CHORD) != null -> true
        meeting.sharpestCannot(from.at, length, from.sine) -> false
        else -> null
    }

    /**
     * Where a surface bends far less along the curve than across it, as a pleat's fold along its axis met at a degree,
     * how each bends along the way the walk heads proves steps the sharpest bends over the sine would make a thousand
     * times shorter ([Meeting.turnAlong]).
     */
    private fun alongFits(length: Double, from: StepFrom): Boolean =
        from.sine < NEARLY_TOUCHING && meeting.bendsAlong && meeting.tubes == null && from.outA <= 0.0 && from.outB <= 0.0 &&
            meeting.turnAlong(from.ends, from.at, length + length / 2, length * ARC_PER_CHORD, from.sine) != null

    /** Whether the step's bend, the surfaces' sharpest about [here] over the sine [from] gives, fits ([shortEnough]). */
    private fun sharpestFit(here: Vec3, length: Double, from: StepFrom): Boolean {
        val outA = from.outA
        val outB = from.outB
        val most = from.most
        if (a.splineBase != null || b.splineBase != null) {
            return if (b is BSplineSurface || a.splineBase == null) {
                from.other = a.bendAbout(here, length) { outA }
                from.length = length
                b.fitsWithCover(here, length, outB, from)
            } else {
                from.other = b.bendAbout(here, length) { outB }
                from.length = length
                a.fitsWithCover(here, length, outA, from)
            }
        }
        val bendA = a.bendAbout(here, length) { outA }
        val bendB = b.bendAbout(here, length) { outB }
        return length * (bendA + bendB) <= most || meeting.mayStepOnLevel(from.at, length, bendA, bendB)
    }

    private fun Surface.fitsWithCover(here: Vec3, length: Double, out: Double, from: StepFrom): Boolean {
        if (this is BSplineSurface && out <= 0.0) {
            val cover = bends.coveringBound(here, length)
            if (cover.isFinite() && from.holds(cover)) return true
        }
        return fitsAbout(here, length, { out }, from)
    }

    /**
     * The point a step is asked from, [at], heading along [heading]: the [sine] the surfaces cross at there and how far
     * past its border each lies, [outA] and [outB]. As a test, whether a spline's bend fits beside the [other] surface's
     * over a step of [length] from there: the two together turn it by no more than [PIECE_BEND] allows at that crossing.
     */
    private class StepFrom : ValueTest {
        var at: OnSheets = OnSheets(Vec3.ZERO)
            private set

        /** The one tangent every length tried turns from ([Meeting.turnAlong]). */
        val ends = arrayListOf(Vec3.ZERO)

        var sine = 0.0
            private set
        var outA = 0.0
            private set
        var outB = 0.0
            private set
        var most = 0.0
            private set
        var other = 0.0
        var length = 0.0

        fun reset(from: OnSheets, heading: Vec3, crossing: Double, pastA: Double, pastB: Double) {
            at = from
            ends[0] = heading
            sine = crossing
            outA = pastA
            outB = pastB
            most = PIECE_BEND * crossing
        }

        override fun holds(value: Double): Boolean = length * (other + value) <= most
    }

    /**
     * Whether either surface has a crease at [here] across [heading]: its normal a step of a millionth of the region
     * ahead turned by more than a step that short turns any smooth surface's. An eased canal whose balls' circles keep
     * apart only where its blend lies has them cross on its far side, where it is no face's: its points there lie where
     * two balls' spheres meet, and its normal turns at once from one ball's to the other's.
     */
    private fun creased(here: Vec3, heading: Vec3): Boolean {
        val step = reach * CREASE_STEP
        val ahead = Vec3(here.x + heading.x * step, here.y + heading.y * step, here.z + heading.z * step)
        return (a.gradient(here) cross a.gradient(ahead)).length > CREASE_SINE ||
            (b.gradient(here) cross b.gradient(ahead)).length > CREASE_SINE
    }

    /**
     * Whether a walk from [here], past a border, ends where it starts: not even the shortest step taken out there is
     * proven to bend little enough, as beside where the border's own bend draws its points carried on together.
     */
    fun ends(here: Vec3): Boolean = (margin * NEAR_JUMP).let { shortest ->
        shortest * (a.bendAbout(here, shortest) + b.bendAbout(here, shortest)) > PIECE_BEND * meeting.crossingSine(here)
    }

    internal companion object {
        const val MARGIN = 0.02

        /**
         * The sine at which surfaces crossing out of the region come near enough touching that a walk there ends; and
         * below which a step along where a B-spline meets a quadric is proven from the two together ([SplineQuadricBends]),
         * their bends added over it then many times the curve's own.
         */
        const val NEARLY_TOUCHING = 0.05

        /** A point this far past a border, against the region's size, is off the surface and not on its border. */
        const val OFF_SURFACE = 1e-9

        /** The step, as a share of the region, a crease is looked for across: a smooth surface's normal turns by its bend times as much. */
        const val CREASE_STEP = 1e-6

        /** The sine of the least turn of the normal over [CREASE_STEP] that is a crease: a bend a hundred thousand times the region's. */
        const val CREASE_SINE = 0.1
        const val MAX_STEPS = 200_000
        const val MIN_LOOP_STEPS = 3
        const val CLOSING_SLANT = 0.2
        const val FIRST_STEP = 0.125
        const val MAX_HALVINGS = 50
        const val TURN_LIMIT = 0.98

        /** The shares of the way to a point a surface closes to at which the curve is looked for before a walk ends there. */
        val BETWEEN = listOf(0.25, 0.5, 0.75)

        /** How many times the bend of the arc from a walk's point to a point a surface closes to the curve between is taken to bend, at most. */
        const val MEASURED = 1.5
    }
}

/** Half: of a cell's size, and how much nearer a walk comes to a point an arrival there failed at before one is tried again. */
private const val HALF = 0.5

/** How far past a surface's border a curve is followed, against the size of the region it is wanted in. */
internal const val PAST_BORDER = 0.02

/** The shortest step taken past a border, against how far past it a curve is followed: a walk ends this near a jump. */
internal const val NEAR_JUMP = 1.0 / 64

/** A walk's [points] and its steps' [bends] ([Marcher.walkOut]), and the way it [arrived] where it ended at a point a surface closes to. */
internal data class WalkedOut(val points: List<Vec3>, val bends: List<Double>, val arrived: Vec3? = null)
