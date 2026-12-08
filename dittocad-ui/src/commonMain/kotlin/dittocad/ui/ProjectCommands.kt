package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inventory2

/**
 * Saving a document as a project for version control (report 515, decision 16): its own `.dittocad` file, and one for
 * each assembly, part and top-level row beside it. Saved again where it came from, it is written as a project again.
 */
object ProjectCommands {
    const val SAVE_AS_PROJECT = "document.save-as-project"
    private val FILE: String get() = Language.spoken.file()

    val ALL: List<Command> get() = listOf(
        Command(SAVE_AS_PROJECT, Language.spoken.saveAsProject(), FILE, Icons.Outlined.Inventory2, available = { it.canSaveProjects() }) {
            checkNotNull(it.files).request(FileRequest.Save(checkNotNull(it.document), ask = true, asProject = true))
        },
    )
}

/** Whether the document in front can be saved as a project: where the platform writes several files, as the desktop does. */
private fun Workspace.canSaveProjects() = canSave() && files?.writesProjects == true
