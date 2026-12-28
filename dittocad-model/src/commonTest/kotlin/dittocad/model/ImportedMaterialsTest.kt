package dittocad.model

import dittocad.exchange.step.Colour
import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepImport
import dittocad.exchange.step.StepMaterial
import dittocad.exchange.step.StepPart
import dittocad.exchange.step.StepSolid
import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Material
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import dittocad.model.exchange.fileMaterial
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ImportedMaterialsTest {
    private val colour = Colour(60, 120, 200)
    private val block = Solids.box(Vec3(10.0, 4.0, 2.0), "block", Frame.WORLD).orThrow()
    private val steel = StepMaterial("Stål '316'", 7980.0)

    @Test
    fun anImportedMaterialSurvivesSavingAndReturnsWhenAChoiceIsCleared() {
        val source = StepExport.write("block", listOf(StepSolid("block", block, colour)), "", material = steel)
        val opened = StepDocuments.read(source, "block.step").document
        val part = DocumentFormat.decode(DocumentFormat.encode(opened)).parts.single()
        assertEquals(steel, part.fileMaterial)
        val id = part.features.single().id
        val painted = part.updating(id) { it.copy(material = Material(Colour(0, 0, 0))) }
        val over = StepImport.read(write(Document.of(painted))).single()
        assertNull(over.material)
        assertEquals(Colour(0, 0, 0), over.colour)
        val restored = painted.updating(id) { it.copy(material = null) }
        val written = write(Document.of(restored))
        val read = StepImport.read(written).single()
        assertEquals(steel, read.material)
        assertEquals(colour, read.colour)
        assertEquals(steel, StepDocuments.read(written, "again.step").document.parts.single().fileMaterial)
    }

    @Test
    fun aRepeatedProductKeepsItsOwnMaterialAndNoOtherProductsDensity() {
        val brass = StepMaterial("Brass")
        val uses = listOf(Frame.WORLD, Frame(Vec3(50.0, 0.0, 0.0), Vec3.X, Vec3.Y))
        val source = StepExport.writeAssembly(
            "stand",
            listOf(
                StepPart("Base", listOf(StepSolid("base", block)), material = steel),
                StepPart("Peg", listOf(StepSolid("peg", block)), uses, brass),
            ),
            "",
        )
        val document = StepDocuments.read(source, "stand.step").document
        val roundTrip = StepImport.read(write(document))
        assertEquals(listOf(steel, brass, brass), roundTrip.map { it.material })
    }

    private fun write(document: Document) = StepDocuments.write(document, "stand", Evaluator(), "", embed = false)
}
