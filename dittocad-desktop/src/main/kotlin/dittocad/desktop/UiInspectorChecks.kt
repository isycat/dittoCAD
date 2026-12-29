// It checks solids where they stand ([InPart]).
@file:OptIn(InPart::class)

package dittocad.desktop

import androidx.compose.ui.geometry.Rect
import dittocad.ui.SELECT_FIELD
import dittocad.viewport.InPart

/** The inspector's list [field] opened and its row [row] chosen. */
internal fun UiRun.chooseInInspector(field: String, row: String) {
    settles("the inspector's $field") { nodesTagged("$SELECT_FIELD:$field").isNotEmpty() }
    val list = shownInInspector("$SELECT_FIELD:$field") ?: fail("$name: the inspector shows no $field")
    clickAt(list.center, field)
    fun found() = nodes.lastOrNull { row in textsOf(it) }?.boundsInRoot
    if (!settles("$field's list") { found() != null }) fail("$name: $field lists no $row, among ${textsShown()}")
    clickAt(step("finding $row") { checkNotNull(found()) }.center, row)
}

/** Where [found] says [what] is once it has stood still: a panel that comes is laid out more than once before it shows. */
internal fun UiRun.standing(what: String, found: () -> Rect?): Rect? {
    var last: Rect? = null
    var still = 0
    settles("$what standing still") {
        val now = found()
        still = if (now != null && now == last) still + 1 else 0
        last = now
        still == STILL
    }
    return last
}

// How many looks in a row find a thing where it was, for it to be standing still.
private const val STILL = 4

/** The inspector's option or button showing [text] clicked, the inspector scrolled down until it shows it. */
internal fun UiRun.clickInInspector(text: String) {
    if (!settles("the inspector's $text") { inspectorText(text) != null }) {
        fail("$name: the inspector shows no $text")
    }
    val panels = step("the inspector") { inspectorPanels() }.ifEmpty { fail("$name: no inspector") }
    // Each of them scrolls by itself.
    repeat(SCROLLS * panels.size) { turn ->
        val box = standing(text) { inspectorText(text) }
        if (box != null && box.height >= MIN_SHOWN) {
            clickAt(box.center, text)
            return
        }
        clickAt(panels[turn % panels.size].center, "the inspector, scrolled down", wheel = WHEEL_NOTCHES)
    }
    fail("$name: the inspector's $text cannot be scrolled into view")
}
