package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.DrillRow
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DrillRowTest {
    private val radius = 1.5
    private val depth = 4.0
    private val pitch = 2.0
    private val wall = 0.5
    private val fit = Tolerance.DEFAULT

    private fun row(lift: Double) = listOf(
        Vec3.ZERO,
        Vec3(pitch, lift, 0.0),
        Vec3(2 * pitch, 0.0, 0.0),
    ).mapIndexed { i, centre ->
        val frame = Frame.WORLD.copy(origin = centre)
        Solids.cylinder(radius, depth, "bit$i", frame).orThrow()
    }.reduce { a, b -> Booleans.union(a, b).orThrow() }.faces.filter { it.surface is Cylinder }

    @Test
    fun aBoreSplitAcrossBothFlanksContributesItsAreaOnce() {
        val bore = row(0.0)
        val cutter = assertNotNull(DrillRow(fit, wall).cutter(bore, "cutter", -depth, depth))
        assertTrue(BodyCheck.findings(cutter).isEmpty())
        val r = radius + wall
        val half = pitch / 2
        val strip = 2 * (r * r * asin(half / r) + half * sqrt(r * r - half * half))
        val expected = (PI * r * r + 2 * strip) * depth * 2
        assertEquals(expected, MassProperties.of(cutter).volume, fit.linear)
    }

    @Test
    fun theCommonLensOfTwoCylindersIsNotTheirUnion() {
        val first = Solids.cylinder(radius, depth, "a").orThrow()
        val second = Solids.cylinder(radius, depth, "b", Frame.WORLD.copy(origin = Vec3(pitch, 0.0, 0.0))).orThrow()
        val lens = Booleans.intersect(first, second).orThrow()
        val sides = lens.faces.filter { it.surface is Cylinder }
        assertEquals(2, sides.size)
        assertNull(DrillRow(fit, wall).cutter(sides, "cutter", -depth, depth))
    }

    @Test
    fun aBentRowDoesNotBecomeAChannel() {
        assertNull(DrillRow(fit, wall).cutter(row(wall), "cutter", -depth, depth))
    }
}
