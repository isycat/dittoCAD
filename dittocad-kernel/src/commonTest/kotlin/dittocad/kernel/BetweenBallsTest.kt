package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.BetweenBalls
import dittocad.kernel.construct.Rounds
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BetweenBallsTest {
    private val size = 8.0
    private val fit = Tolerance.DEFAULT

    private fun top(withBalls: Boolean): Body {
        val blank = box(size, size, size, name = "block")
        val corners = setOf(Vec3(0.0, 0.0, size), Vec3(size, size, size))
        val edges = blank.edges.filter {
            it.midpoint.z == size || (withBalls && (it.startVertex.position in corners || it.endVertex.position in corners))
        }
        return Blends.fillet(blank, edges, 1.0, "round").orThrow()
    }

    @Test
    fun aMitreContinuesTheStripButTheTwoBallsStopIt() {
        val stock = top(true)
        val pick = stock.faces.first { it.surface is Cylinder && it.bounds.min.z > 0.0 }
        val ends = stock.faces.filter { it.surface is Sphere }.map { it.name }
        assertEquals(2, ends.size)
        val counts = listOf(10, 1000).map { count ->
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val body = Body(stock.faces + others)
            var seen = 0
            val strip = assertNotNull(
                BetweenBalls(body, fit) {
                    seen++
                    body.facesOn(it)
                }.trace(pick.name),
            )
            assertEquals(4, strip.faces.size)
            assertTrue(strip.faces.containsAll(ends))
            assertEquals(4, strip.rails.size)
            seen
        }
        assertEquals(listOf(4, 4), counts)
        val made = assertNotNull(BetweenBalls(stock, fit).remove(pick.name))
        assertEquals(stock.faces.size - 4, made.faces.size)
        assertTrue(checkedProperties(made).volume > stock.properties.volume)
    }

    @Test
    fun aClosedLoopHasNoEnds() {
        val stock = top(false)
        val pick = Rounds.of(stock).first().face
        assertNull(BetweenBalls(stock, fit).trace(pick))
    }
}
