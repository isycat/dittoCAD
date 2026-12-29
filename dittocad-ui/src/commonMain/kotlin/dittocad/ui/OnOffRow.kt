package dittocad.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.isycat.compose.ditto.Switch
import com.isycat.compose.ditto.SwitchRow
import com.isycat.compose.ditto.Tooltip

/**
 * A value that is on or off, after its [label], whose [tip] says on hover what turning it on does: null where several
 * things picked differ; [mark] stands before the switch where the value comes from elsewhere ([InheritedMark]).
 */
@Composable
internal fun OnOffRow(
    label: String,
    on: Boolean?,
    onChange: (Boolean) -> Unit,
    tag: String = "$SWITCH_FIELD:$label",
    tip: String = "",
    enabled: Boolean = true,
    mark: (@Composable () -> Unit)? = null,
) = Tooltip(tip) {
    SwitchRow(
        label,
        on,
        onChange,
        Modifier.testTag(tag).semantics {
            if (on ==
                null
            ) {
                stateDescription = MIXED
            }
        },
        enabled,
        value = mark?.let { shown ->
            {
                Spacer(Modifier.weight(1f))
                shown()
            }
        },
    )
}

/** The switch alone, at the end of a line that says more than its [name]. */
@Composable
internal fun OnOff(on: Boolean, onChange: (Boolean) -> Unit, name: String, modifier: Modifier = Modifier) =
    Switch(on, onChange, name, modifier)

/** What a control says where several things picked hold different values. */
val MIXED: String get() = Language.spoken.mixed()

/** Marks a row that is on or off, after its label. */
const val SWITCH_FIELD = "switch-field"
