package dittocad.desktop

import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.ProfileDefinition
import dittocad.ui.Commands
import dittocad.ui.Tab
import dittocad.ui.Workspace
import dittocad.ui.change
import dittocad.ui.newDocument
import kotlin.math.abs

internal const val GRAPHICS_LOST = "graphics-lost"
internal const val TWO_DOCUMENTS = "two-documents"

/** The window's composition fails with an edit unsaved: the document is written and opens again ([recovered]). */
internal const val INTERFACE_FAILS = "interface-fails"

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

/**
 * `two-documents`: two new documents, a box in each and a far larger one round it in the second, gone between [SWITCHES]
 * times, every other time by way of the start page: the window's middle shows the model of the document in front each time, as [share] of it that
 * the model colours tells, never an empty view nor the other's.
 */
internal fun twoDocuments(workspace: Workspace, surface: ViewedSurface, share: () -> Double, steps: WindowSteps) = with(steps) {
    val first = listOf(listOf("20 mm"), listOf("20 mm", "60 mm")).map { sides ->
        onWindow { workspace.newDocument() }
        val session = workspace.front ?: stop("a new document opened no part")
        sides.forEachIndexed { made, side ->
            val box = ExtrudeFeature(ProfileDefinition.Rectangle(side, side), side)
            onWindow { session.change(session.part.adding(BOX, box).first) }
            awaitUntil("the box of $side evaluated") { !session.evaluating && session.evaluation.bodies.size == made + 1 }
            WindowWaits.shown(surface, "the box of $side")
        }
        session to share()
    }
    val (smaller, larger) = first.map { (_, shown) -> shown }
    println("Window check: $TWO_DOCUMENTS: ${words(smaller)} and ${words(larger)} of the window's middle coloured")
    if (smaller < SHARE_LEAST || larger < smaller * LARGER) stop("the two boxes are not both shown: ${words(smaller)}, ${words(larger)}")
    repeat(SWITCHES) { turn ->
        if (turn % 2 == 1) {
            onWindow { workspace.show(Tab.Start) }
            WindowWaits.shown(surface, "the start page")
        }
        first.forEach { (session, asFirst) ->
            onWindow { workspace.show(Tab.Part(session)) }
            WindowWaits.shown(surface, "document of ${words(asFirst)}, turn ${turn + 1}")
            val shown = share()
            if (abs(shown - asFirst) > asFirst * OFF_MOST) {
                stop("gone to for the ${turn + 1}. time, a document shows ${words(shown)} coloured, ${words(asFirst)} at first")
            }
        }
    }
    println("Window check: $TWO_DOCUMENTS: gone between $SWITCHES times, each showed its own model every time")
}

private fun words(share: Double) = "%.1f%%".format(share * PERCENT)

private const val SWITCHES = 10

// The smaller box shows at all, the larger is told from it, and each stays as it was first shown, as shares of that.
private const val SHARE_LEAST = 0.002
private const val LARGER = 2.0
private const val OFF_MOST = 0.1
