package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Hexagon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.FieldButton

/**
 * A constraint an element holds, [input] on, as a piece of its list with a bin that removes it; once removed, an action
 * that holds it again, as a sketch's constraints are listed and removed.
 */
@Composable
internal fun HeldConstraint(input: ToolInput.OnOff, set: (Boolean) -> Unit) {
    if (!input.on) {
        Button(Language.spoken.makeAgain(input.about.lowercase()), { set(true) }, icon = Icons.Outlined.Hexagon, tip = input.tip)
        return
    }
    PieceLine {
        Text(input.about, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        FieldButton(DittoIcons.Delete, Language.spoken.removeThisConstraintSoEachWall()) { set(false) }
    }
}
