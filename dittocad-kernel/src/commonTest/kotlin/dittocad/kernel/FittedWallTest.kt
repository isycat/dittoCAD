package dittocad.kernel

import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.sameSurface
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FittedWallTest {
    private val file = Tolerance(linear = 0.001)
    private val rim = cylinder(7.003, 5.0).faces.single { it.surface is Cylinder }
    private val wall = Cylinder(Frame.WORLD, 7.0)
    private val loose = Face(wall, rim.forward, rim.loops, rim.name)

    private fun sameWall(face: Face, other: Face) = sameSurface(face, other, file, file.linear)

    @Test
    fun theCylindersAgreeEvenWhenTheirTrimsStray() {
        val other = cylinder(7.0, 4.0, Frame(Vec3.Z, Vec3.Y, -Vec3.X)).faces.single { it.surface is Cylinder }
        assertTrue(sameWall(loose, other))
        assertTrue(sameWall(other, loose))
        assertFalse(sameWall(loose, rim))
        val shifted = Cylinder(Frame(Vec3.X * 0.003, Vec3.X, Vec3.Y), 7.0)
        assertFalse(sameWall(loose, Face(shifted, rim.forward, rim.loops, rim.name)))
    }

    @Test
    fun onlyPairsAtTheSharedWallAreTested() {
        fun pairs(count: Int): Long {
            val remote = List(count) { i -> box(1.0, 1.0, 1.0, Vec3.X * (10.0 + 2.0 * i), "other$i") }
            val first = Body(cylinder(7.0, 5.0).faces + remote.flatMap { it.faces })
            val second = cylinder(7.0, 4.0, Frame(Vec3.Z * 2.0, Vec3.Y, -Vec3.X), "second")
            val before = BooleanWork.pairs
            val hit = Booleans.intersect(first, second).orThrow()
            assertEquals(emptyList(), BodyCheck.findings(hit))
            assertEquals(PI * 7.0 * 7.0 * 3.0, MassProperties.of(hit).volume, file.linear)
            return BooleanWork.pairs - before
        }
        val small = pairs(10)
        assertTrue(small > 0)
        assertEquals(small, pairs(1000))
    }
}
