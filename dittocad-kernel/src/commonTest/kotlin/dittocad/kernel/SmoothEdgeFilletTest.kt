package dittocad.kernel

import dittocad.kernel.blend.BlendWork
import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.Shells
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet picked on the line where a shelled tray's inside corner round meets a wall, the floor's round laid round
 * that corner after (regression case 638, her Fillet 7). The faces run into each other there with no corner, so the
 * fillet rounds the corner the line runs along at its own radius: the round made anew, the floor's round laid back
 * round it. It came out as a face of no width, a solid that was no solid, or a spike at the rim.
 */
class SmoothEdgeFilletTest {
    /** A block 60 by 40 by 15, its uprights rounded by [outer], one of them by [first], shelled [WALL] thick open at the top, its floor rounded by [floor]. */
    private fun tray(outer: Double, floor: Double, first: Double = outer): Body {
        val block = box(60.0, 40.0, HEIGHT)
        val atOrigin = { edge: Edge -> edge.midpoint.x < 1.0 && edge.midpoint.y < 1.0 }
        val others = Blends.fillet(block, block.edges.filter { upright(it) && !atOrigin(it) }, outer, "o").orThrow()
        val rounded = Blends.fillet(others, others.edges.filter { upright(it) && atOrigin(it) }, first, "c").orThrow()
        val top = rounded.faces.single { it.bounds.minZ > HEIGHT - 0.1 }.name
        val shelled = Shells.shell(rounded, WALL, setOf(top), "s").orThrow()
        if (floor == 0.0) return shelled
        val bottom = shelled.faces.single { abs(it.bounds.minZ - WALL) < 1e-9 && abs(it.bounds.maxZ - WALL) < 1e-9 }
        return Blends.fillet(shelled, bottom.edges, floor, "f").orThrow()
    }

    private fun upright(edge: Edge) = abs(edge.startVertex.position.z - edge.endVertex.position.z) > 1.0

    /** The line along the wall at y = [WALL] where the inside corner's round at the origin meets it. */
    private fun seam(tray: Body): Edge = tray.edges.single { edge ->
        val ends = listOf(edge.startVertex.position, edge.endVertex.position)
        upright(edge) && ends.all { abs(it.y - WALL) < 1e-9 && it.x > WALL + 0.5 && it.x < 10.0 }
    }

    @Test
    fun aFilletOnTheLineWhereACornersRoundMeetsAWallRoundsTheCornerByIt() {
        for (outer in listOf(3.0, 6.0)) {
            for (floor in listOf(0.0, 3.0, 9.0)) {
                val tray = tray(outer, floor)
                val filleted = Blends.fillet(tray, listOf(seam(tray)), RADIUS, "g").orThrow()
                // The same tray whose corner was rounded so the shell's inside round there is the fillet's radius.
                val made = tray(outer, floor, first = RADIUS + WALL)
                val outside = (1 - PI / 4) * ((RADIUS + WALL) * (RADIUS + WALL) - outer * outer) * HEIGHT
                val what = "corner $outer, floor $floor"
                assertEquals(checkedProperties(made).volume + outside, checkedProperties(filleted).volume, 1e-6, what)
                assertEquals(made.faces.size, filleted.faces.size, "$what: ${filleted.faces.map { it.name }}")
                assertTrue(filleted.faces.none { it.bounds.maxZ > HEIGHT + 1e-9 }, "$what: nothing stands above the rim")
            }
        }
    }

    /**
     * No ball is rolled along the smooth line to look for strips it would pass over: none rests in a corner that is not
     * there. The balls counted are those making the round anew and laying the floor's round back round it; a ball rolled
     * along a smooth edge's nearly flush faces walked their meeting for tens of seconds in a file's part.
     */
    @Test
    fun aFilletOnTheLineRollsNoBallAlongIt() {
        val tray = tray(6.0, 3.0)
        val before = BlendWork.balls
        Blends.fillet(tray, listOf(seam(tray)), RADIUS, "g").orThrow()
        assertEquals(REMADE_BALLS, BlendWork.balls - before, "balls rolled")
    }

    /** A chamfer there has no corner to cut: it is refused, saying so, as no solid that is not one, and no face of no width. */
    @Test
    fun aChamferOnTheLineIsRefusedSayingItIsSmooth() {
        val tray = tray(6.0, 3.0)
        val chamfered = Blends.chamfer(tray, listOf(seam(tray)), 1.0, "g")
        assertTrue(chamfered is Outcome.Failed && "is smooth" in chamfered.failure.message, "$chamfered")
    }

    private companion object {
        const val WALL = 2.0
        const val RADIUS = 2.0
        const val HEIGHT = 15.0

        // The balls rolled making the corner's round anew at the fillet's radius and the floor's round back round it.
        const val REMADE_BALLS = 13L
    }
}
