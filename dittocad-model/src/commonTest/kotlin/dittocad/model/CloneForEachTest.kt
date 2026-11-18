package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureLink
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.clonesFor
import dittocad.model.evaluation.cloningForEach
import dittocad.model.evaluation.unlinkingFeature
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Report 451: clone for each on a cut makes one instance for each element it acts on, changing no geometry, all edited
 * as one.
 */
class CloneForEachTest {
    private fun block(x: String) =
        ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "10 mm", origin = listOf(x, "0 mm", "0 mm"))

    private val cut = ExtrudeFeature(
        ProfileDefinition.Rectangle("50 mm", "4 mm"),
        "30 mm",
        origin = listOf("-5 mm", "8 mm", "-10 mm"),
        operation = Operation.Cut(),
    )

    /** A plate in "left", a block in "right" whose origin stands 5 mm along x, and a cut at the part's level through both. */
    private fun part(): Part {
        val (one, left) = Part().addingElement("left")
        val (two, right) = one.addingElement("right")
        val placed = two.copy(
            elements = two.elements.map {
                if (it.id ==
                    right
                ) {
                    it.copy(location = listOf("5 mm", "0 mm", "0 mm"))
                } else {
                    it
                }
            },
        )
        return placed.adding("plate", block("0 mm"), element = left).first
            .adding("block", block("20 mm"), element = right).first
            .adding("slot", cut).first
    }

    private fun volumes(part: Part) = Evaluator().evaluate(part).let { evaluation ->
        listOf("F1", "F2").map { MassProperties.of(evaluation.bodies.getValue(BodyId(it))).volume }
    }

    private fun near(expected: List<Double>, actual: List<Double>) = expected.zip(actual).all { (e, a) -> abs(e - a) <= 1e-9 * e }

    @Test
    fun aCutThroughTwoElementsBecomesALinkedCutInEachTheGeometryUnchanged() {
        val part = part()
        val before = volumes(part)
        assertTrue(before.all { it < 20.0 * 20.0 * 10.0 }, "the slot cuts both: $before")
        val evaluation = Evaluator().evaluate(part)
        val slot = part.features.last()
        assertEquals(2, assertNotNull(part.clonesFor(slot, evaluation)).size)
        val (cloned, ids) = assertNotNull(part.cloningForEach(slot.id, evaluation) { "slot 2" })
        val (source, copy) = ids.map(cloned::feature)
        assertEquals(part.elements.map { it.id }, listOf(source.element, copy.element), "one in each element")
        assertNull(source.link)
        assertEquals(FeatureLink(source.id), copy.link, "the other a linked copy")
        assertTrue(near(before, volumes(cloned)), "the geometry unchanged: ${volumes(cloned)} for $before")
        assertEquals(emptyList(), Evaluator().evaluate(cloned).problems)

        // An edit of the copy is made on both.
        val deeper = cloned.updating(copy.id) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(profile = ProfileDefinition.Rectangle("50 mm", "8 mm")))
        }
        val wider = volumes(deeper)
        assertTrue(wider.zip(before).all { (w, b) -> w < b }, "both cut wider: $wider")
        assertTrue(Evaluator().evaluate(deeper).problems.isEmpty())

        // Unlinked, the copy keeps what it was and stands where it stood, and no longer follows.
        val unlinked = deeper.unlinkingFeature(copy.id)
        assertNull(unlinked.feature(copy.id).link)
        assertTrue(near(wider, volumes(unlinked)), "unlinked, unchanged: ${volumes(unlinked)}")
        val back = unlinked.updating(source.id) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(profile = ProfileDefinition.Rectangle("50 mm", "4 mm")))
        }
        val apart = volumes(back)
        assertTrue(
            near(listOf(before[0]), listOf(apart[0])) && near(listOf(wider[1]), listOf(apart[1])),
            "the source alone changes: $apart",
        )

        val read = DocumentFormat.decode(DocumentFormat.encode(Document.of(cloned)))
        assertEquals(cloned.features.map { it.link }, read.parts.single().features.map { it.link }, "the file keeps the link")
    }

    @Test
    fun aCutInOneElementIsNotCloned() {
        val part = part().let {
            it.updating(it.features.last().id) { f ->
                f.copy(
                    definition = cut.copy(
                        origin = listOf("-5 mm", "8 mm", "-10 mm"),
                    ).copy(profile = ProfileDefinition.Rectangle("10 mm", "4 mm")),
                )
            }
        }
        assertNull(part.clonesFor(part.features.last(), Evaluator().evaluate(part)))
    }
}
