// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.graphics.ImageBitmap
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
import java.awt.Container
import java.awt.event.FocusEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

internal const val FILLET_ENTER = "fillet-enter"
internal const val MENU_ESCAPE = "menu-escape"
internal const val BUG_REPORT = "bug-report"

/** The edits `--window-check --ui-edit <name>` makes in the real window, in place of the window check's own steps. */
internal val WINDOW_EDITS = setOf(FILLET_ENTER, MENU_ESCAPE, BUG_REPORT, REPORT_MARKUP, FILE_PICKERS, OWNER_LOOK)

/**
 * The component of [window] the interface hears keys on, as the system hands them over where the window has the
 * keyboard: the one Compose listens to keys on.
 */
internal fun keyTarget(window: Component): Component? = when {
    window.keyListeners.any { it.javaClass.name.startsWith(COMPOSE_SCENE) } -> window
    window is Container -> window.components.firstNotNullOfOrNull(::keyTarget)
    else -> null
}

private const val COMPOSE_SCENE = "androidx.compose.ui.scene"

/**
 * `fillet-enter` (owner report: Fillet, then Enter, left the radius box open in the exe): in a new document's box, a
 * top edge picked and Fillet run as its button runs it; once the fillet is evaluated and its radius open, Enter is
 * pressed as the system hands a key over, pressed, typed and let go, to the component the window hears keys on. The
 * fillet's tool and its radius must both be closed after it, the fillet kept.
 */
internal fun filletEnter(
    workspace: Workspace,
    target: Component,
    onWindow: (() -> Unit) -> Unit,
    waitUntil: (String, () -> Boolean) -> Unit,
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
    waitUntil("the box evaluated") { !box.evaluating && box.evaluation.bodies.isNotEmpty() }
    var picked = false
    onWindow {
        val edge = Pickables(box.view.shown).edges.firstOrNull { it.key.edge.curve is Line && it.faces.size == 2 }
        edge?.let { box.view.select(Selection.Edges(listOf(it.key))) }
        picked = edge != null && workspace.runCommand(Commands.FILLET)
    }
    if (!picked) stop("no straight edge of the box to fillet, or Fillet did not run")
    // The window has the keyboard in the exe; here it is told so inside the app, never by the system.
    onWindow { target.dispatchEvent(FocusEvent(target, FocusEvent.FOCUS_GAINED)) }
    waitUntil("the fillet evaluated and its radius open with the keyboard") {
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
    waitUntil("the fillet evaluated after Enter") { !box.evaluating }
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
 * the keys the window still hears, opens the palette, and Escape closes that.
 */
internal fun menuEscape(
    workspace: Workspace,
    window: Component,
    onWindow: (() -> Unit) -> Unit,
    waitUntil: (String, () -> Boolean) -> Unit,
    stop: (String) -> Nothing,
) {
    val target = keyTarget(window) ?: stop("the window hears no keys")
    val canvas = findLayer(window)?.canvas ?: stop("the window has no canvas")
    var session: Session? = null
    onWindow {
        workspace.newDocument()
        val made = checkNotNull(workspace.front)
        made.change(made.part.adding(BOX, ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first)
        session = made
    }
    val box = checkNotNull(session)
    waitUntil("the box evaluated") { !box.evaluating && box.evaluation.bodies.isNotEmpty() }
    onWindow { target.dispatchEvent(FocusEvent(target, FocusEvent.FOCUS_GAINED)) }
    val (x, y) = canvas.width / 2 to canvas.height / 2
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
    waitUntil("the right button's menu open") { workspace.popups.open > 0 }
    println("Window check: $MENU_ESCAPE: a right click opened ${workspace.popups.open} menu")
    press(target, onWindow, KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
    var closed = false
    repeat(CLOSE_TRIES) { if (!closed) onWindow { closed = workspace.popups.open == 0 }.also { Thread.sleep(TRY_MILLIS) } }
    if (!closed) stop("Escape left the right button's menu open")
    println("Window check: $MENU_ESCAPE: Escape closed the menu")
    press(target, onWindow, KeyEvent.VK_SPACE, ' ', InputEvent.CTRL_DOWN_MASK)
    var palette = false
    repeat(CLOSE_TRIES) { if (!palette) onWindow { palette = workspace.paletteOpen }.also { Thread.sleep(TRY_MILLIS) } }
    if (!palette) stop("after the menu closed, Ctrl+Space opened no palette: the window lost the keys")
    press(target, onWindow, KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
    println("Window check: $MENU_ESCAPE: after it, Ctrl+Space opened the palette")
}

/**
 * `bug-report` (docs/ux-standards.md §10, F12): in a new document's box, F12 handed over as the system hands keys over
 * takes the window's picture and opens the bug report's dialog, its description taking the keys; Escape closes it,
 * no report left being written.
 */
internal fun bugReport(
    workspace: Workspace,
    target: Component,
    onWindow: (() -> Unit) -> Unit,
    waitUntil: (String, () -> Boolean) -> Unit,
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
    waitUntil("the box evaluated") { !box.evaluating && box.evaluation.bodies.isNotEmpty() }
    // The box drawn: a frame presented since it was made, so the window's middle is read with the box in it.
    surface?.let { drawn -> waitUntil("a frame of the box presented") { drawn.presented > framesBefore } }
    onWindow { target.dispatchEvent(FocusEvent(target, FocusEvent.FOCUS_GAINED)) }
    // Report 1. The window's middle is as light
    // as F12 takes it and once Escape has closed the dialog as before.
    val window = SwingUtilities.getWindowAncestor(target)
    // Read as the report reads it, the model's own picture over the viewport: Windows' picture of a window off the
    // screen at times misses the GPU's surface and shows the empty viewport, light, where the report showed the box.
    val picture = { pictureOf(window) { surface?.picture() } }
    Thread.sleep(SETTLE_MILLIS)
    val before = steadyLight(picture)
    press(target, onWindow, KeyEvent.VK_F12, KeyEvent.CHAR_UNDEFINED)
    waitUntil("the bug report's dialog open") { reporting.draft != null }
    val taken = reporting.draft?.screenshot?.let(::middleLight)
    waitUntil("its description taking the keys") { workspace.keysOwned }
    println("Window check: $BUG_REPORT: F12 opened the dialog with the description taking the keys")
    press(target, onWindow, KeyEvent.VK_ESCAPE, KeyEvent.CHAR_UNDEFINED)
    var closed = false
    repeat(CLOSE_TRIES) { if (!closed) onWindow { closed = reporting.draft == null }.also { Thread.sleep(TRY_MILLIS) } }
    if (!closed) stop("Escape left the bug report's dialog open")
    if (reporting.busy) stop("Escape left a report being written")
    Thread.sleep(SETTLE_MILLIS)
    val after = picture().getOrNull()?.let(::middleLight)
    if (before != null) {
        taken?.let { if (it < before * LIGHT_KEPT) stop("$BUG_REPORT: the window darkened as F12 took it ($before to $it)") }
        after?.let { if (it < before * LIGHT_KEPT) stop("$BUG_REPORT: the window stayed darker after the dialog closed ($before to $it)") }
    }
    println("Window check: $BUG_REPORT: Escape closed it; the window's middle as light before, as taken and after: $before, $taken, $after")
}

/**
 * How light the window's middle is once two of its [picture]s a moment apart agree. Read from Windows' picture alone
 * it was at times of the empty viewport, 236 or 39 where the box drawn reads 22 (on the PC under load, 2026-11-26 and
 * 2026-11-30): Windows' picture of a window off the screen can miss the GPU's surface. Null where it gives no picture.
 */
private fun steadyLight(picture: () -> Result<ImageBitmap>): Double? {
    var last = picture().getOrNull()?.let(::middleLight) ?: return null
    repeat(STEADY_TRIES) {
        Thread.sleep(STEADY_MILLIS)
        val now = picture().getOrNull()?.let(::middleLight) ?: return last
        if (kotlin.math.abs(now - last) <= STEADY_LIGHT) return now
        last = now
    }
    return last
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

private const val SETTLE_MILLIS = 500L
private const val STEADY_TRIES = 20
private const val STEADY_MILLIS = 150L
private const val STEADY_LIGHT = 1.0
private const val CHANNEL = 0xff
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val CHANNELS = 3
private const val MIDDLE_HALF = 2
private const val MIDDLE_FROM = 4

// The share of its lightness the window's middle keeps through F12 and Cancel, frame to frame noise aside.
private const val LIGHT_KEPT = 0.97

/** [code] pressed, typed where it types [char], and let go, with [modifiers], as the system hands a key to [target]. */
private fun press(target: Component, onWindow: (() -> Unit) -> Unit, code: Int, char: Char, modifiers: Int = 0) {
    onWindow {
        val at = System.currentTimeMillis()
        target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_PRESSED, at, modifiers, code, char))
        if (char != KeyEvent.CHAR_UNDEFINED) {
            target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_TYPED, at, modifiers, KeyEvent.VK_UNDEFINED, char))
        }
    }
    onWindow { target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), modifiers, code, char)) }
}

private const val CLOSE_TRIES = 50
private const val TRY_MILLIS = 100L
