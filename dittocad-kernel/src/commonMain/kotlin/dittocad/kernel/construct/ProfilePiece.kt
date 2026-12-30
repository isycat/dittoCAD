package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.conicArc
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * One piece of a profile loop as a sweep carries it: a line, an arc round [centre], or along a B-spline [curve] drawn in
 * the profile's plane, from [from] to [to], and the side of it its loop's material lies.
 */
internal class ProfilePiece(
    val from: Vec2,
    val to: Vec2,
    val centre: Vec2?,
    val counterclockwise: Boolean,
    val name: String,
    val materialLeft: Boolean,
    val curve: BSplineCurve? = null,
) {
    /** The angle from an arc's centre to its start. */
    private fun beginRound(centre: Vec2): Double = atan2(from.y - centre.y, from.x - centre.x)

    /** An arc's turn from its start, signed: positive counterclockwise. A line turns nothing. */
    val sweep: Double get() = centre?.let { arcSweep(from, to, it, counterclockwise) } ?: 0.0

    /** The direction of travel at [p] on the piece. */
    fun tangentAt(p: Vec2): Vec2 {
        curve?.let { curve -> return flat(curve.derivative(curve.parameter(Vec3(p.x, p.y, 0.0)))).let { it * (1.0 / it.length) } }
        val centre = centre ?: return (to - from).let { it * (1.0 / it.length) }
        val out = (p - centre).let { it * (1.0 / it.length) }
        return if (counterclockwise) Vec2(-out.y, out.x) else Vec2(out.y, -out.x)
    }

    /** The profile's outward normal at [p] on the piece, in its plane: to the side away from its loop's material. */
    fun outwardAt(p: Vec2): Vec2 {
        val travel = tangentAt(p)
        val right = Vec2(travel.y, -travel.x)
        return if (materialLeft) right else right * -1.0
    }

    val midpoint: Vec2
        get() {
            curve?.let { return flat(it.point((it.from + it.to) * HALF)) }
            val centre = centre ?: return (from + to) * HALF
            val turn = beginRound(centre) + sweep / 2
            return centre + Vec2(cos(turn), sin(turn)) * centre.distanceTo(from)
        }

    /** The least x on the piece: at an end, or where an arc passes its circle's near side. */
    val leastX: Double
        get() {
            val ends = minOf(from.x, to.x)
            curve?.let { return minOf(ends, leastXOf(it)) }
            val centre = centre ?: return ends
            val turn = sweep
            val toNear = wrapped(PI - beginRound(centre), if (turn > 0.0) 0.0 else -TWO_PI, TWO_PI)
            return if (toNear / turn <= 1.0) minOf(ends, centre.x - centre.distanceTo(from)) else ends
        }

    /**
     * The piece as the pieces between its ends and those of [points] that lie within it, in order along it, each named
     * after it and its number; itself where none do. Only an arc is split.
     */
    fun split(points: List<Vec2>): List<ProfilePiece> {
        val centre = centre ?: return listOf(this)
        val turn = sweep
        val begin = beginRound(centre)
        val along = points
            .map { it to wrapped(atan2(it.y - centre.y, it.x - centre.x) - begin, if (turn > 0.0) 0.0 else -TWO_PI, TWO_PI) / turn }
            .filter { (_, share) -> share in SPLIT_MARGIN..(1.0 - SPLIT_MARGIN) }
            .sortedBy { it.second }
        val apart = along.filterIndexed { index, (_, share) -> index == 0 || share - along[index - 1].second > SPLIT_MARGIN }
        if (apart.isEmpty()) return listOf(this)
        return (listOf(from) + apart.map { it.first } + to).zipWithNext().mapIndexed { k, (a, b) ->
            ProfilePiece(a, b, centre, counterclockwise, "$name~${k + 1}", materialLeft)
        }
    }

    /** The piece's edge between [start] and [end], drawn in [section]'s xy plane, run as its curve runs. */
    fun edgeIn(section: Frame, start: Vertex, end: Vertex): Edge {
        curve?.let { return curveEdge(it) { p -> section.toWorld(Vec3(p.x, p.y, 0.0)) }.let { c -> Edge(c, c.from, c.to, start, end) } }
        val centre = centre
        if (centre == null) {
            val length = start.position.distanceTo(end.position)
            return Edge(Line(start.position, (end.position - start.position) / length), 0.0, length, start, end)
        }
        val circle = Circle(section.copy(origin = section.toWorld(Vec3(centre.x, centre.y, 0.0))), centre.distanceTo(from))
        val begin = beginRound(centre)
        val turn = sweep
        return if (turn > 0.0) Edge(circle, begin, begin + turn, start, end) else Edge(circle, begin + turn, begin, end, start)
    }

    /**
     * The piece's edge between [start] and [end] where [cut] ends the leg it is carried along, square to [section]: a
     * line stays a line, and an arc runs out along the leg onto the cut as an arc of an ellipse, its short axis the
     * corner's, where the cut and the section meet, and its long axis the arc's radius stretched across it.
     */
    fun edgeAcross(section: Frame, cut: Mitre, start: Vertex, end: Vertex): Edge {
        // Run out along the leg onto the cut, a plane, a spline's points move as all of it does: it stays a spline.
        curve?.let { curve ->
            val across = curveEdge(curve) { p -> cut.onto(section.toWorld(Vec3(p.x, p.y, 0.0)), section.z) }
            return Edge(across, across.from, across.to, start, end)
        }
        val centre = centre ?: return edgeIn(section, start, end)
        val radius = centre.distanceTo(from)
        val short = cut.axis(section.z)
        val across = section.z cross short
        val long = cut.onto(section.origin + across, section.z) - cut.onto(section.origin, section.z)
        val middle = cut.onto(section.toWorld(Vec3(centre.x, centre.y, 0.0)), section.z)
        val ellipse = Ellipse(Frame(middle, long.normalized(), -short), radius * cut.stretch(section.z), radius)
        // The ellipse's angle runs a quarter turn behind the arc's, measured from the corner's axis.
        val begin = beginRound(centre) - atan2(short dot section.y, short dot section.x) - PI / 2
        val turn = sweep
        return if (turn > 0.0) Edge(ellipse, begin, begin + turn, start, end) else Edge(ellipse, begin + turn, begin, end, start)
    }

    private companion object {
        const val HALF = 0.5

        /** The share of an arc's turn within which a split is taken to be at its end, or at the split before it. */
        const val SPLIT_MARGIN = 1e-9
    }
}

/** [curve], drawn in a profile's plane, its control points each placed by [place]: an affine map leaves it a spline. */
internal fun curveEdge(curve: BSplineCurve, place: (Vec2) -> Vec3): BSplineCurve =
    curve.copy(points = curve.points.map { place(Vec2(it.x, it.y)) })

private fun flat(p: Vec3) = Vec2(p.x, p.y)

/** The least x along [curve], read at [CURVE_SAMPLES] steps per span, ends included: to find how near an axis it comes. */
private fun leastXOf(curve: BSplineCurve): Double {
    val knots = curve.knots
    var least = Double.POSITIVE_INFINITY
    for (i in 0 until knots.lastIndex) {
        val a = knots[i]
        val b = knots[i + 1]
        if (b <= a) continue
        val step = (b - a) / CURVE_SAMPLES
        for (k in 0..CURVE_SAMPLES) {
            val x = curve.point(a + step * k).x
            if (x < least) least = x
        }
    }
    return least
}

private const val CURVE_SAMPLES = 16

/** The turn of an arc round [centre] from [from] to [to], signed: positive counterclockwise. */
internal fun arcSweep(from: Vec2, to: Vec2, centre: Vec2, counterclockwise: Boolean): Double {
    val begin = atan2(from.y - centre.y, from.x - centre.x)
    return wrapped(atan2(to.y - centre.y, to.x - centre.x) - begin, if (counterclockwise) 0.0 else -TWO_PI, TWO_PI)
}

/** The loop as pieces from a start: a circle as two arcs, from its far side in x round to its near side and back. */
internal fun ProfileLoop.asPath(): ProfileLoop.Path = when (this) {
    is ProfileLoop.Path -> this
    is ProfileLoop.Round -> {
        val near = Vec2(centre.x - radius, centre.y)
        val far = Vec2(centre.x + radius, centre.y)
        ProfileLoop.Path(far, listOf(Segment.ArcTo(near, centre, counterclockwise), Segment.ArcTo(far, centre, counterclockwise)))
    }
}

/** [this] placed in [section], as a B-spline: a line straight, an arc a rational quadratic, a curve as it is. */
internal fun ProfilePiece.across(section: Frame): BSplineCurve {
    curve?.let { return curveEdge(it, section::place) }
    val round = centre ?: return BSplineCurve(1, listOf(0.0, 0.0, 1.0, 1.0), listOf(section.place(from), section.place(to)))
    val radius = round.distanceTo(from)
    val begin = atan2(from.y - round.y, from.x - round.x)
    val (x, y) = section.x * radius to section.y * radius
    // A clockwise arc is the anticlockwise one seen with its y the other way.
    return if (sweep >= 0.0) {
        conicArc(section.place(round), x, y, begin, begin + sweep)
    } else {
        conicArc(section.place(round), x, y * -1.0, -begin, -begin - sweep)
    }
}
