package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.model.document.Document

/**
 * A tool's key held down: the key, by its name alone, the [command] it runs, the document as it went down, [before], to
 * tell whether the tool was used while held, and whether the hold has been recognised.
 */
class HeldKey(val key: String, val command: String, internal val before: Document?) {
    /** Whether the key was still down at the long-press time, so it is a hold and not a tap. */
    var recognised: Boolean by mutableStateOf(false)
        internal set
}

/**
 * Tap, hold and release for tools' keys (docs/ux-standards.md §2). A sketch tool starts as its key goes down, for one
 * use; one that places points, held to the long-press time, stays while the key is held and ends as it is let go. A
 * sketch tool with a hold menu that was not used while held opens its menu as it is let go. A construction tool acts as
 * its key is let go when tapped, as a click on it does; held to the long-press time, its button lit, it opens with its
 * way to choose, and opens again after each one made until the key is let go. A key's repeats while it is held run
 * nothing again.
 */
class HeldKeys {
    var held: HeldKey? by mutableStateOf(null)
        private set

    /** Key [key], by its name, went down bound to [command] where it acts; returns whether this takes it, as a tool's key. */
    fun down(workspace: Workspace, key: String, command: String): Boolean {
        if (held?.key == key) return true
        val construction = HoldTools.of(command)
        val sketch = placingTool(command) != null || sketchMenu(command) != null
        val takes = construction != null || (sketch && workspace.available(command))
        if (!takes) return false
        if (construction == null) workspace.runCommand(command)
        held = HeldKey(key, command, workspace.front?.document)
        return true
    }

    /** The long-press time has passed with [key] still down: it is a hold. */
    fun recognise(workspace: Workspace, key: HeldKey) {
        if (held !== key) return
        key.recognised = true
        // Held, a construction tool opens at once, its way chosen in it or inferred from what is picked in it.
        // While it is held it opens again after each one is made, as a held sketch tool draws again.
        HoldTools.of(key.command)?.opener?.let {
            workspace.runCommand(it.id)
            workspace.front?.view?.construct?.repeats = true
            return
        }
        if (placingTool(key.command) != null) workspace.front?.view?.sketch?.holding()
    }

    /** Key [key], by its name, was let go; returns whether it was the held tool's key, which this takes. */
    fun up(workspace: Workspace, key: String): Boolean {
        val letGo = held?.takeIf { it.key == key } ?: return false
        held = null
        val tool = HoldTools.of(letGo.command)
        when {
            tool != null && letGo.recognised -> workspace.front?.stopRepeating()
            tool != null -> workspace.runCommand(letGo.command)
            letGo.recognised -> {
                val unused = workspace.front?.let { it.document === letGo.before && it.view.sketch.placed.isEmpty() } == true
                workspace.front?.view?.sketch?.letGo()
                // Held and let go without being used, a tool with ways opens its menu, to choose one.
                sketchMenu(letGo.command)?.takeIf { unused }?.let { workspace.holdMenus.open(it, workspace) }
            }
        }
        return true
    }

    /** Whether [command]'s key is held now and recognised as a hold, for its button to light. */
    fun holding(command: String): Boolean = held?.let { it.command == command && it.recognised } == true

    private fun sketchMenu(command: String): HoldTool? = SketchWays.ALL.firstOrNull { it.tool == command }

    private fun placingTool(command: String): SketchTool? =
        SketchTool.entries.firstOrNull { it.places && SketchCommands.toolCommand(it) == command }
}
