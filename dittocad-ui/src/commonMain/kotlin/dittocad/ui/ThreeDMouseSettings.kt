package dittocad.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import dittocad.viewport.FlightMode
import dittocad.viewport.MotionAxis

/**
 * Settings, 3D mouse: the device in use, or why none can be, and on the web the button that picks one; what pushing the
 * cap moves, how fast, whether only the axis pushed furthest counts, and each motion on or off and which way it goes. Shown where
 * the platform reads six-axis controllers.
 */
@Composable
internal fun ColumnScope.ThreeDMouseSettings(workspace: Workspace, input: MotionInput) {
    val settings = workspace.motionSettings
    val flight = settings.flight
    SettingRow(Language.spoken.device()) {
        when (val connecting = input.connecting) {
            is MotionConnecting.Unavailable -> DeviceText(connecting.reason)
            is MotionConnecting.OnRequest -> Row(verticalAlignment = Alignment.CenterVertically) {
                DeviceText(input.device ?: NONE)
                OutlinedButton({ connecting.ask(input) }, Modifier.padding(start = 12.dp).testTag(MOTION_CONNECT)) { Text("Connect") }
            }
            MotionConnecting.Automatic -> DeviceText(input.device ?: NONE)
        }
    }
    SettingRow(Language.spoken.moves()) {
        Pills(MODES, flight.mode, { "$MOTION_SETTING:${it.name}" }) { chosen -> settings.change { it.copy(mode = chosen) } }
    }
    SettingRow(Language.spoken.panAndZoomSpeed()) {
        Pills(SPEEDS, flight.panZoomSpeed, { "$MOTION_SETTING:PAN_ZOOM:$it" }) { chosen ->
            settings.change { it.copy(panZoomSpeed = chosen) }
        }
    }
    SettingRow(Language.spoken.orbitSpeed()) {
        Pills(SPEEDS, flight.turnSpeed, { "$MOTION_SETTING:ORBIT:$it" }) { chosen ->
            settings.change { it.copy(turnSpeed = chosen) }
        }
    }
    SwitchRow(Language.spoken.strongestAxisOnly(), flight.dominantOnly, "$MOTION_SETTING:DOMINANT") { chosen ->
        settings.change { it.copy(dominantOnly = chosen) }
    }
    // Each motion the cap makes, on or off, and turned round where it goes the wrong way, applied as they are switched.
    AXES.forEach { (axis, title) ->
        val on = axis !in flight.off
        SwitchesRow(
            title,
            RowSwitch(null, on, "$MOTION_SETTING:ON:${axis.name}") { chosen ->
                settings.change { it.copy(off = if (chosen) it.off - axis else it.off + axis) }
            },
            RowSwitch(REVERSED, axis in flight.reversed, "$MOTION_SETTING:REVERSED:${axis.name}", enabled = on) { chosen ->
                settings.change { it.copy(reversed = if (chosen) it.reversed + axis else it.reversed - axis) }
            },
        )
    }
}

@Composable
private fun DeviceText(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(MOTION_DEVICE))

/** Marks the 3D mouse settings' controls: this, a colon and the choice. */
const val MOTION_SETTING = "settings:motion"

/** Marks the 3D mouse settings' device name and the button that picks one. */
const val MOTION_DEVICE = "settings:motion:device"
const val MOTION_CONNECT = "settings:motion:connect"

private val NONE: String get() = Language.spoken.none()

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
