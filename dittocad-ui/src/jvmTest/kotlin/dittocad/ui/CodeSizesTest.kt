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
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.CodeFeature
import dittocad.model.document.Document
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.viewport.Annotation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
    fun aSizeOfACodeVolumesFaceIsEditedOnTheModelAndWritesTheScriptsNumber() = uiTest {
        // The panels folded, so no size on the model stands under one whatever the window's size.
        Panel.entries.forEach { workspace.panels[it] = workspace.panels[it].copy(collapsed = true) }
        setContent { DittoScreen(workspace) }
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
    fun aSelectedCodeVolumeShowsEachOfItsNumbersOnceToEdit() = uiTest {
        setContent { DittoScreen(workspace) }
        sample.view.select(Selection.Feature(block))
        waitForIdle()
        onNodeWithTag("$DRIVEN_SIZE:size").assertExists()
        onNodeWithTag("$DRIVEN_SIZE:size 2").assertDoesNotExist()
    }

    @Test
    fun aSizeTheScriptComputesFromANumberIsEditedThroughThatNumber() {
        val source = "val size by param(10.mm)\nval block by volume(box(size * 2, size + 5.mm, 3 * 5.mm))"
        val session = Session(Document.of(Part().adding("block", CodeFeature(source)).first), "computed")
        val top = session.view.shown.faces.first {
            it.face.surface is Plane &&
                it.face.normalAt(Vec3(1.0, 1.0, 15.0)).distanceTo(Vec3.Z) < 1e-9
        }
        val sizes = mainSizes(top, { Over.AIR }, session.view.camera.up, Units.onModel).orEmpty().mapNotNull { session.codeDriven(top, it) }
        assertEquals(listOf("20 mm", "15 mm"), sizes.map { it.expression }.sorted().reversed(), "the width and depth, each as it is")
        assertTrue(sizes.all { it.label == "size" })
        val width = sizes.first { it.expression == "20 mm" }
        assertTrue(session.driveCheck(assertNotNull(width.drive))("31") is FieldCheck.Valid)
        assertTrue(session.driveCheck(assertNotNull(width.drive))("size") is FieldCheck.Invalid, "a name is not put in a number's place")
        session.setDrivenSize(FeatureId("F1"), width, "31 mm")
        assertEquals("val size by param(15.5.mm)\nval block by volume(box(size * 2, size + 5.mm, 3 * 5.mm))", source(session))
        assertEquals(31.0, session.evaluation.bodies.values.single().bounds.size.x, 1e-9)
        val front = session.view.shown.faces.first {
            it.face.surface is Plane &&
                it.face.normalAt(Vec3(1.0, 0.0, 1.0)).distanceTo(-Vec3.Y) < 1e-9
        }
        val height = mainSizes(front, { Over.AIR }, session.view.camera.up, Units.onModel).orEmpty()
            .mapNotNull { session.codeDriven(front, it) }.single { it.label != "size" }
        assertTrue(session.driveCheck(assertNotNull(height.drive))("10") is FieldCheck.Invalid, "a third of 10 mm has no decimal")
    }

    @Test
    fun draggingAFaceOfACodeVolumeWritesTheNumberThatDrivesIt() {
        val source = "val size by param(10.mm)\n// the lid\nval block by volume(box(size * 2, 20.mm, size + 5.mm))"
        val session = Session(Document.of(Part().adding("block", CodeFeature(source)).first), "dragged")
        fun facing(normal: Vec3) = session.view.shown.faces.first {
            it.face.surface is Plane && it.face.normalAt((it.face.surface as Plane).frame.origin).distanceTo(normal) < 1e-9
        }
        session.view.select(facing(Vec3.Z))
        val (key, handles) = assertNotNull(handlesShown(session))
        val lift = handles.single()
        assertEquals(FeatureId("F1"), key, "the script's own number, not a new press-pull")
        session.dragTo(key, checkNotNull(lift.drag(lift.length + 6.0)))
        assertEquals("val size by param(16.mm)\n// the lid\nval block by volume(box(size * 2, 20.mm, size + 5.mm))", source(session))
        assertTrue(session.part.features.none { it.definition is FaceMoveFeature })
        session.view.select(facing(Vec3.X))
        val (_, sides) = assertNotNull(handlesShown(session))
        session.dragTo(FeatureId("F1"), checkNotNull(sides.single().drag(sides.single().length - 12.0)))
        assertEquals("val size by param(10.mm)\n// the lid\nval block by volume(box(size * 2, 20.mm, size + 5.mm))", source(session))
        assertEquals(20.0, session.evaluation.bodies.values.single().bounds.size.x, 1e-9)
    }

    private fun source(session: Session) = (session.part.feature(FeatureId("F1")).definition as CodeFeature).source

    /** [face]'s overall sizes, as a picked face shows them. */
    private fun annotate(face: dittocad.viewport.FaceKey): List<Annotation> =
        mainSizes(face, { Over.AIR }, sample.view.camera.up, Units.onModel).orEmpty()
}
