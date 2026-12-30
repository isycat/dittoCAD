package dittocad.kernel

import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.isRigid
import dittocad.kernel.topology.transformed
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Alone
class TransformsAllocationJvmTest {
    @Test
    fun isRigidMatchesTransformKindsAndAllocatesZeroBytes() {
        val rigid = Transform.translation(Vec3(3.0, -4.0, 5.0)) after Transform.rotation(Vec3.Z, PI / 3.0)
        val scaled = Transform(Vec3(2.0, 0.0, 0.0), Vec3(0.0, 2.0, 0.0), Vec3(0.0, 0.0, 2.0), Vec3.ZERO)
        val reflected = Transform(Vec3(-1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0), Vec3.ZERO)
        val sheared = Transform(Vec3(1.0, 0.2, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0), Vec3.ZERO)

        assertTrue(rigid.isRigid)
        assertFalse(scaled.isRigid)
        assertFalse(reflected.isRigid)
        assertFalse(sheared.isRigid)

        val box = Solids.box(Vec3(2.0, 3.0, 4.0), "b", Frame.WORLD, Tolerance.DEFAULT).orFail()
        val movedRigid = box.transformed(rigid)
        val movedScaled = box.transformed(scaled)
        val movedReflected = box.transformed(reflected)
        assertNotNull(movedRigid.motion)
        assertNull(movedScaled.motion)
        assertNull(movedReflected.motion)
        assertEquals(box.faces.size, movedRigid.faces.size)
        assertTrue(abs(MassProperties.of(movedRigid).volume - 24.0) < 1e-6)
        assertTrue(abs(MassProperties.of(movedReflected).volume - 24.0) < 1e-6)

        val transforms = arrayOf(rigid, scaled, reflected, sheared)
        var sink = 0
        fun batch(): Int {
            var count = 0
            repeat(CALLS) {
                for (i in transforms.indices) {
                    if (transforms[i].isRigid) count++
                }
            }
            return count
        }

        repeat(WARMUP) { sink += batch() }
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(id)
        sink += batch()
        val perCall = (bean.getThreadAllocatedBytes(id) - before) / (CALLS * transforms.size.toLong())
        assertTrue(sink > 0)
        assertTrue(perCall == 0L, "Expected 0 B/call in Transform.isRigid, measured $perCall B/call")
    }

    private companion object {
        const val WARMUP = 20
        const val CALLS = 5_000
    }
}
