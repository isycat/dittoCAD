package dittocad.kernel

import dittocad.kernel.check.MassProperties
import dittocad.kernel.check.facesMeasured
import dittocad.kernel.construct.FaceVanishing
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.reimprinted
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChangedFacesVolumeTest {
    private val width = 20.0
    private val height = 4.0

    private fun plate(holes: Int): Body {
        val row = List(holes) { ProfileLoop.Round(Vec2(2.0 * it + 2.0, width / 2), 0.5) }
        val outline = Profile.rectangle(2.0 * holes + 4.0, width).outer
        return Solids.extrude(Profile(outline, row), Frame.WORLD, height, "plate").orThrow()
    }

    private fun beveledPlate(holes: Int): Body {
        val length = 2.0 * holes + 6.0
        val row = List(holes) { ProfileLoop.Round(Vec2(2.0 * it + 4.0, width / 2), 0.5) }
        val outline = listOf(
            Vec2(0.0, 0.5),
            Vec2(0.5, 0.0),
            Vec2(length, 0.0),
            Vec2(length, width),
            Vec2(0.0, width),
        )
        return Solids.extrude(Profile(Profile.polygon(outline).outer, row), Frame.WORLD, height, "plate").orThrow()
    }

    private fun vanishingMeasured(holes: Int): Long {
        val before = beveledPlate(holes)
        val bevel = before.faces.single { face ->
            face.surface is Plane && face.bounds.center.x < 0.5 && face.bounds.center.y < 0.5
        }
        assertTrue(before.faces.none { it.measured })
        val start = facesMeasured
        val made = assertNotNull(FaceVanishing.moved(before, bevel.name, 1.0, Tolerance.DEFAULT) { true })
        val counted = facesMeasured - start
        val kept = before.faces.toSet() intersect made.faces.toSet()
        assertTrue(kept.size >= holes)
        assertTrue(kept.none { it.measured })
        val expected = 0.5 * 0.5 * 0.5 * height
        assertEquals(expected, MassProperties.taken(made, before, bevel.bounds), 1e-6)
        return counted
    }

    @Test
    fun aVanishingFaceMeasuresOnlyChangedFacesAt10And1000Holes() {
        val small = vanishingMeasured(10)
        assertTrue(small in 1L..20L, "measured $small faces for 10 holes")
        assertEquals(small, vanishingMeasured(1000))
    }

    private fun reimprintMeasured(holes: Int): Long {
        val before = plate(holes)
        val wall = before.faces.single { it.bounds.center.x == 0.0 }
        assertTrue(before.faces.none { it.measured })
        val start = facesMeasured
        val made = assertNotNull(reimprinted(before, wall, -Vec3.X * 0.5, Tolerance.DEFAULT))
        val counted = facesMeasured - start
        val kept = before.faces.toSet() intersect made.faces.toSet()
        assertTrue(kept.size >= holes)
        assertTrue(kept.none { it.measured })
        assertEquals(width * height * 0.5, MassProperties.taken(made, before, wall.bounds), 1e-6)
        return counted
    }

    @Test
    fun aReimprintMeasuresOnlyChangedFacesAt10And1000Holes() {
        val small = reimprintMeasured(10)
        assertTrue(small in 1L..20L, "measured $small faces for 10 holes")
        assertEquals(small, reimprintMeasured(1000))
    }
}
