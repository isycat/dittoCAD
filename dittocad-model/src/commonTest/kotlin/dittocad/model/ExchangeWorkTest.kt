package dittocad.model

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.exchange.ExchangeFailure
import dittocad.model.exchange.ExchangeRequest
import dittocad.model.exchange.ExchangeWork
import dittocad.model.exchange.MeshForm
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** STEP work as the browser's worker does it: requests and answers as text, the same document coming back as it went. */
class ExchangeWorkTest {
    private val document = Document.of(
        Part(name = "Plate").adding("Plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "6 mm")).first,
    )

    private val stamp = "2026-11-10T00:00:00Z"

    private fun ask(request: ExchangeRequest) = ExchangeWork.answer(ExchangeWork.handle(ExchangeWork.request(request), scripts = null))

    @Test
    fun aDocumentWrittenAsStepxComesBackAsItWent() {
        val written = ask(ExchangeRequest.Write(1, DocumentFormat.encode(document), "Plate", stamp, embed = true))
        assertEquals(1, written.id)
        val text = checkNotNull(written.text) { written.reason.orEmpty() }
        val read = ask(ExchangeRequest.Read(2, text, "Plate.stepx"))
        assertEquals(2, read.id)
        assertTrue(read.embedded)
        assertEquals(document, DocumentFormat.decode(checkNotNull(read.document)))
    }

    @Test
    fun aMeshComesBackAsItsBytesInMillimetres() {
        val stl = ask(ExchangeRequest.Mesh(5, DocumentFormat.encode(document), "Plate", stamp, MeshForm.STL))
        val bytes = Base64.decode(checkNotNull(stl.files.singleOrNull()) { stl.reason.orEmpty() }.base64)
        assertTrue(bytes.copyOf(80).decodeToString().startsWith("dittoCAD Plate: millimetres, within 0.01 mm"))
        // A plate's six faces are twelve triangles: 84 bytes of header and count, 50 per triangle.
        assertEquals(84 + 12 * 50, bytes.size)
        val threeMf = ask(ExchangeRequest.Mesh(6, DocumentFormat.encode(document), "Plate", stamp, MeshForm.THREE_MF))
        assertEquals("PK", Base64.decode(threeMf.files.single().base64).copyOf(2).decodeToString(), "a zip package")
        val empty = ask(ExchangeRequest.Mesh(7, DocumentFormat.encode(Document.of(Part())), "Empty", stamp, MeshForm.STL))
        assertEquals(ExchangeFailure.STEP, empty.failed)
        assertEquals("Empty has no volume to write", empty.reason)
    }

    @Test
    fun whatCannotBeDoneComesBackAsWhy() {
        val empty = ask(ExchangeRequest.Write(3, DocumentFormat.encode(Document.of(Part())), "Empty", stamp, embed = false))
        assertEquals(ExchangeFailure.STEP, empty.failed)
        assertEquals("Empty has no volume to write", empty.reason)
        val unreadable = ask(ExchangeRequest.Read(4, "ISO-10303-21;\nHEADER;", "broken.step"))
        assertEquals(ExchangeFailure.STEP, unreadable.failed)
    }
}
