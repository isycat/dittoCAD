package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.SaveAs
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tab
import androidx.compose.material.icons.outlined.ViewInAr
import dittocad.ui.Commands.ADD_PART
import dittocad.ui.Commands.CLOSE_TAB
import dittocad.ui.Commands.EXPORT
import dittocad.ui.Commands.IMPORT_DOCUMENT
import dittocad.ui.Commands.IMPORT_IMAGE
import dittocad.ui.Commands.NEW_DOCUMENT
import dittocad.ui.Commands.NEW_TAB
import dittocad.ui.Commands.OPEN
import dittocad.ui.Commands.OPEN_IMPORTED
import dittocad.ui.Commands.REFRESH_IMPORTS
import dittocad.ui.Commands.SAVE
import dittocad.ui.Commands.SAVE_AS
import dittocad.ui.Commands.SETTINGS

internal fun Workspace.chooseFile() = sharedDocuments()?.chooseFile() ?: checkNotNull(files).request(FileRequest.Open)

/** The commands of the file menu: tabs, documents, imports, saving, export and the settings. */
object DocumentCommands {
    private val FILE: String get() = Language.spoken.file()
    private val PART: String get() = Language.spoken.part()

    val ALL: List<Command> get() = listOf(
        Command(NEW_TAB, Language.spoken.newTab(), FILE, Icons.Outlined.Tab) { it.openStart() },
        Command(NEW_DOCUMENT, Language.spoken.newDocument(), FILE, Icons.Outlined.Add) { it.newDocument() },
        Command(ADD_PART, Language.spoken.addPart(), PART, Icons.Outlined.ViewInAr, available = { it.hasPart() }) { it.session.addPart() },
        // The start page never closes.
        Command(CLOSE_TAB, Language.spoken.closeTab(), FILE, Icons.Outlined.Close, available = {
            it.shown != Tab.Start
        }) { it.requestClose(it.shown) },
        Command(OPEN, Language.spoken.open(), FILE, Icons.Outlined.FolderOpen, available = { it.files?.opening == false }) {
            it.chooseFile()
        },
        // A part or assembly of another document or a STEP file, kept linked to it (report 516).
        Command(IMPORT_DOCUMENT, IMPORT_FROM_FILE, FILE, Icons.Outlined.FolderOpen, available = {
            it.files != null && it.hasPart()
        }) {
            checkNotNull(it.files).request(FileRequest.ImportDocument(it.session))
        },
        Command(
            IMPORT_IMAGE,
            Language.spoken.importImage2(),
            FILE,
            Icons.Outlined.Image,
            available = { it.files != null && it.hasPart() },
        ) {
            checkNotNull(it.files).request(FileRequest.ImportImage(it.session))
        },
        Command(
            REFRESH_IMPORTS,
            Language.spoken.refreshImports(),
            FILE,
            Icons.Outlined.Refresh,
            available = { it.files != null && it.front?.importedFiles()?.isNotEmpty() == true },
        ) { checkNotNull(it.files).request(FileRequest.RefreshImports(it.session, asked = true)) },
        Command(
            OPEN_IMPORTED,
            Language.spoken.openItsDocument(),
            FILE,
            Icons.AutoMirrored.Outlined.OpenInNew,
            forSelection = true,
            inBar = false,
            available = { it.files != null && it.front?.importedFrom() != null },
        ) { checkNotNull(it.files).request(FileRequest.OpenAt(checkNotNull(it.session.importedFrom()))) },
        Command(SAVE, Language.spoken.save(), FILE, Icons.Outlined.Save, available = { it.canSave() }) { it.save(ask = false) },
        Command(SAVE_AS, Language.spoken.saveAs(), FILE, Icons.Outlined.SaveAs, available = { it.canSave() }) { it.save(ask = true) },
        // Every other program's form is written through one dialog (report 296).
        Command(EXPORT, Language.spoken.export(), FILE, Icons.Outlined.IosShare, available = { it.files != null && it.hasPart() }) {
            it.exporting = Exporting(it.session)
        },
        Command(SETTINGS, Language.spoken.settings(), FILE, Icons.Outlined.Settings) { it.openSettings() },
    )
}

internal fun Workspace.canSave() = files != null && document != null

/** Saves the document in front, where it was opened from unless [ask], else where the user chooses. */
internal fun Workspace.save(ask: Boolean) = checkNotNull(files).request(FileRequest.Save(checkNotNull(document), ask))
