package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.RoundWork
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RoundsAtTheFootTest {
    private val base = box(60.0, 50.0, 10.0, Vec3(-10.0, -10.0, -10.0), "base")
    private val block = box(40.0, 30.0, 20.0, name = "block")
    private val sharp = Booleans.union(base, block).orThrow()
    private val upright = sharp.edges.single { it.midpoint == Vec3(0.0, 0.0, 10.0) }
    private val cornered = Blends.fillet(sharp, listOf(upright), 6.0, "corner").orThrow()
    private val pick = cornered.faces.single { it.name.value.startsWith("corner") }.name
    private val finished = roundFootAndEnds(cornered)
    private val expected = roundFootAndEnds(sharp)

    private fun roundFootAndEnds(body: Body): Body {
        val top = body.faces.single { it.name == FaceName("base.top") }
        val foot = top.edges.filter { it.curve is Circle || it.midpoint.x == 0.0 || it.midpoint.y == 0.0 }
        val rounded = Blends.fillet(body, foot, 2.0, "rim").orThrow()
        val ends = rounded.edges.filter {
            val p = it.midpoint
            (p.x == 40.0 && p.y == 0.0) || (p.x == 0.0 && p.y == 30.0)
        }
        return Blends.fillet(rounded, ends, 1.0, "end").orThrow()
    }

    private fun removed(body: Body) = assertNotNull(Rounds.removeFromUnder(body, setOf(pick))).orThrow()

    @Test
    fun theEndRoundsStopOnTheFootInEitherFaceOrder() {
        val reference = checkedProperties(expected)
        listOf(finished, Body(finished.faces.reversed())).forEach { body ->
            val made = removed(body)
            val properties = checkedProperties(made)
            assertNear(reference.volume, properties.volume)
            assertNear(reference.area, properties.area)
            assertEquals(expected.faces.size, made.faces.size)
        }
    }

    @Test
    fun onlyTheLiftedRoundsAreOrdered() {
        fun reads(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(60.0 + it * 2.0, 0.0, 0.0), "other$it") }
            val body = Body(finished.faces.reversed() + others.flatMap { it.faces })
            val before = RoundWork.restoredSides
            val made = removed(body)
            val reads = RoundWork.restoredSides - before
            assertNear(expected.properties.volume + count, made.properties.volume)
            assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
            return reads
        }
        val near = reads(10)
        assertTrue(near > 0)
        assertEquals(near, reads(1000))
    }
}
