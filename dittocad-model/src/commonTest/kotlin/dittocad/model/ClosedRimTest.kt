package dittocad.model

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceLocation
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.locatingFace
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Watched
import dittocad.model.evaluation.pressingOrPulling
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ClosedRimTest {
    private val hole = FaceName("F2.side0")
    private val block = Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first
    private val drilled = block.adding(
        "bore",
        ExtrudeFeature(
            ProfileDefinition.Circle("8 mm"),
            "-30 mm",
            origin = listOf("30 mm", "20 mm", "25 mm"),
            operation = Operation.Cut(),
        ),
    ).first

    private fun round(side: String) = BlendFeature(listOf(EdgeReference(FaceReference(hole.value), FaceReference(side))), "1 mm")

    @Test
    fun theFilletReturnsWithTheRim() {
        val evaluator = Evaluator()
        val (rounded, blend) = drilled.adding("round", round("F1.top"))
        val (closed, move) = rounded.pressingOrPulling(hole, "8 mm")
        val open = closed.updating(move) { it.copy(definition = (it.definition as FaceMoveFeature).copy(distance = "0 mm")) }
        fun volume(part: Part): Double {
            val result = evaluator.evaluate(part)
            assertTrue(result.problems.isEmpty())
            assertIs<FeatureOutcome.Done>(result.outcomes[blend])
            val solid = result.bodies.values.single().solid
            assertTrue(BodyCheck.findings(solid).isEmpty())
            return MassProperties.of(solid).volume
        }
        val original = volume(rounded)
        assertEquals(48000.0, volume(closed))
        assertEquals(original, volume(open))
        assertEquals(48000.0, volume(closed))
    }

    @Test
    fun movingOneWallAcrossASlotClosesBothFacesOfItsFillet() {
        val cut = ExtrudeFeature(
            ProfileDefinition.Rectangle("1 mm", "5 mm"),
            "-10 mm",
            origin = listOf("30 mm", "20 mm", "25 mm"),
            operation = Operation.Cut(),
        )
        val side = FaceReference("F2.side3")
        val edge = EdgeReference(side, FaceReference("F2.side0"))
        val (part, blend) = block.adding("slot", cut).first.adding("round", BlendFeature(listOf(edge), "0.25 mm"))
        val evaluator = Evaluator()
        fun volume(distance: String): Double {
            val location = FaceLocation(side, listOf(distance, "0 mm", "0 mm"))
            val result = evaluator.evaluate(part.locatingFace(location, null))
            assertTrue(result.problems.isEmpty())
            assertIs<FeatureOutcome.Done>(result.outcomes[blend])
            val solid = result.bodies.values.single().solid
            assertTrue(BodyCheck.findings(solid).isEmpty())
            return MassProperties.of(solid).volume
        }
        val initial = volume("0 mm")
        assertTrue(initial < 48000.0)
        assertEquals(48000.0, volume("1 mm"))
        assertEquals(48000.0, volume("1.2 mm"))
        assertEquals(initial, volume("0 mm"))
    }

    @Test
    fun aMissingEdgeThatWasNeverOnTheBoreIsStillAnError() {
        val (bad, blend) = drilled.adding("round", round("F1.side0"))
        val closed = bad.pressingOrPulling(hole, "8 mm").first
        assertIs<FeatureOutcome.Failed>(Evaluator().evaluate(closed).outcomes[blend])
    }

    @Test
    fun onlyAChangedVolumeIsAskedWhetherItsRimClosed() {
        val (rounded, _) = drilled.adding("round", round("F1.top"))
        val evaluator = Evaluator()
        val closed = evaluator.evaluate(rounded.pressingOrPulling(hole, "8 mm").first).bodies.values.single()
        val original = evaluator.evaluate(block).bodies.values.single()
        val blend = round("F1.top")
        val changed = BodyId("F1")
        for (size in listOf(10, 1000)) {
            val before = (1..size).associate { BodyId("F$it") to original }
            val keys = before.keys.associateWith { it.value }
            val watched = Watched(before, keys, Tolerance.DEFAULT.linear)
            var checks = 0
            watched.havingVolumes("rim") { id, volume ->
                checks++
                volume.closed?.consumed(id, blend) == true
            }
            checks = 0
            val after = before + (changed to closed)
            val next = keys + (changed to "closed")
            assertTrue(watched.seen.none { it.holdsBeside(after, next, Tolerance.DEFAULT.linear, setOf(changed)) })
            assertEquals(1, checks)
        }
    }
}
