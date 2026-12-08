package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp

/**
 * The name of selection group [number], selected now, at the heads-up place (docs/ux-standards.md §7): large text with
 * a pencil, either of which starts editing it in place (§6), all selected to type over. Enter or leaving takes what is
 * typed, a blank name giving back the number's; Escape keeps the name; either gives the keyboard back to the window.
 */
@Composable
fun GroupName(session: Session, number: Int, modifier: Modifier) {
    val name = session.groupName(number)
    var editing by remember(number) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val home = LocalHome.current
    Row(modifier.testTag(GROUP_NAME), verticalAlignment = Alignment.CenterVertically) {
        if (!editing) {
            val start = Modifier.clickable { editing = true }.pointerTarget()
            Text(
                name,
                start,
                style = MaterialTheme.typography.headlineMedium.copy(shadow = halo(colors.background)),
                color = colors.primary,
            )
            Icon(Icons.Outlined.Edit, RENAME_GROUP, start.padding(start = 8.dp).size(20.dp), tint = colors.onSurfaceVariant)
            return@Row
        }
        var value by remember { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
        var focused by remember { mutableStateOf(false) }
        val focus = remember { FocusRequester() }
        fun done(take: Boolean) {
            if (!editing) return
            editing = false
            if (take) session.renameGroup(number, value.text)
            home?.requestFocus()
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
        Field(
            value,
            { value = it },
            Modifier.width(GROUP_FIELD).focusRequester(focus).testTag(GROUP_RENAME)
                .valueKeys(home, take = { done(take = true) }, putBack = { done(take = false) })
                .onFocusChanged { state ->
                    if (focused && !state.isFocused) done(take = true)
                    focused = state.isFocused
                },
        )
    }
}

/** Marks the selected group's name at the heads-up place, and the field it is renamed in. */
const val GROUP_NAME = "group-name"
const val GROUP_RENAME = "group-rename"

/** What the pencil beside a group's name says. */
val RENAME_GROUP: String get() = Language.spoken.renameGroup()

private val GROUP_FIELD = 220.dp
