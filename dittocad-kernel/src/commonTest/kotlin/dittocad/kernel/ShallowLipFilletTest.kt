package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A hole that only just breaks through a face meets it at a shallow lip, its wall 25° off the face: a ball rolled along
 * that lip touches the face and the wall more than a millimetre from where they meet, far further than the faces'
 * tangent planes at the lip place it. Voron's MiniSB cowling rounds such a lip by 0.4 mm, and its round could not be
 * made again at any size: "the fillet's ball does not fit".
 */
class ShallowLipFilletTest {
    @Test
    fun aShallowLipIsRoundedWhereTheBallTouchesBothFaces() {
        // A hole of radius 3.1 along x, its axis 2.8 above the block's floor: it breaks through 0.3 deep.
        val hole = cylinder(HOLE, 50.0, Frame(Vec3(-25.0, 0.0, DEPTH), Vec3.Y, Vec3.Z))
        val holed = Booleans.subtract(box(40.0, 30.0, 10.0, at = Vec3(-20.0, -15.0, 0.0)), hole).orThrow()
        val lip = holed.edges.single { it.curve is Line && abs(it.midpoint.z) < 1e-9 && abs(it.midpoint.y - LIP) < 1e-9 }
        val rounded = Blends.fillet(holed, listOf(lip), SIZE, "lip").orThrow()
        checkedProperties(rounded)
        val round = rounded.faces.single { it.name.value.startsWith("lip") }.surface as Cylinder
        assertEquals(SIZE, round.radius, 1e-9)
        // The ball's centre is the radius above the floor and the radius out from the hole's wall.
        val out = sqrt((HOLE + SIZE) * (HOLE + SIZE) - (DEPTH - SIZE) * (DEPTH - SIZE))
        val axis = round.frame.origin
        assertTrue(abs(axis.y - out) < 1e-9 && abs(axis.z - SIZE) < 1e-9, "the round's axis passes through $axis")
    }

    private companion object {
        const val HOLE = 3.1
        const val DEPTH = 2.8
        const val SIZE = 0.4
        val LIP = sqrt(HOLE * HOLE - DEPTH * DEPTH)
    }
}
