package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.threadRidge
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * What a traced curve holds for each piece of its trace, counted in bytes: a branch where threads touch has millions of
 * pieces, and the RC buggy's 15.4 million, each a piece, a knot, two vectors and two boxed lengths in lists, and once
 * its points were asked a map entry, a lazy and its parameters, held 3.6 GB of its 4 GB live heap (2026-11-24).
 */
class TraceRetainedJvmTest {
    @Test
    fun aTraceHoldsItsKnotsAsNumbers() {
        val angles = (0 until PIECES).map { 2 * PI * it / PIECES }
        val trace = Trace(
            angles.map { Vec3(RADIUS * cos(it), RADIUS * sin(it), 0.0) },
            angles.map { Vec3(-sin(it), cos(it), 0.0) },
            true,
            List(PIECES) { 1.0 / RADIUS },
        )
        trace.nearest(Vec3(RADIUS, 1.0, 0.0))
        val each = retainedBytes(trace) / PIECES
        println("a trace holds $each bytes a piece")
        assertTrue(each <= TRACE_BYTES, "a trace holds $each bytes a piece, over $TRACE_BYTES")
    }

    @Test
    fun aCurveAskedAllAlongHoldsLittleMoreThanItsTrace() {
        val flank = threadRidge().faces.first { it.name.toString().contains("under") }
        val region = flank.bounds.let { Aabb(it.min - Vec3(1.0, 1.0, 1.0), it.max + Vec3(1.0, 1.0, 1.0)) }
        val bore = Cylinder(Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), BORE)
        val curve = assertIs<SurfaceIntersection.Curves>(intersect(bore, flank.surface, Tolerance.DEFAULT, region)).curves
            .map { assertIs<IntersectionCurve>(it) }.maxBy { it.trace.pieces.size }
        val pieces = curve.trace.pieces.size
        val end = curve.trace.lengths.last()
        (0..pieces * 2).forEach { curve.point(end * it / (pieces * 2)) }
        curve.parameter(curve.point(end / 3))
        val each = retainedBytes(curve, apart = listOf(curve.first, curve.second)) / pieces
        println("a curve asked all along holds $each bytes a piece, $pieces pieces")
        assertTrue(each <= CURVE_BYTES, "a curve asked all along holds $each bytes a piece, over $CURVE_BYTES")
    }

    private companion object {
        const val PIECES = 20_000
        const val RADIUS = 5.0
        const val BORE = 3.4

        // A trace's numbers and the tree of its chords' boxes: 178 counted, where it was 334 with a piece, a knot, two
        // vectors and two boxed lengths each.
        const val TRACE_BYTES = 200L

        // Its trace, and each knot's point and each piece's start found: 218 counted, 435 with a map entry and a lazy each.
        const val CURVE_BYTES = 250L
    }
}
