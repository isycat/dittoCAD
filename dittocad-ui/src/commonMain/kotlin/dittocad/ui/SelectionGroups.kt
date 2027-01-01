package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Filter1
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import dittocad.model.document.SavedGroup
import dittocad.model.document.SavedPick
import dittocad.model.document.withSavedGroups

/**
 * A selection kept under a number to pick again (docs/ux-standards.md §7), the name the user gave it, if any, and the
 * edit context it was set in, whose drawing its picks are found in.
 */
data class SelectionGroup(val picked: Selection, val name: String? = null, val setIn: EditContext = EditContext.PART)

/**
 * An edit context: the part, in the element [element] (null for the part itself) with the feature [operation] open in
 * its own context, if any; or, where [inPart] is false, the document looked at whole. Each draws its own faces, so a
 * pick is found again only in the context it was made in.
 */
data class EditContext(val inPart: Boolean, val element: ElementId?, val operation: FeatureId?) {
    companion object {
        /** The part itself, nothing entered in it. */
        val PART = EditContext(inPart = true, element = null, operation = null)
    }
}

/**
 * The selection groups of each part, by number, as an RTS game keeps groups of units, and the group selected now, whose
 * name the heads-up place shows while the selection is still the group's.
 */
class SelectionGroups {
    var held: Map<PartId, Map<Int, SelectionGroup>> by mutableStateOf(emptyMap())
        private set

    // The group last selected or set, shown for as long as the selection is still what it holds.
    internal var chosen: Int? by mutableStateOf(null)

    // The groups the document was saved with, by part, until each part's model is made and they are found in it.
    private var pending: Map<PartId, List<SavedGroup>> = emptyMap()

    /** Whether a group was set, emptied or named since the document was opened or saved. */
    var changed: Boolean by mutableStateOf(false)
        internal set

    /** Takes the groups [saved] with the document, to find in each part once its model is made. */
    internal fun load(saved: List<SavedGroup>) {
        pending = saved.groupBy { it.part }
    }

    /** Whether [part] has saved groups still to find in its model. */
    internal fun waiting(part: PartId): Boolean = part in pending

    /**
     * Finds [part]'s saved groups through [found], their picks in its model now as [context] draws it; a group none of
     * which is there goes.
     */
    internal fun find(part: PartId, context: EditContext, found: (List<SavedPick>) -> Selection) {
        val waiting = pending[part] ?: return
        pending = pending - part
        waiting.forEach { group ->
            found(group.picks).takeIf { it != Selection.Empty }?.let {
                held =
                    held + (part to (of(part) + (group.number to SelectionGroup(it, group.name, context))))
            }
        }
    }

    /** Every group as the document keeps it: those found, and those of parts whose model was never made. */
    fun saved(): List<SavedGroup> = held.flatMap { (part, groups) ->
        groups.map { (number, group) -> SavedGroup(part, number, group.name, group.picked.savedPicks()) }
    } + pending.values.flatten()

    /** [part]'s groups by number. */
    fun of(part: PartId): Map<Int, SelectionGroup> = held[part].orEmpty()

    internal fun put(part: PartId, number: Int, group: SelectionGroup?, byUser: Boolean = true) {
        if (byUser && group != of(part)[number]) changed = true
        val groups = of(part).let { if (group == null) it - number else it + (number to group) }
        held = if (groups.isEmpty()) held - part else held + (part to groups)
    }

    /**
     * Lets each of [part]'s groups set in [context], the one open, follow an edit as the selection does, through [again];
     * a group left with nothing goes. A group set in another context is found in what that context draws, which is not
     * drawn now: it is kept as it is, and follows the next time its context is open.
     */
    internal fun follow(part: PartId, context: EditContext, again: (Selection) -> Selection) {
        of(part).forEach { (number, group) ->
            if (group.setIn != context) return@forEach
            val picked = again(group.picked)
            if (picked !=
                group.picked
            ) {
                put(part, number, if (picked == Selection.Empty) null else group.copy(picked = picked), byUser = false)
            }
        }
    }

    /** Moves each of [part]'s groups whose context an edit took away ([there] false) to the part itself, to be found in it. */
    internal fun rehome(part: PartId, there: (EditContext) -> Boolean) {
        of(part).forEach { (number, group) ->
            if (!there(group.setIn)) put(part, number, group.copy(setIn = EditContext.PART), byUser = false)
        }
    }

    companion object {
        /** The numbers groups are kept under. */
        val NUMBERS = 1..9

        fun selectCommand(number: Int) = "group.select.$number"

        fun setCommand(number: Int) = "group.set.$number"

        fun addCommand(number: Int) = "group.add.$number"

        /** What a group is called until it is named. */
        fun defaultName(number: Int) = "Group $number"

        /** Select, add and set for each number, bound to its digit, Shift and the digit, and Ctrl and the digit. */
        val KEYS: Map<String, String> = NUMBERS.flatMap { number ->
            listOf(selectCommand(number) to "$number", addCommand(number) to "Shift+$number", setCommand(number) to "Ctrl+$number")
        }.toMap()

        val COMMANDS: List<Command> = NUMBERS.flatMap { number ->
            val outsideSketch = { workspace: Workspace -> workspace.front?.view?.sketch?.feature == null && workspace.front != null }
            val has = { workspace: Workspace -> outsideSketch(workspace) && workspace.front?.groupOf(number) != null }
            listOf(
                Command(selectCommand(number), Language.spoken.selectGroup(number), SELECTION, Icons.Outlined.Filter1, available = has) {
                    checkNotNull(it.front).selectGroup(number)
                },
                Command(addCommand(number), Language.spoken.addGroup(number), SELECTION, Icons.Outlined.Filter1, available = has) {
                    checkNotNull(it.front).selectGroup(number, adding = true)
                },
                Command(setCommand(number), Language.spoken.setGroup(number), SELECTION, Icons.Outlined.Edit, available = outsideSketch) {
                    checkNotNull(it.front).setGroup(number)
                },
            )
        }
    }
}

/** Group [number] of the part being edited, where it holds anything. */
fun Session.groupOf(number: Int): SelectionGroup? = view.groups.of(active)[number]

/**
 * Selects group [number], replacing the selection, or with [adding] adding it where the two can be picked together;
 * selecting the group selected already frames the view on it, first entering the lowest edit context that holds all it
 * holds where another is open ([enterContextOf]). A group set in an edit context other than the one
 * open is selected by entering that context first, its picks found in what it draws ([enterSetContextOf]), and alone:
 * picks of two contexts are never picked together.
 */
fun Session.selectGroup(number: Int, adding: Boolean = false) {
    val group = groupOf(number) ?: return
    val groups = view.groups
    when {
        !adding && groups.chosen == number && view.selection == group.picked -> {
            enterContextOf(group.picked)
            view.frameSelection()
        }
        adding && (group.setIn == view.context || view.operation != null) -> view.select(joined(view.selection, group.picked))
        else -> {
            enterSetContextOf(number)
            view.select(groupOf(number)?.picked ?: return)
            groups.chosen = number
        }
    }
}

/** Sets group [number] to what is selected, keeping its name; with nothing selected, empties it and its name goes. */
fun Session.setGroup(number: Int) {
    val picked = view.selection
    val groups = view.groups
    if (picked == Selection.Empty) {
        groups.put(active, number, null)
        if (groups.chosen == number) groups.chosen = null
        return
    }
    groups.put(active, number, SelectionGroup(picked, groupOf(number)?.name, view.context))
    groups.chosen = number
}

/** Names group [number] [name]; a blank name gives it back its number's. */
fun Session.renameGroup(number: Int, name: String) {
    val group = groupOf(number) ?: return
    view.groups.put(active, number, group.copy(name = name.trim().ifEmpty { null }))
}

/** The group selected now, by its number, while the selection is still what the group holds; null otherwise. */
val Session.groupShown: Int?
    get() = view.groups.chosen?.takeIf { number -> groupOf(number)?.picked?.let { it == view.selection } == true }

/** The name group [number] shows: the user's, or its number's until named. */
fun Session.groupName(number: Int): String = groupOf(number)?.name ?: SelectionGroups.defaultName(number)

// Faces, edges and vertices picked together where both are those; rows of the elements panel together where both are
// rows; the group alone where the two cannot be picked together.
private fun joined(now: Selection, group: Selection): Selection {
    val a = now.picks
    val b = group.picks
    val bothPicks = now != Selection.Empty && a.each().isNotEmpty() && b.each().isNotEmpty()
    return when {
        now == Selection.Empty -> group
        bothPicks -> picked((a.faces + b.faces).distinct(), (a.edges + b.edges).distinct(), (a.vertices + b.vertices).distinct())
        rowsOf(now) != null && rowsOf(group) != null -> (checkNotNull(rowsOf(now)) + checkNotNull(rowsOf(group))).distinct().let {
            if (it.size == 1) it.single() else Selection.Rows(it)
        }
        else -> group
    }
}

private fun rowsOf(selection: Selection): List<Selection>? = when (selection) {
    is Selection.Rows -> selection.rows
    is Selection.Body, is Selection.Element -> listOf(selection)
    else -> null
}

private val SELECTION: String get() = Language.spoken.selection()

/** The document as it is saved: with the selection groups the view keeps. */
fun Session.saving(): dittocad.model.document.Document = document.withSavedGroups(view.groups.saved())

/** Finds the selection groups of the part being edited, as the document was saved with them, in its model now. */
internal fun PartView.findGroups() {
    if (!groups.waiting(session.active)) return
    val scene = drawing.whole
    if (drawing.every.isEmpty()) return
    val pickables by lazy { Pickables(scene) }
    groups.find(session.active, context) { picks -> selectionOf(picks, scene) { pickables } }
}
