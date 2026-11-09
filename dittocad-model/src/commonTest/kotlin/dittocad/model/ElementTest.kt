package dittocad.model

import dittocad.kernel.check.MassProperties
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A bracket composed of elements: a plate, a boss element of a disc with a bore through it, and slots cut through the
 * plate. Each element's features act on its own bodies; the features around it act on them as on any other.
 */
class ElementTest {
    private val plate = BodyId("F1")
    private val disc = BodyId("F2")
    private val boss = ElementId("E1")

    private fun bracket(): Part {
        val (withBoss, boss) = Part().withParameter("thickness", "8 mm").addingElement("boss")
        return withBoss
            .adding("plate", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("60 mm", "40 mm"), "thickness")).first
            .adding(
                "disc",
                FeatureDefinition.Extrude(ProfileDefinition.Circle("10 mm"), "20 mm", origin = listOf("30 mm", "20 mm", "thickness")),
                element = boss,
            ).first
            // The bore runs on down through where the plate is: only the boss is the element's to cut.
            .adding(
                "bore",
                FeatureDefinition.Extrude(
                    ProfileDefinition.Circle("5 mm"),
                    "-30 mm",
                    origin = listOf("30 mm", "20 mm", "thickness + 20 mm"),
                    operation = Operation.Cut(),
                ),
                element = boss,
            ).first
            .adding(
                "slots",
                FeatureDefinition.Extrude(
                    ProfileDefinition.Rectangle("6 mm", "24 mm"),
                    "-thickness",
                    origin = listOf("6 mm", "8 mm", "thickness"),
                    operation = Operation.Cut(),
                ),
            ).first
    }

    /** A cut from outside the boss that clips the disc's side, above the plate. */
    private fun notched(document: Part) = document.adding(
        "notch",
        FeatureDefinition.Extrude(
            ProfileDefinition.Rectangle("4 mm", "30 mm"),
            "-10 mm",
            origin = listOf("38 mm", "5 mm", "28 mm"),
            operation = Operation.Cut(),
        ),
    ).first

    private val discVolume = PI * (10.0 * 10.0 - 5.0 * 5.0) * 20.0
    private val plateVolume = 60.0 * 40.0 * 8.0 - 6.0 * 24.0 * 8.0

    @Test
    fun aCutInsideAnElementReachesOnlyTheElementsOwnBodies() {
        val evaluation = Evaluator().evaluate(bracket())
        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems}")
        assertEquals(listOf(disc), evaluation.targetsOf(FeatureId("F3"))?.decisions?.map { it.body }, "the bore considers the disc alone")
        assertNear(plateVolume, MassProperties.of(evaluation.bodies.getValue(plate)).volume, "the plate under the bore stays whole")
        assertNear(discVolume, MassProperties.of(evaluation.bodies.getValue(disc)).volume, "the bore goes through the disc")
        assertEquals(
            listOf(FeatureId("F2"), FeatureId("F3"), FeatureId("F1"), FeatureId("F4")),
            evaluation.order,
            "the element applies before the part's own features",
        )
    }

    @Test
    fun aCutAroundAnElementReachesItsBodiesAndTheElementKeepsItsOwnResult() {
        val evaluation = Evaluator().evaluate(notched(bracket()))
        assertEquals(listOf(disc), evaluation.targetsOf(FeatureId("F5"))?.targets)
        val own = MassProperties.of(evaluation.elementBodies.getValue(boss).getValue(disc)).volume
        val cut = MassProperties.of(evaluation.bodies.getValue(disc)).volume
        assertNear(discVolume, own, "the element's own result is before the notch")
        assertTrue(cut < own - 1.0, "the part's disc is notched: $cut against $own")
    }

    @Test
    fun anEditOutsideAnElementDoesNotRecomputeIt() {
        val evaluator = Evaluator()
        val document = bracket()
        evaluator.evaluate(document)
        val before = evaluator.computations
        evaluator.evaluate(document.withParameter("thickness", "8 mm").updating(FeatureId("F1")) { it.copy(name = "base") })
        assertEquals(before, evaluator.computations, "renaming the plate recomputes nothing")
        val widened = document.updating(FeatureId("F1")) {
            it.copy(definition = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness"))
        }
        evaluator.evaluate(widened)
        assertEquals(before + 2, evaluator.computations, "the plate and the slots through it, and nothing in the boss")
        val thicker = widened.withParameter("thickness", "10 mm")
        evaluator.evaluate(thicker)
        assertEquals(before + 2 + 4, evaluator.computations, "the boss reads the thickness, so it is computed again")
    }

    @Test
    fun removingAnElementRemovesWhatItIsComposedOf() {
        val (nested, inner) = bracket().addingElement("inner", boss)
        val document = nested.adding("pin", FeatureDefinition.Extrude(ProfileDefinition.Circle("1 mm"), "5 mm"), element = inner).first
        assertEquals(setOf(boss, inner), document.within(boss))
        assertEquals(listOf(boss), document.ancestors(inner))
        val removed = document.removingElement(boss)
        assertEquals(emptyList(), removed.elements)
        assertEquals(listOf("plate", "slots"), removed.features.map { it.name })
    }

    @Test
    fun aVersionOnePartReadsAsThePartsOwnFeaturesAndSavesAsVersionTwo() {
        val written = """
            {
                "version": 1,
                "features": [
                    {
                        "id": "F1",
                        "name": "plate",
                        "definition": {
                            "kind": "extrude",
                            "profile": { "kind": "rectangle", "width": "60 mm", "height": "40 mm" },
                            "distance": "8 mm"
                        }
                    }
                ],
                "nextFeature": 2
            }
        """.trimIndent()
        val read = DocumentFormat.decode(written)
        assertEquals(Document.VERSION, read.version)
        val document = read.parts.single()
        assertEquals(null, document.features.single().element)
        assertEquals(emptyList(), document.elements)
        assertEquals(document, DocumentFormat.decode(DocumentFormat.encode(Document.of(document))).parts.single())
        assertNear(19200.0, MassProperties.of(Evaluator().evaluate(document).bodies.getValue(plate)).volume, "it evaluates as before")
    }

    private fun assertNear(expected: Double, actual: Double, what: String) {
        assertTrue(abs(expected - actual) <= 1e-6 * expected, "$what: expected $expected, got $actual")
    }
}
