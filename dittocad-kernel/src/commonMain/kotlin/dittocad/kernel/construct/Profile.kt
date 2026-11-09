package dittocad.kernel.construct

import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Vec2
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sin

/** One piece of a profile loop, ending at [end]; it starts where the previous piece ended. */
sealed interface Segment {
    val end: Vec2

    data class LineTo(override val end: Vec2) : Segment

    /** A circular arc around [centre], turning counterclockwise when [counterclockwise]. */
    data class ArcTo(override val end: Vec2, val centre: Vec2, val counterclockwise: Boolean) : Segment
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
            get() = (listOf(start) + segments.flatMap { listOfNotNull(it.end, (it as? Segment.ArcTo)?.centre) }).all(Vec2::isFinite)

        /** The enclosed area, positive counterclockwise, arcs included exactly. */
        fun signedArea(): Double = pieces.sumOf { (from, segment) ->
            (from cross segment.end) / 2 + if (segment is Segment.ArcTo) arcBulge(from, segment) else 0.0
        }

        /** Each piece with the point it starts from. */
        internal val pieces: List<Pair<Vec2, Segment>> get() = (listOf(start) + segments.map(Segment::end)).zip(segments)

        override fun reversed(): Path = Path(
            segments.last().end,
            pieces.asReversed().map { (from, segment) ->
                when (segment) {
                    is Segment.LineTo -> Segment.LineTo(from)
                    is Segment.ArcTo -> Segment.ArcTo(from, segment.centre, !segment.counterclockwise)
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

        fun circle(radius: Double, centre: Vec2 = Vec2(0.0, 0.0)): Profile {
            require(radius > 0.0) { "a circle needs a positive radius" }
            return Profile(ProfileLoop.Round(centre, radius))
        }

        private const val MIN_POLYGON_POINTS = 3
    }
}

/** Whether every piece of the path has length, so it can bound a face. */
internal fun ProfileLoop.Path.hasDegeneratePiece(resolution: Double): Boolean = pieces.any { (from, segment) ->
    when (segment) {
        is Segment.LineTo -> from.distanceTo(segment.end) <= resolution
        is Segment.ArcTo -> abs(from.distanceTo(segment.centre) - segment.end.distanceTo(segment.centre)) > resolution
    }
}
