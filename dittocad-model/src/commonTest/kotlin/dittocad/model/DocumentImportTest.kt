package dittocad.model

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.importChanged
import dittocad.model.document.importingDocument
import dittocad.model.document.importingPart
import dittocad.model.document.keepingImportValues
import dittocad.model.document.refreshingImports
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.addingAssembly
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Owner report 516: a part imported from another document, kept linked to it, refreshed from afar, not editable but for its parameters. */
class DocumentImportTest {
    private val file = "C:/parts/bracket.dittocad"

    /** The bracket's document: a block "width" wide, the width a parameter of the document's. */
    private fun bracket(width: String = "40 mm", depth: String = "10 mm") = Document()
        .withParameter("width", width)
        .updatingPart(PartId("P1")) { part ->
            part.copy(name = "Bracket").adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("width", "20 mm"), depth)).first
        }

    private fun size(document: Document, part: PartId) =
        Evaluator().evaluate(document.part(part), document.parameters).bodies.values.single().bounds.let { it.max - it.min }

    @Test
    fun anImportIsMadeAsItsSourceIsAndKeepsTheFile() {
        val (imported, id) = assertNotNull(Document().importingPart(file, bracket(), PartId("P1")))
        val part = imported.part(id)
        assertEquals("Bracket", part.name)
        assertEquals(file, part.from?.file)
        assertEquals(40.0, size(imported, id).x, 1e-9, "the source document's width came with it")
        val written = DocumentFormat.decode(DocumentFormat.encode(imported))
        assertEquals(imported.part(id), written.part(id), "the link is kept in the file")
    }

    @Test
    fun refreshedItTakesTheSourcesEditsAndKeepsItsOwnValues() {
        val (imported, id) = assertNotNull(Document().importingPart(file, bracket(), PartId("P1")))
        val part = imported.part(id)
        val wider = part.keepingImportValues(
            part.copy(
                parameters = part.parameters.map {
                    if (it.name ==
                        "width"
                    ) {
                        it.copy(expression = "60 mm")
                    } else {
                        it
                    }
                },
            ),
        )
        assertNull(part.importChanged(wider), "its parameters' values are its own to set")
        val set = imported.updatingPart(id) { wider }
        assertEquals(60.0, size(set, id).x, 1e-9)
        val (refreshed, gone) = set.refreshingImports(file, bracket(depth = "25 mm"))
        assertEquals(emptyList(), gone)
        assertEquals(25.0, size(refreshed, id).z, 1e-9, "the source's edit came through")
        assertEquals(60.0, size(refreshed, id).x, 1e-9, "the width set here was kept")
    }

    @Test
    fun whatItIsMadeOfIsNotEditableHere() {
        val (imported, id) = assertNotNull(Document().importingPart(file, bracket(), PartId("P1")))
        val part = imported.part(id)
        val edited = part.adding("more", ExtrudeFeature(ProfileDefinition.Rectangle("5 mm", "5 mm"), "5 mm")).first
        assertTrue(part.importChanged(edited)?.contains("open that document") == true)
        assertNull(part.importChanged(part.copy(name = "Left bracket")), "renamed here, as any part")
    }

    @Test
    fun aSourceGoneLeavesThePartAsItWas() {
        val (imported, id) = assertNotNull(Document().importingPart(file, bracket(), PartId("P1")))
        val (refreshed, gone) = imported.refreshingImports(file, Document().removingPart(PartId("P1")))
        assertEquals(listOf(id), gone)
        assertEquals(imported, refreshed)
    }
}

class DocumentImportAssemblyTest {
    @Test
    fun aDocumentOfPartsIsImportedAsAnAssemblyOfThemWithTheirJoints() {
        val source = Document().updatingPart(PartId("P1")) { it.copy(name = "Base") }.addingPart("Arm").first
            .let {
                it.copy(
                    joints = listOf(
                        dittocad.model.document.Joint(
                            "J",
                            dittocad.model.document.PartFace.origin(PartId("P1")),
                            dittocad.model.document.PartFace.origin(PartId("P2")),
                            dittocad.model.document.JointKind.FIXED,
                        ),
                    ),
                )
            }
        val (imported, assembly) = Document().importingDocument("arm.dittocad", "Arm", source)
        assertNotNull(assembly)
        val held = imported.parts.filter { it.assembly == assembly }
        assertEquals(listOf("Base", "Arm"), held.map { it.name })
        assertTrue(held.all { it.from?.file == "arm.dittocad" })
        assertEquals(held.map { it.id }, imported.joints.single().let { listOf(it.a.part, it.b.part) })
    }

    @Test
    fun subAssembliesStayNested() {
        val (withSub, sub) = Document().addingAssembly("Wheel")
        val source = withSub.addingPart("Hub", sub).first
        val (imported, top) = Document().importingDocument("cart.dittocad", "Cart", source)
        val wheel = imported.assemblies.single { it.name == "Wheel" }
        assertEquals(top, wheel.parent, "the wheel is in the cart, as it was in its document")
        assertEquals(wheel.id, imported.parts.single { it.name == "Hub" }.assembly)
        assertEquals(top, imported.parts.single { it.name == "Part 1" && it.from != null }.assembly)
    }
}
