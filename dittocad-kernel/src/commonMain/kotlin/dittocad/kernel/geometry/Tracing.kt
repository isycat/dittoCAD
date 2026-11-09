package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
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
 * every piece's bend proven, until the branch closes or leaves the region.
 */
internal fun tracedBranches(a: Surface, b: Surface, region: Aabb): List<IntersectionCurve> {
    val meeting = Meeting(a, b)
    val seeds = Cover(meeting, region).seeds()
    return seeds.fold(emptyList()) { traced, seed ->
        val known = traced.any { curve -> curve.trace.pieces.any { it.chordDistance(seed.point) <= seed.radius / 2 + curve.errorBound } }
        if (known) traced else traced + IntersectionCurve(a, b, Marcher(meeting, region).trace(seed.point))
    }
}

/** A point of the curve, projected from the centre of a cell of half-diagonal [radius] that the curve crosses. */
private class Seed(val point: Vec3, val radius: Double)

private class Cover(private val meeting: Meeting, private val region: Aabb) {
    private val a = meeting.first
    private val b = meeting.second
    private val smallest = region.size.length * SMALLEST_CELL
    private var visited = 0

    fun seeds(): List<Seed> = cell(region)

    private fun cell(box: Aabb): List<Seed> {
        visited += 1
        if (visited > MAX_CELLS) fail(FailureKind.UNSUPPORTED_GEOMETRY, "two surfaces meet in too intricate a curve", listOf(box.center))
        val centre = box.center
        val radius = box.size.length / 2
        if (abs(a.signedDistance(centre)) > radius || abs(b.signedDistance(centre)) > radius) return emptyList()
        val ka = a.curvatureBound(centre, radius)
        val kb = b.curvatureBound(centre, radius)
        val flat = radius * max(ka, kb) <= FLAT
        val spread = PI * (ka + kb) * radius
        val angle = acos((a.gradient(centre) dot b.gradient(centre)).coerceIn(-1.0, 1.0))
        val crossing = flat && angle > spread && angle < PI - spread
        return when {
            crossing -> listOfNotNull(meeting.nearest(centre)?.takeIf { it.distanceTo(centre) <= 2 * radius }?.let { Seed(it, radius) })
            radius <= smallest -> touching(centre)
            else -> halves(box).flatMap(::cell)
        }
    }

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

    private companion object {
        const val FLAT = 0.05
        const val SMALLEST_CELL = 1e-7
        const val MAX_CELLS = 2_000_000
        const val CORNERS = 8
    }
}

/** Walks a branch from a seed with steps whose bend is proven, both ways, until it closes or leaves the region. */
internal class Marcher(private val meeting: Meeting, region: Aabb) {
    private val a = meeting.first
    private val b = meeting.second
    private val reach = region.size.length
    private val bounds = Aabb(region.min - Vec3(reach, reach, reach) * MARGIN, region.max + Vec3(reach, reach, reach) * MARGIN)

    fun trace(seed: Vec3): Trace {
        val ahead = meeting.tangentAt(seed, a.gradient(seed) cross b.gradient(seed))
        val forward = walk(seed, ahead)
        if (forward.closed) return Trace(forward.points, meeting.tangents(forward.points, true), true, forward.curvatures)
        val backward = walk(seed, -ahead)
        val points = backward.points.drop(1).asReversed() + forward.points
        return Trace(points, meeting.tangents(points, false), false, backward.curvatures.asReversed() + forward.curvatures)
    }

    /** A walk from [start] along [heading] until it leaves the region or reaches a point where [stop] holds: its points and steps' bends. */
    fun walkOut(start: Vec3, heading: Vec3, stop: (Vec3) -> Boolean): Pair<List<Vec3>, List<Double>> {
        val points = arrayListOf(start)
        val curvatures = arrayListOf<Double>()
        var ahead = heading
        repeat(MAX_STEPS) {
            val (next, curvature) = step(points.last(), ahead)
            points += next
            curvatures += curvature
            ahead = meeting.tangentAt(next, ahead)
            if (!bounds.contains(next) || stop(next)) return points to curvatures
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
            val (next, curvature) = step(here, heading)
            points += next
            curvatures += curvature
            heading = meeting.tangentAt(next, heading)
            if (!bounds.contains(next)) return Walk(points, curvatures, false)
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

    /** The longest step, halving from an eighth of the region, whose bend is proven and whose end turns little from here. */
    private fun step(here: Vec3, heading: Vec3): Pair<Vec3, Double> {
        val sine = meeting.crossingSine(here)
        return generateSequence(reach * FIRST_STEP) { it / 2 }.take(MAX_HALVINGS).filter { length ->
            length * (a.curvatureBound(here, length) + b.curvatureBound(here, length)) <= PIECE_BEND * sine
        }.firstNotNullOfOrNull { length ->
            meeting.projection(here + heading * length, heading)?.let { next ->
                meeting.pieceCurvature(here, next)?.takeIf {
                    (meeting.tangentAt(next, heading) dot heading) > TURN_LIMIT
                }?.let { next to it }
            }
        } ?: touching(here)
    }

    private companion object {
        const val MARGIN = 0.02
        const val MAX_STEPS = 200_000
        const val MIN_LOOP_STEPS = 3
        const val CLOSING_SLANT = 0.2
        const val FIRST_STEP = 0.125
        const val MAX_HALVINGS = 50
        const val TURN_LIMIT = 0.98
    }
}
