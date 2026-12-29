package dittocad.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.isycat.compose.ditto.FileWork
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Commands
import dittocad.ui.FileQuestions
import dittocad.ui.ProjectCommands
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittocad.ui.change
import dittocad.ui.newDocument
import toolkit.ui.dittoWords
import toolkit.ui.host.SceneWindow
import java.awt.Component
import java.awt.event.FocusEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

internal const val FILE_PICKERS = "file-pickers"

/** How a window step acts on the window: on its thread, waiting for what it says, and stopping with why. */
internal class WindowSteps(
    val onWindow: (() -> Unit) -> Unit,
    val awaitUntil: (String, () -> Boolean) -> Unit,
    val stop: (String) -> Nothing,
)

/** What the pickers' window step is given: the window's keys, its pictures, and how to act on it ([steps]). */
internal class PickerWindow(
    val workspace: Workspace,
    val dialog: FileQuestions,
    val target: Component,
    val window: java.awt.Window,
    val picture: () -> Result<ImageBitmap>,
    steps: WindowSteps,
) {
    val onWindow = steps.onWindow
    val awaitUntil = steps.awaitUntil
    val stop = steps.stop
}

/**
 * `file-pickers` (docs/ux-standards.md §16): every file and folder is asked for in the window. In a folder of its own,
 * a new document's box is saved by Ctrl+Shift+S: the location typed after Ctrl+L, the name reached by Alt+N and typed,
 * Alt+S saving it; saved again over itself, the replace question answered by Alt+R. Export as STEP asks with the same
 * dialog, and the plain STEP file written says what it leaves out. Save as folder
 * asks for a folder: Backspace goes up, Alt+Left back, Escape leaves the name and, pressed
 * again, cancels. Ctrl+O asks to open: typing searches the folder and Enter opens what it found. Each picker's picture, the
 * window's own pixels, is saved in the window check's pictures folder.
 */
internal fun filePickers(window: PickerWindow) = with(window) {
    val root = checkFolder("pickers").toRealPath()
    val parts = root.resolve("parts").also { it.resolve("old").createDirectories() }
    try {
        newBox(window)
        onWindow { target.dispatchEvent(FocusEvent(target, FocusEvent.FOCUS_GAINED)) }
        save(window, parts)
        export(window, parts)
        saveAsProject(window, root, parts)
        open(window, parts)
    } finally {
        root.toFile().deleteRecursively()
    }
}

private fun newBox(window: PickerWindow) = with(window) {
    var session: Session? = null
    onWindow {
        workspace.newDocument()
        val made = checkNotNull(workspace.front)
        made.change(made.part.adding(BOX, ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first)
        session = made
    }
    val box = checkNotNull(session)
    awaitUntil("the box evaluated") { !box.evaluating && box.evaluation.bodies.isNotEmpty() }
}

private fun save(window: PickerWindow, parts: Path) = with(window) {
    keys(window, KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK)
    asked(window, FileWork.Save, "Ctrl+Shift+S")
    keys(window, KeyEvent.VK_L, InputEvent.CTRL_DOWN_MASK)
    typeInto(window, dittoWords.directoryOrFile, parts.toString())
    keys(window, KeyEvent.VK_ENTER)
    awaitUntil("the typed location opening") { dialog.state?.directory == parts }
    keys(window, KeyEvent.VK_N, InputEvent.ALT_DOWN_MASK)
    typeInto(window, dittoWords.fileName, "plate")
    shoot(window, "save")
    keys(window, KeyEvent.VK_S, InputEvent.ALT_DOWN_MASK)
    val saved = parts.resolve("plate.dittocad")
    written(window, "Alt+S saving plate.dittocad", saved)
    println("Window check: $FILE_PICKERS: saved by Ctrl+Shift+S, Ctrl+L, Alt+N and Alt+S to $saved")
    keys(window, KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK)
    asked(window, FileWork.Save, "Ctrl+Shift+S again")
    keys(window, KeyEvent.VK_S, InputEvent.ALT_DOWN_MASK)
    awaitUntil("Alt+S asking whether to replace it") { showsText(window, dittoWords.alreadyThere(saved.name)) }
    shoot(window, "save-replace")
    keys(window, KeyEvent.VK_R, InputEvent.ALT_DOWN_MASK)
    awaitUntil("Alt+R replacing it") { !dialog.showing }
    println("Window check: $FILE_PICKERS: saved over itself after the replace question, Alt+R answering it")
}

private fun export(window: PickerWindow, parts: Path) = with(window) {
    onWindow {
        workspace.exportsDocument = false
        workspace.runCommand(Commands.EXPORT)
    }
    // Shown, it takes the keyboard as it is first drawn: Enter is pressed once it has it, as a person presses it on seeing it.
    awaitUntil("the export dialog taking the keyboard") { workspace.exporting != null && workspace.keysOwned }
    keys(window, KeyEvent.VK_ENTER)
    asked(window, FileWork.Save, "Export")
    awaitUntil("the export picker in the last folder") { dialog.state?.directory == parts }
    shoot(window, "export")
    keys(window, KeyEvent.VK_N, InputEvent.ALT_DOWN_MASK)
    typeInto(window, dittoWords.fileName, "exported")
    keys(window, KeyEvent.VK_S, InputEvent.ALT_DOWN_MASK)
    val written = parts.resolve("exported.step")
    written(window, "Alt+S exporting exported.step", written)
    // A plain STEP file says in plain words what it keeps and what it leaves out, where the window shows it.
    var said: String? = null
    awaitUntil("the export saying what the file leaves out") {
        said = workspace.notices.of(workspace.shown)?.text
        said?.contains(PLAIN_STEP_SAYS) == true
    }
    shoot(window, "export-notice")
    println(
        "Window check: $FILE_PICKERS: Export asked in the window, exported.step " +
            "written; it said: $said",
    )
}

private const val PLAIN_STEP_SAYS = "Plain STEP holds the shapes alone"

private fun saveAsProject(window: PickerWindow, root: Path, parts: Path) = with(window) {
    onWindow { workspace.runCommand(ProjectCommands.SAVE_AS_PROJECT) }
    asked(window, FileWork.Save, "Save as project")
    awaitUntil("the project picker in the last folder") { dialog.state?.directory == parts }
    shoot(window, "save-as-project")
    keys(window, KeyEvent.VK_UP, InputEvent.ALT_DOWN_MASK)
    awaitUntil("Alt+Up going up a folder") { dialog.state?.directory == root }
    keys(window, KeyEvent.VK_LEFT, InputEvent.ALT_DOWN_MASK)
    awaitUntil("Alt+Left going back") { dialog.state?.directory == parts }
    // The name has the keyboard: the first Escape gives it to the files, the next cancels.
    keys(window, KeyEvent.VK_ESCAPE)
    awaitUntil("Escape giving the keyboard to the files") { editFields(window).none { it.focused } }
    if (!dialog.showing) stop("Escape in the name cancelled the project at once")
    keys(window, KeyEvent.VK_ESCAPE)
    awaitUntil("Escape cancelling the project") { !dialog.showing }
    println("Window check: $FILE_PICKERS: Save as project asked where its own file goes; Alt+Up, Alt+Left and Escape answered")
}

private fun open(window: PickerWindow, parts: Path) = with(window) {
    // A picker closed gives the keyboard back to the window: its shortcuts act at once.
    awaitUntil("the window's keys back after the picker closed") { !workspace.keysOwned }
    keys(window, KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK)
    asked(window, FileWork.Open, "Ctrl+O")
    awaitUntil("the open picker in the last folder") { dialog.state?.directory == parts }
    shoot(window, "open")
    type(window, "pla")
    awaitUntil("typing searching the folder") { dialog.state?.rows == listOf("plate.dittocad") }
    keys(window, KeyEvent.VK_ENTER)
    awaitUntil("Enter opening plate") { !dialog.showing && workspace.front?.title == "plate" }
    println("Window check: $FILE_PICKERS: Ctrl+O, typing and Enter opened plate")
}

/** Waits until [file] is written and the dialog gone; a wait that does not end says how the window stood. */
private fun written(window: PickerWindow, what: String, file: Path) = with(window) {
    val standing = AtomicReference("")
    WindowWaits.waitFor(what, standing::get) {
        WindowWaits.onWindow {
            val done = !dialog.showing && file.isRegularFile()
            if (!done) {
                val there = file.parent.listDirectoryEntries().map { it.name }
                standing.set(
                    "The dialog's fields: ${editFields(
                        window,
                    )}; the window says ${workspace.notices.of(workspace.shown)?.text}; there: $there",
                )
            }
            Unit.takeIf { done }
        }
    }
}

private fun asked(window: PickerWindow, mode: FileWork, by: String) =
    window.awaitUntil("$by asking in the window for ${mode.name.lowercase()}") { window.dialog.state?.work == mode }

/**
 * The window's own pixels with the picker showing, saved for a person to look at: as Windows draws the window, without
 * the model's picture laid over the viewport, which would hide the picker over it.
 */
private fun shoot(window: PickerWindow, name: String) {
    WindowWaits.shown(window.workspace.modelDrawing as? dittocad.ui.ModelSurface)
    val picture = window.picture().getOrElse { window.stop("the $name picker's picture could not be taken: ${it.message}") }
    val folder = File(System.getProperty(PICTURES_PROPERTY) ?: System.getProperty("java.io.tmpdir")).also { it.mkdirs() }
    val saved = folder.resolve("picker-$name.png")
    check(ImageIO.write(picture.toAwtImage(), "png", saved)) { "No PNG writer" }
    println("Window check: $FILE_PICKERS: the $name picker: ${saved.absolutePath}")
}

/**
 * [code] pressed and let go with [modifiers], as the system hands keys over; a key that types sends what it types too.
 * Sent once the window has done all it was asked and drawn it, as a person presses a key on what they see.
 */
private fun keys(window: PickerWindow, code: Int, modifiers: Int = 0) = with(window) {
    WindowWaits.still("the window before ${KeyEvent.getKeyText(code)}")
    val char = when (code) {
        KeyEvent.VK_ENTER -> '\n'
        KeyEvent.VK_BACK_SPACE -> '\b'
        else -> KeyEvent.CHAR_UNDEFINED
    }
    onWindow {
        val at = System.currentTimeMillis()
        target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_PRESSED, at, modifiers, code, char))
        if (char != KeyEvent.CHAR_UNDEFINED) {
            target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_TYPED, at, modifiers, KeyEvent.VK_UNDEFINED, char))
        }
    }
    onWindow { target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), modifiers, code, char)) }
}

/**
 * [text] typed over what the field called [name] holds, once it has the keyboard and shows all it holds selected; stops
 * where the field then holds anything else.
 */
private fun typeInto(window: PickerWindow, name: String, text: String) = with(window) {
    awaitUntil("the field \"$name\" taking the keyboard, all it holds selected") {
        editFields(window).any { it.name == name && it.focused && it.allSelected }
    }
    type(window, text)
    WindowWaits.still("$text typed")
    var holds: String? = null
    onWindow { holds = editFields(window).firstOrNull { it.name == name }?.text }
    if (holds != text) stop("\"$text\" typed into the field \"$name\": it holds \"$holds\"")
}

/** A text field the window shows, by the [name] a screen reader says. */
private data class EditField(val name: String, val text: String, val focused: Boolean, val allSelected: Boolean)

/** The text fields the window shows. On its thread. */
private fun editFields(window: PickerWindow): List<EditField> = shownNodes(window).mapNotNull { node ->
    node.config.getOrNull(SemanticsProperties.EditableText)?.let { text ->
        val name = node.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull().orEmpty()
        val selected = node.config.getOrNull(SemanticsProperties.TextSelectionRange)
        EditField(name, text.text, node.config.getOrNull(SemanticsProperties.Focused) == true, selected?.length == text.text.length)
    }
}

/** Whether the window shows [text] in words. On its thread. */
private fun showsText(window: PickerWindow, text: String): Boolean =
    shownNodes(window).any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } }

private fun shownNodes(window: PickerWindow): List<SemanticsNode> {
    fun under(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::under)
    return SceneWindow.of(window.window)?.semanticsOwners.orEmpty().flatMap { under(it.unmergedRootSemanticsNode) }
}

/** [text] typed a character at a time, each pressed, typed and let go as the system hands them over, once the window is still. */
private fun type(window: PickerWindow, text: String) = with(window) {
    WindowWaits.still("the window before typing $text")
    text.forEach { char ->
        val code = KeyEvent.getExtendedKeyCodeForChar(char.code)
        onWindow {
            val at = System.currentTimeMillis()
            target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_PRESSED, at, 0, code, char))
            target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_TYPED, at, 0, KeyEvent.VK_UNDEFINED, char))
            target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_RELEASED, at, 0, code, char))
        }
    }
}
