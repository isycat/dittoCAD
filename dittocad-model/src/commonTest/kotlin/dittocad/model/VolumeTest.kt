package dittocad.model

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.MovedCopies
import dittocad.kernel.topology.transformed
import dittocad.model.evaluation.LaidOut
import dittocad.model.evaluation.RawPlacing
import dittocad.model.evaluation.Volume
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A volume is a solid where it stands and the motion that carries it into its part: its box, its solid read and the
 * motion it is read through are answered without laying it out, and laying it out is made once and counted.
 */
@OptIn(RawPlacing::class)
class VolumeTest {
    private val block = Solids.box(Vec3(10.0, 8.0, 6.0), "b", Frame.WORLD).orThrow()
    private val motion = Transform.translation(Vec3(30.0, -5.0, 2.0)) after Transform.rotation(Vec3.Z, 0.5, Vec3.ZERO)

    @Test
    fun aMovedVolumeIsBoxedAndReadWithoutBeingLaidOut() {
        val laidOutBox = block.transformed(motion).bounds
        val (bodies, calls) = MovedCopies.bodies to LaidOut.count
        val volume = Volume.of(block, motion)
        val box = volume.bounds
        assertTrue(box.contains(laidOutBox.min) && box.contains(laidOutBox.max), "its box holds the solid laid out: $box, $laidOutBox")
        assertSame(block, volume.solidRead(), "read through its solid")
        assertEquals(motion, volume.movedBy(), "carried by its motion")
        assertEquals(bodies, MovedCopies.bodies, "no body laid out to box or read it")
        assertEquals(calls, LaidOut.count, "never asked to be laid out")
    }

    @Test
    fun aMovedVolumeIsLaidOutOnceAndEachAskCounted() {
        val volume = Volume.of(block, motion)
        val (bodies, calls) = MovedCopies.bodies to LaidOut.count
        val first = volume.laidOut()
        val second = volume.laidOut()
        assertSame(first, second, "laid out once")
        assertEquals(bodies + 1, MovedCopies.bodies, "one body laid out")
        assertEquals(calls + 2, LaidOut.count, "each ask counted")
        assertEquals(block.faces.map { it.name }, first.faces.map { it.name }, "the same faces, by name")
    }

    @Test
    fun aVolumeStandingInItsPartIsItsSolid() {
        val calls = LaidOut.count
        listOf(Volume.of(block), Volume.of(block, null), Volume.of(block, Transform.IDENTITY)).forEach { volume ->
            assertNull(volume.own, "it stands in its part")
            assertSame(block, volume.laidOut(), "its solid is where it is")
            assertEquals(block.bounds, volume.bounds, "its solid's box")
        }
        assertEquals(calls, LaidOut.count, "nothing laid out")
        assertEquals(Volume.of(block), Volume.of(block, Transform.IDENTITY), "the same volume")
    }
}
