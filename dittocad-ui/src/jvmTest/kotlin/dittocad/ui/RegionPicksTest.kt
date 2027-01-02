package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import dittocad.kernel.math.Vec3
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchCurve
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPointId
import dittocad.viewport.Camera
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Report 633: profiles are picked from a selected sketch. With a sketch
 * selected, a click inside one of its regions picks that profile, Ctrl or Shift adds another, the one under the pointer
 * is lit first, and Extrude takes the profiles picked.
 */
@OptIn(ExperimentalTestApi::class)
class RegionPicksTest {
    private val sketch = FeatureId("F1")

    /** Two 30 by 20 rectangles side by side: two regions. */
    private fun rectangle(drawn: SketchDefinition, x: Double): SketchDefinition {
        val (points, corners) = listOf(x to 0.0, x + 30.0 to 0.0, x + 30.0 to 20.0, x to 20.0)
            .fold(drawn to emptyList<SketchPointId>()) { (next, ids), (px, py) ->
                next.addingPoint(px, py).let { (with, id) -> with to ids + id }
            }
        return corners.indices.fold(points) { next, i ->
            next.addingCurve { SketchCurve.Line(it, corners[i], corners[(i + 1) % corners.size]) }.first
        }
    }

    private val part = Session(Part().adding("sketch", SketchFeature(rectangle(rectangle(SketchDefinition(), 0.0), 40.0))).first, "plate")
    private val workspace = Workspace(part, modelDrawing = testModelDrawing())

    init {
        // Looked at from above, the two rectangles in the middle of the view, clear of the panels at its sides.
        part.view.camera = Camera(Vec3(35.0, 10.0, 0.0), 150.0, -PI / 2, PI / 2)
    }

    private fun regionAt(x: Double, y: Double): String {
        val solved = assertNotNull(part.evaluation.sketches[sketch])
        return assertNotNull(regionAt(solved, dittocad.kernel.math.Vec2(x, y)), "a region at $x, $y")
    }

    private fun ComposeUiTest.pixel(x: Double, y: Double): Offset {
        val size = onNodeWithContentDescription("model view").fetchSemanticsNode().size
        val at = assertNotNull(part.view.camera.project(Vec3(x, y, 0.0), size.width, size.height)).pixel
        return Offset(at.x.toFloat(), at.y.toFloat())
    }

    @Test
    fun clicksInsideASelectedSketchsRegionsPickThemAndExtrudeTakesThem() = uiTest {
        val (left, right) = regionAt(15.0, 10.0) to regionAt(55.0, 10.0)
        assertTrue(left != right, "two regions")
        setContent { DittoScreen(workspace) }
        part.view.select(Selection.Feature(sketch))
        waitForIdle()
        val model = onNodeWithContentDescription("model view")
        model.performMouseInput { moveTo(pixel(15.0, 10.0)) }
        waitForIdle()
        assertEquals(Input.Region(sketch, left), part.view.regionHovered, "the region under the pointer is lit first")
        model.performMouseInput { click(pixel(15.0, 10.0)) }
        waitForIdle()
        assertEquals(Selection.Regions(sketch, listOf(left)), part.view.selection, "a click inside picks that profile")
        // Well after the first click, so the next is a click of its own, not a double click.
        mainClock.advanceTimeBy(DOUBLE_CLICK_WAIT)
        model.performMultiModalInput {
            key { keyDown(Key.CtrlLeft) }
            mouse { click(pixel(55.0, 10.0)) }
            key { keyUp(Key.CtrlLeft) }
        }
        waitForIdle()
        assertEquals(Selection.Regions(sketch, listOf(left, right)), part.view.selection, "Ctrl adds the other")
        assertTrue(workspace.runCommand(SketchCommands.EXTRUDE), "Extrude is offered for the profiles picked")
        waitForIdle()
        val swept = part.part.features.mapNotNull { it.definition as? ExtrudeFeature }
            .flatMap { assertIs<ProfileDefinition.Sketched>(it.profile).regions.orEmpty() }
        assertEquals(setOf(left, right), swept.toSet(), "Extrude takes both profiles picked")
    }

    @Test
    fun anOpenSketchExtrudesOnlyTheProfilePicked() {
        val right = regionAt(55.0, 10.0)
        part.openSketch(sketch)
        part.view.sketch.picked = listOf(SketchItem.Region(right))
        part.sweepSketch(sketch, Sweep.EXTRUDE)
        val made = part.part.features.mapNotNull { it.definition as? ExtrudeFeature }.single()
        val profile = assertIs<ProfileDefinition.Sketched>(made.profile)
        assertEquals(listOf(right), profile.regions)
        assertEquals(listOf(right), part.regionsIn(profile))
    }

    @Test
    fun eOnAPickedProfileExtrudesItWithItsDistanceTakingTheKeyboardAtOnce() = uiTest {
        val left = regionAt(15.0, 10.0)
        setContent { DittoScreen(workspace) }
        part.view.select(Selection.Regions(sketch, listOf(left)))
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.E) }
        waitForIdle()
        val made = assertNotNull(part.part.features.lastOrNull { it.definition is ExtrudeFeature }, "E extrudes the profile picked")
        assertEquals(listOf(left), assertIs<ProfileDefinition.Sketched>((made.definition as ExtrudeFeature).profile).regions)
        numberText("Distance").assertIsFocused()
        assertTrue(workspace.keysOwned, "typed keys go to the distance")
        typesOverTheDistance()
    }

    @Test
    fun eOnASketchUnderThePanelsOpensItsDistanceWhereItShowsTakingTheKeyboard() = uiTest {
        setContent { DittoScreen(workspace) }
        part.view.select(Selection.Feature(sketch))
        waitForIdle()
        onRoot().performKeyInput { pressKey(Key.E) }
        waitForIdle()
        numberText("Distance").assertIsFocused()
        assertTrue(workspace.keysOwned, "typed keys go to the distance")
        typesOverTheDistance()
    }

    /** 7 and Enter typed: the distance is 7 mm, what it opened with typed over, never typed beside. */
    private fun ComposeUiTest.typesOverTheDistance() {
        numberField("Distance").performTextInput("7")
        numberField("Distance").performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        val made = part.part.features.last { it.definition is ExtrudeFeature }
        assertEquals("7", (made.definition as ExtrudeFeature).distance.removeSuffix("mm").trim(), "7 typed over the distance")
    }

    @Test
    fun ctrlClickingAPickedProfileTakesItOutAndTheLastLeavesTheSketchSelected() = uiTest {
        val left = regionAt(15.0, 10.0)
        setContent { DittoScreen(workspace) }
        part.view.select(Selection.Regions(sketch, listOf(left)))
        waitForIdle()
        onNodeWithContentDescription("model view").performMultiModalInput {
            key { keyDown(Key.ShiftLeft) }
            mouse { click(pixel(15.0, 10.0)) }
            key { keyUp(Key.ShiftLeft) }
        }
        waitForIdle()
        assertEquals(Selection.Feature(sketch), part.view.selection, "the last profile taken out leaves its sketch selected")
    }
}

private const val DOUBLE_CLICK_WAIT = 2_000L
