package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.Section
import dittocad.kernel.blend.SectionCut
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A disc's top rim rounded where a lug stands out from the disc to the same height, its top running on across the rim's
 * circle, and where the rim runs on smoothly round the round of an inside corner onto the top edge of a block. The rim's
 * circle goes on across the lug's top: a fillet turned the whole way round would groove it, so the rim's own part of the
 * turn alone is cut, square to the arc where it meets the lug. An arc running on smoothly into an arc of another circle
 * is cut with it as one chain, so no two cuts touch along a shared section. A rim rounded alone where the rounds of
 * those inside corners end it stops square to the arc at its own ends, not where the rounds' top edges reach the block.
 * Each is made by the cut that stands in where a sweep of the fillet fails ([SectionCut]).
 */
class FilletOfArcPastALugTest {
    @Test
    fun aRimWhoseCircleCrossesALugIsRoundedOnItsOwnArcAlone() {
        val disc = cylinder(RADIUS, HEIGHT)
        val lug = box(LUG_LENGTH, 2 * LUG_HALF, HEIGHT, Vec3(LUG_START, -LUG_HALF, 0.0), "lug")
        val sharp = Booleans.union(disc, lug).orThrow()
        val rim = sharp.edges.single { edge -> (edge.curve as? Circle)?.radius == RADIUS && abs(edge.midpoint.z - HEIGHT) < NEAR }
        val made = cut(sharp, listOf(rim))
        val turn = 2 * PI - 2 * asin(LUG_HALF / RADIUS)
        // Each end stops on the lug's wall, not square to the arc: less the sliver between the two at each end.
        val sliver = integral { u -> (RADIUS - u) * (asin(LUG_HALF / (RADIUS - u)) - asin(LUG_HALF / RADIUS)) * depth(u) }
        val expected = checkedProperties(sharp).volume - section() * turn * (RADIUS - centroid()) + 2 * sliver
        assertEquals(expected, checkedProperties(made).volume, VOLUME * expected, "the rim's own arc rounded, the lug's top whole")
    }

    @Test
    fun aRimRunningOnRoundAnInsideCornerOntoABlockIsRoundedAsOneChain() {
        val cornered = cornered()
        val top = cornered.edges.filter { edge -> isTop(edge) && !isEnd(edge) }
        val made = cut(cornered, top)
        val centre = sqrt((RADIUS + CORNER) * (RADIUS + CORNER) - (BLOCK_HALF + CORNER) * (BLOCK_HALF + CORNER))
        val off = (BLOCK_HALF + CORNER) / (RADIUS + CORNER)
        val inCorner = acos(off)
        val onDisc = 2 * PI - 2 * asin(off)
        val removed = section() * (2 * (BLOCK_LENGTH - centre) + 2 * inCorner * (CORNER + centroid()) + onDisc * (RADIUS - centroid()))
        val expected = checkedProperties(cornered).volume - removed
        assertEquals(
            expected,
            checkedProperties(made).volume,
            VOLUME * expected,
            "the rim, the corners' rounds and the block's edges rounded as one",
        )
    }

    @Test
    fun aRimEndingOnTheRoundsOfInsideCornersStopsAtItsOwnEnds() {
        val cornered = cornered()
        val rim = cornered.edges.single { edge -> (edge.curve as? Circle)?.radius == RADIUS && isTop(edge) }
        val made = cut(cornered, listOf(rim))
        val end = (BLOCK_HALF + CORNER) / (RADIUS + CORNER)
        val turn = 2 * PI - 2 * asin(end)
        val expected = checkedProperties(cornered).volume - section() * turn * (RADIUS - centroid())
        assertEquals(expected, checkedProperties(made).volume, VOLUME * expected, "the rim's own arc rounded, square at its ends")
    }

    /** A disc joined to a block standing out from it to the same height, the inside corners between them rounded. */
    private fun cornered(): Body {
        val disc = cylinder(RADIUS, HEIGHT)
        val block = box(BLOCK_LENGTH, 2 * BLOCK_HALF, HEIGHT, Vec3(-BLOCK_LENGTH, -BLOCK_HALF, 0.0), "block")
        val joined = Booleans.union(disc, block).orThrow()
        val corners = joined.edges.filter { edge ->
            edge.curve is Line && isUpright(edge) && abs(abs(edge.midpoint.y) - BLOCK_HALF) < NEAR &&
                edge.midpoint.x > -BLOCK_LENGTH + NEAR
        }
        return Blends.fillet(joined, corners, CORNER, "c").orThrow()
    }

    /** The fillet of [edges] made by cutting away what it takes off ([SectionCut]), as where a sweep of it fails. */
    private fun cut(body: Body, edges: List<Edge>): Body =
        checkNotNull(SectionCut.of(body, edges, Section.Round(ROUND), "f", Tolerance.DEFAULT)).result()

    private fun isUpright(edge: Edge): Boolean = abs(edge.startVertex.position.z - edge.endVertex.position.z) > NEAR

    private fun isTop(edge: Edge): Boolean =
        abs(edge.startVertex.position.z - HEIGHT) < NEAR && abs(edge.endVertex.position.z - HEIGHT) < NEAR

    private fun isEnd(edge: Edge): Boolean = abs(edge.midpoint.x + BLOCK_LENGTH) < NEAR

    /** How deep the section a fillet takes off reaches [u] in from the face it leaves. */
    private fun depth(u: Double): Double = ROUND - sqrt(ROUND * ROUND - (ROUND - u) * (ROUND - u))

    /** [f] integrated across the section's width by Simpson's rule. */
    private fun integral(f: (Double) -> Double): Double {
        val step = ROUND / STEPS
        return (0..STEPS).sumOf { i ->
            f(i * step) * if (i == 0 || i == STEPS) {
                1.0
            } else if (i % 2 == 1) {
                4.0
            } else {
                2.0
            }
        } * step / 3
    }

    /** The section a fillet of [ROUND] takes off a square edge: the square less its quarter disc. */
    private fun section(): Double = ROUND * ROUND * (1 - PI / 4)

    /** How far the section's centroid lies from each of the two faces. */
    private fun centroid(): Double = (ROUND * ROUND * ROUND / 2 - PI * ROUND * ROUND / 4 * (ROUND - 4 * ROUND / (3 * PI))) / section()

    private companion object {
        const val RADIUS = 20.0
        const val HEIGHT = 10.0
        const val LUG_START = 15.0
        const val LUG_LENGTH = 15.0
        const val LUG_HALF = 5.0
        const val BLOCK_LENGTH = 40.0
        const val BLOCK_HALF = 10.0
        const val CORNER = 2.0
        const val ROUND = 1.0
        const val NEAR = 1e-6
        const val VOLUME = 1e-6
        const val STEPS = 2000
    }
}
