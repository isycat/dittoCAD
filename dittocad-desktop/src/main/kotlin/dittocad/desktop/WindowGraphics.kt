package dittocad.desktop

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Commands
import dittocad.ui.Workspace
import dittocad.ui.change
import dittocad.ui.newDocument

internal const val GRAPHICS_LOST = "graphics-lost"

/**
 * `graphics-lost`: the GPU the model is drawn with taken away in the real window, as a graphics driver that stops takes
 * it, with an edit not saved. A new document's box is shown and a larger one around it; the GPU is lost and the model must
 * come back on another by itself; undo must then take the larger box back, and be shown. [share] is how much of the
 * window's middle the model colours.
 */
internal fun graphicsLost(workspace: Workspace, surface: ViewedSurface, share: () -> Double, steps: WindowSteps) = with(steps) {
    val view = surface.view ?: stop("the model is drawn on no surface")
    fun shownAs(what: String): Double {
        WindowWaits.shown(surface, what)
        val shown = share()
        println("Window check: $GRAPHICS_LOST: $what: ${"%.1f%%".format(shown * PERCENT)} of the window's middle coloured")
        if (shown < SCREENSHOT_COVERED) stop("the window does not show the model $what")
        return shown
    }
    onWindow { workspace.newDocument() }
    val session = workspace.front ?: stop("a new document opened no part")
    fun holds(boxes: Int) = !session.evaluating && session.evaluation.bodies.size == boxes
    listOf("20 mm", "40 mm").forEachIndexed { made, side ->
        val box = ExtrudeFeature(ProfileDefinition.Rectangle(side, side), side)
        onWindow { session.change(session.part.adding(BOX, box).first) }
        awaitUntil("the box of $side evaluated") { holds(made + 1) }
    }
    shownAs("before its graphics are lost")
    view.loseGpu()
    view.again()
    awaitUntil("the model drawn on another GPU") { view.losses == 1 && surface.draws }
    val after = shownAs("after its graphics were lost")
    if (!holds(2)) stop("the edit not saved is gone with the graphics: ${session.evaluation.bodies.keys}")
    onWindow { workspace.runCommand(Commands.UNDO) }
    awaitUntil("the larger box undone") { holds(1) }
    if (shownAs("after an undo") >= after) stop("the undo is not shown on the GPU come in the lost one's place")
}
