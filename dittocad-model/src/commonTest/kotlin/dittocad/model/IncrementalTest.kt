package dittocad.model

import dittocad.model.document.Axis
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ShellFeature
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Regression case 276: an edit computes anew only the features it reaches. A feature's result stands while what its
 * computation saw of the bodies before it still holds, so a cut is not computed again because a volume it lies clear of
 * changed; and what an evaluator makes after any run of edits is what a fresh one makes of the same part.
 */
class IncrementalTest {
    /**
     * [plates] plates side by side, 30 apart along y, each a volume of its own with a hole through it and a pattern of
     * that hole, 4 holes a plate: plate k is feature 3k + 1, its hole 3k + 2 and its pattern 3k + 3.
     */
    private fun plates(plates: Int = 5): Part = (0 until plates).fold(Part()) { part, k ->
        val plate = ExtrudeFeature(
            ProfileDefinition.Rectangle("34 mm", "20 mm"),
            "10 mm",
            origin = listOf("0 mm", "${k * 30} mm", "0 mm"),
        )
        val hole = ExtrudeFeature(
            ProfileDefinition.Circle("3 mm"),
            "30 mm",
            origin = listOf("5 mm", "${k * 30 + 10} mm", "-10 mm"),
            operation = Operation.Cut(),
        )
        val (holed, cut) = part.adding("plate ${k + 1}", plate).first.adding("hole ${k + 1}", hole)
        holed.adding("holes ${k + 1}", PatternFeature(cut, Placement.Along(Axis.X, "8 mm"), "4", Operation.Cut())).first
    }

    private fun Part.extrusion(id: Int, change: (ExtrudeFeature) -> ExtrudeFeature): Part =
        updating(FeatureId("F$id")) { it.copy(definition = change(it.definition as ExtrudeFeature)) }

    private fun Part.count(id: Int, count: Int): Part =
        updating(FeatureId("F$id")) { it.copy(definition = (it.definition as PatternFeature).copy(count = "$count")) }

    /** How many features [evaluator] computes anew for [part]. */
    private fun computed(evaluator: Evaluator, part: Part): Int {
        val before = evaluator.computations
        assertEquals(emptyList(), evaluator.evaluate(part).problems)
        return evaluator.computations - before
    }

    private fun volumes(evaluation: Evaluation): Map<String, Double> = evaluation.solids.entries.associate { (id, body) ->
        id.value to
            body.properties.volume
    }

    /** What [warm] makes of [part] after the edits it has seen is what a fresh evaluator makes of it. */
    private fun assertAsFresh(warm: Evaluator, part: Part, what: String) {
        val (kept, fresh) = volumes(warm.evaluate(part)) to volumes(Evaluator().evaluate(part))
        assertEquals(fresh.keys, kept.keys, "$what: the same volumes")
        fresh.forEach { (id, volume) ->
            assertTrue(abs(volume - kept.getValue(id)) <= 1e-9 * volume, "$what: $id is $volume afresh, ${kept.getValue(id)} kept")
        }
    }

    @Test
    fun anEditComputesOnlyTheFeaturesItReaches() {
        val part = plates()
        val evaluator = Evaluator()
        assertEquals(15, computed(evaluator, part), "every feature the first time")
        // The middle plate thicker: itself, and the hole and the pattern that cut it. The other plates' cuts lie clear of it.
        val thicker = part.extrusion(7) { it.copy(distance = "12 mm") }
        assertEquals(3, computed(evaluator, thicker), "a plate made thicker")
        assertAsFresh(evaluator, thicker, "a plate made thicker")
        // One pattern a hole fewer: that pattern alone.
        val fewer = thicker.count(15, 3)
        assertEquals(1, computed(evaluator, fewer), "a pattern's count")
        assertAsFresh(evaluator, fewer, "a pattern's count")
        // Undone, nothing is computed: what stood before each edit still stands, some evaluations back.
        assertEquals(0, computed(evaluator, thicker), "the count's edit undone")
        assertEquals(0, computed(evaluator, part), "the thickness's edit undone")
        assertEquals(0, computed(evaluator, fewer), "both done again")
    }

    @Test
    fun aCutIsComputedAnewWhenAVolumeItLayClearOfComesIntoItsWay() {
        val part = plates(3)
        val evaluator = Evaluator()
        evaluator.evaluate(part)
        // The second plate moved over the first: the first plate's hole and pattern now meet it too.
        val moved = part.extrusion(4) { it.copy(origin = listOf("0 mm", "5 mm", "0 mm")) }
        assertAsFresh(evaluator, moved, "a plate moved into another's cuts")
        // And moved back, each cut is as it was.
        assertEquals(0, computed(evaluator, part), "the plate moved back")
        assertAsFresh(evaluator, part, "the plate moved back")
        // A plate grown until it reaches the next plate's cuts, which had lain clear of it.
        val grown = part.extrusion(1) { it.copy(profile = ProfileDefinition.Rectangle("34 mm", "45 mm")) }
        assertAsFresh(evaluator, grown, "a plate grown into the next one's cuts")
    }

    private fun Part.apart(name: String, y: String): Part =
        adding(name, ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "10 mm", origin = listOf("0 mm", y, "0 mm"))).first

    /** Each feature's targets as [evaluation] tells them, by the feature. */
    private fun targets(evaluation: Evaluation) = evaluation.outcomes.keys.associateWith { evaluation.targetsOf(it)?.decisions }

    @Test
    fun aVolumeMadeApartComputesItselfAloneAndEveryCutStillTellsOfIt() {
        val part = plates()
        val evaluator = Evaluator()
        evaluator.evaluate(part)
        val more = part.apart("extra", "-40 mm")
        assertEquals(1, computed(evaluator, more), "the new volume, and no cut that lies clear of it")
        assertAsFresh(evaluator, more, "a volume made apart")
        assertEquals(targets(Evaluator().evaluate(more)), targets(evaluator.evaluate(more)), "each cut lists it, as lying apart")
        // Taken away again, nothing is computed and no cut lists it.
        assertEquals(0, computed(evaluator, part), "the volume taken away")
        assertEquals(targets(Evaluator().evaluate(part)), targets(evaluator.evaluate(part)))
        // Made in the way of the first plate's holes, they are computed anew and cut it too.
        val inTheWay = part.apart("in the way", "5 mm")
        assertAsFresh(evaluator, inTheWay, "a volume made in the way of cuts")
        assertEquals(targets(Evaluator().evaluate(inTheWay)), targets(evaluator.evaluate(inTheWay)))
    }

    @Test
    fun aChangeOfOrderComputesOnlyWhatItPutsInAnotherOrder() {
        val part = plates()
        val evaluator = Evaluator()
        evaluator.evaluate(part)
        // The first plate after its own hole and pattern: they no longer cut it, and no other cut is touched.
        val later = part.updating(FeatureId("F1")) { it.copy(priority = 5) }
        assertEquals(2, computed(evaluator, later), "a plate given a later place")
        assertAsFresh(evaluator, later, "a plate given a later place")
        // A plate put in an element of its own is made there first, as it was made before: nothing is computed anew.
        val (with, element) = part.addingElement("own")
        val grouped = with.updating(FeatureId("F13")) { it.copy(element = element) }
        assertEquals(0, computed(evaluator, grouped), "a plate put in an element")
        assertAsFresh(evaluator, grouped, "a plate put in an element")
    }

    @Test
    fun anEditOfOneVolumeLeavesTheChamferShellAndDraftOfOthersAlone() {
        val chamfer = BlendFeature(emptyList(), "1 mm", BlendShape.CHAMFER, bodies = listOf(BodyId("F16")))
        val part = plates().apart("block", "-40 mm").apart("cup", "-80 mm")
            .adding("chamfer", chamfer).first
            .adding("shell", ShellFeature("1 mm", listOf(FaceReference("F17.top")))).first
        val evaluator = Evaluator()
        assertEquals(19, computed(evaluator, part))
        // The middle plate thicker: itself, its hole and its pattern; the block's chamfer and the cup's shell stand.
        val thicker = part.extrusion(7) { it.copy(distance = "12 mm") }
        assertEquals(3, computed(evaluator, thicker), "a plate made thicker beside a chamfered block and a shelled cup")
        assertAsFresh(evaluator, thicker, "a plate made thicker")
        // The chamfered block itself edited: it and its chamfer.
        val wider = thicker.extrusion(16) { it.copy(profile = ProfileDefinition.Rectangle("12 mm", "10 mm")) }
        assertEquals(2, computed(evaluator, wider), "the chamfered block made wider")
        assertAsFresh(evaluator, wider, "the chamfered block made wider")
    }
}
