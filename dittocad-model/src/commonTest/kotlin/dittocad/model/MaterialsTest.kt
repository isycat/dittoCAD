package dittocad.model

import dittocad.exchange.step.Colour
import dittocad.exchange.step.StepImport
import dittocad.model.document.BodyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Material
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Materials: what a feature's volumes and faces look like, kept in the document (format 70), read from the colours
 * older files kept, and written to a STEP file as one colour (the owner, 2026-11-16).
 */
class MaterialsTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "5 mm")
    private val steel = Material(Colour(120, 130, 140), metallic = 1.0, roughness = 0.3)
    private val lamp = Material(Colour(40, 40, 40), emissive = Colour(255, 120, 0), opacity = 0.6)

    private fun made(): Pair<Part, FeatureId> = Part().adding("plate", plate)

    @Test
    fun aMaterialIsKeptWholeAndAColourAloneWritesItsBaseAlone() {
        val (part, id) = made()
        val face = Evaluator().evaluate(part).bodies.getValue(BodyId.of(id)).faces.first().name
        val chosen = part.updating(id) { it.copy(material = steel, faceMaterials = mapOf(face.value to lamp)) }
        val saved = DocumentFormat.encode(Document.of(chosen))
        assertEquals(chosen, DocumentFormat.decode(saved).parts.single())
        val plain = DocumentFormat.encode(Document.of(part.updating(id) { it.copy(material = Material(Colour(1, 2, 3))) }))
        assertTrue("\"base\": \"#010203\"" in plain, plain)
        listOf("metallic", "roughness", "emissive", "opacity").forEach { assertTrue(it !in plain, "a colour alone writes no $it") }
        assertTrue("material" !in DocumentFormat.encode(Document.of(part)), "a feature with none writes none")
    }

    @Test
    fun theColoursOfAnOlderFileReadAsMaterialsOfThoseBases() {
        val (part, id) = made()
        val teal = Material(Colour(0, 128, 128))
        val red = Material(Colour(200, 30, 40))
        val chosen = part.updating(id) { it.copy(material = teal, faceMaterials = mapOf("plate/top" to red)) }
        val now = DocumentFormat.encode(Document.of(chosen))
        // As version 45 wrote them: a colour, and colours by face name.
        val older = now.replace("\"version\": ${Document.VERSION}", "\"version\": 69")
            .replace(Regex("\"material\": \\{\\s*\"base\": \"#008080\"\\s*}"), "\"colour\": \"#008080\"")
            .replace(
                Regex("\"faceMaterials\": \\{\\s*\"plate/top\": \\{\\s*\"base\": \"#c81e28\"\\s*}\\s*}"),
                "\"faceColours\": { \"plate/top\": \"#c81e28\" }",
            )
        assertTrue("\"colour\"" in older && "\"faceColours\"" in older && "aterial" !in older, older)
        assertEquals(DocumentFormat.decode(now), DocumentFormat.decode(older).copy(upgradeFrom = null))
    }

    @Test
    fun whatIsNoColourIsRefusedAsOne() {
        val (part, id) = made()
        val saved = DocumentFormat.encode(Document.of(part.updating(id) { it.copy(material = Material(Colour(1, 2, 3))) }))
        val failure = assertFailsWith<Exception> { DocumentFormat.decode(saved.replace("#010203", "teal")) }
        assertTrue("'teal' is no colour" in failure.message.orEmpty(), failure.message)
    }

    /** A STEP file holds colours alone: a material goes out as its base and its glow added, no brighter than white. */
    @Test
    fun aMaterialIsWrittenToStepAsItsBaseAndItsGlowAddedAndCapped() {
        assertEquals(Colour(120, 130, 140), steel.exported, "what does not glow is its base, however metallic")
        assertEquals(Colour(255, 160, 40), lamp.exported, "base and glow added, each channel capped")
        assertEquals(Colour(255, 255, 255), Material(Colour(200, 200, 200), emissive = Colour(200, 200, 200)).exported)
        val (part, id) = made()
        val face = Evaluator().evaluate(part).bodies.getValue(BodyId.of(id)).faces.first().name
        val chosen = part.updating(id) { it.copy(material = lamp, faceMaterials = mapOf(face.value to steel)) }
        val written = StepDocuments.write(Document.of(chosen), "plate", Evaluator(), "2026-11-16T00:00:00", embed = false)
        val read = StepImport.read(written).single()
        assertEquals(lamp.exported, read.colour)
        assertEquals(steel.exported, read.faceColours[face])
        val plain = StepDocuments.write(Document.of(part), "plate", Evaluator(), "2026-11-16T00:00:00", embed = false)
        val bare = StepImport.read(plain).single()
        assertEquals(null, bare.colour, "a volume in the view's own colour is written without one")
    }
}
