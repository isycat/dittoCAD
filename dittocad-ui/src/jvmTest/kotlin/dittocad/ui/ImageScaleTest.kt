package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.exchange.picture.Picture
import dittocad.kernel.math.Vec2
import dittocad.model.document.Document
import dittocad.model.document.ImageFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.DatumGeometry
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Scale by dimension: a line drawn on an image and its real length size the image about its middle, and nothing else is kept. */
@OptIn(ExperimentalTestApi::class)
class ImageScaleTest {
    private val start = Part(name = "Part 1").withParameter("wide", "100 mm")
        .adding("plan", ImageFeature(checkNotNull(Picture.of(pngOf(40, 20))), width = "wide"))
    private val image = start.second
    private val session = Session(Document.of(start.first), "plan")
    private val workspace = Workspace(session)
    private val written get() = assertIs<ImageFeature>(session.part.feature(image).definition)
    private val tool get() = assertNotNull(session.view.images.scaling)

    private fun open() {
        session.view.select(Selection.Feature(image))
        workspace.runKeys("S")
        tool
    }

    /** Clicks a spot of the image, a hundred pixels to its width. */
    private fun click(x: Double, y: Double) = Vec2(x, y).let { spot ->
        session.scaleClicked(spot, REACH) { ((it - spot).length * PIXELS).toFloat() }
    }

    private fun drawn() {
        open()
        click(-0.25, 0.0)
        click(0.25, 0.0)
    }

    @Test
    fun aLineAndItsRealLengthSizeTheImageAsOneStep() {
        val steps = session.historyLength
        drawn()
        assertEquals("50 mm", session.scaleLineSize()?.driven?.single()?.expression, "as it measures now")
        session.scaleLineTo("5")
        session.scaleLineTo("180 mm")
        assertEquals("360 mm", written.width)
        val laid = assertIs<DatumGeometry.Plane>(session.evaluation.datums[image])
        assertEquals(0.0, laid.frame.origin.length, 1e-9, "about its middle")
        assertEquals(Vec2(-0.25, 0.0) to Vec2(0.25, 0.0), tool.line, "the line on its spots")
        session.applyTool()
        assertNull(session.openTool())
        assertEquals(steps + 1, session.historyLength)
        assertEquals("Scale by dimension", session.undoSteps.first())
        assertEquals(1, session.part.features.size, "no line is left")
        assertTrue("wide" in session.view.announced?.name.orEmpty(), "it says the width no longer follows the parameter")
        session.undo()
        assertEquals("wide", written.width)
        assertEquals("Scale by dimension", session.redoSteps.first())
        session.redo()
        assertEquals("Scale by dimension", session.undoSteps.first())
    }

    @Test
    fun aWidthTypedIsNamedForWhatItSets() {
        session.update(image) { it.copy(definition = written.withSize(SizeField.WIDTH, "90 mm")) }
        assertEquals("Set Width of plan to 90 mm", session.undoSteps.first())
    }

    @Test
    fun cancelledItLeavesNothing() {
        val steps = session.historyLength
        drawn()
        session.scaleLineTo("180 mm")
        session.cancelTool()
        assertEquals("wide", written.width)
        assertEquals(steps, session.historyLength)
        assertNull(session.view.images.scaling)
    }

    @Test
    fun anEndOnTheStartIsNotTakenAndNeitherIsAThird() {
        open()
        click(0.1, 0.1)
        click(0.12, 0.1)
        assertNull(tool.end)
        click(0.4, 0.1)
        click(0.0, 0.0)
        assertEquals(Vec2(0.4, 0.1), tool.end)
    }

    @Test
    fun anEndDraggedChangesTheNumberUntilALengthIsGivenThenTheImage() {
        drawn()
        fun drag(x: Double) {
            assertTrue(tool.grab(REACH) { ((it - checkNotNull(tool.end)).length * PIXELS).toFloat() })
            tool.dragTo(Vec2(x, 0.0))
        }
        drag(0.35)
        session.scaleEndDropped()
        assertEquals("wide", written.width)
        assertEquals("60 mm", session.scaleLineSize()?.driven?.single()?.expression)
        session.scaleLineTo("120 mm")
        assertEquals("200 mm", written.width)
        drag(0.05)
        assertEquals("200 mm", written.width, "not while it is dragged")
        session.scaleEndDropped()
        assertEquals("400 mm", written.width)
        assertEquals("120 mm", tool.length)
    }

    @Test
    fun aLockedImageRefusesAsEverythingLockedDoes() {
        session.view.select(Selection.Feature(image))
        session.toggleLock()
        drawn()
        session.scaleLineTo("180 mm")
        assertEquals("wide", written.width)
        assertEquals("50 mm", session.scaleLineSize()?.driven?.single()?.expression, "the length it still has")
        assertEquals("plan", session.view.unlockOffer?.name)
    }

    @Test
    fun withNoImagePickedItWaitsForOne() {
        session.view.select(Selection.Empty)
        assertTrue(workspace.runCommand(ImageCommands.SCALE_BY_DIMENSION))
        assertIs<OpenTool.Awaiting>(session.openTool())
        session.view.constructClicked(Pick.OnDatum(image))
        assertIs<OpenTool.ScaleByDimension>(session.openTool())
    }

    @Test
    fun withThePartClosedTheImageClickedOpensItAndTheToolGoesOn() {
        session.view.enterPart(null)
        assertTrue(workspace.runCommand(ImageCommands.SCALE_BY_DIMENSION))
        val (shown) = shownDatums(session).keys.toList()
        session.view.constructClicked(Pick.OnDatum(shown))
        assertTrue(session.view.inPart)
        assertEquals(image, assertIs<OpenTool.ScaleByDimension>(session.openTool()).tool.image)
    }

    @Test
    fun withThePartClosedAnImageClickedPicksItsPart() {
        session.view.enterPart(null)
        session.view.select(Pick.OnDatum(shownDatums(session).keys.single()))
        assertEquals(Selection.Part(session.active), session.view.selection)
    }

    private fun shown(test: ComposeUiTest.() -> Unit) = uiTest {
        session.view.camera = session.view.camera.copy(yaw = -PI / 2, pitch = PI / 2)
        setContent { DittoScreen(workspace) }
        waitForIdle()
        open()
        waitForIdle()
        test()
    }

    private fun ComposeUiTest.clicked(dx: Float) {
        onNodeWithContentDescription("model view").performMouseInput { click(center + Offset(dx, 0f)) }
        waitForIdle()
    }

    private fun ComposeUiTest.pressed(key: Key) {
        val field = onAllNodes(hasTestTag(SIZE_EDITOR)).fetchSemanticsNodes().isNotEmpty()
        onNodeWithTag(if (field) SIZE_EDITOR else APP_ROOT).performKeyInput { pressKey(key) }
        waitForIdle()
    }

    private fun ComposeUiTest.typed(length: String) {
        onNode(hasSetTextAction() and (hasTestTag(SIZE_EDITOR) or hasAnyAncestor(hasTestTag(SIZE_EDITOR))))
            .performTextReplacement(length)
        // What is typed is taken once typing pauses.
        mainClock.advanceTimeBy(PAUSE)
        waitForIdle()
    }

    @Test
    fun drawnWithTheMouseItsLengthOpensAndEnterAppliesIt() = shown {
        clicked(-60f)
        clicked(60f)
        val (from, to) = assertNotNull(tool.line)
        onNodeWithTag(SIZE_EDITOR).assertExists("its length open to type into")
        typed("180")
        pressed(Key.Enter)
        assertNull(session.openTool(), "applied and closed")
        assertEquals(180.0 / from.distanceTo(to), assertNotNull(lengthOf(written.width, emptyMap())), 1e-3)
        assertEquals(1, session.undoSteps.size)
    }

    @Test
    fun escapeInTheLengthPutsItBackThenClosesTheTool() = shown {
        clicked(-60f)
        clicked(60f)
        typed("9")
        assertTrue(written.width != "wide", "sized as it is typed")
        pressed(Key.Escape)
        assertEquals("wide", written.width)
        assertNotNull(session.view.images.scaling, "the tool is still open")
        pressed(Key.Escape)
        assertNull(session.view.images.scaling)
    }

    @Test
    fun aLengthTypedBeforeTheEndEndsTheLineAtThePointer() = shown {
        clicked(-60f)
        onNodeWithContentDescription("model view").performMouseInput { moveTo(center + Offset(90f, 0f)) }
        waitForIdle()
        val (from, to) = assertNotNull(tool.line)
        pressed(Key.Seven)
        typed("75")
        assertEquals(from to to, tool.line, "the end stays at the pointer")
        pressed(Key.Enter)
        assertNull(session.openTool())
        assertEquals(75.0 / from.distanceTo(to), assertNotNull(lengthOf(written.width, emptyMap())), 1e-3)
    }

    private companion object {
        const val PIXELS = 100.0
        const val REACH = 5f
        const val PAUSE = 2_000L
    }
}
