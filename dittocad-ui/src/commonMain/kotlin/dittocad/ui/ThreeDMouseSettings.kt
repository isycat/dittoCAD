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

/**
 * Settings, 3D mouse: the device in use, or why none can be, and on the web the button that picks one; what pushing the
 * cap moves, how fast, whether only the axis pushed furthest counts, and which motions go the other way. Shown where
 * the platform reads six-axis controllers.
 */
@Composable
internal fun ColumnScope.ThreeDMouseSettings(workspace: Workspace, input: MotionInput) {
    val settings = workspace.motionSettings
    val flight = settings.flight
    SettingRow("Device") {
        when (val connecting = input.connecting) {
            is MotionConnecting.Unavailable -> DeviceText(connecting.reason)
            is MotionConnecting.OnRequest -> Row(verticalAlignment = Alignment.CenterVertically) {
                DeviceText(input.device ?: NONE)
                OutlinedButton({ connecting.ask(input) }, Modifier.padding(start = 12.dp).testTag(MOTION_CONNECT)) { Text("Connect") }
            }
            MotionConnecting.Automatic -> DeviceText(input.device ?: NONE)
        }
    }
    SettingRow("Moves") {
        Pills(MODES, flight.mode, { "$MOTION_SETTING:${it.name}" }) { chosen -> settings.change { it.copy(mode = chosen) } }
    }
    SettingRow("Pan and zoom speed") {
        Pills(SPEEDS, flight.panZoomSpeed, { "$MOTION_SETTING:PAN_ZOOM:$it" }) { chosen ->
            settings.change { it.copy(panZoomSpeed = chosen) }
        }
    }
    SettingRow("Orbit speed") {
        Pills(SPEEDS, flight.turnSpeed, { "$MOTION_SETTING:ORBIT:$it" }) { chosen ->
            settings.change { it.copy(turnSpeed = chosen) }
        }
    }
    SwitchRow("Strongest axis only", flight.dominantOnly, "$MOTION_SETTING:DOMINANT") { chosen ->
        settings.change { it.copy(dominantOnly = chosen) }
    }
    SwitchRow("Reverse pan", flight.reversePan, "$MOTION_SETTING:REVERSE_PAN") { chosen ->
        settings.change { it.copy(reversePan = chosen) }
    }
    SwitchRow("Reverse zoom", flight.reverseZoom, "$MOTION_SETTING:REVERSE_ZOOM") { chosen ->
        settings.change { it.copy(reverseZoom = chosen) }
    }
    SwitchRow("Reverse orbit", flight.reverseTurn, "$MOTION_SETTING:REVERSE_ORBIT") { chosen ->
        settings.change { it.copy(reverseTurn = chosen) }
    }
}

@Composable
private fun DeviceText(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(MOTION_DEVICE))

/** Marks the 3D mouse settings' controls: this, a colon and the choice. */
const val MOTION_SETTING = "settings:motion"

/** Marks the 3D mouse settings' device name and the button that picks one. */
const val MOTION_DEVICE = "settings:motion:device"
const val MOTION_CONNECT = "settings:motion:connect"

private const val NONE = "None"

private val MODES = listOf(FlightMode.MOVES_MODEL to "The model", FlightMode.MOVES_CAMERA to "The camera")
