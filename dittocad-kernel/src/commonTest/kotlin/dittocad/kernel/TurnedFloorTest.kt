package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.BooleanWork
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TurnedFloorTest {
    private val floor = FaceName("tray.base.bottom")
    private val hinge = Line(Vec3(0.0, 28.0, 2.0), -Vec3.X)

    private fun tray(): Body {
        val stock = Solids.box(Vec3(90.0, 30.0, 20.0), "base").orThrow()
        val top = FaceName("base.top")
        val drop = 4.000012921
        val shifted = Shells.shiftFace(stock, top, -Vec3.Z * drop).orThrow()
        val axis = Line(Vec3(0.0, 0.0, 20.0 - drop), Vec3.X)
        val sloped = Shells.turnFace(shifted, top, axis, -PI / 12).orThrow()
        val back = checkNotNull(sloped.faceCalled(FaceName("base.side2")))
        val uprights = back.edges.filter { (it.startVertex.position.z == 0.0) != (it.endVertex.position.z == 0.0) }
        val rounded = Blends.fillet(sloped, uprights, 12.0, "round").orThrow()
        return Shells.shell(rounded, 2.0, setOf(top), "tray").orThrow()
    }

    @Test
    fun aFloorBreakingThroughTheBottomKeepsItsWalls() {
        val before = tray()
        val angle = PI / 36
        val made = Shells.turnFace(before, floor, hinge, -angle).orThrow()
        val slope = tan(angle)
        // The 86 by 26 floor loses at most 2 mm in depth, less the moment of both missing corners of radius 10.
        val removed = 86 * (52 - 2 / slope) - 2000 * slope * (5.0 / 6 - PI / 4)
        assertEquals(removed, before.properties.volume - made.properties.volume, Tolerance.DEFAULT.linear)
        assertEquals(before.faces.map { it.name }.toSet(), made.faces.map { it.name }.toSet())
        for (face in before.faces.filter { it.name != floor }) {
            val now = checkNotNull(made.faceCalled(face.name))
            assertTrue(now.surface.coincidesWith(face.surface, Tolerance.DEFAULT, now.edges.first().midpoint))
        }
        val bottom = checkNotNull(made.faceCalled(FaceName("base.bottom")))
        assertEquals(2, bottom.loops.size)
        val lip = bottom.edges.single { made.facesOn(it).any { side -> side.name == floor } }
        assertEquals(28 - 2 / slope, lip.midpoint.y, Tolerance.DEFAULT.linear)
        assertTrue(BodyCheck.findings(made).isEmpty())
    }

    @Test
    fun distantSolidsDoNotAddFacePairs() {
        val base = tray()
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 + it * 2.0), "box$it").faces }
            val stock = Body(base.faces + others)
            val before = BooleanWork.pairs
            val made = Shells.turnFace(stock, floor, hinge, -PI / 36).orThrow()
            assertEquals(stock.faces.size, made.faces.size)
            BooleanWork.pairs - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
