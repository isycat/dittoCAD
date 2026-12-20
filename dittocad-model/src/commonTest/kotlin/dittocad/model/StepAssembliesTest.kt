package dittocad.model

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.AssemblyUse
import dittocad.exchange.step.SolidUse
import dittocad.exchange.step.StepSplit
import dittocad.exchange.step.numbers
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Part
import dittocad.model.document.PartLink
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.exchange.StepDocuments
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
        assertEquals(listOf("Plate", "Peg", "Peg 2"), document.parts.map { it.name })
        assertEquals(emptyList(), document.joints, "each part stands where the file puts it, held by nothing")
        assertTrue(document.parts.flatMap { it.elements }.isEmpty(), "no composite element stands for a product")
        val (peg, again) = document.parts[1] to document.parts[2]
        assertEquals(PartLink(peg.id), again.link, "the peg used again is a linked instance of its first use")
        assertEquals(emptyList(), evaluator.evaluate(document, again.id).problems)
        // As though the file's own placing were imported again, a copy of its own.
        val copied = peg.adding("Peg 2", ImportedFeature("Kit.step", PackedText.of(solids[1].step), turned.numbers())).let { (part, id) ->
            evaluator.evaluate(document.updatingPart(peg.id) { part }, peg.id).bodies.getValue(BodyId.of(id))
        }
        val placed = Joining.placementOf(document, again.id)
        val bounds = evaluator.evaluate(document, again.id).bodies.values.single().bounds.corners.map(placed::point)
        val min = Vec3(bounds.minOf { it.x }, bounds.minOf { it.y }, bounds.minOf { it.z })
        val max = Vec3(bounds.maxOf { it.x }, bounds.maxOf { it.y }, bounds.maxOf { it.z })
        assertTrue(copied.bounds.min.distanceTo(min) < 1e-6, "${copied.bounds} against $min")
        assertTrue(copied.bounds.max.distanceTo(max) < 1e-6, "${copied.bounds} against $max")
    }

    /**
     * A product the file places away from the assembly's origin opens as a part standing there: its origin, where the
     * move handle of the part stands, is the product's origin as the file writes it, its solids in the product's own
     * coordinates. Before, the part stood at the assembly's origin and its solid carried the whole placing, so the handle
     * of a car's tyre stood under the car's floor, two hundred millimetres from the tyre.
     */
    @Test
    fun aPartStandsWhereTheFilePlacesItsProduct() {
        val placed = listOf(
            SolidUse("Plate", solids[0].step, Transform.IDENTITY, solid = 1, occurrence = "1"),
            SolidUse("Peg", solids[1].step, turned, solid = 2, occurrence = "2"),
        )
        val document = assertNotNull(assemblyOf(placed, "Kit.step"))
        val peg = document.parts.single { it.name == "Peg" }
        val at = Joining.placementOf(document, peg.id)
        assertTrue(
            at.translation.distanceTo(turned.translation) < 1e-9,
            "the peg's origin ${at.translation}, the file's ${turned.translation}",
        )
        assertTrue(at.direction(Vec3.X).distanceTo(turned.direction(Vec3.X)) < 1e-9, "the peg's x axis ${at.direction(Vec3.X)}")
        // Its solid in the product's own coordinates, and where the file puts it once placed.
        val own = evaluator.evaluate(document, peg.id).bodies.values.single().bounds
        val alone = ImportedFeature("Kit.step", PackedText.of(solids[1].step))
        val unplaced = evaluator.evaluate(Part(name = "Kit").adding("Peg", alone).first)
            .bodies.values.single().bounds
        assertTrue(own.min.distanceTo(unplaced.min) < 1e-6 && own.max.distanceTo(unplaced.max) < 1e-6, "$own against $unplaced")
    }

    /** Regression case 460: sub-assemblies open as assemblies, nested as the file nests them, never as composite elements. */
    @Test
    fun subAssembliesAreAssembliesNestedAsTheFileNestsThem() {
        val leg = AssemblyUse("leg-1", "Leg")
        val foot = AssemblyUse("leg-1/foot-1", "Foot")
        val nested = listOf(
            SolidUse("Plate", solids[0].step, Transform.IDENTITY, solid = 1, occurrence = "1"),
            SolidUse("Peg", solids[1].step, Transform.IDENTITY, listOf(leg), solid = 2, occurrence = "leg-1/2"),
            SolidUse("Peg 2", solids[1].step, turned, listOf(leg, foot), solid = 2, occurrence = "leg-1/foot-1/2"),
        )
        val document = assertNotNull(assemblyOf(nested, "Kit.step"))
        val (legs, feet) = document.assemblies.partition { it.parent == null }
        assertEquals(listOf("Leg"), legs.map { it.name })
        assertEquals(listOf("Foot"), feet.map { it.name })
        assertEquals(legs.single().id, feet.single().parent)
        assertEquals(listOf(null, legs.single().id, feet.single().id), document.parts.map { it.assembly })
        assertTrue(document.parts.flatMap { it.elements }.isEmpty())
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
            val unmoved = joined.placements.all { (part, at) -> at == Joining.placementOf(document, part) }
            assertTrue(unmoved, "$count parts, each where the file put it")
            assertEquals(
                (1..count).map { 20.0 * it },
                document.parts.map { Joining.placementOf(document, it.id).translation.x },
                "each part's origin where the file places its product",
            )
            assertEquals(Transform.IDENTITY, Transform.IDENTITY.inverse(), "seen from one another, none moved")
        }
    }

    @Test
    fun aFileOfOneProductOpensAsOnePart() {
        assertNull(assemblyOf(uses.take(1), "Kit.step"))
    }
}
