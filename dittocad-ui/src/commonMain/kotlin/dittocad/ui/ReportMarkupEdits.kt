package dittocad.ui

import androidx.compose.ui.geometry.Offset

/*
 * The named edits a report's markup is changed by, each one undo step of [Markup], and what is asked of its marks:
 * built on [Markup.change], apart from its gestures and undo history.
 */

// Each change ends the text being typed first, so the typing is its own step and the change one after it.
fun Markup.add(mark: Mark) {
    finishText()
    change("Add ${mark.kind.title.lowercase()}", state.copy(marks = marks + mark))
}

/** Puts [mark] in place of the mark of its id. */
fun Markup.replace(name: String, mark: Mark) {
    finishText()
    change(name, state.copy(marks = marks.map { if (it.id == mark.id) mark else it }))
}

fun Markup.delete(id: Int) {
    finishText()
    val mark = markOf(id) ?: return
    change("Delete ${mark.kind.title.lowercase()}", state.copy(marks = marks.filter { it.id != id }))
    if (selected == id) selected = null
    if (editing == id) editing = null
}

/** Keeps [area] of the picture, or all of it where null, as one undo step. */
fun Markup.cropTo(area: Crop?) {
    finishText()
    change(if (area == null) Markup.KEEP_ALL else Markup.CROP_STEP, state.copy(crop = area))
}

/** The top mark under [at] within [reach] picture pixels, or null. */
fun Markup.markAt(at: Offset, reach: Float): Mark? = marks.lastOrNull { it.hit(at, reach) }

/** The state with [mark] in place of the one of its id, or added on top where there is none. */
fun Markup.withMark(mark: Mark): MarkupState =
    state.copy(marks = if (mark.id in state.byId) marks.map { if (it.id == mark.id) mark else it } else marks + mark)

/** The mark of id [id], or null where there is none. */
fun Markup.markOf(id: Int): Mark? = state.byId[id]
