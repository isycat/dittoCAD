package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeReference
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Picked edges filleted or chamfered from the selection's actions, the blend's size then edited in the inspector. */
@OptIn(ExperimentalTestApi::class)
class BlendCommandTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)

    private fun pickTopEdge() {
        val faces = setOf(FaceName("F1.top"), FaceName("F1.side0"))
        val edge = Blends.edgesBetween(session.evaluation.solids.getValue(BodyId("F1")), FaceName("F1.top"), FaceName("F1.side0")).single()
        session.view.select(Selection.Edges(listOf(EdgeKey("F1", edge, faces))))
    }

    @Test
    fun pickedEdgesAreFilletedFromTheSelectionsActionsAndTheRadiusIsEditedInTheInspector() = uiTest {
        assertFalse(workspace.runsOnPicks(Commands.FILLET), "not without edges picked")
        pickTopEdge()
        assertTrue(workspace.runCommand(Commands.FILLET))
        val blend = session.part.features.last()
        val edge = EdgeReference(FaceReference("F1.side0"), FaceReference("F1.top"))
        assertEquals(BlendFeature(listOf(edge), "2 mm", BlendShape.FILLET), blend.definition, "the edge picked alone (report 501)")
        assertEquals(Selection.Feature(blend.id), session.view.selection, "selected, for its size to be set")
        assertEquals(emptyList(), session.evaluation.problems)
        assertEquals("fillet", kindOf(blend))
        setContent { DittoScreen(workspace) }
        typedIn(inInspector("Radius")).performTextReplacement("3")
        typedIn(inInspector("Radius")).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("3 mm", (session.part.features.last().definition as BlendFeature).size)
        assertEquals(emptyList(), session.evaluation.problems)
        // Its value is the inspector's, one Enter one edit to undo; its face drags it too (report 310).
        assertEquals(listOf(HandleName.RADIUS), handlesShown(session)?.second.orEmpty().map { it.name }, "an arrow on its face")
        session.undo()
        assertEquals("2 mm", (session.part.features.last().definition as BlendFeature).size, "one undo, back to 2 mm")
    }

    @Test
    fun filletCornersCanBeChosenDuringCreationAndChangedLater() = chooseCorners(Commands.FILLET)

    @Test
    fun chamferCornersCanBeChosenDuringCreationAndChangedLater() = chooseCorners(Commands.CHAMFER)

    private fun chooseCorners(command: String) = uiTest {
        pickTopEdge()
        assertTrue(workspace.runCommand(command))
        val row = session.part.features.last()
        val original = row.definition as BlendFeature
        assertEquals(BlendCorner.TOOL_ACCURATE, original.corner)
        assertEquals(row.id, session.view.operation)
        setContent { DittoTheme { InspectorContent(session) } }
        onNodeWithText("Corners").assertExists()
        onNodeWithText("Even").performClick()
        waitForIdle()
        val even = original.copy(corner = BlendCorner.EVEN)
        assertEquals(even, session.definitionOf(row.id))
        runOnIdle {
            session.applyTool()
            session.view.select(Selection.Feature(row.id))
        }
        onNodeWithText("Tool-accurate").performClick()
        waitForIdle()
        assertEquals(original, session.definitionOf(row.id))
        assertEquals(2, session.part.features.size)
        runOnIdle { session.undo() }
        assertEquals(even, session.definitionOf(row.id))
    }

    @Test
    fun aChamferIsTheSameActionCutFlat() {
        pickTopEdge()
        assertTrue(workspace.runCommand(Commands.CHAMFER))
        assertEquals(BlendShape.CHAMFER, (session.part.features.last().definition as BlendFeature).shape)
        assertEquals(emptyList(), session.evaluation.problems)
    }

    @Test
    fun itsShapeSwitchedNamesItAnewUnlessItWasNamedByHand() {
        pickTopEdge()
        assertTrue(workspace.runCommand(Commands.FILLET))
        val id = session.part.features.last().id
        fun shaped(shape: BlendShape): String {
            session.setDefinition(id, (session.definitionOf(id) as BlendFeature).copy(shape = shape))
            return session.part.features.last().name
        }
        assertEquals("Chamfer", shaped(BlendShape.CHAMFER))
        assertEquals("Fillet", shaped(BlendShape.FILLET))
        session.update(id) { it.copy(name = "Rim") }
        assertEquals("Rim", shaped(BlendShape.CHAMFER))
    }

    @Test
    fun aPickedFaceIsBlendedAllRoundAndKeptAsTheFace() {
        val top = session.evaluation.solids.getValue(BodyId("F1")).faces.single { it.name == FaceName("F1.top") }
        session.view.select(Selection.Faces(listOf(FaceKey("F1", top))))
        assertTrue(workspace.runsOnPicks(Commands.FILLET) && workspace.runsOnPicks(Commands.CHAMFER), "a face is blended as its edges are")
        assertTrue(workspace.runCommand(Commands.FILLET))
        val blend = session.part.features.last().definition as BlendFeature
        assertEquals(BlendFeature(emptyList(), "2 mm", BlendShape.FILLET, faces = listOf(FaceReference("F1.top"))), blend)
        assertEquals(emptyList(), session.evaluation.problems)
        val rounds = session.evaluation.solids.getValue(BodyId("F1")).faces.count { it.name.value.startsWith("F2[") }
        assertTrue(rounds >= 4, "a round face for each of the top's four edges: $rounds")
    }

    @Test
    fun aPickedVolumeIsBlendedOnEveryEdge() {
        session.view.select(Selection.Body(BodyId("F1")))
        assertTrue(workspace.runCommand(Commands.CHAMFER))
        val blend = session.part.features.last().definition as BlendFeature
        assertEquals(listOf(BodyId("F1")), blend.bodies)
        assertEquals(emptyList(), session.evaluation.problems)
        val bands = session.evaluation.solids.getValue(BodyId("F1")).faces.count { it.name.value.startsWith("F2[") }
        assertTrue(bands >= 12, "a band for each of the block's twelve edges: $bands")
    }
}

/** The inspector's field [label], not the one open for it on the model. */
private fun inInspector(label: String) = androidx.compose.ui.test.hasTestTag("$NUMBER_FIELD:$label") and
    !androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(SIZE_EDITOR))
