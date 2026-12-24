package dittocad.kernel.boolean

import dittocad.kernel.assertNear
import dittocad.kernel.box
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.cylinder
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RadialBoundsTest {
    @Test
    fun blocksOutsideTheCylinderButInsideItsBoxAddNoMeetings() {
        val stock = cylinder(10.0, 12.0)
        val bite = box(3.0, 2.0, 2.0, Vec3(8.0, 1.0, 2.0), "bite")
        val expected = Booleans.intersect(stock, bite).orThrow()
        val counts = listOf(10, 1000).map { count ->
            val corner = List(count) { i ->
                box(0.5, 0.5, 4.0 / count, Vec3(8.0, 8.0, 1.0 + 8.0 * i / count), "corner$i")
            }
            val tool = Body(bite.faces + corner.flatMap { it.faces })
            val before = BooleanWork.pairs
            val beforeEdges = BooleanWork.edgePairs
            val result = Booleans.intersect(stock, tool).orThrow()
            val pairs = BooleanWork.pairs - before
            val crossings = BooleanWork.edgePairs - beforeEdges
            assertTrue(BodyCheck.findings(result).isEmpty())
            assertNear(expected.properties.volume, result.properties.volume)
            assertNear(expected.properties.centroid, result.properties.centroid)
            assertEquals(expected.faces.map { it.name }, result.faces.map { it.name })
            pairs to crossings
        }
        assertTrue(counts.first().first > 0)
        assertTrue(counts.first().second > 0)
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun aBlockAcrossTheRimKeepsBothEndsOfTheArc() {
        val stock = cylinder(10.0, 12.0)
        val block = box(12.0, 12.0, 6.0, Vec3(0.0, 0.0, 9.0))
        val quarter = Booleans.intersect(stock, block).orThrow()
        assertTrue(BodyCheck.findings(quarter).isEmpty())
        assertNear(stock.properties.volume / 16, quarter.properties.volume)
    }

    private fun turned(profile: Profile) = Solids.revolve(
        profile,
        Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
        Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
        TWO_PI,
        "turned",
    ).orThrow()

    @Test
    fun aPlaneAcrossARingMeetsBothSidesOfTheTube() {
        val ring = turned(Profile.circle(2.0, Vec2(6.0, 0.0)))
        val above = box(20.0, 20.0, 4.0, Vec3(-10.0, -10.0, 0.0))
        val half = Booleans.intersect(ring, above).orThrow()
        assertTrue(BodyCheck.findings(half).isEmpty())
        assertNear(ring.properties.volume / 2, half.properties.volume)
    }

    @Test
    fun cuttingAcrossATaperKeepsTheSmallerEnd() {
        val cone = turned(Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(4.0, 0.0), Vec2(0.0, 8.0))))
        val above = box(10.0, 10.0, 6.0, Vec3(-5.0, -5.0, 4.0))
        val tip = Booleans.intersect(cone, above).orThrow()
        assertTrue(BodyCheck.findings(tip).isEmpty())
        assertNear(cone.properties.volume / 8, tip.properties.volume)
    }
}
