package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ControlCamera
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Rotate90DegreesCcw
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Where a key binding acts (report 366): everywhere, or only in a mode, as while a sketch is open, where it wins over a
 * binding of the same keys everywhere. Two bindings of the same keys conflict only where their scopes meet. A mode joins
 * as an entry: its name, its icon, and when it is on; the entries go from the most particular to everywhere, last.
 */
enum class KeyScope(
    private val titleSaid: () -> String,
    val icon: ImageVector,
    val isOn: (Workspace) -> Boolean,
    val ofPicks: Boolean = false,
    /** Its id in the keymap file, the host's own scope's where it is one (everywhere). */
    private val id: String? = null,
) {
    MOVE_TOOL({ Language.spoken.inATool() }, Icons.Outlined.OpenWith, { it.front?.toolOpen == true }),
    SKETCH({ Language.spoken.inASketch() }, Icons.Outlined.Draw, { it.front?.view?.sketch?.feature != null }),
    IMAGE_PICKED(
        { Language.spoken.withAnImagePicked() },
        Icons.Outlined.Image,
        { it.front?.canScaleByDimension() == true },
        ofPicks = true,
    ),
    MOVABLE_PICKED({ Language.spoken.withSomethingToMovePicked() }, Icons.Outlined.ControlCamera, {
        it.front?.movesPicked() == true
    }, ofPicks = true),
    ROTATABLE_PICKED({ Language.spoken.withSomethingToRotateOrScale() }, Icons.Outlined.Rotate90DegreesCcw, {
        it.front?.canRotate() == true
    }, ofPicks = true),
    ALL({ Language.spoken.everywhere() }, Icons.Outlined.Public, { true }, id = "EVERYWHERE"),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()

    /**
     * The scope as the host's keymap knows it (report 366): everywhere is the host's own, the others dittoCAD's, each by
     * an id of its own, named as the language spoken names it when the keys are declared.
     */
    val host: toolkit.appshell.keys.KeyScope
        get() = if (id == "EVERYWHERE") {
            toolkit.appshell.keys.KeyScope.EVERYWHERE
        } else {
            toolkit.appshell.keys.ShownKeyScope(hostId, title, title.replaceFirstChar(Char::lowercase), icon)
        }

    private val hostId: String get() = id ?: "dittocad.${name.lowercase().replace('_', '-')}"

    companion object {
        /** dittoCAD's scope the host's keymap knows as [scope], or null for one of another program's. */
        fun of(scope: toolkit.appshell.keys.KeyScope): KeyScope? = entries.firstOrNull { it.hostId == scope.id }
    }
}

/** The scopes on in this workspace now, keys bound in them acting, the most particular first. */
fun Workspace.keyScopes(): Set<KeyScope> = if (cadActive) KeyScope.entries.filter { it.isOn(this) }.toSet() else emptySet()
