package dittocad.kernel

import dittocad.kernel.construct.InsetOpening
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.locate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class InsetOpeningTest {
    private val fit = Tolerance.DEFAULT
    private val wall = 0.5

    private fun bracket(offset: Double, name: String): Body {
        val high = 6.0 - offset
        val path = listOf(
            Vec2(offset, offset),
            Vec2(high, offset),
            Vec2(high, 2.0 - offset),
            Vec2(4.0 - offset, 2.0 - offset),
            Vec2(4.0 - offset, high),
            Vec2(offset, high),
        )
        val frame = Frame(Vec3.Z * offset, Vec3.X, Vec3.Y)
        return Solids.extrude(Profile.polygon(path), frame, high - offset, name).orThrow()
    }

    @Test
    fun theCavityReachesTheOpeningWithoutBreakingThroughTheLedge() {
        val part = bracket(0.0, "part")
        val core = bracket(wall, "core")
        val slot = part.faces.single { it.edges.all { edge -> edge.startVertex.position.x == 4.0 } }
        val volume = checkedProperties(core).volume
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (10.0 + it * 2), "other$it").faces }
            val group = Body(part.faces + others)
            var seen = 0
            val lip = InsetOpening(wall, fit) { group.facesOn(it).also { seen++ } }
            val result = assertNotNull(lip.extend(slot, core))
            assertNear(volume + wall * 3.0 * 5.0, checkedProperties(result).volume)
            assertEquals(Containment.BOUNDARY, result.locate(Vec3(4.0, 3.0, 3.0), fit))
            assertEquals(Containment.INSIDE, result.locate(Vec3(3.75, 1.25, 3.0), fit))
            assertEquals(Containment.INSIDE, result.locate(Vec3(4.25, 1.25, 3.0), fit))
            assertEquals(Containment.OUTSIDE, result.locate(Vec3(3.75, 2.25, 3.0), fit))
            assertEquals(Containment.INSIDE, result.locate(Vec3(3.75, 2.75, 3.0), fit))
            seen
        }
        assertTrue(counts.first() > 0)
        assertEquals(counts.first(), counts.last())
    }
}
