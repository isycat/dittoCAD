package dittocad.kernel

import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class FrameAxisKeptTest {
    private val turned = Frame.fromZ(Vec3(1.0, 2.0, 3.0), Vec3(0.3, -0.4, 0.86), Vec3(1.0, 0.2, 0.0))
        .transformed(Transform.rotation(Vec3(0.2, 1.0, 0.5), 0.7, Vec3(4.0, 0.0, -1.0)))

    @Test
    fun aFramesThirdAxisIsWorkedOutOnceAndReadAgainAsItIs() {
        assertSame(turned.z, turned.z)
    }

    @Test
    fun aTurnedFramesThirdAxisIsItsFirstTwoCrossedToTheLastBit() {
        val crossed = turned.x cross turned.y
        listOf(turned.z.x to crossed.x, turned.z.y to crossed.y, turned.z.z to crossed.z).forEach { (kept, made) ->
            assertEquals(made.toRawBits(), kept.toRawBits())
        }
    }
}
