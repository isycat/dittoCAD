package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CreateNewFolder

/** Saving a document as a folder of files for version control, one for each top-level row (owner report 515). */
object FolderCommands {
    const val SAVE_AS_FOLDER = "document.save-as-folder"
    private const val FILE = "File"

    val ALL: List<Command> = listOf(
        Command(SAVE_AS_FOLDER, "Save as folder…", FILE, Icons.Outlined.CreateNewFolder, available = { it.canSaveFolders() }) {
            checkNotNull(it.files).request(FileRequest.Save(checkNotNull(it.document), ask = true, form = FileForm.FOLDER))
        },
    )
}

/** Whether the document in front can be saved as a folder: where the platform writes folders, as the desktop does. */
private fun Workspace.canSaveFolders() = canSave() && files?.writesFolders == true
