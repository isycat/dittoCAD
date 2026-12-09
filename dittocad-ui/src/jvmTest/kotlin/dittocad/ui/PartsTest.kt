package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import dittocad.code.units.Quantity
import dittocad.kernel.math.Vec3
import dittocad.model.document.PartId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Documents of several parts, driven as a user would: reports 71, 73, 147 and 148. */
@OptIn(ExperimentalTestApi::class)
class PartsTest {
    private val first = PartId("P1")

    private fun sample() = Workspace(Session(SampleModel.document(), SampleModel.TITLE))

    private fun ComposeUiTest.texts(tag: String) =
        onAllNodesWithTag(tag).fetchSemanticsNodes().map { node -> node.config[SemanticsProperties.Text].joinToString(" ") { it.text } }

    /** Where [point] of the model is in the model view, as it is drawn now. */
    private fun ComposeUiTest.onModel(session: Session, point: Vec3): Offset {
        val size = onNodeWithContentDescription("model view").fetchSemanticsNode().size
        val pixel = checkNotNull(session.view.camera.project(point, size.width, size.height)).pixel
        return Offset(pixel.x.toFloat(), pixel.y.toFloat())
    }

    @Test
    fun aNewDocumentStartsInItsOnePartWhichTheElementsPanelLists() = uiTest {
        val workspace = sample()
        workspace.newDocument()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        assertEquals(listOf("Part 1"), session.document.parts.map { it.name })
        assertTrue(session.view.inPart, "it is being edited from the start")
        assertEquals(listOf("Part 1"), texts(PART_ROW))
        onNodeWithTag(START_LIST).assertExists()
        onNodeWithText("Add box").performClick()
        waitForIdle()
        assertEquals(1, session.document.parts.single().features.size, "what is made is in the part")
    }

    @Test
    fun anAddedPartOpensEmptyWithItsStartListAndTheOtherPartsAreOutOfReach() = uiTest {
        val workspace = sample()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        onNodeWithContentDescription(ADD).performClick()
        waitForIdle()
        onNodeWithText(ADD_PART_TITLE).performClick()
        waitForIdle()
        assertEquals(listOf("Part 1", "Part 2"), texts(PART_ROW))
        assertEquals("Part 2", session.part.name, "the new part is the one edited")
        onNodeWithTag(START_LIST).assertExists()
        val sampleFace = session.view.shown.faces.first()
        assertEquals(first, session.view.drawing.partOf(sampleFace.body), "the first part is still drawn")
        assertFalse(session.view.reaches(sampleFace), "but out of reach while another is edited")
        onNodeWithText("Add box").performClick()
        waitForIdle()
        assertEquals(1, session.part.features.size, "the box goes into the part being edited")
        assertEquals(SampleModel.document().features, session.document.part(first).features, "the first part is as it was")
        session.undo()
        session.undo()
        assertEquals(1, session.document.parts.size, "adding a part is undone as any edit is")
        assertEquals(first, session.active)
    }

    @Test
    fun aPartIsSelectedWholeInThePanelAndOnTheModelAndShowsItsOwnInspector() = uiTest {
        val workspace = sample()
        val session = checkNotNull(workspace.front)
        setContent { DittoScreen(workspace) }
        onNodeWithTag(PART_ROW).performClick()
        assertEquals(Selection.Part(first), session.view.selection, "a click on its row selects it")
        onNode(hasText("Part 1") and hasAnyAncestor(hasTestTag("$PANEL_TITLE:${Panel.INSPECTOR.title}"))).assertExists()
        assertEquals(session.scene.faces.size, highlightedFaces(session, session.view.selection).size, "every face of it is lit")
        // Out of the part, the document is looked at whole, and a click on the model picks a part.
        session.view.select(Selection.Empty)
        assertTrue(workspace.runKeys("Escape"))
        assertFalse(session.view.inPart)
        val plateTop = onModel(session, Vec3(20.0, 20.0, 20.0))
        onNodeWithContentDescription("model view").performMouseInput { click(plateTop) }
        waitForIdle()
        assertEquals(Selection.Part(first), session.view.selection, "a click on the model selects the part")
        onNode(hasText("Part 1") and hasAnyAncestor(hasTestTag("$PANEL_TITLE:${Panel.INSPECTOR.title}"))).assertExists()
        onNodeWithContentDescription("model view").performMouseInput { doubleClick(plateTop) }
        waitForIdle()
        assertTrue(session.view.inPart, "a double click opens it")
        session.renamePart(first, "base")
        assertEquals(listOf("base"), texts(PART_ROW))
    }

    @Test
    fun theDocumentsParametersAreReadByItsPartsAndAPartIsRemovedButNeverTheLast() {
        val workspace = sample()
        val session = checkNotNull(workspace.front)
        session.setParameter(ParameterScope.OfDocument, "gap", "3 mm")
        session.setParameter("hole", "gap * 2")
        val values = session.evaluation.parameters.inScope
        assertTrue(values.getValue("hole").isCloseTo(values.getValue("gap") * Quantity.number(2.0)), "$values")
        assertTrue(session.evaluation.problems.isEmpty(), "${session.evaluation.problems}")
        session.addPart()
        val second = session.active
        assertEquals(values.getValue("gap"), session.evaluation.parameters.inScope["gap"], "the new part reads it too")
        session.view.select(Selection.Part(first))
        assertTrue(workspace.runCommand(Commands.DELETE))
        assertEquals(listOf(second), session.document.parts.map { it.id })
        session.view.select(Selection.Part(second))
        assertFalse(workspace.available(Commands.DELETE), "a document keeps at least one part")
    }
}
