package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.followedOriginalOf
import dittocad.model.evaluation.instancing
import dittocad.model.evaluation.originalOf
import dittocad.model.evaluation.unlinkingInstance
import dittocad.model.evaluation.whyNotUnlinkable
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Linked instances (owner, 2026-11-16): an instance is an element as its source is, linked to it, never a kind of its
 * own (); it stands for all the source holds, every volume the same as the
 * source's but for where it stands, follows every edit of it, and is unlinked into a copy of its own.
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

    /** The instance's volumes are the source's, every one, moved by [by] and otherwise the same, vertex for vertex. */
    private fun assertSameBut(evaluation: Evaluation, source: ElementId, instance: ElementId, by: Vec3) {
        val originals = evaluation.elementBodies.getValue(source)
        val copies = evaluation.bodies.filterKeys { it.creator.value == instance.value }
        assertEquals(originals.size, copies.size, "a volume for each of the source's: ${copies.keys} for ${originals.keys}")
        originals.forEach { (id, original) ->
            val copy = assertNotNull(copies[BodyId.of(FeatureId(instance.value), id.value)], "a copy of $id")
            assertEquals(original.faces.size, copy.faces.size, "$id: as many faces")
            assertNear(MassProperties.of(original).volume, MassProperties.of(copy).volume, "$id: as big")
            val there = vertices(original).map { it + by }
            val here = vertices(copy)
            assertEquals(there.size, here.size, "$id: as many corners")
            there.forEach { point -> assertTrue(here.any { it.distanceTo(point) <= 1e-6 }, "$id: a corner at $point") }
        }
    }

    private fun vertices(body: Body): List<Vec3> = body.vertices.map { it.position }

    @Test
    fun anInstanceIsAnElementLinkedToItsSourceAndMakesTheSameVolumes() {
        val (part, instance) = lug().instancing(lug, "lug 2", listOf("30 mm", "0 mm", "0 mm"))
        val element = part.element(instance)
        assertEquals(lug, element.link?.source, "an element, linked")
        assertTrue(part.features.none { it.element == instance }, "it holds nothing of its own")
        val evaluation = evaluate(part)
        assertSameBut(evaluation, lug, instance, Vec3(30.0, 0.0, 0.0))
        assertEquals(part, DocumentFormat.decode(DocumentFormat.encode(Document.of(part))).parts.single(), "saved as it is")
    }

    @Test
    fun anInstanceFollowsEveryEditAndDragOfItsSource() {
        val (part, instance) = lug().instancing(lug, "lug 2", listOf("30 mm", "0 mm", "0 mm"))
        val thicker = part.updating(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "5 mm")) }
        assertSameBut(evaluate(thicker), lug, instance, Vec3(30.0, 0.0, 0.0))
        // A drag of the pin, as the move handles write it, and of the source itself: the instance stays where it stands.
        val dragged = thicker.updating(FeatureId("F2")) {
            it.copy(definition = (it.definition as ExtrudeFeature).copy(origin = listOf("2.5 mm", "7 mm", "4 mm")))
        }
        assertSameBut(evaluate(dragged), lug, instance, Vec3(30.0, 0.0, 0.0))
        val sourceMoved = dragged.copy(
            elements = dragged.elements.map {
                if (it.id ==
                    lug
                ) {
                    it.copy(origin = listOf("15 mm", "0 mm", "0 mm"))
                } else {
                    it
                }
            },
        )
        assertSameBut(evaluate(sourceMoved), lug, instance, Vec3(25.0, 0.0, 0.0))
        // The instance moved alone.
        val instanceMoved = sourceMoved.copy(
            elements = sourceMoved.elements.map { if (it.id == instance) it.copy(origin = listOf("40 mm", "5 mm", "0 mm")) else it },
        )
        assertSameBut(evaluate(instanceMoved), lug, instance, Vec3(25.0, 5.0, 0.0))
    }

    @Test
    fun anInstanceOfACompositeStandsForItsWholeHierarchy() {
        // The lug holds a boss element, which holds a post: three levels, every volume of which the instance stands for.
        val (withBoss, boss) = lug().addingElement("boss", lug)
        val nested = withBoss.copy(
            elements = withBoss.elements.map {
                if (it.id ==
                    boss
                ) {
                    it.copy(origin = listOf("0 mm", "20 mm", "0 mm"))
                } else {
                    it
                }
            },
        )
            .adding("post", ExtrudeFeature(ProfileDefinition.Rectangle("4 mm", "4 mm"), "8 mm"), element = boss).first
        val (part, instance) = nested.copy(
            elements = nested.elements.map { if (it.id == lug) it.copy(joined = false) else it },
        ).instancing(lug, "lug 2", listOf("0 mm", "40 mm", "0 mm"))
        val evaluation = evaluate(part)
        assertTrue(evaluation.elementBodies.getValue(lug).size >= 2, "the lug's own volumes and its boss's apart")
        assertSameBut(evaluation, lug, instance, Vec3(0.0, 40.0, 0.0))
        val taller = part.updating(FeatureId("F3")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "12 mm")) }
        assertSameBut(evaluate(taller), lug, instance, Vec3(0.0, 40.0, 0.0))
    }

    @Test
    fun aTurnedInstanceTurnsAboutItsOwnOrigin() {
        val (part, instance) = lug().instancing(lug, "lug 2", listOf("0 mm", "0 mm", "0 mm"))
        val turned = part.copy(
            elements = part.elements.map {
                if (it.id == instance) it.copy(link = it.link?.copy(angles = listOf("0 deg", "0 deg", "90 deg"))) else it
            },
        )
        val bounds = evaluate(turned).bodies.getValue(BodyId.of(FeatureId(instance.value), "F1")).bounds
        assertNear(Vec3(0.0, 0.0, 0.0), bounds.min, "a quarter turn about Z through (10, 0, 0)")
        assertNear(Vec3(10.0, 10.0, 10.0), bounds.max, "the pin stands as tall")
        assertEquals("it is turned, and an element cannot be turned yet", turned.whyNotUnlinkable(instance))
    }

    @Test
    fun anInstanceOfWhatHoldsItSaysSo() {
        val (part, instance) = lug().instancing(lug, "inner", listOf("0 mm", "0 mm", "0 mm"))
        val inside = part.copy(elements = part.elements.map { if (it.id == instance) it.copy(parent = lug) else it })
        val problems = Evaluator().evaluate(inside).problems
        assertTrue(problems.any { "instance of what holds it" in it.message }, "$problems")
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
    fun unlinkedAnInstanceHoldsACopyOfItsSourceStandingWhereItStood() {
        val (part, instance) = lug().instancing(lug, "lug 2", listOf("30 mm", "0 mm", "0 mm"))
        val before = evaluate(part).bodies.getValue(BodyId.of(FeatureId(instance.value), "F1"))
        val unlinked = assertNotNull(part.unlinkingInstance(instance))
        val element = unlinked.element(instance)
        assertNull(element.link, "no longer linked")
        assertEquals("lug 2", element.name)
        val features = unlinked.features.filter { it.element == instance }
        assertEquals(2, features.size, "the plate and the pin, copied")
        val after = evaluate(unlinked).bodies.getValue(BodyId(features.first().id.value))
        assertNear(before.bounds.min, after.bounds.min, "the copy stands where the instance stood")
        assertNear(MassProperties.of(before).volume, MassProperties.of(after).volume, "and is as big")
        val thicker = unlinked.updating(FeatureId("F1")) { it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "5 mm")) }
        assertNear(
            plateAndPin,
            MassProperties.of(evaluate(thicker).bodies.getValue(BodyId(features.first().id.value))).volume,
            "and no longer follows it",
        )
    }

    @Test
    fun aFileWhoseInstanceWasAFeatureOpensWithItAnElementLinkedToItsSource() {
        val text = """{"version":73,"format":"${Document.FORMAT}","parts":[{"id":"P1","name":"Part 1",
            "elements":[{"id":"E1","name":"lug","origin":["10 mm","0 mm","0 mm"]}],
            "features":[
              {"id":"F1","name":"plate","element":"E1","definition":{"kind":"extrude","profile":{"kind":"rectangle","width":"10 mm","height":"10 mm"},"distance":"4 mm"}},
              {"id":"F2","name":"lug 2","definition":{"kind":"instance","element":"E1","origin":["30 mm","0 mm","0 mm"]}}
            ],"nextFeature":3,"nextElement":2}]}"""
        val part = DocumentFormat.decode(text).parts.single()
        assertTrue(part.features.none { it.name == "lug 2" }, "no feature for it")
        val instance = part.elements.single { it.name == "lug 2" }
        assertEquals(lug, instance.link?.source)
        assertSameBut(evaluate(part), lug, instance.id, Vec3(30.0, 0.0, 0.0))
    }

    private fun assertNear(expected: Double, actual: Double, what: String) =
        assertTrue(abs(expected - actual) <= 1e-6 * maxOf(1.0, abs(expected)), "$what: expected $expected, got $actual")

    private fun assertNear(expected: Vec3, actual: Vec3, what: String) =
        assertTrue(expected.distanceTo(actual) <= 1e-6, "$what: expected $expected, got $actual")
}
