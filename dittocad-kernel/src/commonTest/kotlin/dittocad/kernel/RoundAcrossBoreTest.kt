package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.SimplifierWork
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoundAcrossBoreTest {
    private val blank = Solids.cylinder(22.0, 12.0, "base").orThrow()
    private val rim = blank.edges.single { it.midpoint.z == 0.0 }
    private val fit = Tolerance(linear = 0.00155)

    private fun plate(sign: Double, radius: Double): Body {
        val rounded = Blends.fillet(blank, listOf(rim), radius, "round").orThrow()
        val x = 18.0 / sqrt(2.0)
        val frame = Frame(Vec3(x, x * sign, 0.0), -Vec3.X, Vec3.Z)
        val slope = tan(PI / 180)
        val section = Profile.polygon(listOf(Vec2(0.0, -1.0), Vec2(3.0 - slope, -1.0), Vec2(3.0 + 13 * slope, 13.0), Vec2(0.0, 13.0)))
        val tool = Solids.revolve(section, frame, Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), TWO_PI, "hole").orThrow()
        return Booleans.subtract(rounded, tool).orThrow()
    }

    @Test
    fun theNewRimFollowsTheBoreRightThroughItsSeam() {
        for (sign in listOf(1.0, -1.0)) {
            val before = plate(sign, 0.5)
            val pick = before.faces.single { it.surface is Torus }.name
            val made = Rounds.resize(before, setOf(pick), 6.1, fit).orThrow()
            val direct = plate(sign, 6.1)
            assertTrue(BodyCheck.findings(made, Tolerance.DEFAULT).isEmpty())
            assertTrue(made.fit < Tolerance.DEFAULT.linear)
            assertEquals(6.1, (requireNotNull(made.faceOfName(pick)).surface as Torus).minor, Tolerance.DEFAULT.linear)
            assertEquals(direct.edges.size, made.edges.size)
            assertNear(direct.properties.volume, made.properties.volume)
            assertNear(direct.properties.area, made.properties.area)
        }
    }

    @Test
    fun distantBoxesDoNotAddRimChecks() {
        val part = plate(1.0, 0.5)
        val pick = part.faces.single { it.surface is Torus }.name
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (20.0 * it), "box$it").faces }
            val combined = Body(part.faces + boxes)
            val before = SimplifierWork.uses
            val made = Rounds.resize(combined, setOf(pick), 6.1, fit).orThrow()
            assertTrue(made.fit < Tolerance.DEFAULT.linear)
            assertEquals(part.faces.size + boxes.size, made.faces.size)
            SimplifierWork.uses - before
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
