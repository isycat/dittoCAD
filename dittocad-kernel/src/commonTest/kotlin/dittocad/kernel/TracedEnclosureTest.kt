package dittocad.kernel

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Vertex
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SAMPLES = 400
private const val PIECE_SAMPLES = 16

/**
 * A traced curve's box from its knots, grown by how far it may lie off its chords, holds every point of a span of it and
 * the box of its extremes, and lies little wider: it stands for that box where a move asks whether two edges come near,
 * which searched along every moved edge for its extremes at every trial (the motor's flat faces' ranges).
 */
class TracedEnclosureTest {
    private val cone = Cone(Frame.WORLD, 10.0, 0.3)
    private val plane = Plane(Frame(Vec3(10.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(-0.1, 0.0, 1.0) * (1 / sqrt(1.01))))
    private val branch = (
        intersect(
            plane,
            cone,
            Tolerance.DEFAULT,
            Aabb(Vec3(4.0, -6.0, -6.0), Vec3(16.0, 6.0, 6.0)),
        ) as SurfaceIntersection.Curves
        )
        .curves.first() as IntersectionCurve

    @Test
    fun aSpansKnotsGrownHoldItAndItsExtremes() {
        val (from, to) = branch.knots.last() * 0.13 to branch.knots.last() * 0.71
        val box = assertNotNull(branch.enclosure(from, to))
        (0..SAMPLES).map { branch.point(from + (to - from) * it / SAMPLES) }.forEach { p ->
            assertTrue(box.contains(p), "$p lies outside $box")
        }
        val exact = Edge(branch, from, to, Vertex(branch.point(from)), Vertex(branch.point(to))).bounds
        val piece = branch.knots.zipWithNext { a, b -> b - a }.max()
        assertTrue(box.contains(exact.min) && box.contains(exact.max), "$exact is not within $box")
        assertTrue(
            exact.grown(piece + branch.errorBound).let {
                it.contains(box.min) && it.contains(box.max)
            },
            "$box is more than a piece wider than $exact",
        )
    }

    @Test
    fun eachPieceOfASpanHoldsItsStretch() {
        val (from, to) = branch.knots.last() * 0.13 to branch.knots.last() * 0.71
        val pieces = assertNotNull(branch.pieceBoxes(from, to))
        assertTrue(pieces.first().first.start == from && pieces.last().first.endInclusive == to, "$pieces")
        pieces.zipWithNext().forEach { (one, next) -> assertTrue(one.first.endInclusive == next.first.start, "$one then $next") }
        pieces.forEach { (span, box) ->
            (0..PIECE_SAMPLES).map { branch.point(span.start + (span.endInclusive - span.start) * it / PIECE_SAMPLES) }.forEach { p ->
                assertTrue(box.contains(p), "$p of $span lies outside $box")
            }
        }
    }

    @Test
    fun aSpanPastTheTracesEndsHasNone() {
        assertNull(branch.pieceBoxes(-1.0, branch.knots.last() / 2))
        assertNull(branch.enclosure(-1.0, branch.knots.last() / 2))
        assertNull(branch.enclosure(0.0, branch.knots.last() + 1.0))
    }
}
