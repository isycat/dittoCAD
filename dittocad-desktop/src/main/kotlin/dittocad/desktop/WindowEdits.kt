package dittocad.desktop

import dittocad.kernel.geometry.Line
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Commands
import dittocad.ui.Pickables
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.Workspace
import dittocad.ui.change
import java.awt.Component
import java.awt.Container
import java.awt.event.FocusEvent
import java.awt.event.KeyEvent

internal const val FILLET_ENTER = "fillet-enter"

/** The edits `--window-check --ui-edit <name>` makes in the real window, in place of the window check's own steps. */
internal val WINDOW_EDITS = setOf(FILLET_ENTER)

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
