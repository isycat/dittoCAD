package dittocad.model

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ProfileDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DocumentFormatTest {
    private val plate = FeatureDefinition.Extrude(ProfileDefinition.Rectangle("70 mm", "40 mm"), "thickness")

    @Test
    fun aDocumentReadsBackAsItWasSaved() {
        val document = Document().withParameter("thickness", "20 mm").adding("plate", plate).first
            .adding("block", FeatureDefinition.Code("body(\"block\", box(10.mm, 10.mm, 10.mm))\n")).first
        assertEquals(document, DocumentFormat.decode(DocumentFormat.encode(document)))
    }

    @Test
    fun everyFileNamesItsVersion() {
        assertTrue("\"version\": ${Document.VERSION}" in DocumentFormat.encode(Document()))
    }

    @Test
    fun anOlderDocumentWithoutCodeReadsAsTheCurrentVersion() {
        val current = DocumentFormat.encode(Document().adding("plate", plate).first)
        listOf(current.replace("\"version\": 5", "\"version\": 1"), current.replace(VERSION_LINE, "")).forEach { saved ->
            val read = DocumentFormat.decode(saved)
            assertEquals(Document.VERSION, read.version)
            assertEquals(plate, read.features.single().definition)
        }
    }

    @Test
    fun aProgramFromBeforeVersionFiveIsRefusedWithTheFeatureNamed() {
        val saved = DocumentFormat.encode(Document().adding("block", FeatureDefinition.Code("body block = box(1 mm, 1 mm, 1 mm)")).first)
            .replace(VERSION_LINE, "")
        val failure = assertFailsWith<IllegalArgumentException> { DocumentFormat.decode(saved) }
        assertTrue("'block' (F1)" in failure.message.orEmpty(), failure.message)
    }

    private companion object {
        /** The line naming the version, which files before version 5 left out. */
        const val VERSION_LINE = "    \"version\": ${Document.VERSION},\n"
    }
}
