package dittocad.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.ui.BUG_REPORT_SCREENSHOT
import dittocad.ui.Commands
import dittocad.ui.GitDialogState
import dittocad.ui.MarkupTool
import dittocad.ui.Workspace
import dittocad.ui.closeSettings
import dittocad.ui.newDocument
import dittocad.ui.searchEverything
import toolkit.ui.host.SceneWindow
import java.awt.Component
import java.awt.EventQueue
import java.awt.Window
import java.awt.event.FocusEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent

internal const val DIALOG_TYPING = "dialog-typing"

/** A text field as the window shows it: where it is, and what it holds. On the window's thread. */
private class ShownField(node: SemanticsNode) {
    @OptIn(androidx.compose.runtime.tooling.ComposeToolingApi::class)
    val bounds: Rect = node.boundsInWindow
    val text = node.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
    val focused = node.config.getOrNull(SemanticsProperties.Focused) == true
}

/**
 * `dialog-typing` (docs/ux-standards.md §10): every dialog that asks for text takes what is typed. Each opens over a new
 * document; each text field it adds to the window is clicked, all of it selected, and a word typed over it a key at a
 * time, as the system hands keys over, letters its buttons and tools answer to among them; the field must then hold
 * that word and no more. Escape puts the dialog away, nothing done, and the keyboard is the window's again: F frames the view.
 */
internal fun dialogTyping(workspace: Workspace, window: Window, target: Component, steps: WindowSteps) {
    val typing = DialogTyping(workspace, window, target, steps)
    val git = workspace.git
    val reporting = workspace.reporting ?: steps.stop("the window keeps no bug reports")
    steps.onWindow { workspace.newDocument() }
    steps.onWindow { target.dispatchEvent(FocusEvent(target, FocusEvent.FOCUS_GAINED)) }
    typing.frames("Before any dialog")
    listOf(
        "New branch" to GitDialogState.NewBranch(startPoint = null),
        "Rename branch" to GitDialogState.RenameBranch("old"),
        "New tag" to GitDialogState.NewTag(target = null),
        "Add remote" to GitDialogState.AddRemote(currentUrl = null),
    ).forEach { (name, dialog) ->
        typing.into(name, { git.pendingDialog = dialog }) { git.pendingDialog == null }
    }
    typing.into("Search", { workspace.searchEverything() }) { !workspace.paletteOpen }
    steps.onWindow { reporting.style.tool = MarkupTool.TEXT }
    typing.into(
        "Report a bug",
        open = { target.press(KeyEvent.VK_F12) },
        opened = { reporting.draft?.markup != null },
        reach = { typing.textOnPicture() },
    ) { reporting.draft == null && !reporting.busy }
    // Their search hides the pages' fields as it is typed in, so it alone is.
    typing.into("Preferences", { workspace.openSettings() }, focusedAlone = true, close = { workspace.closeSettings() }) { true }
}

private class DialogTyping(
    private val workspace: Workspace,
    private val window: Window,
    private val target: Component,
    private val steps: WindowSteps,
) {
    /**
     * Types into each field [open] adds to the window once the dialog is [opened], and into the ones [reach] then brings; puts the dialog away with
     * [close], Escape where it is not given, until it is [closed]. With [focusedAlone], only the field that has the
     * keyboard as the dialog opens is typed in.
     */
    fun into(
        dialog: String,
        open: () -> Unit,
        opened: () -> Boolean = { true },
        focusedAlone: Boolean = false,
        reach: (() -> Unit)? = null,
        close: (() -> Unit)? = null,
        closed: () -> Boolean,
    ) = with(steps) {
        val before = fields().keys
        onWindow(open)
        awaitUntil("$dialog opening", opened)
        WindowWaits.still("$dialog opening")
        awaitUntil("$dialog showing a text field") { (fields().keys - before).isNotEmpty() }
        WindowWaits.still("$dialog shown")
        val own = fields().filter { (id, field) -> id !in before && (field.focused || !focusedAlone) }.keys
        own.forEach { typeInto(dialog, it) }
        reach?.let {
            it()
            awaitUntil("$dialog showing another text field") { (fields().keys - before - own).isNotEmpty() }
            WindowWaits.still("$dialog's other field shown")
            (fields().keys - before - own).forEach { field -> typeInto(dialog, field) }
        }
        if (close != null) {
            onWindow(close)
            WindowWaits.still("$dialog closing")
        } else {
            repeat(ESCAPES_MOST) {
                var gone = false
                onWindow { gone = closed() }
                if (!gone) key(target, onWindow, KeyEvent.VK_ESCAPE)
            }
        }
        awaitUntil("$dialog closing", closed)
        // Pressed at once, as a person's next key may be: nothing more is drawn first.
        frames("$dialog closed")
        println("Window check: $DIALOG_TYPING: $dialog took what was typed; closed, the window's keys act")
    }

    /** F, a key of the window's own with nothing held, runs its command [after] what is said. */
    fun frames(after: String): Unit = with(steps) {
        onWindow { workspace.commandsRun.clear() }
        key(target, onWindow, KeyEvent.VK_F, char = 'f')
        var ran = emptyList<String>()
        onWindow { ran = workspace.commandsRun.toList() }
        if (Commands.FRAME_ALL in ran) return
        var keys = ""
        onWindow {
            keys = "a field typed in ${workspace.typing}, the keyboard in a dialog's place ${workspace.keysInLayer}, a modal open " +
                "${workspace.popups.modal}, popups open ${workspace.popups.open}"
        }
        stop("$after, F did not frame the view, it ran $ran: $keys")
    }

    /** A click on the bug report's picture, where its Text tool puts a text to type. */
    fun textOnPicture() {
        val picture = boundsOf(window) { it.tag == BUG_REPORT_SCREENSHOT } ?: steps.stop("the bug report shows no picture")
        click(target, picture, scale)
    }

    private val scale get() = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0

    private fun typeInto(dialog: String, id: Int) = with(steps) {
        val field = fields()[id] ?: stop("$dialog: its text field went away before anything was typed")
        if (!field.focused) click(target, field.bounds, scale)
        awaitUntil("$dialog: the field clicked taking the keyboard") { fields()[id]?.focused == true }
        key(target, onWindow, KeyEvent.VK_A, InputEvent.CTRL_DOWN_MASK)
        TYPED.forEach { char -> key(target, onWindow, KeyEvent.getExtendedKeyCodeForChar(char.code), char = char) }
        val holds = fields()[id]?.text
        if (holds != TYPED) stop("$dialog: \"$TYPED\" typed, its field holds ${holds?.let { "\"$it\"" } ?: "nothing, it went away"}")
    }

    /** Every text field the window shows, its dialogs' among them, by its node's id. */
    private fun fields(): Map<Int, ShownField> {
        val found = LinkedHashMap<Int, ShownField>()
        fun visit(node: SemanticsNode) {
            if (SemanticsActions.SetText in node.config) found[node.id] = ShownField(node)
            node.children.forEach(::visit)
        }
        val read = { SceneWindow.of(window)?.semanticsOwners?.forEach { visit(it.unmergedRootSemanticsNode) } }
        // Read where it stands when a wait already asks on the window's thread, which would wait for itself.
        if (EventQueue.isDispatchThread()) read() else WindowWaits.onWindow { read() }
        return found
    }
}

/** [code] pressed and let go, on the window's thread. */
private fun Component.press(code: Int) = listOf(KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED).forEach { id ->
    dispatchEvent(KeyEvent(this, id, System.currentTimeMillis(), 0, code, KeyEvent.CHAR_UNDEFINED))
}

// Letters that dialogs, buttons and the picture's tools answer to are among them.
private const val TYPED = "text-cards"
private const val ESCAPES_MOST = 4
