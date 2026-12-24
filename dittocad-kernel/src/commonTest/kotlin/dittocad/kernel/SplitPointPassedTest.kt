package dittocad.kernel

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.DraftMove
import dittocad.kernel.construct.Resurfacing
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * An edge a file writes in two pieces, whose own corner a draft moves past the point between them: the point is no
 * corner, so it lies between the edge's corners wherever they go, and the part is drafted as it is with the edge whole.
 */
class SplitPointPassedTest {
    private val box = box(SIZE, SIZE, SIZE)
    private val side = FaceName("box.side0")

    private fun drafted(body: Body): Body =
        Resurfacing(body, DraftMove(setOf(side), ANGLE, Frame.WORLD, Tolerance.DEFAULT), Tolerance.DEFAULT).result()

    /** The box with each edge its top has at a corner of the drafted side, that side's own left out, split at [fractions] from there. */
    private fun split(fractions: List<Double>): Body {
        val across = box.edges.filter { edge ->
            box.facesOn(edge).none { it.name == side } && box.facesOn(edge).any { it.name == FaceName("box.top") } &&
                cornersOnSide.any { it === edge.startVertex || it === edge.endVertex }
        }
        assertEquals(2, across.size, "the top's edges that run into the drafted side")
        return across.fold(box) { body, edge ->
            val from = if (cornersOnSide.any { it === edge.startVertex }) fractions else fractions.map { 1 - it }.reversed()
            body.splitAt(edge, from)
        }
    }

    private val cornersOnSide = box.faces.single { it.name == side }.edges.flatMap { listOf(it.startVertex, it.endVertex) }

    @Test
    fun aCornerMovedPastOnePointOfItsEdgeTakesItAlong() = assertDrafted(listOf(0.1))

    @Test
    fun aCornerMovedPastSeveralTakesThemAlongInOrder() = assertDrafted(listOf(0.1, 0.2, 0.9))

    private fun assertDrafted(fractions: List<Double>) {
        val body = split(fractions)
        val made = drafted(body)
        val taken = SIZE * SIZE * SIZE * tan(abs(ANGLE)) / 2
        assertEquals(SIZE * SIZE * SIZE - taken, MassProperties.of(made).volume, 1e-6)
        assertTrue(BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT).isEmpty())
    }

    private companion object {
        const val SIZE = 20.0
        const val ANGLE = PI / 6
    }
}
