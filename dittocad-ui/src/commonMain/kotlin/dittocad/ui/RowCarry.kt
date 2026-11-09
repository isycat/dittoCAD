package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dittocad.model.document.ElementId
import dittocad.model.document.Part

/** Where a row carried in the elements panel goes: into [element], or to the part's own level where that is null. */
data class Into(val element: ElementId?)

/**
 * A volume's or an element's row carried in the elements panel, to move what it stands for: let go on an element's row it
 * goes into that element, on the part's row to the part's own level. Only a row it can go into takes it.
 */
class RowCarry(private val session: Session) {
    /** What is carried, while a row is. */
    var carried: Selection? by mutableStateOf(null)
        private set

    /** How far the carried row has been pulled from where it stands. */
    var by: Offset by mutableStateOf(Offset.Zero)
        private set

    /** The row that would take what is carried if it were let go now; null where none would. */
    var over: Into? by mutableStateOf(null)
        private set

    // Where each row that can take something stands in the window.
    private val takers = HashMap<Into, Rect>()

    /** Notes where the row standing for [into] is in the window, so it can take what is carried. */
    fun stands(into: Into, bounds: Rect) {
        takers[into] = bounds
    }

    /** Takes hold of [item]'s row. */
    fun take(item: Selection) {
        carried = item
        by = Offset.Zero
        over = null
    }

    /** Pulls the carried row [by] from where it stands, the pointer being at [pointer] in the window. */
    fun pull(by: Offset, pointer: Offset) {
        val item = carried ?: return
        this.by = by
        over = takers.entries.firstOrNull { (into, bounds) ->
            pointer in bounds && session.part.movingInto(item, into.element) != null
        }?.key
    }

    /** Lets go of the carried row: what it stands for goes where it is over, and is selected there. */
    fun letGo() {
        val item = carried ?: return
        over?.let { into -> session.part.movingInto(item, into.element) }?.let { next ->
            session.change(next)
            session.view.select(item)
        }
        carried = null
        by = Offset.Zero
        over = null
    }
}

/** What carries rows in the elements panel; none outside it. */
val LocalRowCarry = staticCompositionLocalOf<RowCarry?> { null }

/**
 * The part with [item], a volume or an element, moved into [into], or to the part's own level where that is null; null
 * where it is there already, it is neither, or an element would go inside itself.
 */
fun Part.movingInto(item: Selection, into: ElementId?): Part? = when (item) {
    is Selection.Feature -> features.firstOrNull { it.id == item.id }?.takeIf { it.element != into }?.let {
        updating(item.id) { feature -> feature.copy(element = into) }
    }
    is Selection.Element -> elements.firstOrNull { it.id == item.id }
        ?.takeIf { it.parent != into && (into == null || into !in within(item.id)) }
        ?.let { copy(elements = elements.map { element -> if (element.id == item.id) element.copy(parent = into) else element }) }
    else -> null
}
