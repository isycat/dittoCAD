package dittocad.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dittocad.model.document.PartId
import dittocad.ui.APP_ROOT
import dittocad.ui.ASSEMBLY_ROW
import dittocad.ui.PART_ROW
import dittocad.ui.Pick
import dittocad.ui.ROW_RENAME
import dittocad.ui.SELECTION_ACTIONS
import dittocad.ui.Selection
import dittocad.ui.Session
import dittocad.ui.WARNINGS
import java.awt.event.KeyEvent

/**
 * `flows-walk`: everyday flows on an opened file, each through the window as a user makes it (clicks on rows and the
 * model, keys), each written as a `WALK` line, `ok` or `GAP` with what was found, never stopping the check: the record
 * docs/3d-flows-vs-other.md's gap list is kept from. Looked at whole: a row picked, a part's fold arrow, a rename by
 * F2, the row's menu, Hide and Isolate by key after a row's click, the part's inspector, a face clicked on the model and
 * the selection's actions, and whether warnings show.
 */
internal fun UiRun.flowsWalk(session: Session): String {
    step("looking at the document whole") {
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
    }
    // Each row once: what is found under a row's tag holds the row's own parts too, each within the row.
    val rows = step("finding parts' rows") {
        nodesTagged(PART_ROW).filter { it.layoutInfo.isPlaced }.map { it.boundsInRoot }.filter { it.height > 0f }.sortedBy { it.top }
            .fold(emptyList<Rect>()) { kept, next ->
                if (kept.any { it.contains(next.center) || next.contains(it.center) }) {
                    kept
                } else {
                    kept +
                        next
                }
            }
    }
    val row = rows.firstOrNull() ?: fail("$name: no part row in the tree")
    val flows = listOf(
        "tree: a click on a part's row picks it" to { rowPicks(session, row) },
        "tree: a part's fold arrow lists its rows without opening the part" to { foldLists(session, row) },
        "tree: F2 renames the row picked in place, Enter takes it, undo puts it back" to { renames(session, row) },
        "tree: Ctrl and a click on another part's row picks both" to { ctrlPicks(session, rows) },
        "keys: Ctrl+Z undoes a rename and Ctrl+Y does it again" to { undoesByKey(session, row) },
        "keys: Ctrl+Space opens the commands to search, Escape closes them" to { palette() },
        "keys: Escape lets go of what is picked" to { escapeClears(session, row) },
        "keys: F frames the whole model" to { framesAll(session) },
        "tree: the right button on a row opens its menu" to { rowMenu(row) },
        "keys: H, after a click on the row, hides the part, and H again shows it" to { hides(session, row) },
        "keys: I, after a click on the row, isolates the part, Escape stops it" to { isolates(session, row) },
        "inspector: a part picked shows its material" to { inspects(session, row) },
        "model: a click picks what the pointer lit before it: a part whole by its face, an edge or a vertex by itself" to
            { modelPicks(session) },
        // In a document of its own: the file opened need not hold two assemblies, nor two parts to take one away.
        "keys (made for it): Delete on a part picked takes it away, and Ctrl+Z puts it back" to { deletesAndUndoesBuilt() },
        "tree (made for it): an assembly's row carried up a row reorders it, onto another assembly nests it" to
            { treeCarriesBuilt(ASSEMBLY_ROW) },
        "tree (made for it): a part's row carried up a row reorders it, onto an assembly puts it in" to { treeCarriesBuilt(PART_ROW) },
        "extrude: a sketch picked, one region clicked, E extrudes that region, its distance typed at once" to { regionExtrudes() },
        "sweep: a profile sketch picked, Sweep along a path, open as a tool, Escape takes it back, Enter keeps it" to { sweeps() },
        "composite: two blocks at an angle are one solid outside its edit context; Chamfer, Fillet, Pattern, Mirror" to
            { compositeBlends() },
        "composite (old file): blends saved inside a composite on edges of its one solid open after it and apply" to
            { compositeOldFile() },
        "materials: a name typed and Save keeps a volume's material; a click on it puts it back; its menu deletes it" to
            { materialLibrary() },
    )
    val gaps = flows.mapNotNull { (flow, walk) ->
        val why = runCatching(walk).getOrElse { "failed: ${it.message}" }
        println("WALK $flow | ${if (why == null) "ok" else "GAP | $why"}")
        why?.let { "$flow: $it" }
    }
    val warned = step("finding the warnings") { nodesTagged(WARNINGS).isNotEmpty() }
    println("WALK warnings | ${if (warned) "shown" else "none shown"}")
    // A flow that does not go as it should fails the walk: a gap found is never a pass.
    if (gaps.isNotEmpty()) fail("$name: walked ${flows.size} flows, ${gaps.size} gaps${gaps.joinToString("") { "; $it" }}")
    return "walked ${flows.size} flows, no gaps"
}

private fun UiRun.rowPicks(session: Session, row: Rect): String? {
    pickRow(session, row)
    return if (session.view.selection is Selection.Part) null else "picked ${session.view.selection}"
}

/**
 * A click on [row] with nothing picked before it: a click on the row already picked, then a wait, is a slow second
 * click, which opens its name for typing as in any file list, and the keys after it would be typed there.
 */
private fun UiRun.pickRow(session: Session, row: Rect) {
    step("letting go of what is picked") { session.view.select(Selection.Empty) }
    clickAt(row.center, "a part's row")
}

/** The fold arrows of the elements panel's rows. */
private fun UiRun.foldArrows(): List<Rect> = nodes.filter { node ->
    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("Fold ") || it.startsWith("Unfold ") }
}.map { it.boundsInRoot }

private fun UiRun.pickedPart(session: Session): PartId? = session.view.selection.let { it as? Selection.Part }?.id

private fun UiRun.foldLists(session: Session, row: Rect): String? {
    val part = pickedPart(session) ?: return "no part picked by its row"
    val arrow =
        step("finding its fold arrow") {
            foldArrows().firstOrNull { it.center.y in row.top..row.bottom }
        }
            ?: return "no fold arrow on the part's row"
    clickAt(arrow.center, "the part's fold arrow")
    val open = session.view.folds.openedIn["part:${part.value}"] == true
    val gap = when {
        session.view.inPart -> "the arrow opened the part for editing"
        !open -> "the arrow did not open the part's rows"
        session.view.selection != Selection.Part(part) -> "the arrow changed what is picked: ${session.view.selection}"
        else -> null
    }
    clickAt(arrow.center, "the part's fold arrow again")
    return gap
}

private fun UiRun.renames(session: Session, row: Rect): String? {
    pickRow(session, row)
    val part = pickedPart(session) ?: return "nothing picked to rename"
    val was = session.document.part(part).name
    key(KeyEvent.VK_F2, what = "F2")
    if (step("finding the name field") { nodesTagged(ROW_RENAME).isEmpty() }) return "F2 opened no name field"
    WALKED.forEach { key(KeyEvent.getExtendedKeyCodeForChar(it.code), it, "typing $it") }
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    val now = session.document.part(part).name
    step("undoing the rename") { session.undo() }
    return when {
        now != WALKED -> "named \"$now\", not as typed"
        session.document.part(part).name != was -> "undo left it renamed"
        else -> null
    }
}

private fun UiRun.ctrlPicks(session: Session, rows: List<Rect>): String? {
    if (rows.size < 2) return null
    clickAt(rows[0].center, "a part's row")
    val first = session.view.selection
    holdingCtrl { clickAt(rows[1].center, "another part's row with Ctrl") }
    val picked = (session.view.selection as? Selection.Rows)?.rows.orEmpty()
    if (picked.size == 2 && picked.all { it is Selection.Part }) return null
    val then = session.view.selection
    clickAt(rows[1].center, "the other part's row alone")
    return "first $first, then with Ctrl $then; the second row alone picks ${session.view.selection}"
}

private fun UiRun.undoesByKey(session: Session, row: Rect): String? {
    val state = { "${session.view.selection}, renaming ${session.view.renaming}, keys held ${workspace.keysOwned}" }
    val before = state()
    pickRow(session, row)
    val part = pickedPart(session) ?: return "nothing picked: ${state()}; before $before"
    val was = session.document.part(part).name
    key(KeyEvent.VK_F2, what = "F2")
    WALKED.forEach { key(KeyEvent.getExtendedKeyCodeForChar(it.code), it, "typing $it") }
    key(KeyEvent.VK_ENTER, '\n', "Enter")
    val named = session.document.part(part).name
    val owned = workspace.keysOwned
    holdingCtrl { key(KeyEvent.VK_Z, what = "Ctrl+Z") }
    val undone = session.document.part(part).name
    holdingCtrl { key(KeyEvent.VK_Y, what = "Ctrl+Y") }
    val redone = session.document.part(part).name
    step("undoing the rename") { session.undo() }
    return when {
        undone != was -> "Ctrl+Z left it \"$undone\" (was \"$was\", named \"$named\", keys held elsewhere $owned)"
        redone != WALKED -> "Ctrl+Y left it \"$redone\""
        else -> null
    }
}

private fun UiRun.escapeClears(session: Session, row: Rect): String? {
    pickRow(session, row)
    key(KeyEvent.VK_ESCAPE, what = "Escape")
    return if (session.view.selection == Selection.Empty) null else "still picked: ${session.view.selection}"
}

private fun UiRun.framesAll(session: Session): String? {
    val camera = session.view.camera
    step("turning the view off the model") { session.view.camera = camera.turnedTo(camera.facing.let { -it }) }
    val turned = session.view.camera
    key(KeyEvent.VK_F, 'f', "F")
    idle("the view framing")
    return if (session.view.camera != turned) null else "F left the view as it was"
}

internal fun UiRun.deletesAndUndoes(session: Session): String? {
    // Found again: a part clicked on the model brings its row into view, which scrolls the list.
    // A row in view whole, never one half under the list's top as it scrolls.
    val row =
        step("finding a part's row") {
            // The second row in view whole: the first may stand under the list's top fade as it scrolls.
            nodesTagged(PART_ROW).filter { it.layoutInfo.isPlaced }.map { it.boundsInRoot }.filter { it.height >= WHOLE_ROW }
                .sortedBy { it.top }.distinctBy { it.top }.let { it.getOrNull(1) ?: it.firstOrNull() }
        }
            ?: return "no part row in view"
    pickRow(session, row)
    val part = pickedPart(session) ?: return "nothing picked: ${session.view.selection}, in a part ${session.view.inPart}, row at $row"
    key(KeyEvent.VK_DELETE, what = "Delete")
    val gone = part !in session.document.partsById
    holdingCtrl { key(KeyEvent.VK_Z, what = "Ctrl+Z") }
    val back = part in session.document.partsById
    return when {
        !gone -> "Delete left the part"
        !back -> "Ctrl+Z did not bring it back"
        else -> null
    }
}

private fun UiRun.palette(): String? {
    holdingCtrl { key(KeyEvent.VK_SPACE, ' ', "Ctrl+Space") }
    val opened = workspace.paletteOpen
    key(KeyEvent.VK_ESCAPE, what = "Escape")
    return when {
        !opened -> "Ctrl+Space opened nothing"
        workspace.paletteOpen -> "Escape left it open"
        else -> null
    }
}

/** [act] done with Ctrl held, as the user holds it. */
private fun UiRun.holdingCtrl(act: () -> Unit) {
    ctrlHeld = true
    try {
        act()
    } finally {
        ctrlHeld = false
    }
}

private fun UiRun.rowMenu(row: Rect): String? {
    clickAt(row.center, "a part's row with the right button", PointerButton.Secondary)
    // Open, the menu is the newest popup, which this closes as Escape would.
    return if (step("closing the menu") { workspace.popups.closeNewest() }) null else "no menu opened"
}

private fun UiRun.hides(session: Session, row: Rect): String? {
    pickRow(session, row)
    val picked = session.view.selection
    val shown = { step("reading what is hidden") { session.view.hidesAny } }
    key(KeyEvent.VK_H, 'h', "H")
    val hidden = shown()
    key(KeyEvent.VK_H, 'h', "H again")
    return when {
        !hidden -> "H hid nothing ($picked picked, the keyboard with ${step("who has the keys") { workspace.keysOwned }})"
        shown() -> "H again left it hidden"
        else -> null
    }
}

private fun UiRun.isolates(session: Session, row: Rect): String? {
    pickRow(session, row)
    key(KeyEvent.VK_I, 'i', "I")
    val isolated = session.view.isolated
    repeat(2) { key(KeyEvent.VK_ESCAPE, what = "Escape") }
    return when {
        !isolated -> "I isolated nothing"
        session.view.isolated -> "Escape left it isolated"
        else -> null
    }
}

private fun UiRun.inspects(session: Session, row: Rect): String? {
    pickRow(session, row)
    idle("the inspector")
    val texts = step("reading the window") { textsUnder(APP_ROOT) }
    return if (session.view.selection is Selection.Part && MATERIAL !in texts) "the inspector lacks $MATERIAL" else null
}

private fun UiRun.modelPicks(session: Session): String? {
    // Points a grid apart over parts: each click picks what the pointer lit before it, a part whole by its face, an edge
    // or a vertex by itself, never something else.
    val tries = grabPoints(session, CLICKS)
    val differ = tries.mapNotNull { (_, at) ->
        step("letting go of what is picked") { session.view.select(Selection.Empty) }
        var lit: Selection? = null
        clickAt(at, "a part on the model", over = { lit = step("reading what is lit") { litAs(session, session.view.hovering) } })
        session.view.selection.takeIf { it != lit }?.let { "lit ${lit?.javaClass?.simpleName}, picked ${it.javaClass.simpleName}" }
    }
    val kinds = step("reading what is picked") { session.view.selection.javaClass.simpleName }
    val bar = step("finding the actions") { nodesTagged(SELECTION_ACTIONS).isNotEmpty() }
    println("WALK model clicks | ${tries.size - differ.size} of ${tries.size} picked what was lit; the last picked $kinds")
    return when {
        differ.isNotEmpty() -> differ.distinct().joinToString()
        !bar -> "no actions beside what was picked"
        else -> null
    }
}

/** What a click picks where [hovering] is lit, looked at whole: a face's part whole, an edge or a vertex itself. */
private fun litAs(session: Session, hovering: Pick?): Selection = when (hovering) {
    is Pick.OnFace -> Selection.Part(session.view.drawing.partOf(hovering.key.body))
    is Pick.OnEdge -> Selection.Edges(listOf(hovering.key))
    is Pick.OnVertex -> Selection.Vertices(listOf(hovering.key))
    // Nothing lit, a click picks nothing.
    else -> Selection.Empty
}

private const val WHOLE_ROW = 27f
private const val CLICKS = 8
private const val WALKED = "Walked"
private const val MATERIAL = "Material"
