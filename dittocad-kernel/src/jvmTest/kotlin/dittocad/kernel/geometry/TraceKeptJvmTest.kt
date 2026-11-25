package dittocad.kernel.geometry

import dittocad.kernel.Alone
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What a traced branch makes for each of its pieces: its knots' numbers, shared with the pieces beside it, and no points
 * or lists of its own. A branch where threads touch has millions of pieces, and the cubic's control points and their differences
 * each piece kept held more than half of the RC buggy's 6.9 GB heap (2026-11-19). Counted in bytes made, never timed.
 */
@Alone
class TraceKeptJvmTest {
    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    // Points round a circle, their tangents and curvatures: what a trace is made of.
    private fun circleOf(count: Int): Triple<List<Vec3>, List<Vec3>, List<Double>> {
        val angles = (0 until count).map { 2 * PI * it / count }
        return Triple(
            angles.map { Vec3(RADIUS * cos(it), RADIUS * sin(it), 0.0) },
            angles.map { Vec3(-sin(it), cos(it), 0.0) },
            List(count) { 1.0 / RADIUS },
        )
    }

    private fun circle(count: Int): Trace {
        val (points, tangents, curvatures) = circleOf(count)
        return Trace(points, tangents, true, curvatures)
    }

    @Test
    fun aPieceKeepsItsKnotsAndNoPointsOfItsOwn() {
        circle(PIECES)
        val (points, tangents, curvatures) = circleOf(PIECES)
        val me = Thread.currentThread().threadId()
        val before = threads.getThreadAllocatedBytes(me)
        val trace = Trace(points, tangents, true, curvatures)
        val perPiece = (threads.getThreadAllocatedBytes(me) - before) / PIECES
        assertTrue(perPiece <= MOST_PER_PIECE, "$perPiece bytes made for each piece of a trace")
        val joined = trace.pieces.zipWithNext().all { (a, b) -> a.end.point == b.start.point && a.end.tangent == b.start.tangent }
        assertTrue(joined, "a knot shared by the pieces either side of it")
    }

    @Test
    fun aPieceAnswersAsItsCubicDoes() {
        val piece = circle(PIECES).pieces[1]
        val (from, length) = piece.from to piece.length
        // The cubic through its knots, its tangents a third of the chord long: the guide it was.
        val p0 = piece.start.point
        val p1 = piece.start.point + piece.start.tangent * (length / 3.0)
        val p2 = piece.end.point - piece.end.tangent * (length / 3.0)
        val p3 = piece.end.point
        val s = 0.3
        val bernstein = p0 * ((1 - s) * (1 - s) * (1 - s)) + p1 * (3 * (1 - s) * (1 - s) * s) +
            p2 * (3 * (1 - s) * s * s) + p3 * (s * s * s)
        assertEquals(0.0, piece.position(from + s * length).distanceTo(bernstein), 1e-12)
        val rate = ((p1 - p0) * ((1 - s) * (1 - s)) + (p2 - p1) * (2 * (1 - s) * s) + (p3 - p2) * (s * s)) * (3.0 / length)
        assertEquals(0.0, piece.velocity(from + s * length).distanceTo(rate), 1e-12)
        val turn = ((p2 - p1 * 2.0 + p0) * (1 - s) + (p3 - p2 * 2.0 + p1) * s) * (6.0 / (length * length))
        assertEquals(0.0, piece.acceleration(from + s * length).distanceTo(turn), 1e-9)
    }

    private companion object {
        const val PIECES = 20_000
        const val RADIUS = 5.0

        // Its knot's numbers and its share of the lengths, and the chord measured: 182 counted when each piece and knot was
        // an object, 720 when each kept its cubic.
        const val MOST_PER_PIECE = 250L
    }
}
