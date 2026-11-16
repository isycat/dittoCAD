package dittocad.model

import dittocad.exchange.step.SolidUse
import dittocad.exchange.step.StepSplit
import dittocad.exchange.step.numbers
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.InstanceFeature
import dittocad.model.document.JointKind
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.exchange.StepDocuments
import dittocad.model.exchange.anglesOf
import dittocad.model.exchange.assemblyOf
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A STEP assembly opens as another app open one, which nest no parts (owner, 2026-11-16): a part for each
 * product, held where it stands, and each product used again a linked instance of its first use.
 */
class StepAssembliesTest {
    private val evaluator = Evaluator()

    /** A plate's solid and a peg's, each as a STEP file of its own. */
    private val solids = Document.of(
        Part(name = "Kit")
            .adding("Plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "6 mm")).first
            .adding(
                "Peg",
                ExtrudeFeature(ProfileDefinition.Rectangle("8 mm", "8 mm"), "20 mm", origin = listOf("50 mm", "0 mm", "0 mm")),
            ).first,
    ).let { StepSplit.of(StepDocuments.write(it, "Kit", evaluator, "2026-11-16T00:00:00Z", embed = false), "Kit") }

    private val turned = Transform.translation(Vec3(100.0, 20.0, 0.0)) after Transform.rotation(Vec3.Z, PI / 2)

    private val uses = listOf(
        SolidUse("Plate", solids[0].step, Transform.IDENTITY, solid = 1, occurrence = "1"),
        SolidUse("Peg", solids[1].step, Transform.IDENTITY, solid = 2, occurrence = "2"),
        SolidUse("Peg 2", solids[1].step, turned, solid = 2, occurrence = "3"),
    )

    @Test
    fun eachProductIsAPartItsRepeatsLinkedInstancesOfItsFirst() {
        val document = assertNotNull(assemblyOf(uses, "Kit.step"))
        assertEquals(listOf("Plate", "Peg"), document.parts.map { it.name })
        val joint = document.joints.single()
        assertEquals(JointKind.FIXED, joint.holds)
        assertTrue(joint.a.isOrigin && joint.b.isOrigin, "held at their origins, where the file puts them")
        val peg = document.parts[1]
        val instance = peg.features.single { it.definition is InstanceFeature }
        assertEquals("Peg 2", instance.name)
        val evaluation = evaluator.evaluate(document, peg.id)
        assertEquals(emptyList(), evaluation.problems)
        // As though the file's own placing were imported again, a copy of its own.
        val copied = peg.adding("Peg 2", ImportedFeature("Kit.step", solids[1].step, turned.numbers())).let { (part, id) ->
            evaluator.evaluate(document.updatingPart(peg.id) { part }, peg.id).bodies.getValue(BodyId.of(id))
        }
        val placed = evaluation.bodies.entries.single { it.key.creator == instance.id }.value
        assertTrue(copied.bounds.min.distanceTo(placed.bounds.min) < 1e-6, "${copied.bounds} against ${placed.bounds}")
        assertTrue(copied.bounds.max.distanceTo(placed.bounds.max) < 1e-6, "${copied.bounds} against ${placed.bounds}")
    }

    /**
     * An assembly of hundreds of products is placed at once, each part exactly where it stands, so the view draws every
     * part's bodies as made, moving none (Wabeco, 29 products, was never drawn while its joints were solved part by part).
     */
    @Test
    fun hundredsOfProductsArePlacedAtOnceWhereTheyStand() {
        for (count in listOf(30, 100, 500)) {
            val many = (1..count).map {
                SolidUse("Plate $it", solids[0].step, Transform.translation(Vec3(20.0 * it, 0.0, 0.0)), solid = it, occurrence = "$it")
            }
            val document = assertNotNull(assemblyOf(many, "Kit.step"))
            assertEquals(count, document.parts.size)
            val joined = Joining.placed(document, { emptyList() }, emptyMap())
            assertEquals(emptyMap(), joined.problems)
            assertTrue(joined.placements.values.all { it == Transform.IDENTITY }, "$count parts, each where the file put it")
            assertEquals(Transform.IDENTITY, Transform.IDENTITY.inverse(), "seen from one another, none moved")
        }
    }

    @Test
    fun aFileOfOneProductOpensAsOnePart() {
        assertNull(assemblyOf(uses.take(1), "Kit.step"))
    }

    @Test
    fun aTurnIsTakenAboutXThenYThenZ() {
        listOf(Vec3(0.3, -1.2, 2.5), Vec3(0.0, PI / 2, 0.7), Vec3(-2.0, -PI / 2, 1.0), Vec3(PI, 0.0, 0.0)).forEach { (a, b, c) ->
            val motion = Transform.rotation(Vec3.Z, c) after Transform.rotation(Vec3.Y, b) after Transform.rotation(Vec3.X, a)
            val (x, y, z) = anglesOf(motion).map { it * PI / 180.0 }
            val again = Transform.rotation(Vec3.Z, z) after Transform.rotation(Vec3.Y, y) after Transform.rotation(Vec3.X, x)
            listOf(Vec3.X, Vec3.Y, Vec3.Z).forEach { axis ->
                assertTrue(motion.direction(axis).distanceTo(again.direction(axis)) < 1e-9, "$a $b $c: $axis")
            }
        }
    }
}
