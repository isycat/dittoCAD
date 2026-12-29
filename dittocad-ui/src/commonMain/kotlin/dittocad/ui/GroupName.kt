package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.InlineEdit

/**
 * The name of selection group [number], selected now, at the heads-up place (docs/ux-standards.md §7): large text with
 * a pencil, either of which starts editing it in place (§6), all selected to type over. Enter or leaving takes what is
 * typed, a blank name giving back the number's; Escape keeps the name; either gives the keyboard back to the window.
 */
@Composable
fun GroupName(session: Session, number: Int, modifier: Modifier) {
    val name = session.groupName(number)
    var editing by remember(number) { mutableStateOf(false) }
    val colors = Ditto.colors
    val home = LocalHome.current
    Row(modifier.testTag(GROUP_NAME), verticalAlignment = Alignment.CenterVertically) {
        if (!editing) {
            val start = Modifier.clickable { editing = true }.pointerTarget()
            Text(
                name,
                start,
                style = Ditto.type.headsUp.copy(shadow = halo(colors.surface)),
                color = colors.primary,
            )
            Icon(Icons.Outlined.Edit, RENAME_GROUP, start.padding(start = 8.dp), size = 20.dp, tint = colors.onSurfaceVariant)
            return@Row
        }
        InlineEdit(
            name,
            { typed -> session.renameGroup(number, typed) },
            {
                editing = false
                home?.requestFocus()
            },
            Modifier.width(GROUP_FIELD).typingField { it.hasFocus }.testTag(GROUP_RENAME),
            style = Ditto.type.headsUp,
            height = GROUP_HEIGHT,
            takesEmpty = true,
        )
    }
}

/** Marks the selected group's name at the heads-up place, and the field it is renamed in. */
const val GROUP_NAME = "group-name"
const val GROUP_RENAME = "group-rename"

/** What the pencil beside a group's name says. */
val RENAME_GROUP: String get() = Language.spoken.renameGroup()

private val GROUP_FIELD = 220.dp
private val GROUP_HEIGHT = 40.dp
