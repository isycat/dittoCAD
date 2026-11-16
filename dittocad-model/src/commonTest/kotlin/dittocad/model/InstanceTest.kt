package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.InstanceFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.followedOriginalOf
import dittocad.model.evaluation.instancing
import dittocad.model.evaluation.originalOf
import dittocad.model.evaluation.unlinkingInstance
import dittocad.model.evaluation.whyNotUnlinkable
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Linked instances (owner, 2026-11-16): an element's volumes placed again, following every edit of the element, an edit
 * made on a copy's face made on the original's, and unlinked into a copy of the element's own.
 */
class InstanceTest {
    private val lug = ElementId("E1")

    /** A lug element at (10, 0, 0): a 10 × 10 × 4 mm plate and a 4 mm pin 6 mm tall on it, added together. */
    private fun lug(): Part {
        val (start, element) = Part().addingElement("lug")
        val placed = start.copy(elements = start.elements.map { it.copy(origin = listOf("10 mm", "0 mm", "0 mm")) })
        return placed
            .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "4 mm"), element = element).first
            .adding(
                "pin",
                ExtrudeFeature(ProfileDefinition.Circle("2 mm"), "6 mm", origin = listOf("5 mm", "5 mm", "4 mm")),
                element = element,
            ).first
    }

    private fun evaluate(part: Part): Evaluation = Evaluator().evaluate(part).also { assertEquals(emptyList(), it.problems) }

    private val plateAndPin = 10.0 * 10.0 * 4.0 + kotlin.math.PI * 4.0 * 6.0

    @Test
    fun anInstancePlacesTheElementsVolumesAgainAndFollowsItsEdits() {
        val (part, instance) = lug().instancing(lug, "lug 2", listOf("30 mm", "0 mm", "0 mm"))
        val evaluation = evaluate(part)
        val copy = BodyId.of(instance, "F1")
        val placed = evaluation.bodies.getValue(copy)
        assertNear(Vec3(40.0, 0.0, 0.0), placed.bounds.min, "30 mm on from the element")
        assertNear(plateAndPin, MassProperties.of(placed).volume, "the plate and the pin as one")
        val thicker = part.updating(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "5 mm")) }
        // A millimetre thicker, the plate takes in a millimetre of the pin.
        val followed = plateAndPin + 100.0 - kotlin.math.PI * 4.0
        assertNear(followed, MassProperties.of(evaluate(thicker).bodies.getValue(copy)).volume, "it follows the element")
        assertEquals(part, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single(), "saved as it is")
    }

    @Test
    fun aTurnedInstanceTurnsAboutTheElementsOrigin() {
        val (part, instance) = lug().instancing(lug, "lug 2", listOf("0 mm", "0 mm", "0 mm"))
        val turned = part.updating(instance) {
            it.copy(definition = (it.definition as InstanceFeature).copy(angles = listOf("0 deg", "0 deg", "90 deg")))
        }
        val bounds = evaluate(turned).bodies.getValue(BodyId.of(instance, "F1")).bounds
        assertNear(Vec3(0.0, 0.0, 0.0), bounds.min, "a quarter turn about Z through (10, 0, 0)")
        assertNear(Vec3(10.0, 10.0, 10.0), bounds.max, "the pin stands as tall")
        assertEquals("it is turned, and an element cannot be turned yet", turned.whyNotUnlinkable(instance))
    }

    @Test
    fun anInstanceThatCutsTakesItsElementsShapeOutOfWhatItMeets() {
        val (withBlock, _) = lug().adding(
            "block",
            ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "20 mm", origin = listOf("50 mm", "0 mm", "0 mm")),
        )
        val (part, instance) = withBlock.instancing(lug, "pocket", listOf("40 mm", "5 mm", "16 mm"))
        val cutting = part.updating(instance) { it.copy(definition = (it.definition as InstanceFeature).copy(operation = Operation.Cut())) }
        val evaluation = evaluate(cutting)
        val block = evaluation.bodies.getValue(BodyId("F3"))
        assertNear(
            20.0 * 20.0 * 20.0 - 10.0 * 10.0 * 4.0,
            MassProperties.of(block).volume,
            "the plate's shape cut from the top; the pin stands clear above",
        )
    }

    @Test
    fun anInstanceOfAnElementWithNothingSaysSo() {
        val (empty, element) = Part().addingElement("empty")
        val (part, instance) = empty.instancing(element, "nothing", listOf("0 mm", "0 mm", "0 mm"))
        val outcome = Evaluator().evaluate(part).outcomes.getValue(instance)
        assertIs<FeatureOutcome.Failed>(outcome)
        assertTrue("makes no volume" in outcome.problem.message, outcome.problem.message)
    }

    @Test
    fun aCopysFaceLeadsToTheOriginalsThroughCopiesOfCopies() {
        val (part, instance) = lug().instancing(lug, "lug 2", listOf("30 mm", "0 mm", "0 mm"))
        val face = FaceName("${instance.value}.F1.top")
        assertEquals(FaceName("F1.top"), part.originalOf(face))
        assertEquals(FaceName("F1.top"), part.followedOriginalOf(face), "an instance follows every edit of its element")
        val (patterned, pattern) = part.adding("row", PatternFeature(FeatureId("F1"), Placement.Along(), "3"))
        assertEquals(FaceName("F1.top"), patterned.originalOf(FaceName("${pattern.value}.2.F1.top")))
        assertNull(patterned.followedOriginalOf(FaceName("${pattern.value}.2.F1.top")), "a feature's copies follow only its sizes")
        val (mirrored, mirror) = patterned.adding("other side", MirrorFeature(FeatureId("F1"), body = BodyId("F1")))
        val deep = FaceName("${mirror.value}.${pattern.value}.2.F1.top")
        assertEquals(FaceName("F1.top"), mirrored.originalOf(deep), "a mirror of a pattern's copy leads back to the plate")
        assertEquals(FaceName("F1.top"), mirrored.originalOf(FaceName("F1.top")), "an original is its own")
    }

    @Test
    fun unlinkedAnInstanceIsACopyOfItsElementStandingWhereItStood() {
        val (part, instance) = lug().instancing(lug, "lug 2", listOf("30 mm", "0 mm", "0 mm"))
        val before = evaluate(part).bodies.getValue(BodyId.of(instance, "F1"))
        val (unlinked, copy) = assertNotNull(part.unlinkingInstance(instance))
        assertNull(unlinked.featureOrNull(instance), "the instance is gone")
        val element = unlinked.element(copy)
        assertEquals("lug 2", element.name)
        assertEquals(listOf("10 mm + (30 mm)", "0 mm", "0 mm"), element.origin, "where the instance stood")
        val features = unlinked.features.filter { it.element == copy }
        assertEquals(2, features.size, "the plate and the pin, copied")
        val evaluation = evaluate(unlinked)
        val after = evaluation.bodies.getValue(BodyId(features.first().id.value))
        assertNear(before.bounds.min, after.bounds.min, "the copy stands where the instance stood")
        assertNear(MassProperties.of(before).volume, MassProperties.of(after).volume, "and is as big")
        val thicker = unlinked.updating(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "5 mm")) }
        assertNear(
            plateAndPin,
            MassProperties.of(evaluate(thicker).bodies.getValue(BodyId(features.first().id.value))).volume,
            "and no longer follows it",
        )
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue(expected.distanceTo(actual) <= 1e-6, "$what: expected $expected, got $actual")
}
