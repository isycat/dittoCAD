package dittocad.ui

import dittocad.model.document.BodyId

/** Whether the body [body] is painted see-through: a tool volume shown, or something hidden drawn as a ghost. */
fun PartView.seeThrough(body: String): Boolean = drawing.seeThrough(body) || BodyId(body) in ghosts

/**
 * What is hidden and yet drawn: what the selection, or the row the pointer is on, holds of what is hidden, whatever it is
 * (owner, 2026-11-18). One rule for every
 * kind of thing: its volumes are drawn see-through and its construction geometry as when shown, for as long as it stays
 * selected or pointed at; hiding is left as it was.
 */
fun PartView.revealed(): Showing {
    if (hidden.isEmpty() && hiddenDatums.isEmpty()) return Showing()
    val looked = listOfNotNull(selection, pointing).map(::shownBy)
    return Showing(
        looked.flatMapTo(HashSet()) { it.bodies }.filterTo(HashSet()) { it in hidden },
        looked.flatMapTo(HashSet()) { it.datums }.filterTo(HashSet()) { it in hiddenDatums },
    )
}
