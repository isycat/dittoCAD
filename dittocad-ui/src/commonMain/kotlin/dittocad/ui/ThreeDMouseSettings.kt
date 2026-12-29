package dittocad.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Limits
import com.isycat.compose.ditto.Measure
import com.isycat.compose.ditto.SettingsSection
import com.isycat.compose.ditto.Switch
import com.isycat.compose.ditto.settingWidth
import com.isycat.compose.ditto.writtenNumber
import dittocad.viewport.FlightMode
import dittocad.viewport.MotionAxis
import kotlin.math.ln
import com.isycat.compose.ditto.NumberField as SharedNumberField

/**
 * Settings, 3D mouse: what pushing the cap moves, how fast, whether only the axis pushed furthest counts, and each motion
 * on or off and which way it goes. Shown where the platform reads six-axis controllers; why none can be used stands under
 * them, and on the web the button that picks one at the heading's end.
 */
internal fun threeDMouseSection(workspace: Workspace, input: MotionInput): SettingsSection {
    val connecting = input.connecting
    return settingsUnder(
        workspace,
        Language.spoken.t3dMouse2(),
        listOfNotNull((connecting as? MotionConnecting.Unavailable)?.reason),
        action = (connecting as? MotionConnecting.OnRequest)?.let { asks ->
            {
                Button(input.device ?: Language.spoken.connect(), { asks.ask(input) }, Modifier.testTag(MOTION_CONNECT))
            }
        },
    ) { threeDMouseSettings(workspace.motionSettings) }
}

private fun SettingRows.threeDMouseSettings(settings: MotionSettings) {
    val flight = settings.flight
    val first = FIRST_FLIGHT
    choice(Language.spoken.moves(), MODES, Chosen(flight.mode, first.mode), "$MOTION_SETTING:MODE") { chosen ->
        settings.change { it.copy(mode = chosen) }
    }
    speed(Language.spoken.panAndZoomSpeed(), flight.panZoomSpeed, first.panZoomSpeed, "$MOTION_SETTING:PAN_ZOOM") { chosen ->
        settings.change { it.copy(panZoomSpeed = chosen) }
    }
    speed(Language.spoken.orbitSpeed(), flight.turnSpeed, first.turnSpeed, "$MOTION_SETTING:ORBIT") { chosen ->
        settings.change { it.copy(turnSpeed = chosen) }
    }
    switch(Language.spoken.strongestAxisOnly(), flight.dominantOnly, first.dominantOnly, "$MOTION_SETTING:DOMINANT") { chosen ->
        settings.change { it.copy(dominantOnly = chosen) }
    }
    // Each motion the cap makes, on or off, and turned round where it goes the wrong way, applied as they are switched.
    AXES.forEach { (axis, title) ->
        val on = axis !in flight.off
        val turned = axis in flight.reversed
        val turn = { to: Boolean -> settings.change { it.copy(reversed = if (to) it.reversed + axis else it.reversed - axis) } }
        val use = { to: Boolean -> settings.change { it.copy(off = if (to) it.off - axis else it.off + axis) } }
        row(
            title,
            first = Language.spoken.on().takeIf { !on || turned },
            back = {
                use(true)
                turn(false)
            },
        ) {
            Switch(on, use, title, Modifier.testTag("$MOTION_SETTING:ON:${axis.name}"))
            Text(REVERSED, Modifier.padding(start = 16.dp, end = 8.dp), style = Ditto.type.body)
            Switch(turned, turn, "$title, $REVERSED", Modifier.testTag("$MOTION_SETTING:REVERSED:${axis.name}"), enabled = on)
        }
    }
}

/** A speed as a multiple of the usual one, [now], from [SLOWEST] to [FASTEST]: dragged along or typed, the usual one in the middle. */
private fun SettingRows.speed(title: String, now: Double, first: Double, tag: String, choose: (Double) -> Unit) =
    row(title, first = "${writtenNumber(first, 2)}×".takeIf { now != first }, back = { choose(first) }) {
        var from by remember { mutableStateOf<Double?>(null) }
        SharedNumberField(
            now,
            {
                choose(it)
                from = null
            },
            title,
            Modifier.width(settingWidth).typingField { it.hasFocus }.testTag(tag),
            unit = Measure.Times,
            onLive = {
                if (from == null) from = now
                choose(it)
            },
            limits = Limits(SLOWEST, FASTEST),
            step = SPEED_STEP,
            onBack = {
                from?.let(choose)
                from = null
            },
            fill = (ln(now / SLOWEST) / ln(FASTEST / SLOWEST)).toFloat(),
        )
    }

private val FIRST_FLIGHT = MotionSettings(RunPreferences()).flight
private const val SPEED_STEP = 0.05

/** Marks the 3D mouse settings' controls: this, a colon and the choice. */
const val MOTION_SETTING = "settings:motion"

/** Marks the button that picks a 3D mouse. */
const val MOTION_CONNECT = "settings:motion:connect"

private val REVERSED: String get() = Language.spoken.reversed()

// The motions the cap makes that move the view, as the user names them; tilting it sideways moves nothing.
private val AXES get() = listOf(
    MotionAxis.TX to Language.spoken.leftAndRight(),
    MotionAxis.TZ to Language.spoken.upAndDown(),
    MotionAxis.TY to Language.spoken.forwardAndBackZoom(),
    MotionAxis.RX to Language.spoken.tiltForwardAndBack(),
    MotionAxis.RZ to Language.spoken.twist(),
)

private val MODES get() = listOf(
    FlightMode.MOVES_MODEL to Language.spoken.theModel(),
    FlightMode.MOVES_CAMERA to Language.spoken.theCamera(),
)
