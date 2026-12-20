package dittocad.ui

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.viewport.EdgeKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The reference steps on the sample model (reports 306 to 308 and the chamfer over the notch, 2026-11-11): the code
 * block's top face pulled up 15 mm, then the top edge above the plate chamfered. The through hole stops 5 mm below the
 * new top, so a chamfer of 5.2 mm reaches down into its end and one of 12 mm past its sides.
 */
class SampleChamferTest {
    private val block = BodyId("F2/block")
    private val top = FaceName("F2/block.box0.top")
    private val side = FaceName("F2/block.box0.side3")
    private val edge = EdgeReference(FaceReference(side.value), FaceReference(top.value))

    private fun simpson(to: Double, f: (Double) -> Double): Double {
        val n = 20000
        val h = to / n
        return h / 3 * (f(0.0) + f(to) + (1 until n).sumOf { (if (it % 2 == 1) 4 else 2) * f(it * h) })
    }

    private fun volume(session: Session): Double {
        assertEquals(emptyList(), session.evaluation.problems)
        val body = session.evaluation.solids.getValue(block)
        assertEquals(emptyList(), BodyCheck.findings(body))
        return body.properties.volume
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * expected, "$what: expected $expected, got $actual")

    @Test
    fun theCodeBlocksEdgeIsChamferedFromTheSelectionsActionsWithNoFeatureBeforeIt() {
        val session = Session(SampleModel.document(), SampleModel.TITLE)
        val whole = volume(session)
        val pieces = Blends.edgesBetween(session.evaluation.solids.getValue(block), top, side)
        assertEquals(2, pieces.size, "the edge above the plate, either side of the hole")
        session.view.select(Selection.Edges(pieces.map { EdgeKey(block.value, it, setOf(top, side)) }))
        assertTrue(Workspace(session).runCommand(Commands.CHAMFER))
        assertEquals(BlendShape.CHAMFER, (session.part.features.last().definition as BlendFeature).shape)
        assertTrue(volume(session) < whole, "the chamfer took its triangle")
    }

    @Test
    fun aChamferOnThePulledBlockReachesIntoTheHolesEndAndPastItsSides() {
        listOf("2 mm" to 2.0, "5.2 mm" to 5.2, "12 mm" to 12.0).forEach { (size, d) ->
            val session = Session(SampleModel.document(), SampleModel.TITLE)
            session.add("taller", FaceMoveFeature(FaceReference(top.value), "15 mm", block))
            assertNear(40.0 * 40.0 * 35.0 - PI * 32.0 * 30.0, volume(session), "the block 35 mm tall, the hole 30 mm up it")
            session.add("chamfer", BlendFeature(listOf(edge), size, BlendShape.CHAMFER))
            // At a across the top from the edge the chamfer is d − a deep along the 40 mm; below 5 mm the hole's chord is already gone.
            val taken = simpson(d) { across ->
                val chord = if (across < 8.0) 2 * sqrt(64.0 - across * across) else 0.0
                (d - across) * 40.0 - chord * (d - across - 5.0).coerceAtLeast(0.0)
            }
            assertNear(40.0 * 40.0 * 35.0 - PI * 32.0 * 30.0 - taken, volume(session), "less a chamfer of $size")
        }
    }
}
