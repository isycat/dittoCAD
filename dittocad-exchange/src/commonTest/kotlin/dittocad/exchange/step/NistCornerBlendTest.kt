package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 405, NIST CTC-02 as a file writes it: the bottom edge of a drafted wall runs on smoothly round the corner's
 * tilted round on either side. Filleted with its chain, the two balls meet where the contact on the wall crosses the
 * seam between wall and round; the file holds that seam a few microns off its faces, so the contact crosses it only as
 * nearly as two blends' contacts are asked to meet, and found nowhere at the model's own resolution. Where the round's
 * tube goes on past the edge's stretch, round the far side of the corner, it is no matter to the ball's room.
 */
class NistCornerBlendTest {
    @Test
    fun aBottomEdgeOfTheDraftedWallIsFilletedRoundTheCorners() {
        val body = StepImport.read(NIST_CTC_02_CORNER).single().body
        val wall = body.edges.filter { it.curve is Line }.minBy { it.distanceTo(Vec3(-250.0, 26.0, 0.0)) }
        val made = Blends.fillet(body, listOf(wall), RADIUS, "f", chain = true).orThrow()
        // The chain: the wall's edge and the rounds' bottom edges either side of it, out to where the corner was cut.
        val rounds = body.edges.filter { edge ->
            edge.curve is Ellipse && listOf(wall.startVertex, wall.endVertex).any { it === edge.startVertex || it === edge.endVertex }
        }
        assertEquals(2, rounds.size, "a round either side of the wall's edge")
        val picked = Blends.fillet(body, listOf(wall) + rounds, RADIUS, "f").orThrow()
        val volume = MassProperties.of(made).volume
        assertTrue(abs(MassProperties.of(picked).volume - volume) <= volume * 1e-9, "the chain is the three edges picked")
        val taken = MassProperties.of(body).volume - volume
        // A fillet's section where faces meet square, r²(1 − π/4), along about 24 mm: the corners here are not square.
        val section = RADIUS * RADIUS * (1 - PI / 4)
        assertTrue(taken > 0.0 && abs(taken - section * CHAIN) < section * CHAIN * SPREAD, "the fillet takes $taken mm³")
    }

    /**
     * The same edge filleted alone. Towards one round, which turns away from the bottom, the fillet runs out along it;
     * towards the other, which turns outwards with the bottom going on under the edge's line, it ends with the edge. It
     * was swept on along that line across the bottom, to the far side of the part, and took 6.7 mm³.
     */
    @Test
    fun theBottomEdgeFilletedAloneEndsWhereItDoes() {
        val body = StepImport.read(NIST_CTC_02_CORNER).single().body
        val wall = body.edges.filter { it.curve is Line }.minBy { it.distanceTo(Vec3(-250.0, 26.0, 0.0)) }
        val taken = MassProperties.of(body).volume - MassProperties.of(Blends.fillet(body, listOf(wall), RADIUS, "f").orThrow()).volume
        val along = RADIUS * RADIUS * (1 - PI / 4) * wall.startVertex.position.distanceTo(wall.endVertex.position)
        assertTrue(taken > along && taken < along * RUN_OUT, "the fillet takes $taken mm³, its section along the edge $along")
    }

    private companion object {
        /** How much more than its section along the edge the fillet alone may take, running out along the round. */
        const val RUN_OUT = 2.0

        const val RADIUS = 0.5

        /** The chain's length: the wall's edge and both rounds' bottom edges out to the cut, in millimetres. */
        const val CHAIN = 24.0

        /** How far the volume may lie from the section times the chain: the walls are drafted and the rounds tilted. */
        const val SPREAD = 0.25
    }
}
