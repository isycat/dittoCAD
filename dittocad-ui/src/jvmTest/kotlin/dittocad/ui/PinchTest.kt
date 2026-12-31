package dittocad.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import dittocad.viewport.Camera
import dittocad.viewport.Picking
import dittocad.viewport.Projection
import kotlin.math.ln
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Two fingers zoom and move the model and a drawing's sheet by as much as they part and go, what is between them staying
 * there, and take over from the first; one finger does what it did. A touchpad's pinch zooms as far as its fingers move.
 */
@OptIn(ExperimentalTestApi::class)
class PinchTest {
    private val session = Session(SampleModel.document(), SampleModel.TITLE)
    private val workspace = Workspace(session)

    private fun ComposeUiTest.model(): SemanticsNodeInteraction {
        setContent { DittoScreen(workspace) }
        waitForIdle()
        return onNodeWithContentDescription("model view")
    }

    private val SemanticsNodeInteraction.middle: Offset
        get() = fetchSemanticsNode().size.let { Offset(it.width / 2f, it.height / 2f) }

    /** Two fingers, one after the other, [apart] from one another about [at], gone [along] and parted [times] as far in steps. */
    private fun ComposeUiTest.pinch(
        on: SemanticsNodeInteraction,
        at: Offset,
        times: Float = 1f,
        along: Offset = Offset.Zero,
        apart: Float = APART,
    ) {
        val half = Offset(apart / 2, 0f)
        on.performTouchInput {
            down(0, at - half)
            advanceEventTime(FRAME_MILLIS)
            down(1, at + half)
            repeat(STEPS) { step ->
                val part = (step + 1f) / STEPS
                val now = half * (1 + (times - 1) * part)
                updatePointerTo(0, at + along * part - now)
                updatePointerTo(1, at + along * part + now)
                advanceEventTime(FRAME_MILLIS)
                move()
            }
            up(1)
            // The finger that stays does nothing by itself.
            advanceEventTime(FRAME_MILLIS)
            moveBy(0, Offset(0f, STRAY))
            up(0)
        }
        waitForIdle()
    }

    private fun aimed(on: SemanticsNodeInteraction): Aim {
        val size = on.fetchSemanticsNode().size
        return Aim(session.scene, Picking(session.scene), session.view.camera, size.width to size.height, snap = 10f)
    }

    private fun assertAlike(expected: Camera, actual: Camera) {
        assertEquals(0.0, expected.eye.distanceTo(actual.eye), expected.distance * CLOSE, "the eye back where it was")
        assertEquals(expected.yaw, actual.yaw, "turned as it was")
        assertEquals(expected.pitch, actual.pitch, "tilted as it was")
    }

    @Test
    fun fingersTwiceAsFarApartBringTheModelTwiceAsNearAndBackAgain() = uiTest {
        val view = model()
        val before = session.view.camera
        val under = checkNotNull(session.viewPointAt(aimed(view), view.middle))
        pinch(view, view.middle, times = 2f)
        val near = session.view.camera
        assertEquals(before.eye.distanceTo(under) / 2, near.eye.distanceTo(under), before.distance * CLOSE)
        assertEquals(before.yaw, near.yaw, "not turned")
        pinch(view, view.middle, times = 0.5f, apart = 2 * APART)
        assertAlike(before, session.view.camera)
        assertEquals(Selection.Empty, session.view.selection, "nothing clicked")
    }

    @Test
    fun whatIsBetweenTheFingersGoesWithThem() = uiTest {
        val view = model()
        val under = checkNotNull(session.viewPointAt(aimed(view), view.middle))
        val along = Offset(90f, -40f)
        pinch(view, view.middle, times = 1.5f, along = along)
        val (width, height) = aimed(view).size
        val now = checkNotNull(session.view.camera.project(under, width, height)).pixel
        val wanted = view.middle + along
        assertEquals(wanted.x.toDouble(), now.x, 0.5)
        assertEquals(wanted.y.toDouble(), now.y, 0.5)
    }

    @Test
    fun oneFingerTurnsTheViewAndClicksBeforeAndAfterAPinch() = uiTest {
        val view = model()
        repeat(2) {
            val before = session.view.camera
            view.performTouchInput {
                down(center)
                repeat(STEPS) {
                    advanceEventTime(FRAME_MILLIS)
                    moveBy(Offset(STRAY, 0f))
                }
                up()
            }
            waitForIdle()
            assertNotEquals(before.yaw, session.view.camera.yaw, "turned")
            pinch(view, view.middle, times = 1.2f)
        }
        view.performTouchInput { click(center) }
        waitForIdle()
        assertNotEquals(Selection.Empty, session.view.selection, "a tap picks")
    }

    @Test
    fun aSecondFingerEndsAHandlesDragAndThePinchLeavesItsSize() = uiTest {
        val view = model()
        view.performMouseInput { click(center) }
        waitForIdle()
        val handle = checkNotNull(handlesShown(session)).second.first { it.gizmoAxis == null }
        val grip = onNode(hasTestTag("$DRAG_HANDLE:${handle.key}")).fetchSemanticsNode().boundsInRoot.center -
            view.fetchSemanticsNode().boundsInRoot.topLeft
        val before = session.document
        val camera = session.view.camera
        pinch(view, grip + Offset(APART / 2, 0f), times = 1.5f)
        assertEquals(before, session.document, "a pinch with a finger on a handle drags nothing")
        assertNotEquals(camera, session.view.camera, "it zooms")
        assertEquals(null, session.view.dragging)
        assertEquals(null, session.view.reaching, "nor is the handle clicked")
    }

    @Test
    fun aFramesMovesOfTheFingersAreOneStepOfTheView() = uiTest {
        val view = model()
        val middle = view.middle
        mainClock.autoAdvance = false
        view.performTouchInput {
            down(0, middle - Offset(APART, 0f))
            down(1, middle + Offset(APART, 0f))
        }
        mainClock.advanceTimeByFrame()
        waitForIdle()
        val before = session.view.viewSteps
        repeat(STEPS) {
            view.performTouchInput {
                repeat(MANY) {
                    updatePointerBy(1, Offset(1f, 0f))
                    move(0L)
                }
            }
            mainClock.advanceTimeByFrame()
            waitForIdle()
        }
        assertTrue(session.view.viewSteps - before in 1..STEPS, "${session.view.viewSteps - before} steps in $STEPS frames")
        view.performTouchInput {
            up(0)
            up(1)
        }
        mainClock.autoAdvance = true
    }

    @Test
    fun twoFingersZoomAndMoveADrawingsSheetAndOneStillMovesIt() = uiTest {
        setContent { DittoScreen(workspace) }
        assertTrue(workspace.runCommand(DrawingCommands.NEW_DRAWING))
        waitForIdle()
        val drawing = session.document.drawings.last()
        assertNotNull(session.drawn(drawing.id))
        val editor = workspace.drawingEditors.of(Tab.Drawing(session, drawing.id))
        val framing = editor.framing
        val sheet = onNode(hasTestTag(DRAWING_SHEET))
        val size = sheet.fetchSemanticsNode().size
        val picture = checkNotNull(session.drawn(drawing.id)).picture
        fun map() = SheetToScreen(picture.width, picture.height, size, framing)
        val under = map().sheet(sheet.middle)
        val along = Offset(50f, 30f)
        val document = session.document
        pinch(sheet, sheet.middle, times = 2f, along = along)
        assertEquals(2f, framing.zoom, 0.01f)
        assertEquals(0f, (map().screen(under) - sheet.middle - along).getDistance(), 0.5f, "what was between the fingers still is")
        pinch(sheet, sheet.middle + along, times = 0.5f, along = -along, apart = 2 * APART)
        assertEquals(1f, framing.zoom, 0.01f)
        assertEquals(0f, framing.pan.getDistance(), 0.5f, "back where it was")
        val view = checkNotNull(session.drawn(drawing.id)).drawn.views.first()
        pinch(sheet, map().screen(view.at) + Offset(APART / 2, 0f), times = 1.1f)
        pinch(sheet, map().screen(view.at) + Offset(APART / 2, 0f), times = 1 / 1.1f)
        assertEquals(document, session.document, "no view moved")
        assertEquals(null, editor.selected, "nor picked, though a finger came down on it")
        sheet.performTouchInput {
            down(Offset(size.width / 2f, 8f))
            repeat(STEPS) {
                advanceEventTime(FRAME_MILLIS)
                moveBy(Offset(0f, STRAY))
            }
            up()
        }
        waitForIdle()
        assertNotEquals(0f, framing.pan.y, "one finger moves the sheet")
    }

    @Test
    fun aTouchpadsPinchBringsTheEyeAsMuchNearerWhatIsUnderIt() {
        val scene = session.scene
        val camera = Camera(scene.bodies.first().body.bounds.center, 200.0, yaw = 0.6, pitch = 0.5, projection = Projection.PERSPECTIVE)
        val aim = Aim(scene, Picking(scene), camera, 1024 to 768, snap = 10f)
        val at = Offset(512f, 384f)
        val under = checkNotNull(session.viewPointAt(aim, at))
        val pinched = WheelZoom(session).step(aim, 0f, -ln(2f), at)
        assertEquals(camera.eye.distanceTo(under) / 2, pinched.eye.distanceTo(under), 1e-4)
    }

    private companion object {
        const val STEPS = 8
        const val MANY = 20
        const val APART = 120f
        const val STRAY = 30f
        const val FRAME_MILLIS = 20L

        // How near, as a share of the view's distance, places given in whole pixels come out.
        const val CLOSE = 1e-3
    }
}
