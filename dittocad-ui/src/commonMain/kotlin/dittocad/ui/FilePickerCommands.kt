package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardTab
import androidx.compose.material.icons.automirrored.outlined.LastPage
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.EditLocationAlt
import androidx.compose.material.icons.outlined.FirstPage
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.KeyboardDoubleArrowDown
import androidx.compose.material.icons.outlined.KeyboardDoubleArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * What the file picker does by a key, each a command with keys rebound in Settings (Shortcuts) as every command's are,
 * acting only while the picker is open ([KeyScope.FILE_PICKER]). Their keys start as each system's file dialogs have
 * them ([keysOn]): Windows Explorer's on Windows and Linux, Finder's on macOS. A command's keys may be several, written
 * apart by [KEYS_OR], as Up a directory is Backspace or Alt+Up.
 */
enum class PickerAction(val id: String, val title: String, val icon: ImageVector) {
    UP("file-picker.up", "Up a directory", Icons.Outlined.ArrowUpward),
    BACK("file-picker.back", "Back", Icons.AutoMirrored.Outlined.ArrowBack),
    FORWARD("file-picker.forward", "Forward", Icons.AutoMirrored.Outlined.ArrowForward),
    LOCATION("file-picker.location", "Type a location", Icons.Outlined.EditLocationAlt),
    REFRESH("file-picker.refresh", "Refresh", Icons.Outlined.Refresh),
    RENAME("file-picker.rename", "Rename", Icons.Outlined.DriveFileRenameOutline),
    NEW_FOLDER("file-picker.new-folder", "New directory", Icons.Outlined.CreateNewFolder),
    NEXT_AREA("file-picker.next-area", "Next area", Icons.AutoMirrored.Outlined.KeyboardTab),
    PREVIOUS_AREA("file-picker.previous-area", "Previous area", Icons.AutoMirrored.Outlined.KeyboardTab),
    ROW_ABOVE("file-picker.row-above", "Select the row above", Icons.Outlined.KeyboardArrowUp),
    ROW_BELOW("file-picker.row-below", "Select the row below", Icons.Outlined.KeyboardArrowDown),
    PAGE_ABOVE("file-picker.page-above", "Select a page above", Icons.Outlined.KeyboardDoubleArrowUp),
    PAGE_BELOW("file-picker.page-below", "Select a page below", Icons.Outlined.KeyboardDoubleArrowDown),
    FIRST_ROW("file-picker.first-row", "Select the first row", Icons.Outlined.FirstPage),
    LAST_ROW("file-picker.last-row", "Select the last row", Icons.AutoMirrored.Outlined.LastPage),
    ;

    /** The keys it starts with on [os], as that system's own file dialogs use them. */
    fun keysOn(os: HostOs): String = if (os == HostOs.MAC) {
        MAC_KEYS.getValue(this)
    } else {
        when (this) {
            // Alt+D is Windows Explorer's own; GTK's dialogs take Ctrl+L alone.
            LOCATION -> if (os == HostOs.WINDOWS) "Ctrl+L, Alt+D" else "Ctrl+L"
            else -> PC_KEYS.getValue(this)
        }
    }

    companion object {
        /** The modifier held with an underlined letter to press a button or reach a field: Alt, or Cmd on macOS. */
        fun mnemonicModifier(os: HostOs): String = if (os == HostOs.MAC) "Cmd+" else "Alt+"
    }
}

/** What stands between a command's several keys, as written in the keymap: `Backspace, Alt+Up`. */
const val KEYS_OR = ", "

/** The keys a binding holds: one, or several written apart by [KEYS_OR]. */
fun keysIn(binding: String): List<String> = binding.split(KEYS_OR)

/** Whether [binding] holds [keys]: they are its keys, or one of them. */
fun binds(binding: String?, keys: String): Boolean = binding != null && keys in keysIn(binding)

private val ROWS = mapOf(
    PickerAction.ROW_ABOVE to "Up",
    PickerAction.ROW_BELOW to "Down",
    PickerAction.PAGE_ABOVE to "Page Up",
    PickerAction.PAGE_BELOW to "Page Down",
    PickerAction.FIRST_ROW to "Home",
    PickerAction.LAST_ROW to "End",
    PickerAction.NEXT_AREA to "Tab, F6",
    PickerAction.PREVIOUS_AREA to "Shift+Tab, Shift+F6",
    PickerAction.RENAME to "F2",
)

private val PC_KEYS = ROWS + mapOf(
    // Backspace as Windows Explorer goes up; Alt+Up as both Explorer and GTK do.
    PickerAction.UP to "Backspace, Alt+Up",
    PickerAction.BACK to "Alt+Left",
    PickerAction.FORWARD to "Alt+Right",
    PickerAction.REFRESH to "F5",
    PickerAction.NEW_FOLDER to "Ctrl+Shift+N",
)

private val MAC_KEYS = ROWS + mapOf(
    PickerAction.UP to "Cmd+Up",
    PickerAction.BACK to "Cmd+[",
    PickerAction.FORWARD to "Cmd+]",
    // Go to the folder, as Finder's Cmd+Shift+G.
    PickerAction.LOCATION to "Cmd+Shift+G",
    PickerAction.REFRESH to "Cmd+R",
    PickerAction.NEW_FOLDER to "Cmd+Shift+N",
)

/** The file picker's commands, acting while it is open. */
object FilePickerCommands {
    private const val PICKER = "File picker"

    val IDS: Set<String> = PickerAction.entries.mapTo(HashSet()) { it.id }

    /** Each action's keys on the system this runs on. */
    val DEFAULTS: Map<String, String> = PickerAction.entries.associate { it.id to it.keysOn(HOST_OS) }

    val ALL: List<Command> = PickerAction.entries.map { action ->
        Command(action.id, action.title, PICKER, action.icon, available = { it.picking }) { it.pickerAction(action) }
    }
}

/** Does [action] in the open file picker. */
fun Workspace.pickerAction(action: PickerAction) {
    documentFiles?.pickerAction(action)
}

/** The file picker over the window while it is open; nothing otherwise. */
@Composable
fun Workspace.FilePickerShown() {
    documentFiles?.Picker()
}
