package dittocad.model.evaluation

import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.PathReference
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchPointId
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A chain of a sketch's lines and arcs meeting end to end, or one circle, measured along its length: where the point a
 * distance along it lies, and which way the path runs there. [closed] where its end meets its start.
 */
internal class SketchPath private constructor(private val pieces: List<Piece>, val closed: Boolean) {
    /** One curve of the path, run from its start to its end. */
    private sealed interface Piece {
        val length: Double

        /** The point [s] along the piece from its start, and the unit tangent there, the way the path runs. */
        fun at(s: Double): Pair<Vec2, Vec2>

        /** The piece between [from] and [to] along it, run from the one to the other: backwards where [to] comes first. */
        fun part(from: Double, to: Double): Piece

        /** How far along the piece [height], which rises evenly across the plane, is nothing, to within [linear]. */
        fun crossings(height: (Vec2) -> Double, linear: Double): List<Double>

        /** The piece for the kernel to sweep along, drawn in [frame]'s xy plane. */
        fun swept(frame: Frame): PathPiece
    }

    private class Straight(val start: Vec2, val end: Vec2) : Piece {
        override val length = (end - start).length

        override fun at(s: Double): Pair<Vec2, Vec2> {
            val along = (end - start) * (1.0 / length)
            return start + along * s to along
        }

        override fun part(from: Double, to: Double): Piece = Straight(at(from).first, at(to).first)

        override fun crossings(height: (Vec2) -> Double, linear: Double): List<Double> {
            val (first, last) = height(start) to height(end)
            return when {
                abs(first) <= linear -> listOf(0.0)
                abs(last) <= linear -> listOf(length)
                first * last < 0.0 -> listOf(length * first / (first - last))
                else -> emptyList()
            }
        }

        override fun swept(frame: Frame): PathPiece = PathPiece.LineTo(frame.place(end))
    }

    /** Round [centre] at [radius] from the angle [from], [sweep] radians, counterclockwise where it is positive. */
    private class Round(val centre: Vec2, val radius: Double, val from: Double, val sweep: Double) : Piece {
        override val length = radius * abs(sweep)

        override fun at(s: Double): Pair<Vec2, Vec2> {
            val turn = if (sweep >= 0.0) 1.0 else -1.0
            val angle = from + turn * s / radius
            val radial = Vec2(cos(angle), sin(angle))
            return centre + radial * radius to Vec2(-radial.y, radial.x) * turn
        }

        private val turn = if (sweep >= 0.0) 1.0 else -1.0

        override fun part(from: Double, to: Double): Piece = Round(
            centre,
            radius,
            this.from + turn * from / radius,
            turn * (to - from) / radius,
        )

        // The height round the circle is a cos θ + b sin θ + c, nothing at two angles where the circle reaches the line.
        override fun crossings(height: (Vec2) -> Double, linear: Double): List<Double> {
            val c = height(centre)
            val (a, b) = height(centre + Vec2(radius, 0.0)) - c to height(centre + Vec2(0.0, radius)) - c
            val reach = hypot(a, b)
            if (abs(c) > reach + linear || reach <= linear) return emptyList()
            val spread = acos((-c / reach).coerceIn(-1.0, 1.0))
            return listOf(atan2(b, a) + spread, atan2(b, a) - spread)
                .map { angle -> radius * ((angle - from) * turn).mod(FULL_TURN) }
                .map { if (it > length && FULL_TURN * radius - it <= linear) 0.0 else it }
                .filter { it <= length + linear }
                .map { it.coerceAtMost(length) }
                .distinct()
        }

        override fun swept(frame: Frame): PathPiece = PathPiece.ArcTo(frame.place(at(length).first), frame.place(centre), frame.z * turn)
    }

    val length: Double = pieces.sumOf { it.length }

    /** The point [s] along the path from its start, and the unit tangent there; [s] is held to the path's length. */
    fun at(s: Double): Pair<Vec2, Vec2> {
        var left = s.coerceIn(0.0, length)
        for (piece in pieces) {
            if (left <= piece.length || piece === pieces.last()) return piece.at(left.coerceAtMost(piece.length))
            left -= piece.length
        }
        error("a path has at least one piece")
    }

    /** The same path run the other way, from its end to its start. */
    fun reversed(): SketchPath = SketchPath(pieces.asReversed().map { it.part(it.length, 0.0) }, closed)

    /** How far along the path [height], which rises evenly across its plane, is nothing, to within [linear], in order. */
    fun crossings(height: (Vec2) -> Double, linear: Double): List<Double> {
        val starts = pieces.runningFold(0.0) { before, piece -> before + piece.length }
        return pieces.flatMapIndexed { index, piece -> piece.crossings(height, linear).map { starts[index] + it } }.sorted()
    }

    /** This closed path run from the point [s] along it, round to that point again. */
    fun from(s: Double, linear: Double): SketchPath {
        val starts = pieces.runningFold(0.0) { before, piece -> before + piece.length }
        val index = pieces.indices.last { starts[it] <= s }
        val within = (s - starts[index]).coerceIn(0.0, pieces[index].length)
        val split = pieces[index]
        val ahead = listOf(split.part(within, split.length)) + pieces.drop(index + 1)
        val behind = pieces.take(index) + split.part(0.0, within)
        return SketchPath((ahead + behind).filter { it.length > linear }, closed)
    }

    /** The path for the kernel to sweep along, drawn in [frame]'s xy plane. */
    fun swept(frame: Frame): SweepPath = SweepPath(frame.place(at(0.0).first), pieces.map { it.swept(frame) })

    companion object {
        /**
         * The path [curves] of a sketch make, read from its [points] and [radii] as solved: its curves meeting end to end
         * in one chain, started at the free end the first of them listed has, the other way where [reversed]; null where
         * a curve is not the sketch's, or they do not join in one chain within [linear].
         */
        fun of(
            curves: List<SketchCurve>,
            points: Map<dittocad.model.document.SketchPointId, Vec2>,
            radii: Map<SketchCurveId, Double>,
            reversed: Boolean,
            linear: Double,
        ): SketchPath? {
            if (curves.isEmpty()) return null
            curves.singleOrNull()?.let { only ->
                if (only is SketchCurve.Circle) {
                    val centre = points[only.centre] ?: return null
                    val radius = radii[only.id] ?: only.radius
                    return SketchPath(listOf(Round(centre, radius, 0.0, if (reversed) -FULL else FULL)), closed = true)
                }
            }
            val ends = curves.map { curve -> endsOf(curve, points, radii) ?: return null }
            val chain = chained(ends, linear) ?: return null
            val ordered = if (reversed) chain.reversed().map { it.flipped() } else chain
            val closed = (ordered.first().startPoint - ordered.last().endPoint).length <= linear && ordered.size > 1
            return SketchPath(ordered.map { it.piece }, closed)
        }

        /** The curves, each run one way, run so each starts where the one before ends; null where they do not make one chain. */
        private fun chained(ends: List<Run>, linear: Double): List<Run>? {
            fun meets(a: Vec2, b: Vec2) = (a - b).length <= linear
            val all = ends.flatMap { listOf(it.startPoint, it.endPoint) }
            fun count(point: Vec2) = all.count { meets(it, point) }
            if (all.any { count(it) > 2 }) return null
            // Open, start at the first listed curve's free end; closed, at the first curve's start.
            val first = ends.firstOrNull { count(it.startPoint) == 1 || count(it.endPoint) == 1 } ?: ends.first()
            val start = if (count(first.startPoint) == 1 || count(first.endPoint) != 1) first else first.flipped()
            val chain = mutableListOf(start)
            val left = ends.toMutableList().apply { remove(first) }
            while (left.isNotEmpty()) {
                val at = chain.last().endPoint
                val next = left.firstOrNull { meets(it.startPoint, at) || meets(it.endPoint, at) } ?: return null
                left.remove(next)
                chain += if (meets(next.startPoint, at)) next else next.flipped()
            }
            return chain
        }

        /** [curve] run from its start to its end, as solved; null for a curve whose points are not there. */
        private fun endsOf(
            curve: SketchCurve,
            points: Map<dittocad.model.document.SketchPointId, Vec2>,
            radii: Map<SketchCurveId, Double>,
        ): Run? = when (curve) {
            is SketchCurve.Line -> {
                val start = points[curve.start] ?: return null
                val end = points[curve.end] ?: return null
                Run(start, end, Straight(start, end)) { Straight(end, start) }
            }
            is SketchCurve.Arc -> {
                val centre = points[curve.centre] ?: return null
                val start = points[curve.start] ?: return null
                val end = points[curve.end] ?: return null
                val radius = radii[curve.id] ?: curve.radius
                val from = atan2(start.y - centre.y, start.x - centre.x)
                var sweep = atan2(end.y - centre.y, end.x - centre.x) - from
                if (sweep <= 0.0) sweep += FULL
                Run(start, end, Round(centre, radius, from, sweep)) { Round(centre, radius, from + sweep, -sweep) }
            }
            // A circle meets nothing: it is a path only on its own. A curve a formula draws is not swept along yet.
            else -> null
        }

        private const val FULL = 2 * kotlin.math.PI
        private const val FULL_TURN = FULL
    }

    /** A curve run one way, from [startPoint] to [endPoint], and the same curve run back. */
    private class Run(val startPoint: Vec2, val endPoint: Vec2, val piece: Piece, private val back: () -> Piece) {
        fun flipped(): Run = Run(endPoint, startPoint, back()) { piece }
    }
}

private fun Frame.place(p: Vec2): Vec3 = toWorld(Vec3(p.x, p.y, 0.0))

/**
 * The path a sweep carries [region] along, for the kernel: [path], drawn in [drawn]'s plane, run from where it meets the
 * plane of [profile], which [region] is drawn in. An open path meets it at its start or its end, and is run from there;
 * a closed one is run from where it crosses the plane nearest the region. Null where the path does not meet the plane so.
 */
internal fun sweepPath(path: SketchPath, drawn: Frame, profile: Frame, region: Profile, linear: Double): SweepPath? {
    val height = { p: Vec2 -> (drawn.place(p) - profile.origin) dot profile.z }
    if (!path.closed) {
        return listOf(path, path.reversed()).firstOrNull { abs(height(it.at(0.0).first)) <= linear }?.swept(drawn)
    }
    val near = when (val outer = region.outer) {
        is ProfileLoop.Path -> outer.start
        is ProfileLoop.Round -> outer.centre
    }.let(profile::place)
    val nearest = path.crossings(height, linear).minByOrNull { drawn.place(path.at(it).first).distanceTo(near) } ?: return null
    return path.from(nearest, linear).swept(drawn)
}

/**
 * The path [along]'s lines of [sketch] make through the points [at] puts in model space, free ones at their heights, for
 * a profile on [profile]: end to end from an end on the profile's plane, within [linear]. Null where one is not a line,
 * one it names the sketch lacks, or they do not meet end to end from such an end; only straight lines leave the plane yet.
 */
internal fun freePathOf(
    sketch: SketchDefinition,
    along: PathReference.Curves,
    profile: Frame,
    linear: Double = Tolerance.DEFAULT.linear,
    at: (SketchPointId) -> Vec3?,
): SweepPath? {
    val lines = along.curves.mapNotNull { sketch.curvesById[it] as? SketchCurve.Line }.takeIf { it.size == along.curves.size }
    val onPlane = { id: SketchPointId -> at(id)?.let { abs((it - profile.origin) dot profile.z) <= linear } == true }
    val places = lines?.let { chainOf(it, onPlane) }?.map(at)?.takeIf { places -> places.none { it == null } }?.filterNotNull()
        ?: return null
    return SweepPath(places.first(), places.drop(1).map { PathPiece.LineTo(it) })
}

/**
 * The points [lines] pass through end to end, from an end of theirs, one no other of them shares, that is [onPlane]; null
 * where none is, or they do not meet end to end from there.
 */
private fun chainOf(lines: List<SketchCurve.Line>, onPlane: (SketchPointId) -> Boolean): List<SketchPointId>? {
    val ends = lines.flatMap { listOf(it.start, it.end) }.groupingBy { it }.eachCount().filterValues { it == 1 }.keys
    var from = ends.firstOrNull(onPlane) ?: return null
    val left = lines.toMutableList()
    val chain = arrayListOf(from)
    while (left.isNotEmpty()) {
        val next = left.firstOrNull { it.start == from || it.end == from } ?: return null
        left.remove(next)
        from = if (next.start == from) next.end else next.start
        chain += from
    }
    return chain
}
