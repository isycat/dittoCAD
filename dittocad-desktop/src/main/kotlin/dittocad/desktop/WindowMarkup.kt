package dittocad.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Workspace
import dittocad.ui.change
import dittocad.ui.newDocument
import toolkit.text.loc
import toolkit.ui.MarkKind
import toolkit.ui.MarkupTool
import toolkit.ui.host.SceneWindow
import java.awt.Component
import java.awt.EventQueue
import java.awt.Window
import java.awt.event.FocusEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import java.io.File
import javax.imageio.ImageIO

internal const val REPORT_MARKUP = "report-markup"

/** The feedback card's picture, as the host marks it. */
internal const val FEEDBACK_PICTURE = "bug-report-picture"

/**
 * `report-markup` (docs/ux-standards.md §10, UX-47): F12 on a new document's box opens the bug report; the Pen chosen by
 * its button in the markup's bar, a stroke dragged across the picture is one mark; Ctrl+Z takes it away and Ctrl+Y
 * brings it back; R chooses the Rectangle and a drag draws one. The dialog's picture with both marks is saved for a
 * person to look at; Escape closes it, nothing filed.
 */
internal fun reportMarkup(workspace: Workspace, window: Window, target: Component, steps: WindowSteps) = with(steps) {
    val reporting = workspace.reporting ?: stop("the window keeps no bug reports")
    val card = reporting.card ?: stop("the window has no feedback card")
    onWindow {
        workspace.newDocument()
        val made = checkNotNull(workspace.front)
        made.change(made.part.adding("box", ExtrudeFeature(ProfileDefinition.Rectangle("40 mm", "30 mm"), "20 mm")).first)
    }
    awaitUntil("the box evaluated") { workspace.front?.let { !it.evaluating && it.evaluation.bodies.isNotEmpty() } == true }
    onWindow { target.dispatchEvent(FocusEvent(target, FocusEvent.FOCUS_GAINED)) }
    key(target, onWindow, KeyEvent.VK_F12)
    awaitUntil("the bug report open with its picture") { card.draft?.markup != null }
    val markup = checkNotNull(card.draft?.markup)
    val layer = inputCanvas(window) ?: stop("the window has no canvas")
    val scale = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
    var picture: Rect? = null
    awaitUntil("the picture laid out") {
        picture = boundsOf(window) { it.tag == FEEDBACK_PICTURE }
        picture != null
    }
    val pen = boundsOf(window) { node -> node.said.any { it.startsWith(MarkKind.PEN.title.loc) } }
        ?: stop("the markup's bar shows no ${MarkKind.PEN.title.loc} button")
    click(layer, pen, scale)
    awaitUntil("the Pen chosen by its button") { card.style.tool == MarkupTool.PEN }
    val shown = checkNotNull(picture)
    drag(layer, shown, scale, from = 0.3f to 0.4f, to = 0.7f to 0.6f)
    awaitUntil("the stroke one mark") { markup.marks.map { it.kind } == listOf(MarkKind.PEN) }
    key(target, onWindow, KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK)
    awaitUntil("Ctrl+Z taking it away") { markup.marks.isEmpty() }
    key(target, onWindow, KeyEvent.VK_Y, InputEvent.CTRL_DOWN_MASK)
    awaitUntil("Ctrl+Y bringing it back") { markup.marks.size == 1 }
    key(target, onWindow, KeyEvent.VK_R, char = 'r')
    awaitUntil("R choosing the Rectangle") { card.style.tool == MarkupTool.RECTANGLE }
    drag(layer, shown, scale, from = 0.2f to 0.2f, to = 0.45f to 0.35f)
    awaitUntil("a rectangle drawn") { markup.marks.map { it.kind } == listOf(MarkKind.PEN, MarkKind.RECTANGLE) }
    WindowWaits.shown(workspace.modelDrawing as? dittocad.ui.ModelSurface)
    val saved = File(System.getProperty(PICTURES_PROPERTY) ?: System.getProperty("java.io.tmpdir")).also { it.mkdirs() }
        .resolve("report-markup.png")
    windowPicture(window).getOrNull()?.let { ImageIO.write(it.toAwtImage(), "png", saved) }
    repeat(ESCAPES) { if (card.draft != null) key(target, onWindow, KeyEvent.VK_ESCAPE) }
    awaitUntil("Escape closing the report") { card.draft == null }
    println(
        "Window check: $REPORT_MARKUP: the Pen's button and a drag made a stroke; Ctrl+Z and Ctrl+Y took it away and back; " +
            "R and a drag made a rectangle; Escape closed it: $saved",
    )
}

internal val SemanticsNode.tag: String? get() = config.getOrNull(SemanticsProperties.TestTag)

internal val SemanticsNode.said: List<String>
    get() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

private fun <T> androidx.compose.ui.semantics.SemanticsConfiguration.getOrNull(
    key: androidx.compose.ui.semantics.SemanticsPropertyKey<T>,
): T? = if (contains(key)) get(key) else null

/** The window's pixel bounds of the last node [it] finds, on the window's thread; null where none. */
@OptIn(androidx.compose.runtime.tooling.ComposeToolingApi::class)
internal fun boundsOf(window: Window, it: (SemanticsNode) -> Boolean): Rect? {
    var found: Rect? = null
    val read: () -> Unit = {
        fun visit(node: SemanticsNode) {
            if (it(node)) found = node.boundsInWindow
            node.children.forEach(::visit)
        }
        SceneWindow.of(window)?.semanticsOwners?.forEach { visit(it.unmergedRootSemanticsNode) }
    }
    if (EventQueue.isDispatchThread()) read() else EventQueue.invokeAndWait(read)
    return found
}

/** A click at the middle of [bounds], in the window's pixels, posted to the component Compose listens on. */
internal fun click(layer: java.awt.Component, bounds: Rect, scale: Double) {
    val at = point(bounds, scale, 0.5f to 0.5f)
    mouse(layer, MouseEvent.MOUSE_MOVED, at)
    mouse(layer, MouseEvent.MOUSE_PRESSED, at, InputEvent.BUTTON1_DOWN_MASK)
    mouse(layer, MouseEvent.MOUSE_RELEASED, at)
}

/** A press at [from] in [bounds], as shares of its width and height, dragged in steps to [to] and let go. */
internal fun drag(layer: java.awt.Component, bounds: Rect, scale: Double, from: Pair<Float, Float>, to: Pair<Float, Float>) {
    val start = point(bounds, scale, from)
    mouse(layer, MouseEvent.MOUSE_MOVED, start)
    mouse(layer, MouseEvent.MOUSE_PRESSED, start, InputEvent.BUTTON1_DOWN_MASK)
    for (i in 1..DRAG_STEPS) {
        val t = i.toFloat() / DRAG_STEPS
        val at = point(bounds, scale, (from.first + (to.first - from.first) * t) to (from.second + (to.second - from.second) * t))
        mouse(layer, MouseEvent.MOUSE_DRAGGED, at, InputEvent.BUTTON1_DOWN_MASK)
    }
    mouse(layer, MouseEvent.MOUSE_RELEASED, point(bounds, scale, to))
}

private fun point(bounds: Rect, scale: Double, share: Pair<Float, Float>): Pair<Int, Int> =
    ((bounds.left + bounds.width * share.first) / scale).toInt() to ((bounds.top + bounds.height * share.second) / scale).toInt()

private fun mouse(layer: java.awt.Component, id: Int, at: Pair<Int, Int>, modifiers: Int = 0) {
    EventQueue.invokeLater {
        val target = layer
        val button = if (id == MouseEvent.MOUSE_PRESSED || id == MouseEvent.MOUSE_RELEASED) MouseEvent.BUTTON1 else MouseEvent.NOBUTTON
        target.dispatchEvent(MouseEvent(target, id, System.currentTimeMillis(), modifiers, at.first, at.second, 1, false, button))
    }
    WindowWaits.still()
}

/** [code] pressed, typed where it types [char], and let go, with [modifiers], as the system hands a key to [target]. */
internal fun key(target: Component, onWindow: (() -> Unit) -> Unit, code: Int, modifiers: Int = 0, char: Char = KeyEvent.CHAR_UNDEFINED) {
    onWindow {
        val at = System.currentTimeMillis()
        target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_PRESSED, at, modifiers, code, char))
        if (char != KeyEvent.CHAR_UNDEFINED) {
            target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_TYPED, at, modifiers, KeyEvent.VK_UNDEFINED, char))
        }
    }
    onWindow { target.dispatchEvent(KeyEvent(target, KeyEvent.KEY_RELEASED, System.currentTimeMillis(), modifiers, code, char)) }
    WindowWaits.still()
}

private const val DRAG_STEPS = 12
private const val ESCAPES = 3
