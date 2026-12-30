package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.sign

/**
 * Two blends of one kind and size meeting at [vertex], a split in an edge where only the edge's own two faces meet, as a
 * file splits a round rim in halves: no corner, so each blend runs on into the other there as it would along the edge
 * whole. Both end on one cut across the blend through the split: for a fillet the circle the ball touches both faces
 * along there, its centre where the ball touching the first face in the edge's normal plane lies; for a chamfer the line
 * straight across in that plane. Exact for every kind of blend, as each kind's cross cut is the one either side sees.
 */
internal class SplitThrough(
    private val vertex: Vertex,
    private val a: Ending,
    private val b: Ending,
    private val tolerance: Tolerance,
    /** The resolution the body was made at: a file's faces meet each other only as nearly as it fits. */
    fit: Tolerance = tolerance,
) {
    private val at = vertex.position
    private val near = maxOf(a.size * SMOOTH, fit.linear, tolerance.linear)
    private val across = a.edge.curve.derivative(a.edge.parameterOf(at)).normalized()

    /** The joint, or null where the blends are not alike or do not meet each other on one cut through the split. */
    fun joint(seam: Pair<Edge, Face>? = null): Joint? {
        val alike = a.flat == b.flat && abs(a.size - b.size) <= tolerance.linear &&
            setOf(a.first, a.second) == setOf(b.first, b.second)
        if (!alike) return null
        val cut = if (a.flat) {
            crossing(a.contactOn(a.first))?.let(::straightAcross)
        } else {
            pipeAcross() ?: crossing(a.contactOn(a.first))?.let(::roundAcross)
        }
        return cut?.takeIf { (_, ends) ->
            ends.all { (face, end) -> listOf(a, b).all { reaches(it.contactOn(face), end.position) } } &&
                (seam == null || reaches(seam.first.curve, ends.getValue(seam.second).position))
        }?.let { (edge, ends) ->
            val loose = ends.mapValues { (face, end) ->
                val seamGap = if (seam != null && face === seam.second) missed(seam.first.curve, end) else 0.0
                maxOf(missed(a.contactOn(face), end), missed(b.contactOn(face), end), seamGap)
            }.values.zip(ends.values).associate { (gap, end) -> end to gap }.filterValues { it > tolerance.linear }
            Joint(
                ends = seam?.let { (seamEdge, seamFace) -> mapOf(seamEdge to ends.getValue(seamFace)) }.orEmpty(),
                contacts = ends.flatMap { (face, end) -> listOf((a.edge to face) to end, (b.edge to face) to end) }.toMap(),
                blendEnds = mapOf(a.edge to listOf(edge), b.edge to listOf(edge)),
                loose = loose,
                looseEdges = loose.values.maxOrNull()?.let { mapOf(edge to it) }.orEmpty(),
            )
        }
    }

    private fun pipeAcross(): Pair<Edge, Map<Face, Vertex>>? {
        val pipe = a.surface as? Pipe ?: return null
        val t = pipe.spine.parameter(at)
        val centre = pipe.spine.point(t)
        val onFirst = a.contactOn(a.first).point(t)
        val onSecond = a.contactOn(a.second).point(t)
        if (abs(onFirst.distanceTo(centre) - a.size) > near || abs(onSecond.distanceTo(centre) - a.size) > near) return null
        val square = (onFirst - centre) cross (onSecond - centre)
        if (square.length <= tolerance.linear * a.size) return null
        val ends = mapOf(a.first to Vertex(onFirst), a.second to Vertex(onSecond))
        val circle = Circle(Frame.fromZ(centre, square, onFirst - centre), a.size)
        return along(circle, ends.getValue(a.first), ends.getValue(a.second), at) to ends
    }

    private fun missed(curve: Curve, end: Vertex) = curve.point(curve.parameter(end.position)).distanceTo(end.position)

    /** A chamfer's line across the edge's normal plane from its cut in the first face to its cut in the second. */
    private fun straightAcross(onFirst: Vec3): Pair<Edge, Map<Face, Vertex>>? {
        val onSecond = crossing(a.contactOn(a.second)) ?: return null
        val middle = (onFirst + onSecond) / 2.0
        if (listOf(a.surface, b.surface).any { abs(it.signedDistance(middle)) > near }) return null
        val ends = mapOf(a.first to Vertex(onFirst), a.second to Vertex(onSecond))
        return segment(ends.getValue(a.first), ends.getValue(a.second)) to ends
    }

    /**
     * A fillet's circle across: the ball touching the first face at [onFirst], on the side of it the second face lies,
     * touches the second face at its foot there, a radius away where the ball fits both; the circle through both lies square to the ball's path.
     */
    private fun roundAcross(onFirst: Vec3): Pair<Edge, Map<Face, Vertex>>? {
        val onSecondNear = crossing(a.contactOn(a.second)) ?: return null
        val normal = a.first.normalAt(onFirst)
        val side = sign((onSecondNear - at) dot a.first.normalAt(at))
        val centre = onFirst + normal * (side * a.size)
        val surface = a.second.surface
        val onSecond = surface.point(surface.parameters(centre))
        if (abs(onSecond.distanceTo(centre) - a.size) > near) return null
        val square = (onFirst - centre) cross (onSecond - centre)
        if (square.length <= tolerance.linear * a.size) return null
        val ends = mapOf(a.first to Vertex(onFirst), a.second to Vertex(onSecond))
        val circle = Circle(Frame.fromZ(centre, square, onFirst - centre), a.size)
        return along(circle, ends.getValue(a.first), ends.getValue(a.second), at) to ends
    }

    /** Where [curve] crosses the edge's normal plane at the split, found from the curve's point nearest it. */
    private fun crossing(curve: Curve): Vec3? {
        var t = curve.parameter(at)
        repeat(CROSSING_STEPS) {
            val slope = curve.derivative(t) dot across
            if (abs(slope) <= Double.MIN_VALUE) return null
            val p = curve.point(t)
            val next = t - ((p - at) dot across) / slope
            if (next == t) return p.takeIf { abs((p - at) dot across) <= tolerance.linear }
            t = next
        }
        return curve.point(t).takeIf { abs((it - at) dot across) <= tolerance.linear }
    }

    private fun reaches(curve: Curve, p: Vec3) = curve.point(curve.parameter(p)).distanceTo(p) <= near

    private companion object {
        const val CROSSING_STEPS = 16
    }
}
