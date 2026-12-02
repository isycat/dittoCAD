package dittocad.model

import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ProjectFolder
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.movingPart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A document written as a folder for version control (owner report 515): one folder per assembly and per part, one file
 * per top-level row, read back to the same document, an edit changing only the files of what it changed.
 */
class ProjectFolderTest {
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
    fun aFolderReadsBackToTheDocumentByteForByte() {
        val document = document()
        val files = ProjectFolder.write(document)
        assertEquals(DocumentFormat.encode(document), DocumentFormat.encode(ProjectFolder.read(files)))
    }

    @Test
    fun eachAssemblyAndPartHasAFolderInItsAssemblysAndEachTopLevelRowAFile() {
        val places = ProjectFolder.write(document()).keys
        assertEquals(
            setOf(
                "document.dittocad-folder",
                "Part 1 P1/part.json",
                "Part 1 P1/plate F1.json",
                "Part 1 P1/outline F2.json",
                "Part 1 P1/Bosses E1.json",
                "Hinge A1/assembly.json",
                "Hinge A1/Pin P2/part.json",
                "Hinge A1/Pin P2/pin F1.json",
                "Hinge A1/Leaf A2/assembly.json",
                "Hinge A1/Leaf A2/Flap P3/part.json",
                "Hinge A1/Leaf A2/Flap P3/flap F1.json",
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
        assertEquals(setOf("Part 1 P1/Bosses E1.json"), changed(ProjectFolder.write(before), ProjectFolder.write(after)))
    }

    @Test
    fun aVolumeAddedChangesItsPartsFileAndAddsOne() {
        val before = document()
        val after = before.updatingPart(first) { it.adding("rib", plate("1 mm", Operation.Add())).first }
        assertEquals(
            setOf("Part 1 P1/part.json", "Part 1 P1/rib F6.json"),
            changed(ProjectFolder.write(before), ProjectFolder.write(after)),
        )
    }

    @Test
    fun aPartIsFoundByTheIdItsFileHoldsWhateverItsFolderIsCalled() {
        val document = document()
        val moved = ProjectFolder.write(document).mapKeys { (place, _) -> place.replace("Hinge A1/", "renamed by hand/") }
        assertEquals(DocumentFormat.encode(document), DocumentFormat.encode(ProjectFolder.read(moved)))
    }

    @Test
    fun aPartRenamedLeavesItsOldFilesStaleAndNothingElse() {
        val before = document()
        val after = before.updatingPart(PartId("P2")) { it.copy(name = "Axle") }
        val existing = ProjectFolder.write(before).keys + setOf("README.md", "notes/todo.json", "Hinge A1/Pin P2/sketch.png")
        val written = ProjectFolder.write(after).keys
        assertEquals(setOf("Hinge A1/Pin P2/part.json", "Hinge A1/Pin P2/pin F1.json"), ProjectFolder.stale(existing, written))
        assertTrue(written.containsAll(setOf("Hinge A1/Axle P2/part.json", "Hinge A1/Axle P2/pin F1.json")))
    }

    @Test
    fun aPartMovedToAnotherAssemblyMovesToItsFolder() {
        val moved = document().movingPart(first, AssemblyId("A2"))
        val files = ProjectFolder.write(moved)
        assertTrue("Hinge A1/Leaf A2/Part 1 P1/part.json" in files)
        assertEquals(DocumentFormat.encode(moved), DocumentFormat.encode(ProjectFolder.read(files)))
    }

    @Test
    fun namesNoSystemAllowsInAFileNameAreMadeDashes() {
        val named = document().updatingPart(first) { it.copy(name = "a/b: c?") }
        assertTrue("a-b- c- P1/part.json" in ProjectFolder.write(named))
    }

    private fun changed(before: Map<String, String>, after: Map<String, String>): Set<String> =
        (before.keys + after.keys).filter { before[it] != after[it] }.toSet()
}
