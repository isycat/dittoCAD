package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import com.isycat.compose.ditto.Action

/** Suppresses a feature, or unsuppresses a suppressed one, as the command is drawn. */
internal fun suppressAction(suppressed: Boolean, onClick: () -> Unit): Action = if (suppressed) {
    Action(
        UNSUPPRESS,
        Icons.Outlined.CheckCircle,
        onClick = onClick,
    )
} else {
    Action(SUPPRESS, Icons.Outlined.Block, onClick = onClick)
}

/** What deleting is called. */
val DELETE_TITLE: String get() = Language.spoken.delete()

/** What opening a feature or an element to edit is called. */
val EDIT_TITLE: String get() = Language.spoken.edit()

/** What the commands and the inspector's actions on links and on what shows call themselves, alike wherever drawn. */
val UNLINK_TITLE: String get() = Language.spoken.unlink()
val RELINK_TITLE: String get() = Language.spoken.linkAgain()
val HIDE_TITLE: String get() = Language.spoken.hide()
val SHOW_TITLE: String get() = Language.spoken.show()
val ISOLATE_TITLE: String get() = Language.spoken.isolatedView()
