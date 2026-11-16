package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** A tool's key held down: the key, by its name alone, the [command] it runs, and whether the hold has been recognised. */
class HeldKey(val key: String, val command: String) {
    /** Whether the key was still down at the long-press time, so it is a hold and not a tap. */
    var recognised: Boolean by mutableStateOf(false)
        internal set
}

/**
 * Tap, hold and release for tools' keys (docs/ux-standards.md §2). A sketch tool that places points starts as its key
 * goes down, for one use; held to the long-press time, it stays while the key is held and ends as it is let go. A tool
 * with a hold menu acts as its key is let go: tapped, as a click on it does; held, its button lit at the long-press time,
 * by opening its menu. A key's repeats while it is held run nothing again.
 */
class HeldKeys {
    var held: HeldKey? by mutableStateOf(null)
        private set

    /** Key [key], by its name, went down bound to [command] where it acts; returns whether this takes it, as a tool's key. */
    fun down(workspace: Workspace, key: String, command: String): Boolean {
        if (held?.key == key) return true
        val takes = HoldTools.of(command) != null || (placingTool(command) != null && workspace.available(command))
        if (!takes) return false
        if (HoldTools.of(command) == null) workspace.runCommand(command)
        held = HeldKey(key, command)
        return true
    }

    /** The long-press time has passed with [key] still down: it is a hold. */
    fun recognise(workspace: Workspace, key: HeldKey) {
        if (held !== key) return
        key.recognised = true
        if (placingTool(key.command) != null) workspace.front?.view?.sketch?.holding()
    }

    /** Key [key], by its name, was let go; returns whether it was the held tool's key, which this takes. */
    fun up(workspace: Workspace, key: String): Boolean {
        val letGo = held?.takeIf { it.key == key } ?: return false
        held = null
        val tool = HoldTools.of(letGo.command)
        when {
            tool != null && letGo.recognised -> workspace.holdMenus.open(tool, workspace)
            tool != null -> workspace.runCommand(letGo.command)
            letGo.recognised -> workspace.front?.view?.sketch?.letGo()
        }
        return true
    }

    /** Whether [command]'s key is held now and recognised as a hold, for its button to light. */
    fun holding(command: String): Boolean = held?.let { it.command == command && it.recognised } == true

    private fun placingTool(command: String): SketchTool? =
        SketchTool.entries.firstOrNull { it.places && SketchCommands.toolCommand(it) == command }
}
