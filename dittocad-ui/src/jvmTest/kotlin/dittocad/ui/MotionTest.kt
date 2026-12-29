package dittocad.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import dittocad.viewport.Flight
import dittocad.viewport.FlightMode
import dittocad.viewport.MotionAxis
import dittocad.viewport.SixAxis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A 3D mouse moves the front part's view each frame while its cap is pushed, and leaves it alone otherwise. */
@OptIn(ExperimentalTestApi::class)
class MotionTest {
    @Test
    fun theViewMovesWhileTheCapIsPushedAndOnlyThen() = uiTest {
        val input = MotionInput(MotionConnecting.Automatic)
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), motion = input)
        val view = checkNotNull(workspace.front).view
        mainClock.autoAdvance = false
        setContent { DittoScreen(workspace) }
        mainClock.advanceTimeBy(FRAMES)
        val before = view.camera

        // Drift within the dead zone is a cap left alone.
        input.report(SixAxis(rz = 0.02))
        mainClock.advanceTimeBy(FRAMES)
        assertEquals(before, view.camera, "a cap left alone moves nothing")

        input.report(SixAxis(rz = -0.5))
        mainClock.advanceTimeBy(FRAMES)
        val turned = view.camera.yaw - before.yaw
        // Half a push for the frames' time, less a frame or two before the first and give or take the frame step.
        val most = 0.5 * Flight.TURN_RATE * FRAMES / MILLIS_PER_SECOND
        assertTrue(turned > most * 0.5 && turned <= most * 1.01, "turned $turned of at most $most")

        input.report(SixAxis.STILL)
        mainClock.advanceTimeBy(FRAMES)
        val stopped = view.camera
        mainClock.advanceTimeBy(FRAMES)
        assertEquals(stopped, view.camera, "let go, the view stays")
    }

    @Test
    fun theSettingsKeepTheChoices() = uiTest {
        val preferences = RunPreferences()
        val input = MotionInput(MotionConnecting.Automatic)
        val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), preferences, motion = input)
        workspace.openSettings()
        setContent { DittoScreen(workspace) }
        chosenIn("$MOTION_SETTING:MODE", "The camera")
        speed("$MOTION_SETTING:PAN_ZOOM", "0.5")
        speed("$MOTION_SETTING:ORBIT", "2")
        pick("$MOTION_SETTING:DOMINANT")
        pick("$MOTION_SETTING:REVERSED:TY")
        pick("$MOTION_SETTING:ON:RX")
        waitForIdle()

        val chosen = Flight(
            mode = FlightMode.MOVES_CAMERA,
            panZoomSpeed = 0.5,
            turnSpeed = 2.0,
            dominantOnly = true,
            reversed = setOf(MotionAxis.TY),
            off = setOf(MotionAxis.RX),
        )
        assertEquals(chosen, workspace.motionSettings.flight)
        assertEquals(chosen, MotionSettings(preferences).flight, "kept between runs")
    }

    @Test
    fun reverseSwitchesKeptBeforeTurnTheirAxesRound() {
        val preferences = RunPreferences()
        preferences["motion.reversePan"] = "on"
        preferences["motion.reverseTurn"] = "on"
        val reversed = setOf(MotionAxis.TX, MotionAxis.TZ, MotionAxis.RX, MotionAxis.RZ)
        assertEquals(reversed, MotionSettings(preferences).flight.reversed)
    }

    // Clicked by its own action: a pointer's click on a row scrolled to the page's bottom edge lands on the scroll hint.
    private fun ComposeUiTest.pick(tag: String) {
        onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
    }

    private fun ComposeUiTest.speed(tag: String, times: String) {
        onNodeWithTag(tag).performScrollTo()
        typedIn(hasTestTag(tag)).run {
            performTextReplacement(times)
            performKeyInput { pressKey(Key.Enter) }
        }
        waitForIdle()
    }

    private companion object {
        const val FRAMES = 160L
        const val MILLIS_PER_SECOND = 1000.0
    }
}
