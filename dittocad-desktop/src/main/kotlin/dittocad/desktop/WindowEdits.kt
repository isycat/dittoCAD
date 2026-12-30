// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import dittocad.kernel.geometry.Line
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Commands
import dittocad.ui.ModelSurface
import dittocad.ui.Pickables
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittocad.ui.change
import dittocad.ui.newDocument
import dittocad.viewport.InPart
import java.awt.Component
import java.awt.Window
import java.awt.event.FocusEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.io.File
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

internal const val FILLET_ENTER = "fillet-enter"
internal const val MENU_ESCAPE = "menu-escape"
internal const val BUG_REPORT = "bug-report"
internal const val PREFERENCES_REPORT = "preferences-report"

/** The edits `--window-check --ui-edit <name>` makes in the real window, in place of the window check's own steps. */
internal val WINDOW_EDITS = setOf(
    FILLET_ENTER, MENU_ESCAPE, BUG_REPORT, PREFERENCES_REPORT, REPORT_MARKUP, FILE_PICKERS, DIALOG_TYPING, OWNER_LOOK, GRAPHICS_LOST,
    TWO_DOCUMENTS, VIEW_CUBE_EDIT, INTERFACE_FAILS, ABOUT_LICENCES,
)

/**
 * `fillet-enter` (Fillet, then Enter, left the radius box open in the exe): in a new document's box, a
 * top edge picked and Fillet run as its button runs it; once the fillet is evaluated and its radius open, Enter is
 * pressed as the system hands a key over, pressed, typed and let go, to the component the window hears keys on. The
 * fillet's tool and its radius must both be closed after it, the fillet kept.
 */
internal fun filletEnter(
    workspace: Workspace,
    target: Component,
    onWindow: (() -> Unit) -> Unit,
    awaitUntil: (String, () -> Boolean) -> Unit,
    stop: (String) -> Nothing,
) {
    var session: Session? = null
    onWindow {
        workspace.newDocument()
        val made = checkNotNull(workspace.front)
        made.change(made.part.adding(BOX, ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first)
        session = made
    }
    val box = checkNotNull(session)
    awaitUntil("the box evaluated") { !box.evaluating && box.evaluation.bodies.isNotEmpty() }
    var picked = false
    onWindow {
        val edge = Pickables(box.view.shown).edges.firstOrNull { it.key.edge.curve is Line && it.faces.size == 2 }
        edge?.let { box.view.select(Selection.Edges(listOf(it.key))) }
        picked = edge != null && workspace.runCommand(Commands.FILLET)
    }
    if (!picked) stop("no straight edge of the box to fillet, or Fillet did not run")
    // The window has the keyboard in the exe; here it is told so inside the app, never by the system.
    onWindow { target.dispatchEvent(FocusEvent(target, FocusEvent.FOCUS_GAINED)) }
    awaitUntil("the fillet evaluated and its radius open with the keyboard") {
        !box.evaluating && box.view.opening?.onModel != null && workspace.typing
    }
    println("Window check: $FILLET_ENTER: before Enter ${state(workspace, box)}")
    onWindow {
        val at = System.currentTimeMillis()
        listOf(
            KeyEvent(target, KeyEvent.KEY_PRESSED, at, 0, KeyEvent.VK_ENTER, '\n'),
            KeyEvent(target, KeyEvent.KEY_TYPED, at, 0, KeyEvent.VK_UNDEFINED, '\n'),
        ).forEach(target::dispatchEvent)
    }
    onWindow { println("Window check: $FILLET_ENTER: Enter down ${state(workspace, box)}") }
    onWindow {
        target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), 0, KeyEvent.VK_ENTER, '\n'))
    }
    awaitUntil("the fillet evaluated after Enter") { !box.evaluating }
    var after = ""
    var open = true
    onWindow {
        after = state(workspace, box)
        open = box.view.operation != null || box.view.editingSize != null || box.view.opening != null
    }
    println("Window check: $FILLET_ENTER: Enter let go $after")
    if (open) stop("Enter in the fillet's radius left it open: $after")
    println("Window check: $FILLET_ENTER: Enter closed the fillet's tool and its radius")
}

private fun state(workspace: Workspace, session: Session) =
    "open in its context ${session.view.operation}, radius box ${session.view.editingSize}, opening ${session.view.opening}, " +
        "typing ${workspace.typing}, selection ${session.view.selection}"

/**
 * `menu-escape` (docs/ux-standards.md §8, report 328: Escape closes the newest menu wherever the keyboard is): in a new
 * document's box, a right click in the view's middle, as the system hands one over to the component Compose listens
 * on, opens the right button's menu; Escape, handed over as the system hands keys over, closes it; then Ctrl+Space,
 * the keys the window still hears, opens the quick search, and Escape closes that.
 */
internal fun menuEscape(
    workspace: Workspace,
    window: Component,
    onWindow: (() -> Unit) -> Unit,
    awaitUntil: (String, () -> Boolean) -> Unit,
    stop: (String) -> Nothing,
) {
    val target = (window as? java.awt.Window)?.let(::inputCanvas) ?: stop("the window hears no keys")
    val canvas = target
    var session: Session? = null
    onWindow {
        workspace.newDocument()
        val made = checkNotNull(workspace.front)
        made.change(made.part.adding(BOX, ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first)
        session = made
    }
    val box = checkNotNull(session)
    awaitUntil("the box evaluated") { !box.evaluating && box.evaluation.bodies.isNotEmpty() }
    onWindow { target.dispatchEvent(FocusEvent(target, FocusEvent.FOCUS_GAINED)) }
    val (x, y) = canvas.width / 2 to canvas.height / 2
    WindowWaits.still("the box shown")
    listOf(
        Triple(MouseEvent.MOUSE_MOVED, 0, MouseEvent.NOBUTTON),
        Triple(MouseEvent.MOUSE_PRESSED, InputEvent.BUTTON3_DOWN_MASK, MouseEvent.BUTTON3),
        Triple(MouseEvent.MOUSE_RELEASED, 0, MouseEvent.BUTTON3),
    ).forEach { (id, modifiers, button) ->
        onWindow {
            val popup = id == MouseEvent.MOUSE_RELEASED
            canvas.dispatchEvent(MouseEvent(canvas, id, System.currentTimeMillis(), modifiers, x, y, 1, popup, button))
        }
    }
    awaitUntil("the right button's menu open") { workspace.popups.open > 0 }
    println("Window check: $MENU_ESCAPE: a right click opened ${workspace.popups.open} menu")
    press(target, onWindow, KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
    awaitUntil("Escape closing the right button's menu") { workspace.popups.open == 0 }
    println("Window check: $MENU_ESCAPE: Escape closed the menu")
    press(target, onWindow, KeyEvent.VK_SPACE, ' ', InputEvent.CTRL_DOWN_MASK)
    // The host's quick search, which Ctrl+Space opens, is dittoCAD's palette.
    awaitUntil("Ctrl+Space opening the quick search after the menu closed (where it never comes, the window lost the keys)") {
        workspace.paletteOpen
    }
    press(target, onWindow, KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
    println("Window check: $MENU_ESCAPE: after it, Ctrl+Space opened the quick search")
}

/**
 * `bug-report` (docs/ux-standards.md §10, F12): in a new document's box, F12 handed over as the system hands keys over
 * takes the window's picture and opens the host's feedback card, its description taking the keys and what is typed with
 * no command run; Escape closes it,
 * no report left being written.
 */
internal fun bugReport(
    workspace: Workspace,
    target: Component,
    onWindow: (() -> Unit) -> Unit,
    awaitUntil: (String, () -> Boolean) -> Unit,
    stop: (String) -> Nothing,
) {
    val reporting = workspace.reporting ?: stop("the window keeps no bug reports")
    var session: Session? = null
    onWindow {
        workspace.newDocument()
        val made = checkNotNull(workspace.front)
        made.change(made.part.adding(BOX, ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first)
        session = made
    }
    val box = checkNotNull(session)
    val surface = workspace.modelDrawing as? ModelSurface
    val framesBefore = surface?.presented ?: 0
    awaitUntil("the box evaluated") { !box.evaluating && box.evaluation.bodies.isNotEmpty() }
    // The box drawn: a frame presented since it was made, so the window's middle is read with the box in it.
    surface?.let { drawn -> awaitUntil("a frame of the box presented") { drawn.presented > framesBefore } }
    onWindow { target.dispatchEvent(FocusEvent(target, FocusEvent.FOCUS_GAINED)) }
    // Report 1: the window went dark before F12 and after Cancel. The window's middle is as light
    // as F12 takes it and once Escape has closed the dialog as before.
    val window = SwingUtilities.getWindowAncestor(target)
    // Read as the report reads it, the model's own picture over the viewport: Windows' picture of a window off the
    // screen at times misses the GPU's surface and shows the empty viewport, light, where the report showed the box.
    val picture = { windowPicture(window) }
    WindowWaits.shown(surface)
    val before = picture().getOrNull()?.let(::middleLight)
    press(target, onWindow, KeyEvent.VK_F12, KeyEvent.CHAR_UNDEFINED)
    awaitUntil("the bug report's dialog open") { reporting.card?.draft != null }
    val taken = reporting.card?.draft?.image?.let(::middleLight)
    // The card is the host's, drawn over the document: the host says when its words take the keys, not the workspace.
    awaitUntil("its description taking the keys") { reporting.card?.takesKeys == true }
    // Letters typed land in the words, and none of them runs the command it is bound to in the window.
    val ran = workspace.commandsRun.size
    TYPED.forEach { press(target, onWindow, KeyEvent.getExtendedKeyCodeForChar(it.code), it) }
    awaitUntil("what was typed in its description") { reporting.card?.draft?.description == TYPED }
    workspace.commandsRun.drop(ran).takeIf { it.isNotEmpty() }?.let { stop("$BUG_REPORT: typing in the description ran $it") }
    println("Window check: $BUG_REPORT: F12 opened the dialog with the description taking the keys; \"$TYPED\" typed went into it")
    press(target, onWindow, KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
    awaitUntil("Escape closing the bug report's dialog") { reporting.card?.draft == null }
    WindowWaits.shown(surface)
    val after = picture().getOrNull()?.let(::middleLight)
    if (before != null) {
        taken?.let { if (it < before * LIGHT_KEPT) stop("$BUG_REPORT: the window darkened as F12 took it ($before to $it)") }
        after?.let { if (it < before * LIGHT_KEPT) stop("$BUG_REPORT: the window stayed darker after the dialog closed ($before to $it)") }
    }
    println("Window check: $BUG_REPORT: Escape closed it; the window's middle as light before, as taken and after: $before, $taken, $after")
}

/**
 * `preferences-report` (docs/ux-standards.md §10, UX-59): Preferences open, F12 handed over
 * as the system hands keys over opens the bug report's dialog over it; Escape closes the report. A picture of the
 * window at each, for a person to look at, goes where `dittocad.windowCheck.pictures` names.
 */
internal fun preferencesReport(workspace: Workspace, window: Window, target: Component, steps: WindowSteps) = with(steps) {
    val reporting = workspace.reporting ?: stop("the window keeps no bug reports")
    val folder = File(System.getProperty(PICTURES_PROPERTY) ?: System.getProperty("java.io.tmpdir")).also { it.mkdirs() }
    fun picture(step: String) {
        WindowWaits.still(step)
        val taken = windowPicture(window).getOrElse { stop("$step: the window's picture: ${it.message}") }
        val saved = folder.resolve("$PREFERENCES_REPORT-$step.png")
        check(ImageIO.write(taken.toAwtImage(), "png", saved)) { "No PNG writer" }
        println("Window check: $PREFERENCES_REPORT: $step: ${saved.absolutePath}")
    }
    onWindow { workspace.newDocument() }
    onWindow { target.dispatchEvent(FocusEvent(target, FocusEvent.FOCUS_GAINED)) }
    onWindow { workspace.openSettings() }
    WindowWaits.still("Preferences opening")
    picture("preferences")
    press(target, onWindow, KeyEvent.VK_F12, KeyEvent.CHAR_UNDEFINED)
    awaitUntil("the bug report's dialog open over Preferences") { reporting.card?.draft != null }
    picture("report")
    press(target, onWindow, KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
    awaitUntil("Escape closing the bug report's dialog") { reporting.card?.draft == null }
    picture("after")
    println("Window check: $PREFERENCES_REPORT: F12 in Preferences opened the report, Escape closed it")
}

/** How light the middle half of [image] is, on average, from 0 (black) to 255 (white). */
private fun middleLight(image: ImageBitmap): Double {
    val (width, height) = image.width / MIDDLE_HALF to image.height / MIDDLE_HALF
    val pixels = IntArray(width * height)
    image.readPixels(pixels, image.width / MIDDLE_FROM, image.height / MIDDLE_FROM, width, height)
    val light = pixels.sumOf { pixel ->
        ((pixel shr RED_SHIFT and CHANNEL) + (pixel shr GREEN_SHIFT and CHANNEL) + (pixel and CHANNEL)).toLong()
    }
    return light.toDouble() / CHANNELS / pixels.size.coerceAtLeast(1)
}

private const val CHANNEL = 0xff
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val CHANNELS = 3
private const val MIDDLE_HALF = 2
private const val MIDDLE_FROM = 4

// Letters bound to commands in the window (Extrude, Construction, Scale), typed into the bug report's description.
private const val TYPED = "exs"

// The share of its lightness the window's middle keeps through F12 and Cancel, frame to frame noise aside.
private const val LIGHT_KEPT = 0.97

/** [code] pressed, typed where it types [char], and let go, with [modifiers], as the system hands a key to [target]. */
private fun press(target: Component, onWindow: (() -> Unit) -> Unit, code: Int, char: Char, modifiers: Int = 0) {
    // As a person presses a key on what they see: once the window has done all it was asked and drawn it.
    WindowWaits.still("the window before ${KeyEvent.getKeyText(code)}")
    onWindow {
        val at = System.currentTimeMillis()
        target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_PRESSED, at, modifiers, code, char))
        if (char != KeyEvent.CHAR_UNDEFINED) {
            target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_TYPED, at, modifiers, KeyEvent.VK_UNDEFINED, char))
        }
    }
    onWindow { target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), modifiers, code, char)) }
}
