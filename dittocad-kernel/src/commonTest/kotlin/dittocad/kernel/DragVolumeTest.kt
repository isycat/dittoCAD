package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DragVolumeTest {
    private val width = 20.0
    private val height = 4.0

    private fun plate(holes: Int): Body {
        val row = List(holes) { ProfileLoop.Round(Vec2(2.0 * it + 1.0, width / 2), 0.5) }
        val outline = Profile.rectangle(2.0 * holes, width).outer
        return Solids.extrude(Profile(outline, row), Frame.WORLD, height, "plate").orThrow()
    }

    private fun measured(holes: Int, by: Double): Int {
        val before = plate(holes)
        val wall = before.faces.single { it.bounds.center.x == 0.0 }
        assertTrue(before.faces.none { it.measured })
        val moved = Shells.shiftFace(before, wall.name, -Vec3.X * by).orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(moved, listOf(before), Tolerance.DEFAULT))
        val old = before.faces.toSet()
        val new = moved.faces.toSet()
        val counted = (old + new).filter { it.measured }.toSet()
        assertEquals((old - new) + (new - old), counted)
        val change = MassProperties.taken(moved, before, wall.bounds)
        assertEquals(width * height * by, change, 1e-8)
        assertEquals(moved.properties.volume - before.properties.volume, change, 1e-8)
        return counted.size
    }

    @Test
    fun aDragMeasuresOnlyTheWallAndItsNeighboursBeforeAndAfter() {
        for (by in listOf(0.25, -0.25)) {
            val small = measured(10, by)
            assertEquals(10, small)
            assertEquals(small, measured(1000, by))
        }
    }

    private fun measuredOnReturn(holes: Int): Int {
        val before = plate(holes)
        val wall = before.faces.single { it.bounds.center.x == 0.0 }
        val shift = Vec3.X * 0.25
        val out = Shells.shiftFace(before, wall.name, -shift).orThrow()
        val back = Shells.shiftFace(out, wall.name, shift).orThrow()
        assertTrue(BodyCheck.wholeSince(back, listOf(before), Tolerance.DEFAULT))
        val kept = before.faces.toSet() intersect back.faces.toSet()
        assertTrue(kept.none { it.measured })
        val measured = (before.faces + back.faces).distinct().count { it.measured }
        assertEquals(before.properties.volume, back.properties.volume, 1e-8)
        return measured
    }

    @Test
    fun aReturnDragMeasuresOnlyTheChangedFacesAcrossBothMoves() {
        assertEquals(10, measuredOnReturn(10))
        assertEquals(10, measuredOnReturn(1000))
    }

    @Test
    fun aMissingWallStillChangesVolumeUnderTranslation() {
        val before = plate(10)
        val wall = before.faces.single { it.bounds.center.x == 0.0 }
        val open = carriedBody(before, mapOf(wall to emptyList()), emptyList())
        val findings = BodyCheck.findingsSince(open, listOf(before), Tolerance.DEFAULT)
        assertTrue(findings.any { "when it is moved" in it.message })
    }
}
