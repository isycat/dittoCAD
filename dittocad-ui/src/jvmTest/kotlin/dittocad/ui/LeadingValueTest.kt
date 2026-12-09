package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextRange
import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.DraftFeature
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.ImportedFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Part
import dittocad.model.document.PathReference
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SweepFeature
import dittocad.viewport.EdgeKey
import kotlin.test.Test
import kotlin.test.assertEquals

/** Whatever is made around a value opens that value selected, so typing replaces it; made and valued is one undo step. */
@OptIn(ExperimentalTestApi::class)
class LeadingValueTest {
    private val session = Session(
        Part().adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "40 mm"), "20 mm")).first,
        "block",
    )
    private val workspace = Workspace(session)

    @Test
    fun everyKindOfFeatureOpensTheValueItIsMadeAround() {
        val box = ProfileDefinition.Rectangle("1 mm", "1 mm")
        val source = FeatureId("F1")
        val kinds = listOf(
            ExtrudeFeature(box, "5 mm") to SizeField.DISTANCE,
            ExtrudeFeature(box, "5 mm", extent = Extent.ThroughAll()) to null,
            CodeFeature("") to null,
            FaceMoveFeature(FaceReference("F1.top"), "1 mm") to SizeField.DISTANCE,
            PatternFeature(source, Placement.Along()) to SizeField.COUNT,
            MirrorFeature(source) to null,
            RevolveFeature(box) to SizeField.ANGLE,
            SweepFeature(box, PathReference.Curves(source, emptyList())) to SizeField.PORTION,
            ShellFeature("2 mm") to SizeField.THICKNESS,
            DraftFeature(emptyList()) to SizeField.ANGLE,
            BlendFeature(emptyList(), "2 mm", BlendShape.FILLET) to SizeField.RADIUS,
            BlendFeature(emptyList(), "2 mm", BlendShape.CHAMFER) to SizeField.DISTANCE,
            PlaneCutFeature(PlaneReference.Principal()) to null,
            ConstructionFeature(Datum.Plane()) to null,
            SketchFeature(SketchDefinition()) to null,
            ImportedFeature("part.step") to null,
        )
        kinds.forEach { (definition, field) -> assertEquals(field, leadingSize(definition), "$definition") }
    }

    private fun pickTopEdge() {
        val faces = setOf(FaceName("F1.top"), FaceName("F1.side0"))
        val edge = Blends.edgesBetween(session.evaluation.solids.getValue(BodyId("F1")), FaceName("F1.top"), FaceName("F1.side0")).single()
        session.view.select(Selection.Edges(listOf(EdgeKey("F1", edge, faces))))
    }

    private fun ComposeUiTest.onModel(label: String) =
        onNode(hasTestTag("$NUMBER_FIELD:$label") and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))

    private fun selected(range: TextRange) = SemanticsMatcher("its value selected") {
        it.config[SemanticsProperties.TextSelectionRange] ==
            range
    }

    @Test
    fun aFilletOpensItsRadiusOnTheModelSelectedTypingReplacesItAndOneUndoTakesBoth() = uiTest {
        Panel.entries.forEach { workspace.panels[it] = workspace.panels[it].copy(collapsed = true) }
        setContent { DittoScreen(workspace) }
        val before = session.document
        pickTopEdge()
        workspace.runCommand(Commands.FILLET)
        waitForIdle()
        onModel("Radius").assertIsFocused().assert(selected(TextRange(0, 1)))
        onModel("Radius").performTextInput("3")
        onModel("Radius").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("3 mm", (session.part.features.last().definition as BlendFeature).size)
        session.undo()
        assertEquals(before, session.document, "made and valued, one step")
    }

    @Test
    fun enterInTheRadiusAFilletOpensWithKeepsItAndClosesItsTool() = uiTest {
        Panel.entries.forEach { workspace.panels[it] = workspace.panels[it].copy(collapsed = true) }
        setContent { DittoScreen(workspace) }
        pickTopEdge()
        workspace.runCommand(Commands.FILLET)
        waitForIdle()
        onModel("Radius").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals(null, session.openTool(), "Enter with nothing typed closes the fillet's tool")
        assertEquals(0, onAllNodes(hasTestTag(SIZE_EDITOR)).fetchSemanticsNodes().size, "and its radius closes")
        assertEquals("2 mm", (session.part.features.last().definition as BlendFeature).size, "kept as made")
    }

    @Test
    fun oneEscapeInTheRadiusTheFilletOpensWithTakesTheFilletBackAndLeavesIt() = uiTest {
        // Escape discards and exits (owner): not the field first and the fillet on a second press.
        Panel.entries.forEach { workspace.panels[it] = workspace.panels[it].copy(collapsed = true) }
        setContent { DittoScreen(workspace) }
        val before = session.document
        val steps = session.historyLength
        pickTopEdge()
        workspace.runCommand(Commands.FILLET)
        waitForIdle()
        onModel("Radius").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertEquals(before, session.document, "the fillet is taken back")
        assertEquals(null, session.openTool(), "its tool is closed")
        assertEquals(steps, session.historyLength, "nothing left to undo")
    }

    @Test
    fun whereTheModelDoesNotShowItTheInspectorOpensIt() = uiTest {
        setContent { DittoScreen(workspace) }
        val before = session.document
        session.shell(emptyList(), listOf(BodyId("F1")))
        val shell = session.part.features.last().id
        // As where its size stands nowhere on the model: the viewport found none to open.
        session.view.opening = Opening(shell, SizeField.THICKNESS, onModel = false)
        waitForIdle()
        onNodeWithTag("$NUMBER_FIELD:Thickness").assertIsFocused().assert(selected(TextRange(0, 1)))
        onNodeWithTag("$NUMBER_FIELD:Thickness").performTextInput("3")
        onNodeWithTag("$NUMBER_FIELD:Thickness").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("3 mm", (session.part.feature(shell).definition as ShellFeature).thickness)
        session.undo()
        assertEquals(before, session.document, "made and valued, one step")
    }
}
