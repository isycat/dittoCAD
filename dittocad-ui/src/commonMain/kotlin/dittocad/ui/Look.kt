package dittocad.ui

import androidx.compose.ui.graphics.vector.ImageVector

/** What a command is called and drawn as. */
data class Look(val title: String, val icon: ImageVector?)

/** What [command] is called and drawn as in [workspace] now: what it would do, where that depends on what it acts on. */
fun Command.lookIn(workspace: Workspace): Look = looks(workspace) ?: Look(title, icon)

/** What [this] is called and drawn as in the selection's bar and menu. */
fun Command.offeredLook(workspace: Workspace): Look = lookIn(workspace).let { look -> offeredAs?.let { look.copy(title = it) } ?: look }
