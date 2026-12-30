package dittocad.kernel

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.OffsetClearance
import dittocad.kernel.geometry.Piecing
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.spans
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Alone
class OffsetClearanceAllocationJvmTest {
    private fun gentlePatch(): BSplineSurface {
        val knots = listOf(0.0, 0.0, 0.0, 1.0, 1.0, 1.0)
        val net = List(3) { i ->
            List(3) { j ->
                val x = i * 1.0
                val y = j * 1.0
                Vec3(x, y, 0.02 * (x - 1.0) * (x - 1.0) + 0.02 * (y - 1.0) * (y - 1.0))
            }
        }
        return BSplineSurface(2, 2, knots, knots, net)
    }

    @Test
    fun convexSurfaceClearanceMatchesGeometryAndAllocatesZeroBytes() {
        val surface = gentlePatch()
        val piece = Piecing(surface.edgeFit, 1.0 / surface.hull.size.length).root(surface.spans.first())
        // Pre-warm lazy piece.box and piece.curvatures.
        piece.box
        piece.curvatures

        val outsidePlane = OffsetClearance(Plane(Frame(Vec3(0.0, 0.0, -5.0), Vec3.X, Vec3.Y)), 0.5, 1e-3)
        val insidePlane = OffsetClearance(Plane(Frame(Vec3(0.0, 0.0, 5.0), Vec3.X, Vec3.Y)), 0.5, 1e-3)
        val cuttingPlane = OffsetClearance(Plane(Frame(Vec3(0.0, 0.0, 0.5), Vec3.X, Vec3.Y)), 0.5, 1e-3)

        val outsideCyl = OffsetClearance(Cylinder(Frame(Vec3(10.0, 0.0, 0.0), Vec3.X, Vec3.Y), 2.0), 0.5, 1e-3)
        val insideCyl = OffsetClearance(Cylinder(Frame(Vec3(1.0, 1.0, 0.0), Vec3.X, Vec3.Y), 10.0), 0.5, 1e-3)
        val cuttingCyl = OffsetClearance(Cylinder(Frame(Vec3(1.0, 1.0, 0.0), Vec3.X, Vec3.Y), 1.0), 0.5, 1e-3)

        val outsideSphere = OffsetClearance(Sphere(Frame(Vec3(10.0, 0.0, 0.0), Vec3.X, Vec3.Y), 2.0), 0.5, 1e-3)
        val insideSphere = OffsetClearance(Sphere(Frame(Vec3(1.0, 1.0, 0.0), Vec3.X, Vec3.Y), 10.0), 0.5, 1e-3)
        val cuttingSphere = OffsetClearance(Sphere(Frame(Vec3(1.0, 1.0, 0.0), Vec3.X, Vec3.Y), 1.0), 0.5, 1e-3)

        assertTrue(outsidePlane.clear(piece))
        assertTrue(insidePlane.clear(piece))
        assertFalse(cuttingPlane.clear(piece))
        assertTrue(outsideCyl.clear(piece))
        assertTrue(insideCyl.clear(piece))
        assertFalse(cuttingCyl.clear(piece))
        assertTrue(outsideSphere.clear(piece))
        assertTrue(insideSphere.clear(piece))
        assertFalse(cuttingSphere.clear(piece))

        val checks = listOf(
            outsidePlane,
            insidePlane,
            cuttingPlane,
            outsideCyl,
            insideCyl,
            cuttingCyl,
            outsideSphere,
            insideSphere,
            cuttingSphere,
        )
        var sink = 0
        fun batch(): Int {
            var count = 0
            repeat(CALLS) {
                for (i in checks.indices) {
                    if (checks[i].clear(piece)) count++
                }
            }
            return count
        }

        repeat(WARMUP) { sink += batch() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(id)
        sink += batch()
        val after = bean.getThreadAllocatedBytes(id)
        val perCall = (after - before) / (CALLS * checks.size.toLong())
        assertTrue(sink > 0)
        assertTrue(perCall == 0L, "Expected 0 B/call in OffsetClearance.clear, measured $perCall B/call")
    }

    private companion object {
        const val WARMUP = 20
        const val CALLS = 1_000
    }
}
