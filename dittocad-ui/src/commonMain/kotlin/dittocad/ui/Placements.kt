package dittocad.ui

/**
 * While the move tool is open, what is picked is what it moves, in place of what it moved (docs/ux-standards.md §8):
 * picking nothing applies the move and closes the tool, as Apply does (owner, 2026-11-18); picking only what it cannot
 * move leaves it as it is, the tool still open with its panel. A pick the tool waits for, a place or a line, is no such
 * pick.
 */
internal fun Session.retargetTool() {
    if (view.construct != null) return constructPicked()
    if (view.waiting != null) return waitingPicked()
    val open = view.tool?.takeIf { !it.waiting && view.reaching == null } ?: return
    if (view.selection == Selection.Empty) return applyMove()
    val picked = moversOf().takeIf { it.isNotEmpty() && it != open.movers } ?: return
    open.movers = picked
    open.about = null
    open.pivot = null
}
