package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.CodeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.viewport.Annotation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The sample's block, a code volume `box(size, size, 20.mm)` with `size` a parameter of 40 mm: its sizes on the model
 * that the script's numbers drive open for editing on a click, as an extrusion's do, and write the script's number.
 */
@OptIn(ExperimentalTestApi::class)
class CodeSizesTest {
    private val sample = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(sample)
    private val block = FeatureId("F2")

    private fun source() = (sample.part.feature(block).definition as CodeFeature).source

    private fun face(normal: Vec3, at: Vec3) = sample.view.shown.faces.first {
        it.body.startsWith("F2") && it.face.surface is Plane && it.face.normalAt(at).distanceTo(normal) < 1e-9 &&
            kotlin.math.abs(it.face.surface.signedDistance(at)) < 1e-9
    }

    private fun ComposeUiTest.onModel(label: String) =
        onNode(hasTestTag("$NUMBER_FIELD:$label") and hasAnyAncestor(hasTestTag(SIZE_EDITOR)))

    @Test
    fun aFaceShowsTheSizesItsScriptsNumbersDriveAndOnlyThose() {
        val top = face(Vec3.Z, Vec3(90.0, 20.0, 20.0))
        val spans = annotate(top)
        val driven = spans.mapNotNull { sample.codeDriven(top, it) }
        assertEquals(listOf("size", "size"), driven.map { it.label }, "its width and depth, both the parameter size")
        assertTrue(driven.all { it.expression == "40 mm" })
        val front = face(-Vec3.Y, Vec3(90.0, 0.0, 10.0))
        val height = annotate(front).mapNotNull { sample.codeDriven(front, it) }.firstOrNull { it.label != "size" }
        assertEquals("20 mm", height?.expression, "its height, the literal the script writes")
        val plate = sample.view.shown.faces.first { it.body == "F1" && it.face.surface is Plane }
        assertNull(sample.codeDriven(plate, spans.first()), "a face of the plate is no script's")
    }

    @Test
    fun aSizeOfACodeVolumesFaceIsEditedOnTheModelAndWritesTheScriptsNumber() = runComposeUiTest {
        // The panels folded, so no size on the model stands under one whatever the window's size.
        Panel.entries.forEach { workspace.panels[it] = workspace.panels[it].copy(collapsed = true) }
        setContent { App(workspace) }
        sample.view.select(Pick.OnFace(face(Vec3.Z, Vec3(90.0, 20.0, 20.0))))
        // In the middle of the view, clear of the panels.
        sample.view.frameSelection()
        waitForIdle()
        onNodeWithTag("$DRIVEN_SIZE:size").assertExists()
        onNodeWithTag("$DRIVEN_SIZE:size 2").assertExists()
        onNodeWithTag("$DRIVEN_SIZE:size 2").performClick()
        onModel("size").performTextReplacement("50")
        onModel("size").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertTrue("param(50.mm)" in source() || "param(50 mm)" in source(), source())
        assertEquals(emptyList(), sample.evaluation.problems)
        assertEquals(50.0, sample.evaluation.bodies.entries.first { it.key.value.startsWith("F2") }.value.bounds.size.y, 1e-9)
    }

    @Test
    fun aSelectedCodeVolumeShowsEachOfItsNumbersOnceToEdit() = runComposeUiTest {
        setContent { App(workspace) }
        sample.view.select(Selection.Feature(block))
        waitForIdle()
        onNodeWithTag("$DRIVEN_SIZE:size").assertExists()
        onNodeWithTag("$DRIVEN_SIZE:size 2").assertDoesNotExist()
    }

    /** [face]'s overall sizes, as a picked face shows them. */
    private fun annotate(face: dittocad.viewport.FaceKey): List<Annotation> =
        mainSizes(face, { Over.AIR }, sample.view.camera.up, Units.onModel).orEmpty()
}
