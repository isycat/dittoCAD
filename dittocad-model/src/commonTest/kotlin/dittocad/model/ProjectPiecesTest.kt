package dittocad.model

import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.PartId
import dittocad.model.document.PartLink
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ProjectFiles
import dittocad.model.document.ProjectPieces
import dittocad.model.document.SavedGroup
import dittocad.model.evaluation.addingAssembly
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A piece of a project opens by itself (owner, 2026-12-02: the file system is composable): an assembly's file opens the
 * assembly with all in its directory, a part's file the part, and only the files they name are read besides; saved,
 * only those files and the project's own are written, every entry about what was not read kept as it was.
 */
class ProjectPiecesTest {
    private fun plate(width: String) = ExtrudeFeature(ProfileDefinition.Rectangle(width, "10 mm"), "4 mm")

    /**
     * A bracket (P1) at the top; an assembly Hinge (A1) holding Pin (P2) and an assembly Leaf (A2) holding Flap (P3);
     * an assembly Gear (A3) holding Wheel (P4), an instance of Pin, and Hub (P5). A selection group on the bracket, the
     * pin and the hub.
     */
    private fun document(): Document {
        val bracket = Document().updatingPart(PartId("P1")) { it.adding("plate", plate("30 mm")).first }
        val (withHinge, hinge) = bracket.addingAssembly("Hinge")
        val (withLeaf, leaf) = withHinge.addingAssembly("Leaf", hinge)
        val (withPin, pin) = withLeaf.addingPart("Pin", hinge)
        val (withFlap, flap) = withPin.addingPart("Flap", leaf)
        val (withGear, gear) = withFlap.addingAssembly("Gear")
        val (withWheel, wheel) = withGear.addingPart("Wheel", gear)
        val (withHub, hub) = withWheel.addingPart("Hub", gear)
        return withHub.updatingPart(pin) { it.adding("pin", plate("3 mm")).first }
            .updatingPart(flap) { it.adding("flap", plate("20 mm")).first }
            .updatingPart(wheel) { it.copy(link = PartLink(pin)) }
            .updatingPart(hub) { it.adding("hub", plate("8 mm")).first }
            .copy(groups = listOf(PartId("P1"), pin, hub).map { SavedGroup(it, 1) })
    }

    /** A project's files that count what is read: only names are listed, files read one by one. */
    private class Counted(val files: Map<String, String>) : ProjectPieces.Source {
        val read = mutableListOf<String>()

        override fun read(place: String): String = files.getValue(place).also { read += place }

        override fun list(folder: String): List<String> = files.keys.filter { it.startsWith(folder) }
            .map { it.removePrefix(folder) }.map { rest -> if ('/' in rest) rest.substringBefore('/') + "/" else rest }.distinct()
    }

    @Test
    fun anAssemblyOpensWithAllInItsDirectoryAndReadsNothingElse() {
        val source = Counted(ProjectFiles.write(document()))
        val opened = ProjectPieces.open(source, "project.dittocad", "hinge_a1/assembly.dittocad")
        assertEquals(
            setOf(
                "project.dittocad",
                "hinge_a1/assembly.dittocad",
                "hinge_a1/pin_p2/part.dittocad",
                "hinge_a1/pin_p2/pin_f1.dittocad",
                "hinge_a1/leaf_a2/assembly.dittocad",
                "hinge_a1/leaf_a2/flap_p3/part.dittocad",
                "hinge_a1/leaf_a2/flap_p3/flap_f1.dittocad",
            ),
            source.read.toSet(),
        )
        assertEquals(source.read.size, source.read.toSet().size, "each file read once")
        assertEquals("A1", opened.head)
        assertEquals(listOf("P2", "P3"), opened.document.parts.map { it.id.value })
        assertEquals(listOf("A1", "A2"), opened.document.assemblies.map { it.id.value })
        assertEquals(listOf("P2"), opened.document.groups.map { it.part.value }, "only the entries about what is open")
    }

    @Test
    fun aPartOpensWithWhatItIsAnInstanceOfAndTheAssembliesItStandsInAlone() {
        val source = Counted(ProjectFiles.write(document()))
        val opened = ProjectPieces.open(source, "project.dittocad", "gear_a3/wheel_p4/part.dittocad")
        assertEquals(
            setOf(
                "project.dittocad",
                "gear_a3/wheel_p4/part.dittocad",
                "gear_a3/assembly.dittocad",
                "hinge_a1/pin_p2/part.dittocad",
                "hinge_a1/pin_p2/pin_f1.dittocad",
                "hinge_a1/assembly.dittocad",
            ),
            source.read.toSet(),
            "the pin it is an instance of, and the assemblies it and the pin stand in, those files alone",
        )
        assertEquals(setOf("P2", "P4"), opened.document.parts.map { it.id.value }.toSet())
    }

    @Test
    fun anEditSavedWritesOnlyWhatWasReadAndKeepsTheRestOfTheProjectAsItWas() {
        val whole = document()
        val files = ProjectFiles.write(whole)
        val opened = ProjectPieces.open(Counted(files), "project.dittocad", "hinge_a1/assembly.dittocad")
        val pin = PartId("P2")
        val edited = opened.document.updatingPart(pin) { it.adding("collar", plate("6 mm")).first }
        val saved = ProjectPieces.write(edited, opened.piece, "project.dittocad")
        val outside = files.keys - opened.piece.files
        assertTrue(saved.files.keys.none { it in outside }, "no file it did not read is written")
        val after = files + saved.files - ProjectPieces.stale(opened.piece, saved.files.keys)
        val expected = whole.updatingPart(pin) { it.adding("collar", plate("6 mm")).first }
        assertEquals(DocumentFormat.encode(expected), DocumentFormat.encode(ProjectFiles.read(after)))
    }

    @Test
    fun aPartTheProjectDoesNotHaveIsSaidNotGuessed() {
        val files = ProjectFiles.write(document()).filterKeys { !it.startsWith("hinge_a1/pin_p2/") }
        val failure = assertFailsWith<IllegalArgumentException> {
            ProjectPieces.open(Counted(files), "project.dittocad", "gear_a3/wheel_p4/part.dittocad")
        }
        assertTrue("P2" in failure.message.orEmpty(), failure.message)
    }
}
