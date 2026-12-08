package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.components.HoverTooltip

/**
 * A row that is on or off, in an inspector: [label] where a field's label stands, in the muted colour where [dim], with
 * [note] under it saying why where there is one, [mark] before the switch where its value comes from elsewhere
 * ([InheritedMark]), and a switch at the row's end, tagged [tag], that does not move where not [enabled], and shows
 * neither on nor off but a dash where [mixed], as several things picked whose values differ. As tall as a row with a
 * field, so rows of switches and fields stand evenly down the panel (report 472).
 */
@Composable
fun SwitchField(
    label: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    tag: String? = null,
    note: (@Composable () -> Unit)? = null,
    dim: Boolean = false,
    mark: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    mixed: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().padding(vertical = ROW_GAP).heightIn(min = FIELD_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = if (dim) colors.onSurfaceVariant else colors.onSurface)
            note?.invoke()
        }
        mark?.invoke()
        // A switch is a little taller than a field: it stands over the row's gaps rather than making the row taller.
        Box(Modifier.height(FIELD_HEIGHT), contentAlignment = Alignment.Center) {
            Switch(
                checked = checked && !mixed,
                onCheckedChange = onChange,
                enabled = enabled,
                thumbContent = if (mixed) ({ Icon(Icons.Outlined.Remove, MIXED, Modifier.size(SwitchDefaults.IconSize)) }) else null,
                modifier = Modifier.wrapContentHeight(unbounded = true).pointerTarget().then(tag?.let { Modifier.testTag(it) } ?: Modifier),
            )
        }
    }
}

/** What a control says where several things picked hold different values. */
val MIXED: String get() = Language.spoken.mixed()

/** A [SwitchField] for [label], [on] now, whose [tip] says on hover what turning it on does. */
@Composable
fun TippedSwitch(label: String, tip: String, on: Boolean, onChange: (Boolean) -> Unit) = HoverTooltip(tooltip = { Tip(tip) }) {
    SwitchField(label, on, onChange, tag = "$SWITCH_FIELD:$label")
}

/** Marks a tipped switch, after its label. */
const val SWITCH_FIELD = "switch-field"
