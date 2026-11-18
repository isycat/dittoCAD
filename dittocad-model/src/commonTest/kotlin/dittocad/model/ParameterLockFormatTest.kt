package dittocad.model

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Part
import dittocad.model.document.lockedIn
import dittocad.model.document.withParameterDrivable
import kotlin.test.Test
import kotlin.test.assertEquals

/** A parameter's lock is an attribute of it, kept in the file; one an older file holds opens locked. */
class ParameterLockFormatTest {
    @Test
    fun drivableIsKeptAndLockedIsWhereItDoesNotSay() {
        val part = Part().withParameter("a", "1 mm").withParameter("b", "2 mm").withParameterDrivable("b", true)
        val document = Document.of(part)
        val read = DocumentFormat.decode(DocumentFormat.encode(document))
        assertEquals(listOf(false, true), read.parts.single().parameters.map { it.drivable })
        val older = DocumentFormat.encode(document).replace(",\n *\"drivable\": true".toRegex(), "")
        assertEquals(listOf(false, false), DocumentFormat.decode(older).parts.single().parameters.map { it.drivable })
    }

    @Test
    fun anEditOrARenameKeepsTheLock() {
        val part = Part().withParameter("b", "2 mm").withParameterDrivable("b", true).withParameter("b", "3 mm")
        assertEquals(true, part.parameters.single().drivable)
    }

    @Test
    fun aPartsOwnParameterDecidesOverTheDocumentsOfTheSameName() {
        val part = Part().withParameter("t", "1 mm").withParameterDrivable("t", true)
        val document = Document.of(part).withParameter("t", "2 mm").withParameter("u", "3 mm")
        assertEquals(setOf("u"), document.lockedIn(document.parts.single()))
    }
}
