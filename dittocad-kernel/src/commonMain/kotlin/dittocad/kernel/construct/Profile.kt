package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.GAUSS
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** One piece of a profile loop, ending at [end]; it starts where the previous piece ended. */
sealed interface Segment {
    val end: Vec2

    data class LineTo(override val end: Vec2) : Segment

    /** A circular arc around [centre], turning counterclockwise when [counterclockwise]. */
    data class ArcTo(override val end: Vec2, val centre: Vec2, val counterclockwise: Boolean) : Segment

    /**
     * Along [curve], a B-spline in the profile's plane (its z nothing), from where the previous piece ended, at its first
     * parameter, to [end], at its last.
     */
    data class CurveTo(override val end: Vec2, val curve: BSplineCurve) : Segment
}

/** A closed planar boundary in sketch coordinates. */
sealed interface ProfileLoop {
    /** Twice the signed enclosed area's sign: positive for a counterclockwise loop. */
    val isCounterclockwise: Boolean

    fun reversed(): ProfileLoop

    /** A loop of line and arc pieces from [start], the last piece ending back at [start]. */
    data class Path(val start: Vec2, val segments: List<Segment>) : ProfileLoop {
        init {
            require(segments.isNotEmpty()) { "a profile loop needs at least one piece" }
        }

        override val isCounterclockwise: Boolean get() = signedArea() > 0.0

        override val isFinite: Boolean
            get() {
                if (!start.isFinite) return false
                for (segment in segments) {
                    if (!segment.isFinite()) return false
                }
                return true
            }

        /** The enclosed area, positive counterclockwise, arcs included exactly. */
        fun signedArea(): Double {
            var from = start
            var area = 0.0
            for (segment in segments) {
                area += when (segment) {
                    is Segment.LineTo -> (from cross segment.end) / 2
                    is Segment.ArcTo -> (from cross segment.end) / 2 + arcBulge(from, segment)
                    is Segment.CurveTo -> sweptArea(segment.curve)
                }
                from = segment.end
            }
            return area
        }

        /** Each piece with the point it starts from. */
        internal val pieces: List<Pair<Vec2, Segment>> get() = (listOf(start) + segments.map(Segment::end)).zip(segments)

        override fun reversed(): Path = Path(
            segments.last().end,
            List(segments.size) { k ->
                val i = segments.lastIndex - k
                val from = if (i == 0) start else segments[i - 1].end
                when (val segment = segments[i]) {
                    is Segment.LineTo -> Segment.LineTo(from)
                    is Segment.ArcTo -> Segment.ArcTo(from, segment.centre, !segment.counterclockwise)
                    is Segment.CurveTo -> Segment.CurveTo(from, segment.curve.reversed())
                }
            },
        )
    }

    /** Whether every position and size of the loop is a finite number. */
    val isFinite: Boolean

    /** A full circle, counterclockwise when [counterclockwise]. */
    data class Round(val centre: Vec2, val radius: Double, val counterclockwise: Boolean = true) : ProfileLoop {
        override val isCounterclockwise: Boolean get() = counterclockwise

        override val isFinite: Boolean get() = centre.isFinite && radius.isFinite()

        override fun reversed() = copy(counterclockwise = !counterclockwise)
    }
}

/** The angle an arc turns from [from], signed counterclockwise positive. */
internal fun Segment.ArcTo.sweep(from: Vec2): Double {
    // A difference of two angles in (-π, π], so one whole turn brings it to the side the arc turns to.
    val turn = atan2(end.y - centre.y, end.x - centre.x) - atan2(from.y - centre.y, from.x - centre.x)
    return when {
        counterclockwise -> if (turn > 0.0) turn else turn + TWO_PI
        else -> if (turn < 0.0) turn else turn - TWO_PI
    }
}

/** The area between an arc and its chord, signed as the arc turns. */
private fun arcBulge(from: Vec2, arc: Segment.ArcTo): Double {
    val radius = from.distanceTo(arc.centre)
    val sweep = arc.sweep(from)
    return radius * radius * (sweep - sin(sweep)) / 2
}

/** A planar region: one outer loop and the holes in it. Orientation is normalised: outer counterclockwise, holes not. */
data class Profile(val outer: ProfileLoop, val holes: List<ProfileLoop> = emptyList()) {
    val loops: List<ProfileLoop> get() =
        listOf(if (outer.isCounterclockwise) outer else outer.reversed()) +
            holes.map { if (it.isCounterclockwise) it.reversed() else it }

    companion object {
        fun rectangle(width: Double, height: Double, corner: Vec2 = Vec2(0.0, 0.0)): Profile {
            require(width > 0.0 && height > 0.0) { "a rectangle needs a positive width and height" }
            return polygon(
                listOf(
                    corner,
                    corner + Vec2(width, 0.0),
                    corner + Vec2(width, height),
                    corner + Vec2(0.0, height),
                ),
            )
        }

        fun polygon(points: List<Vec2>): Profile {
            require(points.size >= MIN_POLYGON_POINTS) { "a polygon needs at least three points" }
            return Profile(
                ProfileLoop.Path(
                    points.first(),
                    points.drop(1).map(Segment::LineTo) + Segment.LineTo(points.first()),
                ),
            )
        }

        /**
         * A regular polygon of [sides] about [centre], its corners on a circle of [radius], the first turned [angle]
         * radians from the x axis towards the y axis. Given [walls], one for each side, each wall stands that much
         * further out than the regular polygon's, square to itself, the first between the first two corners: its
         * corners turn as a regular polygon's do, its sides as long as the walls make them.
         */
        fun regularPolygon(
            radius: Double,
            sides: Int,
            angle: Double = 0.0,
            centre: Vec2 = Vec2(0.0, 0.0),
            walls: List<Double> = emptyList(),
        ): Profile {
            require(radius > 0.0) { "a polygon needs a positive radius" }
            require(sides >= MIN_POLYGON_POINTS) { "a polygon needs at least three sides" }
            if (walls.isEmpty()) {
                return polygon((0 until sides).map { at -> (angle + TWO_PI * at / sides).let { centre + Vec2(cos(it), sin(it)) * radius } })
            }
            require(walls.size == sides) { "a polygon has as many walls as sides" }
            val out = (0 until sides).map { wall -> (angle + PI * (2 * wall + 1) / sides).let { Vec2(cos(it), sin(it)) } }
            val apart = (0 until sides).map { wall -> radius * cos(PI / sides) + walls[wall] }
            // Each corner where the wall before it meets the wall after it; the walls are never parallel, a turn apart.
            val turn = sin(TWO_PI / sides)
            val corners = (0 until sides).map { corner ->
                val before = (corner + sides - 1) % sides
                val (a, b) = out[before] to out[corner]
                val (da, db) = apart[before] to apart[corner]
                centre + Vec2((da * b.y - db * a.y) / turn, (a.x * db - b.x * da) / turn)
            }
            for (wall in 0 until sides) {
                val along = Vec2(-out[wall].y, out[wall].x)
                val length = (corners[(wall + 1) % sides] - corners[wall]).dot(along)
                require(length > 0.0) { "a wall of the polygon is moved past where its neighbours meet" }
            }
            return polygon(corners)
        }

        fun circle(radius: Double, centre: Vec2 = Vec2(0.0, 0.0)): Profile {
            require(radius > 0.0) { "a circle needs a positive radius" }
            return Profile(ProfileLoop.Round(centre, radius))
        }

        /** The fewest corners, and so sides, a polygon has: a triangle's. */
        const val MIN_POLYGON_POINTS = 3
    }
}

/** Whether every piece of the path has length, so it can bound a face. */
internal fun ProfileLoop.Path.hasDegeneratePiece(resolution: Double): Boolean {
    var from = start
    for (segment in segments) {
        val degenerate = when (segment) {
            is Segment.LineTo -> from.distanceTo(segment.end) <= resolution
            is Segment.ArcTo -> abs(from.distanceTo(segment.centre) - segment.end.distanceTo(segment.centre)) > resolution
            is Segment.CurveTo -> controlPolygonLength(segment.curve) <= resolution
        }
        if (degenerate) return true
        from = segment.end
    }
    return false
}

private fun Segment.isFinite(): Boolean = when (this) {
    is Segment.LineTo -> end.isFinite
    is Segment.ArcTo -> end.isFinite && centre.isFinite
    is Segment.CurveTo -> end.isFinite && curve.points.all { it.x.isFinite() && it.y.isFinite() }
}

private fun controlPolygonLength(curve: BSplineCurve): Double {
    val pts = curve.points
    var sum = 0.0
    for (i in 0 until pts.lastIndex) sum += pts[i].distanceTo(pts[i + 1])
    return sum
}

/** The points that place [this] piece: its end, and an arc's centre or a curve's control points. */
internal fun Segment.places(): List<Vec2> = when (this) {
    is Segment.LineTo -> listOf(end)
    is Segment.ArcTo -> listOf(end, centre)
    is Segment.CurveTo -> listOf(end) + curve.points.map { Vec2(it.x, it.y) }
}

/** [this] curve run the other way: the same points, its parameters turned end for end. */
fun BSplineCurve.reversed(): BSplineCurve {
    val span = knots.first() + knots.last()
    return BSplineCurve(
        degree,
        List(knots.size) { span - knots[knots.lastIndex - it] },
        points.reversed(),
        weights?.reversed(),
    )
}

/**
 * The area [curve] sweeps from the origin, signed counterclockwise positive: half the integral of x y' - y x' along it,
 * exact for its polynomial pieces by Gauss-Legendre rules of enough points.
 */
private fun sweptArea(curve: BSplineCurve): Double {
    val knots = curve.knots
    var total = 0.0
    for (i in 0 until knots.lastIndex) {
        val a = knots[i]
        val b = knots[i + 1]
        if (b <= a) continue
        val mid = (a + b) / 2
        val half = (b - a) / 2
        var span = 0.0
        for ((node, weight) in GAUSS) {
            val t = mid + half * node
            val p = curve.point(t)
            val d = curve.derivative(t)
            span += weight * (p.x * d.y - p.y * d.x) / 2 * half
        }
        total += span
    }
    return total
}
