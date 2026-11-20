package dittocad.desktop

import dittocad.model.document.ElementId
import dittocad.ui.ELEMENTS_LIST
import dittocad.ui.Selection
import dittocad.ui.Session
import java.awt.event.KeyEvent

internal const val EDIT_IN_PLACE_CHECK = "edit-in-place"

/**
 * `edit-in-place` (milestone M2, editing elements in place): a new document's box made in an element, Boss. Boss
 * combines its children, so from the part it is one solid: a double click on the box selects Boss, and the next opens
 * Boss, nothing in it. Boss open, a double click selects the box and the next opens its feature (report 647; owner,
 * 2026-11-20: the first double click only selects), its depth open to type over with the keyboard; Escape cancels the edit back to Boss, and Escape again goes back to the part. A double click on Boss's
 * row opens Boss in place; Boss picked, Enter opens it too; each time Escape goes back.
 */
internal fun UiRun.editInPlace(): String {
    val (session, _) = boxDocument(ELEMENT)
    val (boss, box) = step("the element and the box") {
        session.part.features.first { it.name == BOX }.let { it.element to it.id }
    }
    if (boss == null) fail("$name: the box is in no element")
    val (_, onBox) = grabPoint(session, session.part.id)
    clickAt(onBox, "the box, twice", clicks = 2)
    if (!settles("Boss selected, nothing opened") { session.view.selection == Selection.Element(boss) && session.view.editing == null }) {
        fail("$name: a first double click on the box left ${session.view.selection} selected in ${session.view.editing}, not Boss")
    }
    clickAt(onBox, "the box, twice again", clicks = 2)
    opened(session, boss, "a second double click on the box on the model")
    if (!settles("Boss open as one solid") { session.view.operation == null }) {
        fail("$name: a double click on Boss's solid opened ${session.view.operation}, not Boss alone")
    }
    clickAt(onBox, "the box, twice, Boss open", clicks = 2)
    clickAt(onBox, "the box, twice again, selected", clicks = 2)
    if (!settles("the box's feature open") { session.view.operation == box }) {
        fail("$name: a double click on the box opened ${session.view.operation ?: "no feature"}, not the box's own")
    }
    if (!settles("its depth open to type") { session.view.editingSize != null && workspace.keysOwned }) {
        fail("$name: the box opened, its depth is not open to type over (${session.view.editingSize})")
    }
    key(KeyEvent.VK_ESCAPE, what = "Escape, the edit cancelled")
    val inBoss = { session.view.editingSize == null && session.view.operation == null && session.view.editing == boss }
    if (!settles("back in Boss", done = inBoss)) {
        fail("$name: Escape on the depth left ${session.view.editingSize} open, ${session.view.operation} in ${session.view.editing}")
    }
    backOut(session)
    val row = step("finding Boss's row") { boundsOfText(ELEMENTS_LIST, ELEMENT) }
        ?: fail("$name: the tree shows no row $ELEMENT: ${step("reading the tree") { textsUnder(ELEMENTS_LIST) }}")
    clickAt(row.center, "Boss's row, twice", clicks = 2)
    opened(session, boss, "a double click on Boss's row")
    backOut(session)
    step("picking Boss") { session.view.select(Selection.Element(boss)) }
    key(KeyEvent.VK_ENTER, '\n', "Enter, Boss picked")
    opened(session, boss, "Enter on Boss picked")
    backOut(session)
    return "a double click on the box opened Boss, a second its feature in Boss, its depth to type, " +
        "Escape stepping out a level at a time; " +
        "Boss opened in place by a double click on its row and by Enter; Escape went back each time"
}

/** [element] open in place after [how]. */
private fun UiRun.opened(session: Session, element: ElementId, how: String) {
    if (!settles("$ELEMENT open") { session.view.editing == element }) {
        fail("$name: $how left ${session.view.editing ?: "the part"} open, not $ELEMENT (picked ${session.view.selection})")
    }
}

/** With what opened alone picked, Escape goes back to the part. */
private fun UiRun.backOut(session: Session) {
    key(KeyEvent.VK_ESCAPE, what = "Escape")
    if (!settles("back to the part") { session.view.editing == null }) {
        fail("$name: Escape left ${session.view.editing} open, picked ${session.view.selection}")
    }
    if (!step("in the part") { session.view.inPart }) fail("$name: Escape left the part, not only $ELEMENT")
}

private const val ELEMENT = "Boss"
