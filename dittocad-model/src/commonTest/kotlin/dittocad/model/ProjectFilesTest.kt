package dittocad.model

import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ProjectFiles
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.movingPart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A document saved as a project for version control (regression case 515, decision 16): a directory per assembly and per
 * part, one `.dittocad` file of YAML per top-level row, read back to the same document, an edit changing only the files
 * of what it changed; names safe and never colliding.
 */
class ProjectFilesTest {
    private val first = PartId("P1")

    private fun plate(width: String, operation: Operation? = null) =
        ExtrudeFeature(ProfileDefinition.Rectangle(width, "10 mm"), "4 mm", operation = operation ?: Operation.NewBody)

    /**
     * A bracket at the top with a plate, a sketch holding a sketch, and an element "Bosses" holding an element "Inner",
     * each with a volume; an assembly "Hinge" holding a part "Pin" and an assembly "Leaf" holding a part "Flap".
     */
    private fun document(): Document {
        val bracket = Document().updatingPart(first) { part ->
            val (plated, _) = part.adding("plate", plate("30 mm"))
            val (sketched, sketch) = plated.adding("outline", SketchFeature(SketchDefinition()))
            val (nested, _) = sketched.adding("detail", SketchFeature(SketchDefinition(parent = sketch)))
            val (withBosses, bosses) = nested.addingElement("Bosses")
            val (withInner, inner) = withBosses.addingElement("Inner", bosses)
            val (bossed, _) = withInner.adding("boss", plate("5 mm", Operation.Add()), element = bosses)
            bossed.adding("pin hole", plate("2 mm", Operation.Cut()), element = inner).first
        }
        val (withHinge, hinge) = bracket.addingAssembly("Hinge")
        val (withLeaf, leaf) = withHinge.addingAssembly("Leaf", hinge)
        val (withPin, pin) = withLeaf.addingPart("Pin", hinge)
        val (withFlap, flap) = withPin.addingPart("Flap", leaf)
        return withFlap.updatingPart(pin) {
            it.adding("pin", plate("3 mm")).first
        }.updatingPart(flap) { it.adding("flap", plate("20 mm")).first }
    }

    @Test
    fun aProjectReadsBackToTheDocumentByteForByte() {
        val document = document()
        val files = ProjectFiles.write(document)
        assertEquals(DocumentFormat.encode(document), DocumentFormat.encode(ProjectFiles.read(files)))
    }

    @Test
    fun eachAssemblyAndPartHasADirectoryInItsAssemblysAndEachTopLevelRowAFile() {
        val places = ProjectFiles.write(document()).keys
        assertEquals(
            setOf(
                "project.dittocad",
                "part-1_p1/part.dittocad",
                "part-1_p1/plate_f1.dittocad",
                "part-1_p1/outline_f2.dittocad",
                "part-1_p1/bosses_e1.dittocad",
                "hinge_a1/assembly.dittocad",
                "hinge_a1/pin_p2/part.dittocad",
                "hinge_a1/pin_p2/pin_f1.dittocad",
                "hinge_a1/leaf_a2/assembly.dittocad",
                "hinge_a1/leaf_a2/flap_p3/part.dittocad",
                "hinge_a1/leaf_a2/flap_p3/flap_f1.dittocad",
            ),
            places,
        )
    }

    @Test
    fun anEditOfOneVolumeChangesItsRowsFileAlone() {
        val before = document()
        val after = before.updatingPart(first) { part ->
            part.copy(
                features = part.features.map { feature ->
                    if (feature.name == "pin hole") feature.copy(definition = plate("2.5 mm", Operation.Cut())) else feature
                },
            )
        }
        assertEquals(setOf("part-1_p1/bosses_e1.dittocad"), changed(ProjectFiles.write(before), ProjectFiles.write(after)))
    }

    @Test
    fun aVolumeAddedChangesItsPartsFileAndAddsOne() {
        val before = document()
        val after = before.updatingPart(first) { it.adding("rib", plate("1 mm", Operation.Add())).first }
        assertEquals(
            setOf("part-1_p1/part.dittocad", "part-1_p1/rib_f6.dittocad"),
            changed(ProjectFiles.write(before), ProjectFiles.write(after)),
        )
    }

    @Test
    fun aPartIsFoundByTheIdItsFileHoldsWhateverItsFolderIsCalled() {
        val document = document()
        val moved = ProjectFiles.write(document).mapKeys { (place, _) -> place.replace("hinge_a1/", "renamed by hand/") }
        assertEquals(DocumentFormat.encode(document), DocumentFormat.encode(ProjectFiles.read(moved)))
    }

    @Test
    fun aPartRenamedLeavesItsOldFilesStaleAndNothingElse() {
        val before = document()
        val after = before.updatingPart(PartId("P2")) { it.copy(name = "Axle") }
        val existing =
            ProjectFiles.write(before).keys + setOf("README.md", "notes/todo.dittocad", "Bracket.dittocad", "hinge_a1/pin_p2/sketch.png")
        val written = ProjectFiles.write(after).keys
        assertEquals(setOf("hinge_a1/pin_p2/part.dittocad", "hinge_a1/pin_p2/pin_f1.dittocad"), ProjectFiles.stale(existing, written))
        assertTrue(written.containsAll(setOf("hinge_a1/axle_p2/part.dittocad", "hinge_a1/axle_p2/pin_f1.dittocad")))
    }

    @Test
    fun aPartMovedToAnotherAssemblyMovesToItsFolder() {
        val moved = document().movingPart(first, AssemblyId("A2"))
        val files = ProjectFiles.write(moved)
        assertTrue("hinge_a1/leaf_a2/part-1_p1/part.dittocad" in files)
        assertEquals(DocumentFormat.encode(moved), DocumentFormat.encode(ProjectFiles.read(files)))
    }

    @Test
    fun namesAreSlugsOfLettersAndDigitsThatCannotLeaveTheProject() {
        val named = document().updatingPart(first) { it.copy(name = "../..\\Pignon d''avance_Nø28 - 24400028: \"CON\"?") }
        val files = ProjectFiles.write(named)
        assertTrue("pignon-d-avance-n-28-24400028-con_p1/part.dittocad" in files, files.keys.toString())
        files.keys.forEach { place ->
            assertTrue(place.matches(SAFE), "$place holds only lowercase letters, digits, - and _")
            assertTrue(place.split('/').none { it == ".." || it.isEmpty() }, "$place stays in the project")
        }
    }

    @Test
    fun aRowNamedAsAFixedFileNeverTakesItsPlace() {
        val named = document().updatingPart(first) { part ->
            part.copy(features = part.features.map { if (it.name == "plate") it.copy(name = "part") else it })
        }.updatingPart(PartId("P2")) { it.copy(name = "assembly") }
        val files = ProjectFiles.write(named)
        assertTrue("part-1_p1/part_f1.dittocad" in files)
        assertTrue("hinge_a1/assembly_p2/part.dittocad" in files)
        assertEquals(DocumentFormat.encode(named), DocumentFormat.encode(ProjectFiles.read(files)))
    }

    @Test
    fun namesThatDifferByCaseAloneAreToldApart() {
        val named = document().updatingPart(first) { part ->
            part.copy(features = part.features.map { if (it.name == "outline") it.copy(name = "PLATE") else it })
        }
        val files = ProjectFiles.write(named).keys
        assertEquals(files.size, files.map { it.lowercase() }.toSet().size)
    }

    @Test
    fun everyFileIsYamlNamedDittocad() {
        ProjectFiles.write(document()).forEach { (place, text) ->
            assertTrue(place.endsWith(".dittocad"), place)
            assertTrue(!text.trimStart().startsWith("{"), "$place is YAML, not JSON")
        }
    }

    @Test
    fun theProjectsOwnFileSaysSoAndMayBeNamedForTheProject() {
        val files = ProjectFiles.write(document(), root = "Bracket.dittocad")
        assertTrue(ProjectFiles.saysProject(files.getValue("Bracket.dittocad")))
        assertTrue(files.filterKeys { it != "Bracket.dittocad" }.values.none(ProjectFiles::saysProject))
        assertEquals(DocumentFormat.encode(document()), DocumentFormat.encode(ProjectFiles.read(files, root = "Bracket.dittocad")))
        assertTrue(!ProjectFiles.saysProject(DocumentFormat.encode(document())), "an ordinary document's file has no header")
    }

    @Test
    fun theRootIsFoundAndNeverGuessed() {
        val project = setOf("project.dittocad", "Bracket.dittocad", "Lid.dittocad")
        fun rootOf(names: List<String>, projects: Set<String> = project) = ProjectFiles.rootOf(names) { it in projects }
        assertEquals(ProjectFiles.Root.At("project.dittocad"), rootOf(listOf("project.dittocad")), "only the default")
        assertEquals(ProjectFiles.Root.At("Bracket.dittocad"), rootOf(listOf("Bracket.dittocad")), "only a named one")
        assertEquals(ProjectFiles.Root.At("project.dittocad"), rootOf(listOf("Bracket.dittocad", "project.dittocad")), "both")
        assertEquals(
            ProjectFiles.Root.Choose(listOf("Bracket.dittocad", "Lid.dittocad")),
            rootOf(listOf("Lid.dittocad", "Bracket.dittocad")),
        )
        assertEquals(ProjectFiles.Root.None, rootOf(emptyList()), "none")
        assertEquals(ProjectFiles.Root.None, rootOf(listOf("plain.dittocad")), "a document's file with no header")
        assertEquals(ProjectFiles.Root.At("Bracket.dittocad"), rootOf(listOf("Bracket.dittocad", "plain.dittocad", "notes.txt")))
    }

    @Test
    fun aProjectsOwnFileIsNotOpenedAsADocument() {
        val root = ProjectFiles.write(document()).getValue(ProjectFiles.ROOT)
        assertTrue(runCatching { DocumentFormat.decode(root) }.isFailure)
    }

    private companion object {
        val SAFE = Regex("[a-z0-9_./-]+")
    }

    private fun changed(before: Map<String, String>, after: Map<String, String>): Set<String> =
        (before.keys + after.keys).filter { before[it] != after[it] }.toSet()
}
