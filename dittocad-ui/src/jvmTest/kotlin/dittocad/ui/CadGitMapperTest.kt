package dittocad.ui

import dittocad.exchange.picture.Picture
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImageFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.ProjectFiles
import dittocad.model.evaluation.addingAssembly
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Pure CAD-semantic path mapping, YAML attribute diffs, and commit-graph lane layout. */
class CadGitMapperTest {
    private fun assemblyDocument(): Document {
        val (part, boxId) = Part(name = "Base Plate").adding(
            "Main Body",
            ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm"),
        )
        val (withElem, _) = part.addingElement("Mounting Boss")
        val (withAsm, hingeId) = Document.of(withElem).addingAssembly("Hinge Assembly")
        val (withPin, _) = withAsm.addingPart("Hinge Pin", hingeId)
        assertNotNull(boxId)
        return withPin
    }

    @Test
    fun mapsProjectAssemblyPartElementAndOtherPathsAgainstLiveDocument() {
        val doc = assemblyDocument()
        val files = ProjectFiles.write(doc)
        val assemblyPath = files.keys.first { it.endsWith(ProjectFiles.ASSEMBLY) }
        val partPath = files.keys.first { it.endsWith(ProjectFiles.PART) && "hinge-pin" in it }
        val featurePath = files.keys.first { it.endsWith(".dittocad") && "main-body" in it }
        val elementPath = files.keys.first { it.endsWith(".dittocad") && "mounting-boss" in it }

        val projectItem = CadGitMapper.mapPath("cad/${ProjectFiles.ROOT}", "cad/", ProjectFiles.ROOT, doc)
        assertEquals(CadItemKind.PROJECT, projectItem.kind)
        assertEquals("cad", projectItem.displayName)

        val asmItem = CadGitMapper.mapPath("cad/$assemblyPath", "cad/", ProjectFiles.ROOT, doc)
        assertEquals(CadItemKind.ASSEMBLY, asmItem.kind)
        assertEquals("Hinge Assembly", asmItem.displayName)
        assertEquals(doc.assemblies.single().id, asmItem.assemblyId)

        val partItem = CadGitMapper.mapPath("cad/$partPath", "cad/", ProjectFiles.ROOT, doc)
        assertEquals(CadItemKind.PART, partItem.kind)
        assertEquals("Hinge Pin", partItem.displayName)
        assertEquals("Hinge Assembly", partItem.parentPath)
        assertNotNull(partItem.partId)

        val featItem = CadGitMapper.mapPath("cad/$featurePath", "cad/", ProjectFiles.ROOT, doc)
        assertEquals(CadItemKind.ELEMENT, featItem.kind)
        assertEquals("Main Body", featItem.displayName)
        assertEquals("Base Plate", featItem.parentPath)
        assertEquals(FeatureId("F1"), featItem.featureId)
        assertNull(featItem.elementId)

        val elemItem = CadGitMapper.mapPath("cad/$elementPath", "cad/", ProjectFiles.ROOT, doc)
        assertEquals(CadItemKind.ELEMENT, elemItem.kind)
        assertEquals("Mounting Boss", elemItem.displayName)
        assertEquals(ElementId("E1"), elemItem.elementId)

        val otherInProject = CadGitMapper.mapPath("cad/README.md", "cad/", ProjectFiles.ROOT, doc)
        assertEquals(CadItemKind.OTHER, otherInProject.kind)
        assertEquals("README.md", otherInProject.displayName)

        val outsideProject = CadGitMapper.mapPath("docs/spec.md", "cad/", ProjectFiles.ROOT, doc)
        assertEquals(CadItemKind.OTHER, outsideProject.kind)
        assertEquals("spec.md", outsideProject.displayName)
        assertEquals("docs", outsideProject.parentPath)
    }

    @Test
    fun fallsBackToHumanizedSlugsWhenDocumentIsAbsentOrItemDeleted() {
        val deletedPart = CadGitMapper.mapPath("hinge_a1/axle-pin_p2/part.dittocad", "", ProjectFiles.ROOT, document = null)
        assertEquals(CadItemKind.PART, deletedPart.kind)
        assertEquals("Axle pin", deletedPart.displayName)
        assertEquals("Hinge", deletedPart.parentPath)

        val deletedElement = CadGitMapper.mapPath("base-plate_p1/counter-bore_f7.dittocad", "", ProjectFiles.ROOT, document = null)
        assertEquals(CadItemKind.ELEMENT, deletedElement.kind)
        assertEquals("Counter bore", deletedElement.displayName)
        assertEquals("Base plate", deletedElement.parentPath)
        assertEquals(FeatureId("F7"), deletedElement.featureId)
    }

    @Test
    fun diffsCadYamlPropertiesConcisely() {
        val beforeDoc = Document.of(
            Part(name = "Bracket").adding(
                "Plate",
                ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "10 mm"),
            ).first.withParameter("hole", "8 mm"),
        )
        val afterDoc = Document.of(
            Part(name = "Bracket").adding(
                "Plate",
                ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "20 mm"), "14 mm"),
            ).first.withParameter("hole", "10 mm").withParameter("fillet", "2 mm"),
        )
        val beforeYaml = DocumentFormat.encode(beforeDoc)
        val afterYaml = DocumentFormat.encode(afterDoc)

        val diff = CadGitMapper.diffCadYaml(beforeYaml, afterYaml)
        assertTrue(diff.any { it.kind == PropertyChangeKind.MODIFIED && it.before == "10 mm" && it.after == "14 mm" }, "$diff")
        assertTrue(diff.any { it.kind == PropertyChangeKind.MODIFIED && it.before == "8 mm" && it.after == "10 mm" }, "$diff")
        assertTrue(diff.any { it.kind == PropertyChangeKind.ADDED && it.after == "2 mm" }, "$diff")
        assertTrue(namesOf(diff).containsAll(listOf("Distance", "Hole", "Fillet")), "${namesOf(diff)}")
        assertTrue(namesOf(diff).none { '[' in it || '.' in it }, "${namesOf(diff)}")
        assertEquals(emptyList(), CadGitMapper.diffCadYaml(afterYaml, afterYaml))
        assertEquals(emptyList(), CadGitMapper.diffCadYaml("not: [valid: yaml", null))
    }

    @Test
    fun anImagesPictureIsToldByItsSizeNotItsBytes() {
        fun with(picture: ByteArray) = DocumentFormat.encode(
            Document.of(Part(name = "Bracket").adding("plan", ImageFeature(checkNotNull(Picture.of(picture)), "40 mm")).first),
        )
        val change = CadGitMapper.diffCadYaml(with(pngOf(1, 1)), with(pngOf(3, 2))).single()
        assertEquals("1 × 1, 1 kB" to "3 × 2, 1 kB", change.before to change.after)
        assertEquals(listOf("Image"), namesOf(listOf(change)))
    }

    @Test
    fun computesTopologicalGraphLanesForBranchesAndMerges() {
        val commits = listOf(
            GitCommit("m1", "m1", listOf("b1", "f1"), "Ada", "2026-12-20T01:00:00Z", "Merge feat"),
            GitCommit("f1", "f1", listOf("base"), "Ada", "2026-12-19T02:00:00Z", "Feature edit"),
            GitCommit("b1", "b1", listOf("base"), "Ada", "2026-12-19T01:00:00Z", "Main edit"),
            GitCommit("base", "base", emptyList(), "Ada", "2026-12-18T00:00:00Z", "Initial"),
        )
        val rows = CadGitMapper.computeGraphLanes(commits)
        assertEquals(4, rows.size)
        assertEquals(0, rows[0].lane, "merge commit starts on lane 0")
        assertEquals(2, rows[0].outgoingEdges.size, "merge splits into two parent lanes")
        assertTrue(rows[1].lane != rows[2].lane, "parallel branch commits occupy distinct lanes")
        assertEquals(0, rows[3].lane, "root commit converges back onto lane 0")
        assertTrue(rows[3].outgoingEdges.isEmpty(), "root commit has no parent edges")
    }
}
