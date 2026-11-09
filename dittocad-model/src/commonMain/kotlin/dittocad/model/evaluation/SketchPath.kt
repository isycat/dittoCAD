package dittocad.model.evaluation

import dittocad.kernel.math.Vec2
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchCurveId
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A chain of a sketch's lines and arcs joined end to end, or one circle, measured along its length: where the point a
 * distance along it lies, and which way the path runs there. [closed] where its end meets its start.
 */
internal class SketchPath private constructor(private val pieces: List<Piece>, val closed: Boolean) {
    /** One curve of the path, run from its start to its end. */
    private sealed interface Piece {
        val length: Double

        /** The point [s] along the piece from its start, and the unit tangent there, the way the path runs. */
        fun at(s: Double): Pair<Vec2, Vec2>
    }

    private class Straight(val start: Vec2, val end: Vec2) : Piece {
        override val length = (end - start).length

        override fun at(s: Double): Pair<Vec2, Vec2> {
            val along = (end - start) * (1.0 / length)
            return start + along * s to along
        }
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

    companion object {
        /**
         * The path [curves] of a sketch make, read from its [points] and [radii] as solved: its curves joined end to end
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

        /** The curves, each run one way, joined so each starts where the one before ends; null where they do not make one chain. */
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
            // A circle joins nothing: it is a path only on its own.
            is SketchCurve.Circle -> null
        }

        private const val FULL = 2 * kotlin.math.PI
    }

    /** A curve run one way, from [startPoint] to [endPoint], and the same curve run back. */
    private class Run(val startPoint: Vec2, val endPoint: Vec2, val piece: Piece, private val back: () -> Piece) {
        fun flipped(): Run = Run(endPoint, startPoint, back()) { piece }
    }
}
