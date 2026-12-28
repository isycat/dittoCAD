package dittocad.model

import dittocad.exchange.step.Colour
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.exchange.step.StepSplit
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Material
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.BodyMaterials
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** An imported file's colours reach the evaluated model, each volume's and each face's, as the file gives them (304). */
class ImportedColoursTest {
    private val red = Colour(200, 30, 40)
    private val teal = Colour(0, 128, 128)
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val base = Solids.box(Vec3(40.0, 30.0, 5.0), "base", Frame.WORLD).orThrow()

    @Test
    fun aStepKeepsTheFileColoursUnderAChosenMaterial() {
        val solid = StepSolid("block", block, red, mapOf(block.faces.first().name to teal))
        val text = StepExport.write("block", listOf(solid), "2026-11-11T00:00:00")
        val file = StepDocuments.read(text, "block.step").document.parts.single()
        val source = file.features.single().id
        val id = BodyId.of(source)
        fun work(count: Int): Long {
            val blocks = (1 until count).fold(file.updating(source) { it.copy(material = Material(teal)) }) { part, at ->
                val origin = listOf("${at * 20} mm", "0 mm", "0 mm")
                val block = ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "5 mm", origin = origin)
                part.adding("block $at", block).first
            }
            val evaluator = Evaluator()
            val initial = evaluator.evaluate(blocks)
            val start = evaluator.volumesColoured
            val changed = blocks.updating(blocks.features.last().id) {
                it.copy(definition = (it.definition as ExtrudeFeature).copy(distance = "8 mm"))
            }
            val taller = evaluator.evaluate(changed)
            assertSame(initial.givenColours.getValue(id), taller.givenColours.getValue(id))
            assertSame(initial.materials.getValue(id), taller.materials.getValue(id))
            val cleared = changed.updating(source) { it.copy(material = null) }
            val made = evaluator.evaluate(cleared)
            val fresh = Evaluator().evaluate(cleared)
            assertEquals(fresh.materials, made.materials)
            assertEquals(fresh.givenColours, made.givenColours)
            assertEquals(Material(red), made.materials.getValue(id).body)
            return evaluator.volumesColoured - start
        }
        assertEquals(work(10), work(1_000))
    }

    @Test
    fun eachVolumeHasTheColoursItsFileGivesIt() {
        val top = block.faces.first().name
        val text = StepExport.writeAssembly(
            "stand",
            listOf(
                StepPart("Base", listOf(StepSolid("base", base))),
                StepPart(
                    "Block",
                    listOf(StepSolid("block", block, red, mapOf(top to teal))),
                    listOf(Frame.WORLD, Frame(Vec3(50.0, 0.0, 0.0), Vec3.X, Vec3.Y)),
                ),
            ),
            "2026-11-11T00:00:00",
        )
        val part = StepDocuments.partOf(StepSplit.of(text, "stand"), "stand.step", "stand")
        val evaluation = Evaluator().evaluate(part)
        val (baseUse, blockUse, secondUse) = part.features
        assertEquals(null, evaluation.materials[BodyId.of(baseUse.id)], "the base has no colour of its own")
        for (use in listOf(blockUse, secondUse)) {
            val id = BodyId.of(use.id)
            val face = FaceName("${use.id.value}/${top.value}")
            assertEquals(BodyMaterials(Material(red), mapOf(face to Material(teal))), evaluation.materials[id], "${use.name}'s colours")
            assertEquals(true, evaluation.solids.getValue(id).faces.any { it.name == face }, "the coloured face is one of ${use.name}'s")
        }
    }

    /**
     * A material the user chooses for a volume or a face is shown over the file's colour, which stays underneath: taken
     * back, the file's shows again; saved, it is kept; exported, it is written as its colour (formats 45 and 70).
     */
    @Test
    fun aChosenMaterialShowsOverTheFilesColourAndIsKeptAndWritten() {
        val top = block.faces.first().name
        val text = StepExport.write("block", listOf(StepSolid("block", block, red)), "2026-11-11T00:00:00")
        val document = StepDocuments.read(text, "block.step").document
        val part = document.parts.single()
        val feature = part.features.single()
        val id = BodyId.of(feature.id)
        val face = Evaluator().evaluate(part).solids.getValue(id).faces.first { it.name.value.endsWith(top.value) }.name
        val brushed = Material(teal, metallic = 1.0, roughness = 0.35)
        val chosen = part.copy(features = listOf(feature.copy(material = brushed, faceMaterials = mapOf(face.value to Material(red)))))
        assertEquals(BodyMaterials(brushed, mapOf(face to Material(red))), Evaluator().evaluate(chosen).materials[id])
        assertEquals(BodyMaterials(Material(red)), Evaluator().evaluate(part).materials[id], "taken back, the file's colour")
        val saved = document.copy(parts = listOf(chosen))
        assertEquals(saved, DocumentFormat.decode(DocumentFormat.encode(saved)))
        val written = StepDocuments.write(saved, "block", Evaluator(), "2026-11-11T00:00:00", embed = false)
        val read = StepImport.read(written).single()
        assertEquals(teal, read.colour)
        assertEquals(red, read.faceColours[face])
    }
}
