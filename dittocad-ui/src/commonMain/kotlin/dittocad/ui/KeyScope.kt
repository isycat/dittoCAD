package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.ControlCamera
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Public
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Where a key binding acts (report 366): everywhere, or only in a mode, as while a sketch is open, where it wins over a
 * binding of the same keys everywhere. Two bindings of the same keys conflict only where their scopes meet. A mode joins
 * as an entry: its name, its icon, and when it is on; the entries go from the most particular to everywhere, last.
 */
enum class KeyScope(val title: String, val icon: ImageVector, val isOn: (Workspace) -> Boolean, val ofPicks: Boolean = false) {
    BUG_REPORT("In a bug report", Icons.Outlined.BugReport, { it.reporting?.draft != null }),
    FILE_PICKER("In the file picker", Icons.Outlined.FolderOpen, { it.picking }),
    MOVE_TOOL("In a tool", Icons.Outlined.OpenWith, { it.front?.toolOpen == true }),
    SKETCH("In a sketch", Icons.Outlined.Draw, { it.front?.view?.sketch?.feature != null }),
    MOVABLE_PICKED("With something to move picked", Icons.Outlined.ControlCamera, { it.front?.movesPicked() == true }, ofPicks = true),
    ROTATABLE_PICKED("With something to rotate or scale picked", Icons.Outlined.ControlCamera, {
        it.front?.canRotate() == true
    }, ofPicks = true),
    ALL("Everywhere", Icons.Outlined.Public, { true }),
    ;

    companion object {
        /** Scopes as the keymap keeps them: their names, comma-separated. */
        fun written(scopes: Set<KeyScope>): String = entries.filter { it in scopes }.joinToString(",") { it.name }

        /** Scopes [text] keeps, where it names any; null where it names none. */
        fun read(text: String): Set<KeyScope>? =
            text.split(',').mapNotNull { name -> entries.firstOrNull { it.name == name } }.toSet().takeIf { it.isNotEmpty() }
    }
}

/** The scopes on in this workspace now, keys bound in them acting, the most particular first. */
fun Workspace.keyScopes(): Set<KeyScope> = KeyScope.entries.filter { it.isOn(this) }.toSet()

/** Where [command]'s keys act: as the scheme says, else where the command itself acts ([defaultScopesOf]). */
fun Keymap.scopesOf(command: String): Set<KeyScope> = scoped[command] ?: defaultScopesOf(command)

/**
 * The command [keys] run where the scopes [on] are on: of those bound to them there, the one bound in the most
 * particular scope, as a sketch's own over one everywhere.
 */
fun Keymap.commandFor(keys: String, on: Set<KeyScope> = setOf(KeyScope.ALL)): String? = bound.entries
    .filter { binds(it.value, keys) && scopesOf(it.key).any(on::contains) }
    .minByOrNull { binding -> scopesOf(binding.key).filter(on::contains).minOf { it.ordinal } }?.key

/** The command other than [command] bound to [keys] in any of [scopes]: what binding them to [command] there takes them from. */
fun Keymap.holderOf(keys: String, scopes: Set<KeyScope>, command: String): String? =
    bound.entries.firstOrNull { binds(it.value, keys) && it.key != command && scopesOf(it.key).any(scopes::contains) }?.key
