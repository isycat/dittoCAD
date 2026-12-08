package dittocad.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Hexagon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/**
 * A constraint an element holds, [input] on, listed under the element's constraints with a button that removes it; once
 * removed, an action that holds it again, as a sketch's constraints are listed and removed.
 */
@Composable
internal fun HeldConstraint(input: ToolInput.OnOff, set: (Boolean) -> Unit) {
    Heading(Language.spoken.constraints())
    if (!input.on) {
        Caption(Language.spoken.none())
        InspectorButtons {
            InspectorAction(Language.spoken.makeAgain(input.about.lowercase()), Icons.Outlined.Hexagon, tip = input.tip) { set(true) }
        }
        return
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(input.about, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        PanelButton(Icons.Outlined.Delete, Language.spoken.removeThisConstraintSoEachWall()) { set(false) }
    }
}
