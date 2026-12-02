package dittocad.model

import dittocad.model.document.BlendFeature
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A fillet row that meets others is made with them, so what they are decides what it makes and is part of what its
 * result is kept by; but written out whole in each row's key, a part of a hundred meeting fillets kept every row's
 * definition in every other's key: 5 MB of keys for one part of the RC buggy's front suspension, growing as the square
 * of its fillets. Each row's key holds its own definition and a digest of its group's.
 */
class MeetingFilletKeysTest {
    @Test
    fun aFilletsKeyHoldsNoOtherFilletWrittenOut() {
        val top = FaceReference("F1.top")
        val sides = (0..3).map { FaceReference("F1.side$it") }
        val block = Part(name = "block").adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        val rounded = sides.foldIndexed(block) { at, part, side ->
            part.adding("round$at", BlendFeature(listOf(EdgeReference(side, top)), "2 mm")).first
        }
        val evaluator = Evaluator()
        evaluator.evaluate(rounded)
        val keys = evaluator.keptBy[rounded.id].orEmpty()
        val rows = rounded.features.filter { it.definition is BlendFeature }
        for (row in rows) {
            val own = keys.filter { it.startsWith("${row.id}|") }
            assertTrue(own.isNotEmpty(), "${row.id} is kept by a key")
            for (other in rows - row) {
                val written = other.definition.toString()
                assertTrue(own.none { written in it }, "${row.id}'s key writes out ${other.id}'s definition")
            }
        }
    }

    @Test
    fun aFilletMeetingAnotherThatChangesIsMadeAnew() {
        val top = FaceReference("F1.top")
        val sides = (0..1).map { FaceReference("F1.side$it") }
        val block = Part(name = "block").adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first
        val rounded = sides.foldIndexed(block) { at, part, side ->
            part.adding("round$at", BlendFeature(listOf(EdgeReference(side, top)), "2 mm")).first
        }
        val evaluator = Evaluator()
        evaluator.evaluate(rounded)
        val first = rounded.features.first { it.definition is BlendFeature }
        val before = evaluator.keptBy[rounded.id].orEmpty().filter { it.startsWith("${first.id}|") }.toSet()
        val last = rounded.features.last()
        val wider = BlendFeature(listOf(EdgeReference(sides[1], top)), "3 mm")
        val larger = rounded.copy(features = rounded.features.map { if (it.id == last.id) it.copy(definition = wider) else it })
        evaluator.evaluate(larger)
        val after = evaluator.keptBy[larger.id].orEmpty().filter { it.startsWith("${first.id}|") }.toSet()
        assertTrue((after - before).isNotEmpty(), "the first fillet is kept by another key once the one it meets changes")
    }
}
