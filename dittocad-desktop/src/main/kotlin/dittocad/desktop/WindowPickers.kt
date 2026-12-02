package dittocad.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Commands
import dittocad.ui.FilePicker
import dittocad.ui.PickerArea
import dittocad.ui.PickerMode
import dittocad.ui.PlaceKind
import dittocad.ui.ProjectCommands
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittocad.ui.change
import dittocad.ui.newDocument
import java.awt.Component
import java.awt.event.FocusEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories
import kotlin.io.path.isRegularFile

internal const val FILE_PICKERS = "file-pickers"

/** How a window step acts on the window: on its thread, waiting for what it says, and stopping with why. */
internal class WindowSteps(
    val onWindow: (() -> Unit) -> Unit,
    val waitUntil: (String, () -> Boolean) -> Unit,
    val stop: (String) -> Nothing,
)

/** What the pickers' window step is given: the window's keys, its pictures, and how to act on it ([steps]). */
internal class PickerWindow(
    val workspace: Workspace,
    val picker: FilePicker,
    val target: Component,
    val picture: () -> Result<ImageBitmap>,
    steps: WindowSteps,
) {
    val onWindow = steps.onWindow
    val waitUntil = steps.waitUntil
    val stop = steps.stop
}

/**
 * `file-pickers` (docs/ux-standards.md §16): every file and folder is asked for in the window. In a folder of its own,
 * a new document's box is saved by Ctrl+Shift+S: the location typed after Ctrl+L, the name reached by Alt+N and typed,
 * Alt+S saving it; saved again over itself, the replace question answered by R. Export as STEP asks with the same
 * picker, a folder dropped on it opens, Alt+Left goes back, and the plain STEP file written says what it leaves out. Save as folder
 * asks for a folder: Backspace goes up, Alt+Left back, Escape
 * cancels. Ctrl+O asks to open: typing searches the folder and Enter opens what it found. Each picker's picture, the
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
    waitUntil("the box evaluated") { !box.evaluating && box.evaluation.bodies.isNotEmpty() }
}

private fun save(window: PickerWindow, parts: Path) = with(window) {
    keys(window, KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK)
    asked(window, PickerMode.SAVE, "Ctrl+Shift+S")
    val places = picker.asking?.places.orEmpty().flatMap { it.places }
    if (places.none { it.kind == PlaceKind.HOME }) stop("the save picker lists no home among its places: $places")
    keys(window, KeyEvent.VK_L, InputEvent.CTRL_DOWN_MASK)
    waitUntil("Ctrl+L turning the location to text, taking the keyboard") { picker.asking?.editingLocation == true && workspace.keysOwned }
    type(window, parts.toString())
    keys(window, KeyEvent.VK_ENTER)
    waitUntil("the typed location opening") { picker.asking?.browser?.let { it.folder == parts && !it.loading } == true }
    keys(window, KeyEvent.VK_N, InputEvent.ALT_DOWN_MASK)
    waitUntil("Alt+N reaching the name, taking the keyboard") { picker.asking?.area == PickerArea.NAME && workspace.keysOwned }
    type(window, "plate")
    waitUntil("the name typed over, its extension kept") { picker.asking?.browser?.name == "plate.dittocad" }
    shoot(window, "save")
    keys(window, KeyEvent.VK_S, InputEvent.ALT_DOWN_MASK)
    val saved = parts.resolve("plate.dittocad")
    waitUntil("Alt+S saving plate.dittocad") { !picker.showing && saved.isRegularFile() }
    println("Window check: $FILE_PICKERS: saved by Ctrl+Shift+S, Ctrl+L, Alt+N and Alt+S to $saved")
    keys(window, KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK)
    asked(window, PickerMode.SAVE, "Ctrl+Shift+S again")
    keys(window, KeyEvent.VK_S, InputEvent.ALT_DOWN_MASK)
    waitUntil("the replace question") { picker.asking?.browser?.choice?.replacing == saved }
    shoot(window, "save-replace")
    keys(window, KeyEvent.VK_R)
    waitUntil("R replacing it") { !picker.showing }
    println("Window check: $FILE_PICKERS: saved over itself after the replace question, R answering it")
}

private fun export(window: PickerWindow, parts: Path) = with(window) {
    onWindow {
        workspace.exportsDocument = false
        workspace.runCommand(Commands.EXPORT)
    }
    // Shown, it takes the keyboard as it is first drawn: Enter is pressed once it has it, as a person presses it on seeing it.
    waitUntil("the export dialog taking the keyboard") { workspace.exporting != null && workspace.keysOwned }
    keys(window, KeyEvent.VK_ENTER)
    asked(window, PickerMode.SAVE, "Export")
    waitUntil("the export picker in the last folder") { picker.asking?.browser?.let { it.folder == parts && !it.loading } == true }
    shoot(window, "export")
    onWindow { picker.asking?.dropped(listOf(parts.resolve("old").toUri().toString())) }
    waitUntil("a dropped folder opening") { picker.asking?.browser?.folder == parts.resolve("old") }
    keys(window, KeyEvent.VK_LEFT, InputEvent.ALT_DOWN_MASK)
    waitUntil("Alt+Left going back") { picker.asking?.browser?.folder == parts }
    keys(window, KeyEvent.VK_N, InputEvent.ALT_DOWN_MASK)
    waitUntil("Alt+N reaching the name") { picker.asking?.area == PickerArea.NAME && workspace.keysOwned }
    type(window, "exported")
    waitUntil("the name typed over, its extension kept") { picker.asking?.browser?.name == "exported.step" }
    keys(window, KeyEvent.VK_S, InputEvent.ALT_DOWN_MASK)
    val written = parts.resolve("exported.step")
    waitUntil("Alt+S exporting exported.step") { !picker.showing && written.isRegularFile() }
    // A plain STEP file says in plain words what it keeps and what it leaves out, where the window shows it.
    var said: String? = null
    waitUntil("the export saying what the file leaves out") {
        said = workspace.notices.of(workspace.shown)?.text
        said?.contains(PLAIN_STEP_SAYS) == true
    }
    shoot(window, "export-notice")
    println(
        "Window check: $FILE_PICKERS: Export asked in the window, a dropped folder opened, Alt+Left back, exported.step " +
            "written; it said: $said",
    )
}

private const val PLAIN_STEP_SAYS = "Plain STEP holds the shapes alone"

private fun saveAsProject(window: PickerWindow, root: Path, parts: Path) = with(window) {
    onWindow { workspace.runCommand(ProjectCommands.SAVE_AS_PROJECT) }
    asked(window, PickerMode.SAVE, "Save as project")
    waitUntil("the project picker in the last folder") { picker.asking?.browser?.let { it.folder == parts && !it.loading } == true }
    shoot(window, "save-as-project")
    keys(window, KeyEvent.VK_UP, InputEvent.ALT_DOWN_MASK)
    waitUntil("Alt+Up going up a folder") { picker.asking?.browser?.folder == root }
    keys(window, KeyEvent.VK_LEFT, InputEvent.ALT_DOWN_MASK)
    waitUntil("Alt+Left going back") { picker.asking?.browser?.folder == parts }
    keys(window, KeyEvent.VK_ESCAPE)
    waitUntil("Escape cancelling the project") { !picker.showing }
    println("Window check: $FILE_PICKERS: Save as project asked where its own file goes; Alt+Up, Alt+Left and Escape answered")
}

private fun open(window: PickerWindow, parts: Path) = with(window) {
    // A picker closed gives the keyboard back to the window: its shortcuts act at once.
    waitUntil("the window's keys back after the picker closed") { !workspace.keysOwned }
    keys(window, KeyEvent.VK_O, InputEvent.CTRL_DOWN_MASK)
    asked(window, PickerMode.OPEN, "Ctrl+O")
    waitUntil("the open picker in the last folder") { picker.asking?.browser?.let { it.folder == parts && !it.loading } == true }
    shoot(window, "open")
    type(window, "pla")
    waitUntil("typing searching the folder") { picker.asking?.browser?.selected?.name == "plate.dittocad" }
    keys(window, KeyEvent.VK_ENTER)
    waitUntil("Enter opening plate") { !picker.showing && workspace.front?.title == "plate" }
    println("Window check: $FILE_PICKERS: Ctrl+O, typing and Enter opened plate")
}

private fun asked(window: PickerWindow, mode: PickerMode, by: String) =
    window.waitUntil("$by asking in the window for ${mode.name.lowercase()}") { window.picker.asking?.request?.mode == mode }

/**
 * The window's own pixels with the picker showing, saved for a person to look at: as Windows draws the window, without
 * the model's picture laid over the viewport, which would hide the picker over it.
 */
private fun shoot(window: PickerWindow, name: String) {
    Thread.sleep(SETTLE_MILLIS)
    val picture = window.picture().getOrElse { window.stop("the $name picker's picture could not be taken: ${it.message}") }
    val folder = File(System.getProperty(PICTURES_PROPERTY) ?: System.getProperty("java.io.tmpdir")).also { it.mkdirs() }
    val saved = folder.resolve("picker-$name.png")
    check(ImageIO.write(picture.toAwtImage(), "png", saved)) { "No PNG writer" }
    println("Window check: $FILE_PICKERS: the $name picker: ${saved.absolutePath}")
}

/** [code] pressed and let go with [modifiers], as the system hands keys over; a key that types sends what it types too. */
private fun keys(window: PickerWindow, code: Int, modifiers: Int = 0) = with(window) {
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

/** [text] typed a character at a time, each pressed, typed and let go as the system hands them over. */
private fun type(window: PickerWindow, text: String) = with(window) {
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

/** How long a picker is left to draw what changed before its picture is taken, in ms. */
private const val SETTLE_MILLIS = 400L
