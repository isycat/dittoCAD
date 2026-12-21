package dittocad.kernel.blend

import dittocad.kernel.exact.Predicates
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

internal class RoundChord(
    val edge: Edge,
    val ends: Pair<Vec2, Vec2>,
    private val steps: Int,
    val span: Pair<Double, Double> = edge.start to edge.end,
) {
    // Every point of this arc is within its sagitta of the corresponding chord.
    fun away(centre: Vec2, reach: Double): Boolean {
        val circle = edge.curve as Circle
        val (a, b) = ends
        val delta = b - a
        val along = (((centre - a) dot delta) / (delta dot delta)).coerceIn(0.0, 1.0)
        val sine = sin((edge.end - edge.start) / (4 * steps))
        val sagitta = 2 * circle.radius * sine * sine
        return centre.distanceTo(a + delta * along) > reach + sagitta
    }
}

// Internally tangent arcs have crossing chords. Any actual crossing lies where their two spheres meet.
internal fun arcsApart(a: RoundChord, b: RoundChord, plane: Plane, tolerance: Tolerance): Boolean =
    circlesApart(a, b, plane, tolerance) || curvedChordsApart(a, b, plane, tolerance)

private fun circlesApart(a: RoundChord, b: RoundChord, plane: Plane, tolerance: Tolerance): Boolean {
    val first = a.edge.curve as? Circle
    val second = b.edge.curve as? Circle
    val vertex = if (first != null && second != null) sharedVertex(a.edge, b.edge) else null
    if (first == null || second == null || vertex == null) return false
    val between = second.frame.origin - first.frame.origin
    val d = between.length
    val diff = first.radius - second.radius
    val within = tolerance.linear
    val tangent = d > within && abs(abs(diff) - d) <= within
    return tangent && run {
        val axis = between / d
        val height = (d + (diff / d) * (first.radius + second.radius)) / 2
        val centre = first.frame.origin + axis * height
        val radius = sqrt(maxOf(0.0, (first.radius - height) * (first.radius + height)))
        val point = plane.parameters(centre)
        centre.distanceTo(vertex.position) <= within &&
            (a.away(point, radius + within) || b.away(point, radius + within))
    }
}

private fun sharedVertex(a: Edge, b: Edge) = listOf(a.startVertex, a.endVertex).singleOrNull {
    it === b.startVertex || it === b.endVertex
}

private data class ChordPiece(val u0: Double, val u1: Double, val p0: Vec2, val p1: Vec2)

/**
 * Two curved chords sharing a tangent corner may cross as coarse secants while the true curves separate immediately:
 * subdivide only the crossing sub-spans down to [tolerance] and report apart once every sub-pair stops crossing.
 */
private fun curvedChordsApart(a: RoundChord, b: RoundChord, plane: Plane, tolerance: Tolerance): Boolean {
    val shared = sharedVertex(a.edge, b.edge)?.takeIf { a.edge.curve !is Line || b.edge.curve !is Line } ?: return false
    val tangentA = a.edge.curve.derivative(a.edge.parameterOf(shared.position)).normalized()
    val tangentB = b.edge.curve.derivative(b.edge.parameterOf(shared.position)).normalized()
    if ((tangentA cross tangentB).length > SMOOTH) return false
    val start = ChordPiece(a.span.first, a.span.second, a.ends.first, a.ends.second) to
        ChordPiece(b.span.first, b.span.second, b.ends.first, b.ends.second)
    return refineApart(a.edge, b.edge, plane, tolerance.linear, listOf(start))
}

private fun refineApart(edgeA: Edge, edgeB: Edge, plane: Plane, limit: Double, initial: List<Pair<ChordPiece, ChordPiece>>): Boolean {
    var active = initial
    while (active.isNotEmpty()) {
        val refinable = active.any { (x, y) ->
            (edgeA.curve !is Line && x.p0.distanceTo(x.p1) > limit) ||
                (edgeB.curve !is Line && y.p0.distanceTo(y.p1) > limit)
        }
        if (!refinable) return false
        active = active.flatMap { (x, y) ->
            val xs = splitPiece(edgeA, x, plane, limit)
            val ys = splitPiece(edgeB, y, plane, limit)
            xs.flatMap { sx -> ys.mapNotNull { sy -> (sx to sy).takeIf { piecesCross(sx, sy) } } }
        }
    }
    return true
}

private fun splitPiece(edge: Edge, piece: ChordPiece, plane: Plane, limit: Double): List<ChordPiece> {
    val mid = (piece.u0 + piece.u1) * 0.5
    val split = edge.curve !is Line && piece.p0.distanceTo(piece.p1) > limit && mid != piece.u0 && mid != piece.u1
    return if (!split) {
        listOf(piece)
    } else {
        val pm = plane.parameters(edge.curve.point(mid))
        listOf(ChordPiece(piece.u0, mid, piece.p0, pm), ChordPiece(mid, piece.u1, pm, piece.p1))
    }
}

private fun piecesCross(a: ChordPiece, b: ChordPiece): Boolean =
    Predicates.orient2d(a.p0, a.p1, b.p0) * Predicates.orient2d(a.p0, a.p1, b.p1) < 0 &&
        Predicates.orient2d(b.p0, b.p1, a.p0) * Predicates.orient2d(b.p0, b.p1, a.p1) < 0
