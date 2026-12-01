package dittocad.kernel

import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TraceWork
import dittocad.kernel.geometry.intersect
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SAMPLES = 400

/**
 * Where a plane may cross a traced curve is read from the chords that come near the plane alone: a point asked whether it
 * lies in a face scans across it, and a long traced edge had every piece read at every scan (RC buggy's chassis cone).
 */
class ScanAcrossTraceTest {
    private val cone = Cone(Frame.WORLD, 10.0, 0.3)
    private val plane = Plane(Frame(Vec3(10.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(-0.1, 0.0, 1.0) * (1 / sqrt(1.01))))
    private val branch = (
        intersect(plane, cone, Tolerance.DEFAULT, Aabb(Vec3(4.0, -6.0, -6.0), Vec3(16.0, 6.0, 6.0))) as SurfaceIntersection.Curves
        ).curves.first() as IntersectionCurve

    @Test
    fun aScanReadsOnlyThePiecesNearItsPlaneAndEachStretchCrossesItOnce() {
        val normal = Vec3(0.0, 1.0, 0.0)
        val offset = { p: Vec3 -> p.y - 0.5 }
        val (from, to) = branch.knots.first() to branch.knots.last()
        val before = TraceWork.piecesAcross
        val stops = branch.stopsAcross(normal, offset, from, to)
        val read = TraceWork.piecesAcross - before
        val pieces = branch.knots.size - 1
        assertTrue(read * 4 < pieces, "$read of $pieces pieces read")
        (listOf(from) + stops + to).zipWithNext().forEach { (low, high) ->
            val signs = (0..SAMPLES).map { offset(branch.point(low + (high - low) * it / SAMPLES)) > 0.0 }
            val changes = signs.zipWithNext().count { (a, b) -> a != b }
            assertTrue(changes <= 1, "the stretch from $low to $high crosses the plane $changes times")
        }
        val all = (0..SAMPLES).map { offset(branch.point(from + (to - from) * it / SAMPLES)) > 0.0 }
        assertTrue(all.zipWithNext().any { (a, b) -> a != b }, "the plane crosses the branch")
    }
}
