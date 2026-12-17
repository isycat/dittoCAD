package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A groove's round floor cut deeper, as one groove of a knurl, takes the grooves either side of it away whole: the
 * floor's offset bounds all that goes, run out through the solid's ends (refused: "an offset that closes faces up or
 * turns them inside out is not built yet").
 */
class GrooveCutDeeperTest {
    private val radius = 0.5
    private val pitch = 0.8
    private val long = 4.0
    private val high = 5.0

    /** A block with three grooves side by side along y in its top, each overlapping the next. */
    private fun knurled(): Body = listOf(-pitch, 0.0, pitch).fold(box(10.0, long, high, Vec3(-5.0, 0.0, 0.0))) { block, x ->
        val groove = cylinder(radius, long + 2.0, Frame(Vec3(x, -1.0, high), Vec3.Z, Vec3.X), "groove")
        Booleans.subtract(block, groove).orThrow()
    }

    @Test
    fun theGroovesBesideTheFloorGoWithIt() {
        val body = knurled()
        val floor = body.faces.single { face ->
            (face.surface as? Cylinder)?.frame?.origin?.let { kotlin.math.abs(it.x) < 1e-9 } == true
        }
        val deeper = 1.0
        val moved = assertNotNull(Shells.moveFace(body, floor.name, -deeper).orNull(), "the groove is cut deeper")
        val cut = PI * (radius + deeper) * (radius + deeper) / 2.0 * long
        assertNear(10.0 * long * high - cut, checkedProperties(moved).volume, 1e-7, "the block less the wider groove")
        assertTrue(moved.faces.count { it.surface is Cylinder } == 1, "one groove is left, the floor cut deeper")
        assertTrue(moved.faceNamed(floor.name) != null, "the floor keeps its name")
    }
}
