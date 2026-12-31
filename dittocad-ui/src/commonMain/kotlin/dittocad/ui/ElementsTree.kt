package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.LocalTypedIn
import com.isycat.compose.ditto.ScrollHints
import com.isycat.compose.ditto.Tree
import com.isycat.compose.ditto.TreeRows
import com.isycat.compose.ditto.middleScroll
import dittocad.model.document.DrawingId
import com.isycat.compose.ditto.Drop as TreeDrop

/**
 * The elements panel: the document's parts, and under the one being edited what it, or the element being edited in
 * place, is composed of, not its history. Its elements come first, each opened in place by its pencil or a double press,
 * then its own volumes in the order they apply, each with its state. What each part, element and volume shows is hidden
 * and shown from its row. Pointing at a row lights what it stands for in the viewport, and a press selects it.
 */
@Composable
fun ElementsContent(session: Session, openDrawing: (DrawingId) -> Unit = {}) {
    SideEffect { PanelWork.seen("ElementsContent") }
    val folds = session.view.folds
    // Listed by value: a document made anew, as each step of a drag makes it, composes this list again only when what it
    // lists changed, and each row in view reads what it says for itself.
    // Searched, the rows found by name, each with the rows it stands in, every one open; the folds themselves stay as they are.
    val listed = remember(session) {
        derivedStateOf(structuralEqualityPolicy()) {
            val query = folds.search
            if (query.isBlank()) session.listRows(folds.opened, folds.folded, folds.openedIn) else session.rowsFound(query)
        }
    }
    // The arrow keys and a Shift-click go by the rows listed, in view or scrolled out of it.
    val rows = listed.value
    SideEffect { session.view.shownRows.list(rows.mapNotNull { it.stands }) }
    DisposableEffect(session) { onDispose { session.view.shownRows.list(emptyList()) } }
    OpensToWanted(session)
    Column {
        ElementsSearch(folds)
        ElementsTree(session, listed, openDrawing)
    }
}

/**
 * Opens every element round what is to be renamed, or was picked or made last, so that its row is listed (regression
 * case 450), and round each other row picked with it, as the pieces Separate by element makes in elements of their own.
 */
@Composable
private fun OpensToWanted(session: Session) {
    val wanted = remember(session) {
        derivedStateOf { (session.view.renaming ?: session.view.selection.rows.lastOrNull())?.takeIf { it.hasRow } }
    }.value
    LaunchedEffect(wanted) {
        val part = session.part
        (listOfNotNull(wanted) + session.view.selection.rows).distinct().forEach { row ->
            val around = when (row) {
                is Selection.Element -> part.elementsById[row.id]?.let { part.ancestors(row.id) }
                is Selection.Feature -> part.featureOrNull(row.id)?.element?.let { listOf(it) + part.ancestors(it) }
                else -> null
            }
            around?.forEach { session.view.folds.opened[it] = true }
        }
    }
}

/** Whether a row of the elements panel may stand for this: a part, an element, a volume, or pieces of a split. */
private val Selection.hasRow: Boolean
    get() = this is Selection.Part || this is Selection.Assembly || this is Selection.Element || this is Selection.Feature ||
        this is Selection.Body ||
        this is Selection.Bodies

/** The rows [listed], in the shared tree: only those in view are made, laid out and drawn, however many the part has. */
@Composable
private fun ElementsTree(session: Session, listed: State<List<ListRow>>, openDrawing: (DrawingId) -> Unit) {
    val folds = session.view.folds
    val colors = Ditto.colors
    val files = LocalPartFiles.current
    val openFile = LocalOpenFile.current
    val looks = remember(session, listed, colors, files, openFile) { RowLooks(session, listed, colors, files, openFile) }
    val acts = remember(session, listed) { RowActs(session, listed) }
    val drops = remember(session, acts) { RowDrops(session, acts) }
    acts.openDrawing = openDrawing
    acts.menu = LocalRowMenu.current
    val rows = listed.value
    val tree = remember(rows, looks) {
        // Room for an arrow stays in every row, as before: an elements list holds folds as soon as it holds a part.
        TreeRows(
            rows.map { it.key },
            { looks.at(it)?.depth ?: 0 },
            { key -> looks.at(key)?.let(session::nameOf).orEmpty() },
            unfolds = true,
            item = looks::item,
        )
    }
    val chosen = remember(session, listed) { derivedStateOf(structuralEqualityPolicy()) { session.chosenOf(listed.value) } }.value
    val naming = remember(session, listed) {
        derivedStateOf { session.view.renaming?.let { named -> listed.value.firstOrNull { it.stands == named }?.key } }
    }.value
    EndsNaming(session)
    val typed = Modifier.typingField { it.hasFocus }.leavesForHistory().testTag(ROW_RENAME)
    CompositionLocalProvider(LocalTypedIn provides typed) {
        ScrollHints(folds.list, Modifier.middleScroll(folds.list)) {
            Tree(
                tree,
                chosen,
                acts::choose,
                folds.list,
                Modifier.fillMaxWidth().padding(horizontal = 6.dp).testTag(ELEMENTS_LIST).leavesKeysHome().hearsPresses(acts),
                onOpen = { key, open -> acts.at(key)?.takeIf { it.fold == !open }?.let(session::toggleFold) },
                onEnter = acts::enter,
                onRename = acts::rename,
                onHide = acts::hide,
                onMove = drops::move,
                refuses = drops::refuses,
                onLight = acts::light,
                onNaming = { key -> session.view.renaming = key?.let(acts::at)?.stands?.takeIf { it.hasName } },
                naming = naming,
                // The window's keys pick its tools by letters.
                letters = false,
            )
        }
    }
}

/** Something else picked, on the model or in the list, ends the name being typed, as a press away does: what was typed is taken. */
@Composable
private fun EndsNaming(session: Session) {
    val home = LocalHome.current
    val renaming = session.view.renaming ?: return
    val picked = remember(session) { derivedStateOf(structuralEqualityPolicy()) { session.view.selection } }.value
    val pickedAtStart = remember(renaming) { picked }
    LaunchedEffect(picked) { if (picked != pickedAtStart) home?.requestFocus() }
}

/** Whether the row of this has a name that is typed in it. */
private val Selection.hasName: Boolean
    get() = this is Selection.Part || this is Selection.Assembly || this is Selection.Element || this is Selection.Feature

/** The keys of [rows] that stand for what is picked, or what is picked in the sketch open; what was picked last comes last. */
private fun Session.chosenOf(rows: List<ListRow>): Set<String> {
    val picked = view.selection
    val lines = view.sketch.picked
    // Looked up in a set: every part of an assembly of hundreds may be picked.
    val several = (picked as? Selection.Rows)?.rows?.toHashSet()
    val sketches = several?.mapNotNullTo(HashSet()) { (it as? Selection.Regions)?.sketch }
    val last = picked.rows.lastOrNull()
    val keys = LinkedHashSet<String>()
    var end: String? = null
    rows.forEach { row ->
        val stands = row.stands
        val chosen = when {
            row is ListRow.OfLine -> row.item in lines
            stands == null -> false
            several != null -> stands in several || (stands is Selection.Feature && sketches?.contains(stands.id) == true)
            else -> picked.showsRow(stands)
        }
        if (chosen) if (stands == last) end = row.key else keys += row.key
    }
    end?.let(keys::add)
    return keys
}

/** Gives the keyboard back to the window, whose keys go by the rows, whenever the tree takes it for itself; a name typed in it keeps it. */
@Composable
private fun Modifier.leavesKeysHome(): Modifier {
    val home = LocalHome.current ?: return this
    var taken by remember { mutableStateOf(false) }
    LaunchedEffect(taken) { if (taken) home.requestFocus() }
    return onFocusChanged { taken = it.isFocused }
}

/** Tells [acts] of each press before the tree hears it: which row, which button, and the keys held. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.hearsPresses(acts: RowActs): Modifier = onGloballyPositioned { acts.origin = it.positionInWindow() }
    .pointerPresses(acts, PointerEventPass.Initial) { step ->
        if (step.kind != StepKind.PRESS) return@pointerPresses
        val row = acts.rowAt(step.position.y)
        if (step.buttons.isSecondaryPressed) {
            // The menu is the window's own, whose rows have letters.
            if (row != null) step.consume()
            acts.asks(row, step.position)
        } else {
            val keys = step.keyboardModifiers
            acts.pressed(row, toggling = keys.isCtrlPressed || keys.isMetaPressed, ranging = keys.isShiftPressed)
        }
    }

/** What is done with the rows [listed] of the elements panel, whatever each stands for. */
internal class RowActs(private val session: Session, private val listed: State<List<ListRow>>) {
    var openDrawing: (DrawingId) -> Unit = {}
    var menu: (Offset) -> Unit = {}

    /** Where the list is in the window. */
    var origin = Offset.Zero

    /** The rows as they are listed. */
    val rows: List<ListRow> get() = listed.value

    /** A press on row [key], or beside them all where that is null, with the keys held. */
    private class Press(val key: String?, val toggling: Boolean, val ranging: Boolean) {
        val adds: Boolean get() = toggling || ranging

        /** Whether it did all it does already: opened its row, or gave the cut tool what it cuts with. */
        var done = false
    }

    private var press: Press? = null
    private var before: Press? = null

    private val places by derivedStateOf {
        HashMap<String, Int>().also { map -> listed.value.forEachIndexed { at, row -> map[row.key] = at } }
    }

    /** The row [key] is of, as it shows itself: what an instance lists, as its source's. */
    fun at(key: String): ListRow? = places[key]?.let(listed.value::getOrNull)?.let { (it as? ListRow.Proxied)?.shown ?: it }

    fun standing(keys: List<String>): List<Selection> = keys.mapNotNull { at(it)?.stands }.distinct()

    fun rowAt(y: Float): String? =
        session.view.folds.list.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }?.key as? String

    fun pressed(key: String?, toggling: Boolean, ranging: Boolean) {
        before = press
        press = Press(key, toggling, ranging)
    }

    /** The right button on row [key]: picks it, unless it is picked already, and opens the menu [at] the pointer. */
    fun asks(key: String?, at: Offset) {
        val stands = key?.let(::at)?.stands ?: return
        if (stands !in session.view.selection.rows) session.view.select(stands)
        menu(origin + at)
    }

    /** What the tree chose, by the press that chose it: [keys] alone say neither what was held nor what a tool waits for. */
    fun choose(keys: Set<String>) {
        val by = press?.takeIf { it.key == null || it.toggling || it.key in keys }
        when {
            by == null -> session.view.select(rowsOf(standing(keys.toList())))
            by.done -> Unit
            by.key == null -> clear()
            else -> at(by.key)?.let { choose(it, by) }
        }
    }

    private fun clear() {
        if (session.view.sketch.feature != null) session.view.sketch.pick(null, adding = false)
        if (session.view.selection != Selection.Empty) session.view.select(Selection.Empty)
    }

    private fun choose(row: ListRow, by: Press) {
        when (row) {
            is ListRow.OfDrawing -> openDrawing(row.drawing.id)
            is ListRow.OfLine -> session.view.sketch.pick(row.item, adding = by.adds)
            // A row of a part not being edited opens the part, and is picked there.
            is ListRow.InPart -> {
                session.view.enterPart(row.part)
                row.row.stands?.let(session.view::select)
            }
            else -> row.stands?.let { pick(it, by) }
        }
    }

    private fun pick(stands: Selection, by: Press) {
        val pickable = pickedTogether(stands, stands)
        if (!(by.ranging && pickable)) session.view.shownRows.anchor = stands
        when {
            // The cut tool open takes a plane's or a sketch's row as what it cuts with.
            session.cutWithRow(stands) -> by.done = true
            by.ranging && pickable -> session.pickRowsTo(stands, keeping = by.toggling)
            by.toggling && pickable -> session.view.select(
                toggledRow(session.view.selection, stands, { it in session.evaluation.datums }, session::isProfileRow),
            )
            // Pressed again, what is picked alone stays so: the tree begins its name.
            session.view.selection == stands -> Unit
            else -> session.view.select(session.besideWaiting(stands))
        }
    }

    /** Opens what row [key] stands for, by a double press. */
    fun enter(key: String) {
        val by = press
        // Neither press may add, and the first may not have given a tool what it cuts with.
        if (by?.adds == true || before?.adds == true || before?.done == true) return
        val opens: (() -> Unit)? = when (val row = at(key)) {
            is ListRow.OfPart -> ({ session.view.enterPart(row.id) })
            is ListRow.OfAssembly -> ({ session.view.enterAssembly(row.id) })
            is ListRow.OfElement -> ({ session.view.enter(row.element.id) })
            is ListRow.OfVolume -> opening(session, Selection.Feature(row.id))
            else -> null
        }
        opens?.let {
            by?.done = true
            it()
        }
    }

    fun rename(key: String, name: String) {
        val row = at(key) ?: return
        if (name == session.nameOf(row)) return
        when (val stands = row.stands) {
            is Selection.Part -> session.renamePart(stands.id, name)
            is Selection.Assembly -> session.renameAssembly(stands.id, name)
            is Selection.Element -> session.renameElement(stands.id, name)
            is Selection.Feature -> session.update(stands.id) { it.copy(name = name) }
            else -> Unit
        }
    }

    /** Hides all that the rows [keys] show, or shows it. */
    fun hide(keys: Set<String>, hidden: Boolean) {
        val view = session.view
        standing(keys.toList()).map(view::shownBy).filterNot(Showing::isEmpty).forEach { view.setHidden(it, hidden) }
    }

    fun light(key: String?) {
        val row = key?.let(::at)
        session.view.pointing = row?.stands
        session.view.sketch.hovered = (row as? ListRow.OfLine)?.item
    }
}

/** Where the rows [acts] knows go, let go at a place of the tree, and why they can't. */
internal class RowDrops(private val session: Session, private val acts: RowActs) {
    private val moves = RowMoves(session) { session.view.folds.opened[it] = true }

    fun move(keys: List<String>, to: TreeDrop<String>) {
        dropOf(to)?.let { moves.move(acts.standing(keys), it) }
    }

    fun refuses(keys: List<String>, to: TreeDrop<String>): String? {
        val items = acts.standing(keys)
        val drop = dropOf(to)
        return if (items.isEmpty() || drop == null) RowMoves.NOWHERE else moves.refuses(items, drop)
    }

    /** Where in the model a place [to] of the tree is; null where it is none. */
    private fun dropOf(to: TreeDrop<String>): Drop? {
        val row = acts.at(to.at) ?: return null
        return if (to.where == TreeDrop.Where.Into) intoOf(row)?.let(Drop::Inside) else besideOf(to.at, to.where == TreeDrop.Where.After)
    }

    /** What row [row] takes things into: null where nothing goes in it. */
    private fun intoOf(row: ListRow): Into? = when (row) {
        is ListRow.OfPart -> if (row.editing) Into(null) else Into(null, part = row.id)
        is ListRow.OfAssembly -> Into(null, members = AssemblyLevel(row.id))
        is ListRow.OfElement -> Into(row.element.id)
        // A sketch takes another, to stand inside it.
        is ListRow.OfVolume -> session.part.featureOrNull(row.id)
            ?.takeIf { sketchOf(session, it.id) != null }
            ?.let { Into(it.element, it.id) }
        else -> null
    }

    /**
     * Beside row [key], or, where nothing goes beside that, as a cut's piece or a line of a sketch, beside the row holding
     * it, where the place is before the first or after the last of what that holds.
     */
    private fun besideOf(key: String, after: Boolean): Drop? {
        val rows = acts.rows
        val index = rows.indexOfFirst { it.key == key }
        val row = rows.getOrNull(index) ?: return null
        row.stands?.takeIf { it.standsBeside }?.let { return Drop.Beside(it, after) }
        val holder = (index - 1 downTo 0).firstOrNull { rows[it].depth < row.depth }
        val atEnd = if (after) (rows.getOrNull(index + 1)?.depth ?: 0) < row.depth else holder == index - 1
        return holder?.takeIf { atEnd }?.let { besideOf(rows[it].key, after = true) }
    }
}

/** Whether another row may go right before or after what this is. */
private val Selection.standsBeside: Boolean
    get() = this is Selection.Part || this is Selection.Assembly || this is Selection.Element || this is Selection.Feature
