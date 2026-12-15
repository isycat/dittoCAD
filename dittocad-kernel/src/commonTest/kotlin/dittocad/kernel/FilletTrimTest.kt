package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Wedges
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FilletTrimTest {
    private val block = box(24.0, 12.0, 6.0, Vec3(-12.0, 0.0, 0.0), "block")
    private val foot = Blends.edgesBetween(block, FaceName("block.bottom"), FaceName("block.side0"))
    private val bar = cylinder(9.0, 10.0, Frame(Vec3(0.0, 6.0, -2.0), Vec3.X, Vec3.Y), "bar")

    private fun trimmed(radius: Double): Body = Booleans.intersect(Blends.fillet(block, foot, radius, "foot").orThrow(), bar).orThrow()

    @Test
    fun aRoundTrimmedByACylinderStillReachesBothEndsWhenResized() {
        val body = trimmed(3.0)
        val round = Rounds.of(body).single()
        for (radius in listOf(2.75, 3.25)) {
            val made = Rounds.resize(body, setOf(round.face), radius).orThrow()
            assertTrue(BodyCheck.findings(made).isEmpty())
            assertNear(MassProperties.of(trimmed(radius)).volume, MassProperties.of(made).volume)
            val after = Rounds.of(made).single()
            assertEquals(round.face, after.face)
            assertNear(radius, after.radius)
        }
    }

    @Test
    fun onlyTheEndsOfTheFilletAreCheckedForCrossings() {
        val body = trimmed(3.0)
        val rounds = Rounds.of(body)
        for (count in listOf(10, 1000)) {
            val boxes = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.Z * (10.0 * it), "box$it").faces }
            val combined = Body(body.faces + boxes)
            var seen = 0
            val crossing = Wedges.crossing(combined, rounds) {
                seen++
                combined.facesOf.getValue(it)
            }
            assertTrue(crossing.isEmpty())
            assertEquals(2, seen)
        }
    }
}
