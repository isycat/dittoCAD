package dittocad.kernel

import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.FaceSide
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.geometry.touchingOnlyAt
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertTrue

/** Allocation ceiling for zero-allocation quadratic bounds in [touchingOnlyAt]. */
@Alone
class GeometryHotPathsAllocJvmTest {
    private val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    @Test
    fun tubesTouchingBoxSearchLeavesFewBytesPerBox() {
        val cylA = Cylinder(Frame(Vec3(0.0, 0.0, 0.0), Vec3.X, Vec3.Y), 1.0)
        val cylB = Cylinder(Frame(Vec3(2.0, 0.0, 0.0), Vec3.Z, Vec3.X), 1.0)
        val sideA = FaceSide(cylA, Vec2(0.0, -2.0), Vec2(2 * PI, 2.0), Aabb(Vec3(-1.0, -1.0, -2.0), Vec3(1.0, 1.0, 2.0)), emptyList()) {
            true
        }
        val sideB = FaceSide(cylB, Vec2(0.0, -2.0), Vec2(2 * PI, 2.0), Aabb(Vec3(1.0, -2.0, -1.0), Vec3(3.0, 2.0, 1.0)), emptyList()) {
            true
        }
        val touches = listOf(Vec3(1.0, 0.0, 0.0))
        repeat(WARMUP) { touchingOnlyAt(sideA, sideB, touches, 1e-2) }
        val boxesBefore = TracingWork.touchBoxes
        val bytesBefore = threads.currentThreadAllocatedBytes
        repeat(TOUCH_RUNS) { assertTrue(touchingOnlyAt(sideA, sideB, touches, 1e-2)) }
        val boxes = (TracingWork.touchBoxes - boxesBefore).coerceAtLeast(1L)
        val perBox = (threads.currentThreadAllocatedBytes - bytesBefore) / boxes
        assertTrue(perBox <= TOUCH_BYTES_PER_BOX, "touchingOnlyAt left $perBox bytes/box (limit $TOUCH_BYTES_PER_BOX)")
    }

    private companion object {
        const val WARMUP = 15
        const val TOUCH_RUNS = 20
        const val TOUCH_BYTES_PER_BOX = 512L
    }
}
