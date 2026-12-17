package dittocad.kernel

import dittocad.kernel.construct.SurfaceMeetings
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.test.Test
import kotlin.test.assertNull

private const val TOP = 9.5
private const val ROUND = 3.0
private const val ALONG = -14.0

/** How far a file's flat face, otherwise along the round's axis, leans off it: below any tolerance, as a file writes it. */
private const val LEAN = 1e-12

/**
 * A flat top lowered with the round it runs smoothly into, both along x, beside a slanted flat face that stays, along
 * x too but for the lean a file writes it with: the line top and round touch along runs level with the slanted face
 * and crosses it only billions of millimetres off, where no corner of a 30 mm block lies.
 */
class TouchingLineLevelCrossingTest {
    @Test
    fun aLineLevelWithTheThirdFaceGivesNoCorner() {
        val block = box(30.0, 30.0, 30.0)
        val facesOf = block.edges.associateWith { edge -> block.faces.filter { edge in it.edges } }
        val top = Plane(Frame(Vec3(0.0, TOP, 0.0), Vec3.Z, Vec3.X))
        val round = Cylinder(Frame(Vec3(0.0, TOP - ROUND, ALONG), Vec3.Y, Vec3.Z), ROUND)
        val across = Vec3(0.0, 0.146, 0.989).normalized()
        val slanted = Plane(Frame(Vec3(0.0, TOP + 0.5, ALONG), Vec3(1.0, -LEAN, 0.0), across))
        val near = Vec3(10.0, TOP, ALONG)
        assertNull(SurfaceMeetings(block, facesOf, Tolerance.DEFAULT) { true }.onTouching(listOf(top, round, slanted), near))
    }
}
