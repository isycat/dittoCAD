package dittocad.model

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.exchange.StepFailure
import dittocad.model.exchange.StepRequest
import dittocad.model.exchange.StepWork
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** STEP work as the browser's worker does it: requests and answers as text, the same document coming back as it went. */
class StepWorkTest {
    private val document = Document.of(
        Part(name = "Plate").adding("Plate", FeatureDefinition.Extrude(ProfileDefinition.Rectangle("70 mm", "40 mm"), "6 mm")).first,
    )

    private fun ask(request: StepRequest) = StepWork.answer(StepWork.handle(StepWork.request(request), scripts = null))

    @Test
    fun aDocumentWrittenAsStepxComesBackAsItWent() {
        val written = ask(StepRequest.Write(1, DocumentFormat.encode(document), "Plate", "2026-11-10T00:00:00Z", embed = true))
        assertEquals(1, written.id)
        val text = checkNotNull(written.text) { written.reason.orEmpty() }
        val read = ask(StepRequest.Read(2, text, "Plate.stepx"))
        assertEquals(2, read.id)
        assertTrue(read.embedded)
        assertEquals(document, DocumentFormat.decode(checkNotNull(read.document)))
    }

    @Test
    fun whatCannotBeDoneComesBackAsWhy() {
        val empty = ask(StepRequest.Write(3, DocumentFormat.encode(Document.of(Part())), "Empty", "2026-11-10T00:00:00Z", embed = false))
        assertEquals(StepFailure.STEP, empty.failed)
        assertEquals("Empty has no volume to write", empty.reason)
        val unreadable = ask(StepRequest.Read(4, "ISO-10303-21;\nHEADER;", "broken.step"))
        assertEquals(StepFailure.STEP, unreadable.failed)
    }
}
