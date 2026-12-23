package dittocad.model

import dittocad.exchange.archive.PackedText
import dittocad.exchange.step.AssemblyUse
import dittocad.exchange.step.SolidUse
import dittocad.exchange.step.StepException
import dittocad.kernel.check.MassProperties
import dittocad.kernel.math.Transform
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.ImportedFeature
import dittocad.model.document.Operation
import dittocad.model.document.Parameter
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.exchange.OpenedStep
import dittocad.model.exchange.StepDocuments
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An instance number no file written here reaches. */
private const val FREE_ID = 1_000_000

/** A document written as STEP opens again: as its geometry and names from a plain file, as itself from a `.stepx`. */
class StepDocumentsTest {
    private val document = Document.of(
        Part(name = "Bracket")
            .adding("Plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "6 mm")).first
            .adding("Hole", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "6 mm", operation = Operation.Cut())).first
            .adding(
                "Peg",
                ExtrudeFeature(ProfileDefinition.Rectangle("8 mm", "8 mm"), "20 mm", origin = listOf("50 mm", "0 mm", "0 mm")),
            ).first,
    )

    private val evaluator = Evaluator()

    private fun volumes(document: Document) = evaluator.evaluate(document, document.parts.single().id).solids.values.map {
        MassProperties.of(it).volume
    }

    @Test
    fun aPlainFileOpensAsItsSolidsImported() {
        val text = StepDocuments.write(document, "Bracket", evaluator, "2026-11-10T00:00:00Z", embed = false)
        val opened = StepDocuments.read(text, "Bracket.step")
        assertNull(opened.notice)
        val part = opened.document.parts.single()
        assertEquals(listOf("Plate", "Peg"), part.features.map { it.name }, "a feature for each solid, named as the file names it")
        assertEquals("Bracket", part.elements.single().name, "held in an element named after the file")
        assertTrue(part.features.all { (it.definition as ImportedFeature).file == "Bracket.step" })
        val evaluation = evaluator.evaluate(opened.document, part.id)
        assertEquals(emptyList(), evaluation.problems)
        assertEquals(part.features.map { BodyId.of(it.id) }, evaluation.bodies.keys.toList(), "each the volume of its own feature")
        assertEquals(volumes(document).sorted(), volumes(opened.document).sorted())
        evaluation.solids.forEach { (body, solid) ->
            val faces = solid.faces.map { it.name.value }
            assertTrue(faces.all { it.startsWith("${body.value}/F") }, "the file's face names under the feature's own: $faces")
        }
        assertEquals(opened.document, DocumentFormat.decode(DocumentFormat.encode(opened.document)), "the import is kept as read")
    }

    /** A document of two parts is written as an assembly of them, and read as plain STEP opens as the two parts again. */
    @Test
    fun aDocumentOfTwoPartsIsAnAssembly() {
        val (pair, lid) = document.addingPart("Lid")
        val two = pair.updatingPart(lid) {
            it.adding("Cap", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "3 mm")).first
        }
        val text = StepDocuments.write(two, "Kit", evaluator, "2026-11-10T00:00:00Z", embed = false)
        assertTrue("NEXT_ASSEMBLY_USAGE_OCCURRENCE" in text)
        val opened = StepDocuments.read(text, "Kit.step").document
        assertEquals(listOf("Bracket", "Lid"), opened.parts.map { it.name }, "a part for each product")
        assertEquals(listOf(listOf("Plate", "Peg"), listOf("Lid")), opened.parts.map { part -> part.features.map { it.name } })
        assertEquals(emptyList(), opened.joints, "each part stands where the file puts it")
        opened.parts.forEach { part ->
            val evaluation = evaluator.evaluate(opened, part.id)
            assertEquals(part.features.size, evaluation.bodies.size)
            assertEquals(emptyList(), evaluation.problems)
        }
    }

    @Test
    fun aStepxOpensAsTheDocumentItself() {
        val opened = StepDocuments.read(
            StepDocuments.write(document, "Bracket", evaluator, "2026-11-10T00:00:00Z", embed = true),
            "Bracket.stepx",
        )
        assertEquals(document, opened.document)
        assertTrue(opened.embedded)
        assertNull(opened.notice)
    }

    @Test
    fun aStepxAnotherToolChangedOpensAsItsGeometryAndSaysWhy() {
        val text = StepDocuments.write(document, "Bracket", evaluator, "2026-11-10T00:00:00Z", embed = true)
        val renamed = text.replaceFirst("'Peg'", "'Pin'")
        check(renamed != text)
        val opened = StepDocuments.read(renamed, "Bracket.stepx")
        assertNotNull(opened.notice)
        assertTrue("set aside" in opened.notice.orEmpty())
        assertEquals(false, opened.embedded)
        assertTrue(opened.document.parts.single().features.all { it.definition is ImportedFeature })
    }

    /** A plain STEP file of the document's solids, with a surface body beside them for each of [bodies], as it and its place are named. */
    private fun withSurfaces(vararg bodies: Pair<String, String>): String {
        val text = StepDocuments.write(document, "Bracket", evaluator, "2026-11-10T00:00:00Z", embed = false)
        val shell = checkNotNull(Regex("""#(\d+)=CLOSED_SHELL\('',\((#\d+)""").find(text)).groupValues[2]
        val added = bodies.withIndex().joinToString("") { (index, names) ->
            val id = FREE_ID + index * 3
            "#$id=OPEN_SHELL('',($shell));\n#${id + 1}=SHELL_BASED_SURFACE_MODEL('${names.first}',(#$id));\n" +
                "#${id + 2}=MANIFOLD_SURFACE_SHAPE_REPRESENTATION('${names.second}',(#${id + 1}),#1);\n"
        }
        val end = text.lastIndexOf("ENDSEC;")
        return text.substring(0, end) + added + text.substring(end)
    }

    @Test
    fun surfacesBesideTheSolidsAreSaidToBeLeftOut() {
        val opened = { text: String -> StepDocuments.read(text, "Bracket.step") }
        val volumes = { read: OpenedStep -> read.document.parts.single().features.map { it.name } }
        val plain = opened(withSurfaces())
        assertNull(plain.notice)
        val one = opened(withSurfaces("Skin" to "Bracket"))
        assertEquals("1 surface body was not imported (Skin): only volumes are", one.notice)
        assertEquals(volumes(plain), volumes(one), "the document holds the solids alone")
        val five = opened(withSurfaces("" to "Cover", "NONE" to "", "Lid" to "", "Flap" to "", "Seal" to ""))
        assertEquals("5 surface bodies were not imported (Cover, Lid, Flap and 2 more): only volumes are", five.notice)
        assertEquals("1 surface body was not imported: only volumes are", opened(withSurfaces("" to "")).notice)
    }

    @Test
    fun anUnreadableImportIsAProblemOnItsFeature() {
        val (part, id) = Part().adding("Broken", ImportedFeature("broken.step", PackedText.of("ISO-10303-21;\nHEADER;")))
        val outcome = evaluator.evaluate(part).outcomes[id]
        assertTrue(outcome is FeatureOutcome.Failed && outcome.problem.message.startsWith("broken.step could not be read: "), "$outcome")
    }

    @Test
    fun aDocumentWithoutVolumesHasNothingToWrite() {
        val failure =
            assertFailsWith<StepException> {
                StepDocuments.write(Document.of(Part()), "Empty", evaluator, "2026-11-10T00:00:00Z", embed = false)
            }
        assertEquals("Empty has no volume to write", failure.message)
    }

    /**
     * Every kind of thing a document holds comes back from a .stepx exactly: parameters, a script whose text is long
     * enough to be held in several pieces and carries quotes, backslashes, a line break and letters outside ASCII, and a
     * second part.
     */
    @Test
    fun aStepxCarriesTheWholeDocumentExactly() {
        val source = "val note = \"it's \\ here\"\n// " + "x".repeat(3990) + "😀 é ✓ 'end'"
        val (pair, lid) = document.addingPart("Lid")
        val rich = pair.updatingPart(document.parts.first().id) { part ->
            part.copy(parameters = listOf(Parameter("thickness", "6 mm"), Parameter("gap", "thickness / 2")))
                .adding("Script", CodeFeature(source)).first
        }.updatingPart(lid) { it.adding("Cap", ExtrudeFeature(ProfileDefinition.Rectangle("20 mm", "20 mm"), "3 mm")).first }
        val written = StepDocuments.written(rich, "Kit", evaluator, "2026-11-12T00:00:00Z", embed = true)
        assertTrue(written.text.split("dittoCAD document").size > 3, "the document is held in several pieces")
        val opened = StepDocuments.read(written.text, "Kit.stepx")
        assertTrue(opened.embedded)
        assertEquals(rich, opened.document)
        // Evaluated without scripts, the script fails: the one loss there is, said by name.
        assertEquals(1, written.losses.size, written.losses.toString())
        assertTrue(written.losses.single().startsWith("Script failed"), written.losses.toString())
    }

    @Test
    fun oneElementMakesThem() {
        val plate = Document.of(
            Part(name = "Plate").adding("Plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "6 mm")).first,
        )
        val loss = StepDocuments.written(plate, "Plate", evaluator, "2026-11-12T00:00:00Z", embed = false).losses.single()
        assertEquals(
            "Plain STEP holds the shapes alone, not the 1 element that makes them; \"Include dittoCAD project data\" keeps it",
            loss,
        )
        // Read whole in a notice's two lines, the document's name before it.
        assertTrue(loss.length <= NOTICE_CHARACTERS, "${loss.length} characters: $loss")
    }

    @Test
    fun aPlainFileSaysItHoldsTheSolidsAlone() {
        val plain = StepDocuments.written(document, "Bracket", evaluator, "2026-11-12T00:00:00Z", embed = false)
        val kept = "Plain STEP holds the shapes alone, not the 3 elements that make them; " +
            "\"Include dittoCAD project data\" keeps them"
        assertEquals(listOf(kept), plain.losses)
        assertTrue(plain.losses.none { "feature" in it }, "never the code's word")
        assertEquals(emptyList(), StepDocuments.written(document, "Bracket", evaluator, "2026-11-12T00:00:00Z", embed = true).losses)
    }

    /** A file's sub-assemblies open as elements nested as it nests them, each use of one an element of its own. */
    @Test
    fun subAssembliesOpenAsNestedElements() {
        val wheel = { n: Int -> AssemblyUse("1/$n", "Wheel $n") }
        val axle = AssemblyUse("1", "Axle")
        val uses = listOf(
            SolidUse("Hub", "", Transform.IDENTITY, listOf(axle, wheel(2))),
            SolidUse("Tyre", "", Transform.IDENTITY, listOf(axle, wheel(2))),
            SolidUse("Hub 2", "", Transform.IDENTITY, listOf(axle, wheel(3))),
            SolidUse("Base", "", Transform.IDENTITY),
        )
        val part = StepDocuments.partOf(uses, "Cart.step", "Cart")
        val elements = part.elements.associateBy { it.id }
        val path = { feature: String ->
            generateSequence(
                part.features.single {
                    it.name == feature
                }.element?.let(elements::getValue),
            ) { it.parent?.let(elements::getValue) }
                .map { it.name }.toList().reversed()
        }
        assertEquals(listOf("Cart", "Axle", "Wheel 2"), path("Hub"))
        assertEquals(listOf("Cart", "Axle", "Wheel 2"), path("Tyre"))
        assertEquals(listOf("Cart", "Axle", "Wheel 3"), path("Hub 2"))
        assertEquals(listOf("Cart"), path("Base"))
        assertEquals(4, part.elements.size, "one element for each use of an assembly, and the file's")
    }
}

/** As many characters as a notice shows whole in its two lines, at the window's narrowest. */
private const val NOTICE_CHARACTERS = 120
