package dittocad.kernel

import dittocad.kernel.blend.CornerBall
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CornerCutWorkTest {
    private val fit = Tolerance.DEFAULT
    private val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z)

    @Test
    fun aSuccessfulTurnLeavesTheOtherBallCutsUnasked() {
        val corner = FaceName("corner")
        val ball = CornerBall(Vec3.ZERO, 1.0, axes, fit)
        val before = Booleans.runs
        val outside = ball.cutter(1.0, axes, corner)
        // Two intersections form the octant and one subtraction cuts out the ball.
        assertEquals(3L, Booleans.runs - before)
        assertEquals(8.0 - PI / 6, checkedProperties(outside).volume, fit.linear)
        assertTrue(outside.facesAnswering(corner).any { it.surface is Sphere })
    }

    @Test
    fun cuttingTheThreeRoundsAtOneCornerTakesTheSameWorkBesideOtherBoxes() {
        val block = box(6.0, 5.0, 4.0)
        val corner = block.edges.first().startVertex
        val edges = block.edgesEnding(corner)
        assertEquals(3, edges.size)
        val r = 0.5
        val lengths = edges.sumOf { it.startVertex.position.distanceTo(it.endVertex.position) - r }
        val removed = r * r * (lengths * (1 - PI / 4) + r * (1 - PI / 6))
        val counts = listOf(10, 1_000).map { count ->
            val other = (1..count).flatMap { i ->
                box(1.0, 1.0, 1.0, Vec3(10.0, 10.0, 10.0 * i), "other$i").faces
            }
            val stock = Body(block.faces + other)
            val before = Booleans.runs
            val result = assertNotNull(SectionCut.of(stock, edges, Section.Round(r), "rim", fit)).result()
            val runs = Booleans.runs - before
            assertTrue(runs > 0L)
            assertSame(other.last(), result.faceCalled(other.last().name))
            assertEquals(removed, stock.properties.volume - result.properties.volume, fit.linear)
            assertEquals(1, result.faces.count { it.surface is Sphere })
            runs
        }
        assertEquals(counts.first(), counts.last())
    }
}
