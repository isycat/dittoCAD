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
 * use; a construction tool acts as its key is let go when tapped, as a click on it does. Held to the long-press time,
 * its button lit: a construction tool's hold menu opens at once, as a held button's does (owner, 2026-11-20); a sketch
 * tool stays while the key is held, drawing again, and let go unused opens its menu. A hold is one input: the key's
 * repeats while it is held do nothing at all ([repeats]), never a letter in the menu or the tool it opened.
 */
class HeldKeys {
    var held: HeldKey? by mutableStateOf(null)
        private set

    /** Whether [key], by its name, going down is the held key repeating: one hold, so it does nothing (owner, 2026-11-20). */
    fun repeats(key: String): Boolean = held?.key == key

    /** Key [key], by its name, went down bound to [command] where it acts; returns whether this takes it, as a tool's key. */
    fun down(workspace: Workspace, key: String, command: String): Boolean {
        if (held?.key == key) return true
        val construction = HoldTools.of(command)
        val sketch = placingTool(command) != null || HoldTools.menuFor(command) != null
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
        // Held, a construction tool's hold menu opens at once, to choose a method (owner, 2026-11-20).
        HoldTools.of(key.command)?.let {
            workspace.holdMenus.open(it, workspace)
            return
        }
        if (placingTool(key.command) != null) workspace.front?.view?.sketch?.holding()
    }

    /** Key [key], by its name, was let go; returns whether it was the held tool's key, which this takes. */
    fun up(workspace: Workspace, key: String): Boolean {
        val letGo = held?.takeIf { it.key == key } ?: return false
        held = null
        val construction = HoldTools.of(letGo.command) != null
        val session = workspace.front
        when {
            // Tapped, a construction tool acts as it is let go, as a click on it does.
            !letGo.recognised -> if (construction) workspace.runCommand(letGo.command)
            // A construction tool's hold opened its menu, which stays open to choose from.
            construction || session == null -> Unit
            else -> letGoSketchTool(workspace, session, letGo)
        }
        return true
    }

    // What a sketch tool's hold kept going ends, with nothing left of it; let go without being used, a tool with a hold
    // menu opens it, to choose a method.
    private fun letGoSketchTool(workspace: Workspace, session: Session, letGo: HeldKey) {
        val unused = unused(session, letGo)
        session.view.sketch.letGo()
        HoldTools.menuFor(letGo.command)?.takeIf { unused }?.let { workspace.holdMenus.open(it, workspace) }
    }

    /** Whether [command]'s key is held now and recognised as a hold, for its button to light. */
    fun holding(command: String): Boolean = held?.let { it.command == command && it.recognised } == true

    // Nothing done while it was held: the document as it was and no curve begun.
    private fun unused(session: Session, key: HeldKey): Boolean = session.document === key.before && session.view.sketch.placed.isEmpty()

    private fun placingTool(command: String): SketchTool? =
        SketchTool.entries.firstOrNull { it.places && SketchCommands.toolCommand(it) == command }
}
