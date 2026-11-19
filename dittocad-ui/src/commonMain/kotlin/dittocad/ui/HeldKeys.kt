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
    /** The construction tool the hold opened, to tell whether it was used before the key was let go. */
    internal var opened: ConstructTool? = null

    /** Whether the key was still down at the long-press time, so it is a hold and not a tap. */
    var recognised: Boolean by mutableStateOf(false)
        internal set
}

/**
 * Tap, hold and release for tools' keys (docs/ux-standards.md §2). A sketch tool starts as its key goes down, for one
 * use; a construction tool acts as its key is let go when tapped, as a click on it does. Held to the long-press time,
 * its button lit, a tool stays while the key is held, used as often as wanted: a sketch tool that places points draws
 * again, a construction tool opens again after each one made. Let go, it ends; and where it was not used while held, a
 * tool with a hold menu opens its menu, every tool alike. A key's repeats while it is held run nothing again.
 */
class HeldKeys {
    var held: HeldKey? by mutableStateOf(null)
        private set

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
        // Held, a construction tool opens at once, its method inferred from what is picked in it, and opens again after
        // each one made while it is held, as a held sketch tool draws again.
        HoldTools.of(key.command)?.opener?.let {
            workspace.runCommand(it.id)
            key.opened = workspace.front?.view?.construct?.also { tool -> tool.repeats = true }
            return
        }
        if (placingTool(key.command) != null) workspace.front?.view?.sketch?.holding()
    }

    /** Key [key], by its name, was let go; returns whether it was the held tool's key, which this takes. */
    fun up(workspace: Workspace, key: String): Boolean {
        val letGo = held?.takeIf { it.key == key } ?: return false
        held = null
        val construction = HoldTools.of(letGo.command) != null
        if (!letGo.recognised) {
            if (construction) workspace.runCommand(letGo.command)
            return true
        }
        val session = workspace.front ?: return true
        val unused = unused(session, letGo)
        // What the hold kept going ends: a construction tool used stays open for one more; one unused, or a sketch tool,
        // ends with nothing left of it.
        when {
            construction && unused -> session.cancelTool()
            construction -> session.stopRepeating()
            else -> session.view.sketch.letGo()
        }
        // Held and let go without being used, a tool with a hold menu opens it, to choose a method.
        HoldTools.menuFor(letGo.command)?.takeIf { unused }?.let { workspace.holdMenus.open(it, workspace) }
        return true
    }

    /** Whether [command]'s key is held now and recognised as a hold, for its button to light. */
    fun holding(command: String): Boolean = held?.let { it.command == command && it.recognised } == true

    // Nothing done while it was held: the document as it was and no curve begun, or the construction tool it opened
    // still open as it opened, nothing made, picked or chosen in it.
    private fun unused(session: Session, key: HeldKey): Boolean = key.opened?.let { opened ->
        session.view.construct === opened && opened.chosen == null && session.view.selection == opened.before
    } ?: (session.document === key.before && session.view.sketch.placed.isEmpty())

    private fun placingTool(command: String): SketchTool? =
        SketchTool.entries.firstOrNull { it.places && SketchCommands.toolCommand(it) == command }
}
