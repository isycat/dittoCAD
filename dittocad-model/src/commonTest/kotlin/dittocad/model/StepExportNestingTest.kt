package dittocad.model

import dittocad.exchange.step.StepFile
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.PartLink
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.Joining
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.instancingAssembly
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A document of assemblies written as STEP keeps them: each assembly a product nested as the document nests it, and a
 * linked instance a use of its source's product, so the file opens again as the same assemblies with the same parts,
 * each where it stood, and another system sees one product used twice. Before, every part was written straight under
 * the file's own product and each instance as a product of its own.
 */
class StepExportNestingTest {
    private val evaluator = Evaluator()

    private val turned = Transform.translation(Vec3(100.0, 20.0, 0.0)) after Transform.rotation(Vec3.Z, PI / 2)

    /** A plate at the top; a leg holding a foot holding a peg; and a linked instance of the peg in the leg, turned. */
    private val document: Document = run {
        val plate = Document.of(
            Part(name = "Plate").adding("Plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "6 mm")).first,
        )
        val (withLeg, leg) = plate.addingAssembly("Leg")
        val (withFoot, foot) = withLeg.addingAssembly("Foot", leg)
        val (withPeg, peg) = withFoot.addingPart("Peg", foot)
        val shaped = withPeg.updatingPart(peg) {
            it.adding("Peg", ExtrudeFeature(ProfileDefinition.Rectangle("8 mm", "8 mm"), "20 mm")).first
        }
            .let { it.copy(places = it.places + Joining.placeOf(peg, Transform.translation(Vec3(50.0, 0.0, 6.0)))) }
        val (withAgain, again) = shaped.addingPart("Peg 2", leg)
        withAgain.updatingPart(again) { it.copy(link = PartLink(peg)) }
            .let { it.copy(places = it.places + Joining.placeOf(again, turned)) }
    }

    private fun written(document: Document) = StepDocuments.written(document, "Kit", evaluator, "2026-11-19T00:00:00Z", embed = false).text

    @Test
    fun assembliesAreWrittenNestedAndOpenAgainSo() {
        val text = written(document)
        val file = StepFile.parse(text)
        assertEquals(
            listOf("Foot", "Kit", "Leg", "Peg", "Plate"),
            file.ofType("PRODUCT").map { (it.records.getValue("PRODUCT")[1] as dittocad.exchange.step.StepValue.Text).value }.sorted(),
            "one product for each assembly and each part, the peg's once for both its uses",
        )
        assertEquals(
            5,
            file.ofType("NEXT_ASSEMBLY_USAGE_OCCURRENCE").size,
            "plate and leg in the file's product, foot and peg 2 in the leg, peg in the foot",
        )
        val opened = StepDocuments.read(text, "Kit.step").document
        val assemblies = opened.assemblies.associateBy { it.name }
        assertEquals(setOf("Leg", "Foot"), assemblies.keys)
        assertEquals(null, assemblies.getValue("Leg").parent)
        assertEquals(assemblies.getValue("Leg").id, assemblies.getValue("Foot").parent)
        val parts = opened.parts.associateBy { it.name }
        assertEquals(setOf("Plate", "Peg", "Peg 2"), parts.keys)
        assertEquals(null, parts.getValue("Plate").assembly)
        assertEquals(assemblies.getValue("Foot").id, parts.getValue("Peg").assembly)
        assertEquals(assemblies.getValue("Leg").id, parts.getValue("Peg 2").assembly)
        val (peg, again) = parts.getValue("Peg") to parts.getValue("Peg 2")
        assertTrue(
            again.link == PartLink(peg.id) || peg.link == PartLink(again.id),
            "the two uses of the peg's product open as a part and a linked instance of it: ${peg.link}, ${again.link}",
        )
        for (name in listOf("Plate", "Peg", "Peg 2")) {
            val was = document.parts.single { it.name == name }
            val now = parts.getValue(name)
            assertTrue(
                Joining.placementOf(document, was.id).translation.distanceTo(Joining.placementOf(opened, now.id).translation) < 1e-9,
                name,
            )
            val volume = { d: Document, id: dittocad.model.document.PartId ->
                evaluator.evaluate(d, id).solids.values.sumOf { it.properties.volume }
            }
            assertTrue(kotlin.math.abs(volume(document, was.id) - volume(opened, now.id)) < 1e-6, name)
            assertEquals(emptyList(), evaluator.evaluate(opened, now.id).problems, name)
        }
    }

    /** A linked instance of an assembly is a use of the source assembly's product, standing where the link puts it. */
    @Test
    fun aLinkedAssemblyIsItsSourcesProductUsedAgain() {
        val leg = document.assemblies.single { it.name == "Leg" }.id
        val (withCopy, _) = document.instancingAssembly(leg, "Leg 2", Transform.translation(Vec3(0.0, 80.0, 0.0)))
        val file = StepFile.parse(written(withCopy))
        assertEquals(
            listOf("Foot", "Kit", "Leg", "Peg", "Plate"),
            file.ofType("PRODUCT").map { (it.records.getValue("PRODUCT")[1] as dittocad.exchange.step.StepValue.Text).value }.sorted(),
            "the copy of the leg is the leg's product used again, its parts not written again",
        )
        val names = file.ofType("NEXT_ASSEMBLY_USAGE_OCCURRENCE").map {
            (it.records.getValue("NEXT_ASSEMBLY_USAGE_OCCURRENCE")[1] as dittocad.exchange.step.StepValue.Text).value
        }
        assertEquals(listOf("Foot", "Leg", "Leg 2", "Peg", "Peg 2", "Plate"), names.sorted())
        val opened = StepDocuments.read(written(withCopy), "Kit.step").document
        val volume = { d: Document -> d.parts.sumOf { p -> evaluator.evaluate(d, p.id).solids.values.sumOf { it.properties.volume } } }
        assertTrue(kotlin.math.abs(volume(withCopy) - volume(opened)) < 1e-6, "${volume(withCopy)} against ${volume(opened)}")
        assertEquals(withCopy.parts.size, opened.parts.size)
    }

    /**
     * A sub-assembly a file uses twice opens as an assembly and a linked instance of it, standing where the file places
     * the second use, as a part used twice opens as a part and a linked instance; before, the second was a copy whose
     * parts were each renamed with a number, as though they were other parts.
     */
    @Test
    fun aSubAssemblyUsedTwiceOpensAsALinkedInstance() {
        val leg = document.assemblies.single { it.name == "Leg" }.id
        val along = Transform.translation(Vec3(0.0, 80.0, 0.0)) after Transform.rotation(Vec3.Z, PI / 6)
        val (withCopy, _) = document.instancingAssembly(leg, "Leg 2", along)
        val opened = StepDocuments.read(written(withCopy), "Kit.step").document
        val assemblies = opened.assemblies.associateBy { it.name }
        val (first, again) = assemblies.getValue("Leg") to assemblies.getValue("Leg 2")
        assertEquals(null, first.link)
        assertEquals(first.id, again.link?.source, "the second use links to the first")
        val moved = dittocad.model.evaluation.linkPlacement(again.link!!)
        assertTrue(
            moved.translation.distanceTo(along.translation) < 1e-9,
            "the instance stands where the file places it: ${moved.translation}",
        )
        assertTrue(moved.direction(Vec3.X).distanceTo(along.direction(Vec3.X)) < 1e-9)
        val names = opened.parts.filter {
            it.assembly in
                opened.assemblies.filter { a -> a.id == again.id || a.parent == again.id }.map { a -> a.id }
        }
            .map { it.name }.sorted()
        assertEquals(listOf("Peg", "Peg 2"), names, "the instance's parts keep the names the file gives them")
        for (part in withCopy.parts) {
            val now = opened.parts.filter { it.name == part.name }.map { Joining.placementOf(opened, it.id).translation }
            assertTrue(
                now.any {
                    it.distanceTo(Joining.placementOf(withCopy, part.id).translation) < 1e-9
                },
                "${part.name} stands where it stood",
            )
        }
        assertEquals(emptyList(), opened.parts.flatMap { evaluator.evaluate(opened, it.id).problems })
    }
}
