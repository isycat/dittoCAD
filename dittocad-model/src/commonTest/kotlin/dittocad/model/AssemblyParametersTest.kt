package dittocad.model

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.lockedIn
import dittocad.model.document.parametersAbove
import dittocad.model.document.withAssemblyParameter
import dittocad.model.document.withAssemblyParameterDrivable
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.movingPart
import kotlin.test.Test
import kotlin.test.assertEquals

/** An assembly's parameters: every part in it, however deep, reads them, the nearest giving a name deciding. */
class AssemblyParametersTest {
    // The document gives t and u; Outer gives t; Inner, in Outer, gives u; the part is in Inner and its depth is t + u.
    private val document: Document = run {
        val (withOuter, outer) = Document.of(Part()).withParameter("t", "1 mm").withParameter("u", "2 mm").addingAssembly("Outer")
        val (withInner, inner) = withOuter.addingAssembly("Inner", outer)
        val (withPart, part) = withInner.addingPart("Block")
        withPart.movingPart(part, inner)
            .withAssemblyParameter(outer, "t", "10 mm")
            .withAssemblyParameter(inner, "u", "20 mm")
            .updatingPart(part) { it.adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "t + u")).first }
    }
    private val block = document.parts.last().id

    @Test
    fun thePartReadsTheNearestOfEachName() {
        assertEquals(mapOf("t" to "10 mm", "u" to "20 mm"), document.parametersAbove(block).associate { it.name to it.expression })
        val values = Evaluator().evaluate(document, block).parameters.inScope
        assertEquals(10.0, values.getValue("t").value)
        assertEquals(20.0, values.getValue("u").value)
    }

    @Test
    fun aPartOutsideReadsTheDocumentsAlone() {
        val loose = document.parts.first().id
        assertEquals(mapOf("t" to "1 mm", "u" to "2 mm"), document.parametersAbove(loose).associate { it.name to it.expression })
    }

    @Test
    fun theyAreKeptInTheFileAndLockedUntilMadeDrivable() {
        val read = DocumentFormat.decode(DocumentFormat.encode(document))
        assertEquals(document.assemblies.map { it.parameters }, read.assemblies.map { it.parameters })
        assertEquals(setOf("t", "u"), read.lockedIn(read.parts.last()))
        val inner = read.assemblies.last().id
        assertEquals(setOf("t"), read.withAssemblyParameterDrivable(inner, "u", true).let { it.lockedIn(it.parts.last()) })
    }
}
