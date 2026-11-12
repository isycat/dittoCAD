package dittocad.model

import dittocad.model.document.CodeFeature
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SizeAt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DocumentFormatTest {
    private val plate = ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")

    @Test
    fun aDocumentReadsBackAsItWasSaved() {
        val document = Part().withParameter("thickness", "20 mm").adding("plate", plate).first
            .adding("block", CodeFeature("volume(\"block\", box(10.mm, 10.mm, 10.mm))\n")).first
        assertEquals(document, DocumentFormat.decode(DocumentFormat.encode(Document.of(document))).parts.single())
    }

    @Test
    fun whereAVolumesSizesWereDraggedToReadsBackAndAnOlderFileHasNone() {
        val (part, id) = Part().adding("plate", plate)
        val placed = part.updating(id) { it.copy(sizesAt = mapOf("Distance" to SizeAt(12.5, -3.0, 40.0))) }
        val saved = DocumentFormat.encode(Document.of(placed))
        assertEquals(placed, DocumentFormat.decode(saved).parts.single())
        assertTrue("sizesAt" !in DocumentFormat.encode(Document.of(part)), "a feature with none writes none")
    }

    @Test
    fun everyFileNamesItsVersion() {
        assertTrue("\"version\": ${Document.VERSION}" in DocumentFormat.encode(Document.of(Part())))
    }

    @Test
    fun anOlderDocumentWithoutCodeReadsAsTheCurrentVersion() {
        val part = Part().adding("plate", plate).first
        listOf(legacyFile(part, 1), legacyFile(part, 10), legacyFile(part, null)).forEach { saved ->
            val read = DocumentFormat.decode(saved)
            assertEquals(Document.VERSION, read.version)
            assertEquals(plate, read.parts.single().features.single().definition)
        }
    }

    @Test
    fun aJoinSavedBeforeAddsWereCalledSoReadsAsAnAdd() {
        val boss = ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "10 mm"), "5 mm", operation = Operation.Add())
        val saved = DocumentFormat.encode(Document.of(Part().adding("boss", boss).first))
        assertTrue("\"kind\": \"add\"" in saved, saved)
        val older = saved.replace("\"kind\": \"add\"", "\"kind\": \"join\"").replace("\"version\": ${Document.VERSION}", "\"version\": 24")
        assertEquals(boss, DocumentFormat.decode(older).parts.single().features.single().definition)
        assertFailsWith<IllegalArgumentException> {
            DocumentFormat.decode(saved.replace("\"kind\": \"add\"", "\"kind\": \"join\""))
        }
    }

    @Test
    fun aScriptSavedBeforeVersion41ReadsWithTodaysTypeNames() {
        val old = """
            val tank: Volume = 2.mm * 3.mm * 4.mm // a Volume, the cubic measure
            val made: DeclaredVolume = volume(box(1.mm, 1.mm, 1.mm))
            volume("Volume", box(1.mm, 1.mm, 1.mm)) /* "Volume" stays a name */
            val VolumeX = 1
        """.trimIndent()
        val now = """
            val tank: VolumeMeasure = 2.mm * 3.mm * 4.mm // a Volume, the cubic measure
            val made: Volume = volume(box(1.mm, 1.mm, 1.mm))
            volume("Volume", box(1.mm, 1.mm, 1.mm)) /* "Volume" stays a name */
            val VolumeX = 1
        """.trimIndent()
        val saved = DocumentFormat.encode(Document.of(Part().adding("block", CodeFeature(old)).first))
        fun read(version: Int) = DocumentFormat.decode(saved.replace("\"version\": ${Document.VERSION}", "\"version\": $version"))
            .parts.single().features.single().definition as CodeFeature
        assertEquals(now, read(40).source, "names written as code are today's; strings, comments and other words stay")
        assertEquals(old, read(Document.VERSION).source, "a script saved now is read as it is")
    }

    @Test
    fun aScriptSavedWhenVolumesWereSolidsReadsWithEveryVolumeAVolume() {
        val old = """
            fun peg(r: Length): Solid = cylinder(r, 2.mm) // a Solid, as it was
            val made: Volume = volume(peg(1.mm))
            val tank: VolumeMeasure = 2.mm * 3.mm * 4.mm
            volume("Solid", box(1.mm, 1.mm, 1.mm))
        """.trimIndent()
        val now = old.replaceFirst("): Solid =", "): Volume =")
        val saved = DocumentFormat.encode(Document.of(Part().adding("pegs", CodeFeature(old)).first))
        fun read(version: Int) = DocumentFormat.decode(saved.replace("\"version\": ${Document.VERSION}", "\"version\": $version"))
            .parts.single().features.single().definition as CodeFeature
        assertEquals(now, read(48).source, "the type `Solid` written as code is `Volume`; comments and strings stay")
        assertEquals(old, read(Document.VERSION).source, "a script saved now is read as it is")
    }

    @Test
    fun aProgramFromBeforeVersionFiveIsRefusedWithTheFeatureNamed() {
        val saved = legacyFile(Part().adding("block", CodeFeature("body block = box(1 mm, 1 mm, 1 mm)")).first, null)
        val failure = assertFailsWith<IllegalArgumentException> { DocumentFormat.decode(saved) }
        assertTrue("'block' (F1)" in failure.message.orEmpty(), failure.message)
    }
}
