package dittocad.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import dittocad.model.document.Assembly
import dittocad.model.document.AssemblyId
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.CodeFeature
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentLink
import dittocad.model.document.DraftFeature
import dittocad.model.document.Drawing
import dittocad.model.document.Element
import dittocad.model.document.ElementId
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceDeleteFeature
import dittocad.model.document.FaceMoveFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.Feature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImageFeature
import dittocad.model.document.ImportedFeature
import dittocad.model.document.LoftFeature
import dittocad.model.document.MirrorFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.PatternFeature
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.RevolveFeature
import dittocad.model.document.ShellFeature
import dittocad.model.document.SketchFeature
import dittocad.model.document.SweepFeature
import dittocad.model.document.sphere
import dittocad.model.evaluation.Derivation
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.FaceWay
import dittocad.model.evaluation.FeatureOutcome
import dittocad.model.evaluation.Member
import dittocad.model.evaluation.Names
import dittocad.model.evaluation.levels
import dittocad.model.evaluation.sourceOf
import dittocad.model.evaluation.word
import kotlinx.coroutines.flow.first

/** Marks the field a row's name is renamed in, in place. */
const val ROW_RENAME = "row-rename"

/** Marks the elements panel's list of rows, which scrolls. */
const val ELEMENTS_LIST = "elements-list"

/** Marks each part's row in the elements panel, each element's, and each volume's. */
const val PART_ROW = "part-row"
const val ASSEMBLY_ROW = "assembly-row"

/** The tag of a locked element's lock mark on its row. */
const val LOCK_MARK = "lock-mark"

/** What a locked row's lock mark says. */
val LOCKED_TIP: String get() = Language.spoken.lockedUnlockItToChangeIt()
const val IMPORT_MARK = "import-mark"

/** What an imported part's mark says: where it came from, and where it is changed. */
fun importCaption(from: String) = Language.spoken.importedFromOpenItsDocumentTo(from)
const val ELEMENT_ROW = "element-row"
const val VOLUME_ROW = "volume-row"
const val PIECE_ROW = "piece-row"
const val HALF_ROW = "half-row"
const val HALF_LINKED = "half-linked"
const val HALF_UNLINKED = "half-unlinked"
const val DRAWING_ROW = "drawing-row"

/** A volume shaping a body: the feature whose volume it is, and whether it adds to the body or takes from it. */
data class Volume(val feature: FeatureId, val adds: Boolean)

/** A body and the volumes it is made of, in the order they applied. */
data class Composition(val body: BodyId, val volumes: List<Volume>)

/**
 * The part's bodies, each with the volumes it is made of, read from what each feature did when it applied: the volume
 * that made it, those added to it, with what the bodies an add merged into it were made of, and those cut from it.
 */
fun compositionOf(part: Part, evaluation: Evaluation): List<Composition> {
    val features = part.features.associateBy { it.id }
    val made = evaluation.order.fold(emptyMap<BodyId, List<Volume>>()) { volumes, id ->
        val done = evaluation.outcomes[id] as? FeatureOutcome.Done ?: return@fold volumes
        val adding = features[id]?.let(::addsTo) == true
        val volume = Volume(id, adds = adding || done.created.isNotEmpty())
        val merged = if (adding) done.removed.flatMap { volumes[it].orEmpty() } else emptyList()
        val modified = done.modified.mapIndexed { index, body ->
            body to volumes[body].orEmpty() + (if (index == 0) merged else emptyList()) + volume
        }
        volumes - done.removed.toSet() + done.created.associateWith { listOf(volume) } + modified
    }
    return evaluation.bodies.keys.sorted().map { Composition(it, made[it].orEmpty()) }
}

private fun addsTo(feature: Feature): Boolean = feature.definition.operation is Operation.Add

/** [feature]'s name, where it is still the word it was given for what it was: the word for what it now is, [way]. */
internal fun shownName(feature: Feature, way: FaceWay?): String {
    val definition = feature.definition as? FaceMoveFeature ?: return feature.name
    return if (way != null && feature.name == definition.word) way.word else feature.name
}

/** What a feature does, in a word. */
fun kindOf(feature: Feature, way: FaceWay? = null): String = when (val definition = feature.definition) {
    // What it does to the bodies is its icon's to say, as an extrusion's is.
    is CodeFeature -> "code"
    is SketchFeature -> "sketch"
    is ImageFeature -> "image"
    is FaceMoveFeature -> way?.word ?: definition.word
    is BlendFeature -> definition.shape.word
    is RevolveFeature -> "revolve"
    is SweepFeature -> "sweep"
    is LoftFeature -> LOFT
    is PatternFeature -> "pattern"
    is MirrorFeature -> "mirror"
    is ShellFeature -> "shell"
    is DraftFeature -> "draft"
    is FaceDeleteFeature -> Language.spoken.deletedFaces()
    is FaceConstraintFeature -> definition.holds.word
    // A solid read from a file is a solid, as it is: where it came from is its history, not its kind.
    // One made as a sphere is a solid too, still called a sphere.
    is ImportedFeature -> if (definition.sphere != null) "sphere" else "solid"
    // A cut with a plane is a cut, as any is.
    is PlaneCutFeature -> "cut"
    is ConstructionFeature -> when (definition.datum) {
        is Datum.Plane -> "plane"
        is Datum.Line -> "line"
        is Datum.Point -> "point"
    }
    // An extrusion that cuts, adds or intersects is an extrusion all the same (regression case 215); its icon says which.
    is ExtrudeFeature -> "extrude"
}

/** Opens the part's right-button menu at a place in the window, for what was just picked. */
val LocalRowMenu = staticCompositionLocalOf<(Offset) -> Unit> { {} }

/**
 * A row of the elements panel as it is listed, top to bottom, whether in view or not; compared by value. Every row is
 * laid out, picked, carried, folded and named the same way, whatever it stands for ([TreeRow]): what it is gives only
 * its icon, its name and what it offers.
 */
internal sealed interface ListRow {
    /** What tells the row from every other listed, whatever else of it changes. */
    val key: String

    /** What the row stands for, where the arrow keys step to it and a Shift-click's range takes it in. */
    val stands: Selection?

    /** How many levels in it stands: rows of one level stand alike, each level a step further in than the one it is in. */
    val depth: Int

    /** Whether it holds rows and they are shown: null where it holds none, so it has no fold arrow. */
    val fold: Boolean?

    /** The row as it is where it holds rows, shown ([open]) or folded; listed so where its rows are listed with it. */
    fun folding(open: Boolean): ListRow = this

    /** A part's row, [depth] assemblies in; [source] names what it is a linked instance of. */
    data class OfPart(
        val id: PartId,
        val name: String,
        val editing: Boolean,
        override val depth: Int = 0,
        val source: String? = null,
        val imported: DocumentLink? = null,
        // A part holds what makes it, always: it folds, and opening one not being edited opens it for editing.
        override val fold: Boolean = false,
    ) : ListRow {
        override val key = "part:${id.value}"
        override val stands get() = Selection.Part(id)
    }

    /**
     * An assembly's row, [depth] assemblies in, its parts and assemblies shown or folded as [fold] says; [editing] where
     * its edit context is open.
     */
    data class OfAssembly(
        val id: AssemblyId,
        val name: String,
        override val depth: Int,
        override val fold: Boolean,
        val source: String?,
        val editing: Boolean = false,
    ) : ListRow {
        override val key = "assembly:${id.value}"
        override val stands get() = Selection.Assembly(id)
    }

    data class OfDrawing(val drawing: Drawing) : ListRow {
        override val key = "drawing:${drawing.id}"
        override val stands: Selection? get() = null
        override val depth get() = 0
        override val fold: Boolean? get() = null
    }

    /**
     * A row of what instance [via] stands for, its source's own, listed under the instance as under the source: it stands
     * for the source's, as an edit of the instance is made on the source.
     */
    data class Proxied(val row: ListRow, val via: ElementId) : ListRow {
        override val key = "via:${via.value}:${row.key}"
        override val stands get() = row.stands
        override val depth get() = row.depth
        override val fold get() = row.fold

        override fun folding(open: Boolean) = copy(row = row.folding(open))

        /** The row it shows, through proxies of proxies. */
        val shown: ListRow get() = generateSequence(row) { (it as? Proxied)?.row }.last()
    }

    /**
     * A row of part [part], not the one being edited, listed under its part's row as the part's own are while it is
     * edited: shown as it is, and picked by opening the part. What it stands for is that part's, so here it stands for
     * nothing.
     */
    data class InPart(val row: ListRow, val part: PartId) : ListRow {
        override val key = "in:${part.value}:${row.key}"
        override val stands: Selection? get() = null
        override val depth get() = row.depth
        override val fold get() = row.fold

        override fun folding(open: Boolean) = copy(row = row.folding(open))
    }

    data class OfElement(val element: Element, override val depth: Int, override val fold: Boolean?) : ListRow {
        override val key = "element:${element.id.value}"
        override val stands get() = Selection.Element(element.id)
    }

    /** A volume's row, a sketch's among them, [depth] steps in. */
    data class OfVolume(val id: FeatureId, override val depth: Int, override val fold: Boolean? = null) : ListRow {
        override val key = "volume:${id.value}"
        override val stands get() = Selection.Feature(id)

        override fun folding(open: Boolean) = copy(fold = open)
    }

    /** A curve or a constraint, [item], the open sketch [sketch] is drawn of, listed under its row: picked in the drawing. */
    data class OfLine(val sketch: FeatureId, val item: SketchItem, override val depth: Int) : ListRow {
        override val key = "line:${sketch.value}:$item"
        override val stands: Selection? get() = null
        override val fold: Boolean? get() = null
    }

    /** The [pieces] one side of a split left, several of them, in a row named [name] that folds them; [side] tells it. */
    data class OfPieces(
        val name: String,
        val pieces: List<BodyId>,
        override val depth: Int,
        val side: String,
        override val fold: Boolean? = null,
    ) : ListRow {
        override val key = "pieces:$side"
        override val stands get() = Selection.Bodies(pieces)

        override fun folding(open: Boolean) = copy(fold = open)
    }

    /**
     * A half of blend [blend] that a cut divided, named [name], the half wall [at] of the cut bounds: picked, its faces
     * are, which [stands] holds; [linked] while it takes the blend's size.
     */
    data class OfHalf(
        val blend: FeatureId,
        val at: FaceReference,
        val name: String,
        val linked: Boolean,
        override val stands: Selection.Faces,
        override val depth: Int,
    ) : ListRow {
        override val key = "half:${blend.value}:${at.value}"
        override val fold: Boolean? get() = null
    }

    /** A derived volume, one piece of a split, named [name]. */
    data class OfPiece(val piece: BodyId, val name: String, override val depth: Int, override val fold: Boolean? = null) : ListRow {
        override val key = "piece:${piece.value}"
        override val stands get() = Selection.Body(piece)

        override fun folding(open: Boolean) = copy(fold = open)
    }
}

/**
 * [rows] with every row that holds the rows listed after it, deeper in, given its fold arrow, and the rows of each one
 * [folded] left out: one rule for every row whose rows are listed with it. A row whose rows are listed only while it is
 * open, a part, an assembly or an element, says for itself whether it folds.
 */
private fun folding(rows: List<ListRow>, folded: Map<String, Boolean>): List<ListRow> {
    val out = ArrayList<ListRow>(rows.size)
    var under = Int.MAX_VALUE
    rows.forEachIndexed { index, row ->
        if (row.depth > under) return@forEachIndexed
        under = Int.MAX_VALUE
        val next = rows.getOrNull(index + 1)?.depth ?: -1
        val holds = row.fold == null && next > row.depth
        val open = folded[row.shownKey] != true
        out += if (holds) row.folding(open) else row
        if (row.fold == false || (holds && !open)) under = row.depth
    }
    return out
}

/** The key of the row [this] shows, through proxies: an instance's rows fold as its source's do. */
private val ListRow.shownKey: String get() = ((this as? ListRow.Proxied)?.shown ?: this).key

/**
 * Folds [row] where it is open, opens it where folded, and does nothing else: what is edited and picked, the tool open
 * and the camera stay as they were, whatever the row (report 656). A part not being edited, and each element in it,
 * opens by [TreeFolds.openedIn]: its rows are listed read only until the part is opened for editing.
 */
internal fun Session.toggleFold(row: ListRow) {
    val folds = view.folds
    val open = row.fold == true
    when {
        row is ListRow.InPart && row.row is ListRow.OfElement -> folds.openedIn[row.key] = !open
        row is ListRow.OfElement -> folds.opened[row.element.id] = !open
        row is ListRow.OfPart && !row.editing -> folds.openedIn[row.key] = !open
        else -> folds.folded[row.key] = open
    }
}

/**
 * Opens ([open]) or folds the rows of the elements panel that hold rows: those [picked], or every row, the rows each
 * lists opening in turn, however deep; nothing else changes. Where not [apply]ing, only says whether any would change.
 */
internal fun Session.foldRows(open: Boolean, picked: Boolean, apply: Boolean = true): Boolean {
    val folds = view.folds
    var changed = false
    repeat(if (picked) 1 else DEEPEST) {
        val rows = listRows(folds.opened, folds.folded, folds.openedIn).filter { row ->
            row.fold == !open && (!picked || row.stands?.let { view.selection.items.contains(it) } == true)
        }
        if (rows.isEmpty() || !apply) return changed || rows.isNotEmpty()
        rows.forEach(::toggleFold)
        changed = true
    }
    return changed
}

// How many levels in opening every row goes at most: far deeper than any model nests.
private const val DEEPEST = 64

/** Which rows of the elements panel are folded or open, and where it is scrolled: the view's, not the panel's (report 586). */
class TreeFolds {
    /** The elements opened, which stand folded until opened. */
    val opened = mutableStateMapOf<ElementId, Boolean>()

    /** Every other row folded, by its key, which stands open until folded. */
    val folded = mutableStateMapOf<String, Boolean>()

    /** Parts not being edited opened, and elements opened in them, by their rows' keys: they stand folded until opened. */
    val openedIn = mutableStateMapOf<String, Boolean>()

    /** Where the list is scrolled to. */
    val list = LazyListState()

    /** What the rows are searched for, as the field over them holds it. */
    var search by mutableStateOf("")

    /** Whether the search was asked for, until its field has taken the keyboard. */
    var searchAsked by mutableStateOf(false)

    /** Gives the search over the rows the keyboard. */
    fun searchElements() {
        searchAsked = true
    }
}

/**
 * Every row the elements panel lists, top first: each part, under the one being edited the level of it open with every
 * element [opened] in it, a cutting plane's pieces after it, those [folded] left out, then the drawings.
 */
internal fun Session.listRows(
    opened: Map<ElementId, Boolean>,
    folded: Map<String, Boolean>,
    openedIn: Map<String, Boolean>,
): List<ListRow> {
    PanelWork.seen(LISTED)
    val listing = listing()
    // The whole part, as it is outside any edit context: the element whose context is open, and those it is in, stand
    // open, and the rows outside it are dimmed; entering changes nothing of how the tree stands (regression case 697).
    val context = listing.scope?.let { setOf(it) + part.ancestors(it) }.orEmpty()
    val isOpen = { element: ElementId -> opened[element] == true || element in context }
    val edited = partLevel(part, evaluation, isOpen, Listed(::listed, rowsInside()), lines = ::lineRows, halves = ::halfRows)
    // A part not being edited lists its rows as they are, in its own order, read only.
    val other = { id: PartId, depth: Int ->
        val source = document.sourceOf(id)
        val evaluation = resultOf(source).evaluation
        document.partsById[source]?.let { part ->
            val opens = { element: ElementId -> openedIn["in:${id.value}:element:${element.value}"] == true }
            // Where its rows lie inside others, found once for this listing of it.
            val inside = RowsInside.of(part, document.snapLinks)
            val listed = { scope: ElementId? -> part.listedAt(scope, evaluation, inside, listings.freeFirst) }
            partLevel(part, evaluation, opens, Listed(listed, inside), lines = { _, _ ->
                emptyList()
            })(null, depth).map { ListRow.InPart(it, id) }
        }.orEmpty()
    }
    val parts = { member: ListedPart, depth: Int ->
        if (member.id ==
            listing.editing
        ) {
            edited(null, depth)
        } else {
            other(member.id, depth)
        }
    }
    // A part not edited lists its rows from its result: listed as before while it is the same.
    val listedFrom = { member: ListedPart -> resultOf(document.sourceOf(member.id)) }
    val levels = assemblyLevel(listing, Folds(folded, openedIn), parts, listedFrom)
    val rows = if (listing.drawings.isEmpty()) levels else levels + listing.drawings.map(ListRow::OfDrawing)
    return folding(rows, folded)
}

/** A part's rows as the list shows them: each level's [rows] in order, and which lie [inside] others. */
private class Listed(val rows: (ElementId?) -> List<Selection>, val inside: RowsInside)

/**
 * The rows of [part], as [evaluation] found it, a level from its scope at a depth: each element, open where [isOpen]
 * says, with what it holds under it, and each volume with a cutting plane's pieces after it. [listed] gives a level's
 * rows in order and which lie inside others, and [lines] what a sketch is drawn of, under its row, at a depth.
 */
private fun partLevel(
    part: Part,
    evaluation: Evaluation,
    isOpen: (ElementId) -> Boolean,
    listed: Listed,
    lines: (FeatureId, Int) -> List<ListRow>,
    // The rows of the halves a cut divided a blend into, under its row, at a depth.
    halves: (FeatureId, Int) -> List<ListRow> = { _, _ -> emptyList() },
): (ElementId?, Int) -> List<ListRow> {
    val pieces = evaluation.derived.entries.groupBy { it.value.by }
    // Which elements hold anything, so only those fold.
    val holding = part.features.mapNotNullTo(HashSet()) { it.element } + part.elements.mapNotNull { it.parent }
    fun level(scope: ElementId?, depth: Int): List<ListRow> =
        scopeRowsOf(part, evaluation, listed.inside, listed.rows(scope), scope).flatMap { row ->
            when (row) {
                is ScopeRow.Element -> isOpen(row.element.id).let { open ->
                    // An instance lists all its source holds, however deep, as the source does.
                    val source = row.element.link?.source?.takeIf { it in part.elementsById && row.element.id !in part.within(it) }
                    val holds = (source ?: row.element.id) in holding
                    listOf(ListRow.OfElement(row.element, depth, open.takeIf { holds })) + when {
                        !open || !holds -> emptyList()
                        source != null -> level(source, depth + 1).map { ListRow.Proxied(it, row.element.id) }
                        else -> level(row.element.id, depth + 1)
                    }
                }
                // A cutting plane's pieces fork after it: they stand under it, and can never be listed before it.
                is ScopeRow.Volume ->
                    listOf(ListRow.OfVolume(row.id, depth + row.inset)) + lines(row.id, depth + row.inset + 1) +
                        halves(row.id, depth + row.inset + 1) +
                        piecesOf(PartAt(part, evaluation), pieces[row.id].orEmpty(), row.id, depth + row.inset + 1, row.pieceEdits)
            }
        }
    return ::level
}

/**
 * The rows of the halves a cut divided blend [id] into, [depth] deep, each named after the blend and counted from 1
 * (the blend forks at the cut, never split).
 */
private fun Session.halfRows(id: FeatureId, depth: Int): List<ListRow> {
    if (part.featureOrNull(id)?.definition !is BlendFeature) return emptyList()
    val name = part.feature(id).name
    return blendHalvesOf(id).mapIndexed { index, half ->
        ListRow.OfHalf(id, half.at, "$name.${index + 1}", half.linked, facesOf(half), depth)
    }
}

/** What sketch [id] is drawn of, its curves and then its constraints, [depth] deep, where it is the sketch open. */
private fun Session.lineRows(id: FeatureId, depth: Int): List<ListRow> {
    val sketch = id.takeIf { it == view.sketch.feature }?.let { sketchOf(this, it) } ?: return emptyList()
    return sketch.curves.map { ListRow.OfLine(id, SketchItem.Curve(it.id), depth) } +
        sketch.constraints.indices.map { ListRow.OfLine(id, SketchItem.Constraint(it), depth) }
}

/**
 * The rows of the pieces cutting plane [plane] left, [pieces], each a derived volume of its own; a side that came apart
 * into several holds them in a row of its own; the features of [edits] that act on one piece alone stand under it.
 */
private fun piecesOf(
    at: PartAt,
    pieces: List<Map.Entry<BodyId, Derivation>>,
    plane: FeatureId,
    depth: Int,
    edits: List<Feature>,
): List<ListRow> {
    // A piece is a volume, never a tool's: named as the model names volumes.
    val bodyName = { body: String -> Names.ofBody(at.part, BodyId(body), at.evaluation.derived, at.evaluation) }
    fun pieceRows(piece: BodyId, at: Int): List<ListRow> = listOf(ListRow.OfPiece(piece, bodyName(piece.value), at)) +
        edits.filter { pieceOf(it) == piece }.map { ListRow.OfVolume(it.id, at + 1) }
    return pieces.groupBy { (id, derivation) -> derivation.side?.let { derivation.from to it } ?: id }
        .flatMap { (side, members) ->
            val bodies = members.map { it.key }
            val (first, derivation) = members.first()
            val name = derivation.side?.let { "${bodyName(derivation.from.value)} ${it.word}" } ?: bodyName(first.value)
            when (bodies.size) {
                1 -> pieceRows(bodies.single(), depth)
                else -> listOf(ListRow.OfPieces(name, bodies, depth, "${plane.value}:$side")) + bodies.flatMap { pieceRows(it, depth + 1) }
            }
        }
}

/**
 * The rows of the document's levels: its parts, the one being edited open by [folds], then its assemblies, each holding
 * a level, those folded left closed. Where only the part being edited can have changed, as at each step of a drag, the
 * rows of every other part and assembly are those listed last, and only the edited part's are listed anew: however many
 * parts the document has. [listedFrom] says what a part not being edited lists its rows from.
 */
private fun assemblyLevel(
    listing: Listing,
    folds: Folds,
    // A part's rows, [depth] deep: the one edited's, or another's, read only.
    partLevel: (ListedPart, Int) -> List<ListRow>,
    listedFrom: (ListedPart) -> Any,
): List<ListRow> {
    val folded = folds.folded.toMap()
    val openedIn = folds.openedIn.toMap()
    levelsListed?.takeIf { was ->
        was.listing == listing && was.folded == folded && was.openedIn == openedIn &&
            was.othersOpen.all { (member, from) -> listedFrom(member) === from }
    }?.let { was -> return was.withEdited(partLevel) }
    val asked = LevelAsked(listing, folds, partLevel, partRowsMade, HashMap(), listedFrom)
    val rows = ArrayList<ListRow>().also { assemblyLevelInto(it, asked, null, 0) }
    partRowsMade = asked.made
    levelsListed = LevelsListed(listing, folded, openedIn, asked.othersOpen, rows, asked.edited)
    return rows
}

/** What every level of [assemblyLevel] is listed with, the part rows listed last and now, and what was found listing them. */
private class LevelAsked(
    val listing: Listing,
    val folds: Folds,
    val partLevel: (ListedPart, Int) -> List<ListRow>,
    val before: Map<ListedPart, ListRow.OfPart>,
    val made: MutableMap<ListedPart, ListRow.OfPart>,
    val listedFrom: (ListedPart) -> Any,
) {
    /** Each part listed open but not edited, with what its rows were listed from. */
    val othersOpen = ArrayList<Pair<ListedPart, Any>>()

    /** Where the edited part's own rows stand, listed open: the part, its rows' depth, the first's place and how many. */
    var edited: EditedRows? = null
}

/** Where the rows of [part], the part being edited, stand among a listing's: [count] of them from [first], [depth] deep. */
private class EditedRows(val part: ListedPart, val depth: Int, val first: Int, val count: Int)

/**
 * The document's levels as last listed, from [listing] with rows [folded] and parts [openedIn], each part open but not
 * edited from what [othersOpen] says: the same listing again lists the same rows, only the edited part's anew.
 */
private class LevelsListed(
    val listing: Listing,
    val folded: Map<String, Boolean>,
    val openedIn: Map<String, Boolean>,
    val othersOpen: List<Pair<ListedPart, Any>>,
    private val rows: List<ListRow>,
    private val edited: EditedRows?,
) {
    /** The rows listed, the edited part's listed anew by [partLevel]. */
    fun withEdited(partLevel: (ListedPart, Int) -> List<ListRow>): List<ListRow> {
        val at = edited ?: return rows
        val own = partLevel(at.part, at.depth)
        return ArrayList<ListRow>(rows.size - at.count + own.size).apply {
            addAll(rows.subList(0, at.first))
            addAll(own)
            addAll(rows.subList(at.first + at.count, rows.size))
        }
    }
}

// Each part's row as last listed: a part listed as it was is listed by the same row, its key made once, not once an
// edit (the RC buggy's 642, each step of a drag, 2026-11-20). Read and written on the window's thread alone.
private var partRowsMade: Map<ListedPart, ListRow.OfPart> = emptyMap()

// The document's levels as last listed. Read and written on the window's thread alone.
private var levelsListed: LevelsListed? = null

private fun assemblyLevelInto(rows: MutableList<ListRow>, asked: LevelAsked, at: AssemblyId?, depth: Int) {
    val (listing, folds) = asked.listing to asked.folds
    for (member in listing.members[at].orEmpty()) {
        when (member) {
            is ListedPart -> partRowsInto(rows, asked, member, depth)
            is ListedAssembly -> {
                val open = folds.folded["assembly:${member.id.value}"] != true
                rows.add(
                    ListRow.OfAssembly(
                        member.id,
                        member.name,
                        depth,
                        open,
                        member.source,
                        member.id == listing.assembly && listing.editing == null,
                    ),
                )
                if (open) assemblyLevelInto(rows, asked, member.id, depth + 1)
            }
        }
    }
}

/** The row of [member], a part, [depth] deep, and where it is open the rows of what it holds after it. */
private fun partRowsInto(rows: MutableList<ListRow>, asked: LevelAsked, member: ListedPart, depth: Int) {
    val editing = member.id == asked.listing.editing
    val was = asked.before[member]
    val key = was?.key ?: "part:${member.id.value}"
    // The part edited stands open until folded; every other folded until opened, its rows then read only.
    val open = if (editing) asked.folds.folded[key] != true else asked.folds.openedIn[key] == true
    val row = was?.takeIf { it.editing == editing && it.depth == depth && it.fold == open }
        ?: ListRow.OfPart(member.id, member.name, editing, depth, member.source, member.imported, open)
    asked.made[member] = row
    rows.add(row)
    if (!open) return
    val first = rows.size
    if (!editing) asked.othersOpen += member to asked.listedFrom(member)
    rows.addAll(asked.partLevel(member, depth + 1))
    if (editing) asked.edited = EditedRows(member, depth + 1, first, rows.size - first)
}

/** A part or an assembly as the elements panel lists it, in assembly [at] or at the document's own level. */
private sealed interface ListedMember {
    val at: AssemblyId?
}

/** A part as the elements panel lists it: in [at], and a linked instance of the part named [source]. */
private data class ListedPart(
    val id: PartId,
    val name: String,
    override val at: AssemblyId?,
    val source: String?,
    val imported: DocumentLink? = null,
) : ListedMember

/** An assembly as the elements panel lists it: in [at], and a linked instance of the assembly named [source]. */
private data class ListedAssembly(val id: AssemblyId, val name: String, override val at: AssemblyId?, val source: String?) : ListedMember

/**
 * The parts, assemblies and drawings the elements panel lists, the part being edited and the level of it open; compared
 * by value.
 */
private data class Listing(
    // What each level lists, in its order, parts and assemblies together.
    val members: Map<AssemblyId?, List<ListedMember>>,
    val editing: PartId?,
    // The assembly whose edit context is open, or holds the part being edited.
    val assembly: AssemblyId?,
    val scope: ElementId?,
    val drawings: List<Drawing>,
    // Whether rows free of dependencies are listed first, in the parts not being edited as in the one that is.
    val freeFirst: Boolean,
)

private fun Session.listing(): Listing = Listing(
    listedMembers(document),
    active.takeIf { view.inPart },
    view.assembly,
    view.editing,
    document.drawings,
    listings.freeFirst,
)

// The members last listed, and the parts and assemblies they were listed from: an edit that changes no part's name,
// place, level, link or source, as each step of a drag does not, lists them as they were (the RC buggy's 642 listed
// anew at each step of a chamfer's drag, 2026-11-19).
private var membersListed: Triple<List<Part>, List<Assembly>, Map<AssemblyId?, List<ListedMember>>>? = null

private fun listedMembers(document: Document): Map<AssemblyId?, List<ListedMember>> {
    membersListed?.let { (parts, assemblies, members) ->
        if (assemblies == document.assemblies && parts.size == document.parts.size &&
            parts.indices.all { listedAlike(parts[it], document.parts[it]) }
        ) {
            return members.also { membersListed = Triple(document.parts, document.assemblies, it) }
        }
    }
    return membersOf(document).also { membersListed = Triple(document.parts, document.assemblies, it) }
}

/** Whether [was] and [now] are listed alike: the same name, level, place, link and source. */
private fun listedAlike(was: Part, now: Part): Boolean = was === now || (
    was.id == now.id && was.name == now.name && was.assembly == now.assembly && was.place == now.place &&
        was.link == now.link && was.from == now.from
    )

private fun membersOf(document: Document): Map<AssemblyId?, List<ListedMember>> {
    val partNames = document.parts.associate { it.id to it.name }
    val assemblyNames = document.assemblies.associate { it.id to it.name }
    val parts = document.parts.associateBy { it.id }
    val assemblies = document.assemblies.associateBy { it.id }
    return document.levels().mapValues { (_, level) ->
        level.map { member ->
            when (member) {
                is Member.OfPart -> parts.getValue(member.id).let {
                    ListedPart(it.id, it.name, it.assembly, it.link?.let { link -> partNames[link.source] }, it.from)
                }
                is Member.OfAssembly -> assemblies.getValue(member.id).let {
                    ListedAssembly(it.id, it.name, it.parent, it.link?.let { link -> assemblyNames[link.source] })
                }
            }
        }
    }
}

/** Rows folded, by key, which stand open until folded, and those of parts not edited opened, which stand folded until opened. */
private class Folds(val folded: Map<String, Boolean>, val openedIn: Map<String, Boolean>)

/** A part, as [evaluation] found it: what a level of rows is listed from, the part edited or another. */
private class PartAt(val part: Part, val evaluation: Evaluation)

/** A row a level of the elements panel lists, compared by value. */
private sealed interface ScopeRow {
    data class Element(val element: dittocad.model.document.Element) : ScopeRow

    /**
     * A row of a feature, with the edits of single pieces its pieces carry under them, [inset] steps further in than the
     * level for each row it lies inside, as a sketch in a sketch.
     */
    data class Volume(val id: FeatureId, val pieceEdits: List<Feature>, val inset: Int = 0) : ScopeRow
}

/** The rows level [scope] of [part] lists, in order, [listed] being them in the order the list shows them. */
private fun scopeRowsOf(
    part: Part,
    evaluation: Evaluation,
    inside: RowsInside,
    listed: List<Selection>,
    scope: ElementId?,
): List<ScopeRow> {
    // In the order the list shows them, a row lying inside another, as a sketch in a sketch or a plane made through a
    // sketch's points, right after it a step further in.
    val listedIds = listed.mapNotNullTo(HashSet()) { (it as? Selection.Feature)?.id }
    // Looked up by id, never by scanning: a part of thousands of volumes lists them on every edit, as each frame of a drag.
    val parentOf = { id: FeatureId -> inside[id]?.takeIf(listedIds::contains) }
    val levelOf = { id: FeatureId -> generateSequence(parentOf(id), parentOf).count() }
    // An edit of one piece of a split stands under that piece, on its branch of the fork, not among the rest.
    val pieceEdits = part.features.filter { it.element == scope && pieceOf(it) in evaluation.derived }
    val pieceEditIds = pieceEdits.mapTo(HashSet()) { it.id }
    // An edit of a volume's own faces, a face moved, drafted, deleted or held, has its row like any feature (report 659).
    return listed.filterNot { item ->
        item is Selection.Feature && item.id in pieceEditIds
    }.mapNotNull { item ->
        when (item) {
            is Selection.Element -> part.elementsById[item.id]?.let(ScopeRow::Element)
            is Selection.Feature -> part.featureOrNull(item.id)?.let { feature ->
                ScopeRow.Volume(feature.id, pieceEdits, levelOf(feature.id))
            }
            else -> null
        }
    }
}

/**
 * What an element's row says of it: what it shows and whether that is hidden, whether it holds nothing, and its problem.
 * Where a priority placed it is said by where the row stands, never in words the user can do nothing with.
 */
internal data class ElementRowState(
    val shown: Showing,
    val hidden: Boolean,
    val empty: Boolean,
    val problem: String?,
    val source: String? = null,
    val locked: Boolean = false,
    val outside: Boolean = false,
)

internal fun Session.elementRowState(id: ElementId): ElementRowState {
    val shown = view.shownBy(Selection.Element(id))
    // An element with nothing in it has no effect, and says so as a suppressed volume does; an instance holds what its source does.
    val holder = part.sourceOf(id)
    val empty = part.within(holder).let { inside -> part.features.none { it.element in inside } }
    val source = holder.takeIf { it != id }?.let { part.element(it).name }
    return ElementRowState(
        shown,
        view.isHidden(shown),
        empty,
        rowProblem(id),
        source,
        part.elementsById[id]?.locked == true,
        outsideContext(id),
    )
}

/**
 * What a volume's row says of [feature]: its problem, why it stands dimmed, what it shows and whether that is hidden,
 * whether it opens and whether it is linked; compared by value.
 */
internal data class RowState(
    val problem: String?,
    val why: String?,
    val shown: Showing,
    val hidden: Boolean,
    val opens: Boolean = false,
    val linked: Boolean = false,
    val retargeted: String? = null,
    val instanceOf: String? = null,
    /** Where a face move took its face, as what it made says. */
    val way: FaceWay? = null,
    /** Outside the edit context open, dimmed. */
    val outside: Boolean = false,
)

internal fun Session.rowState(feature: Feature): RowState {
    // A feature whose target is gone is paused, not failed: it waits for one to be picked in its place (report 589).
    val paused = pausedWhy(feature)
    val problem = rowProblem(feature)?.takeIf { paused == null }
    val why = when {
        paused != null -> paused
        problem != null -> problem
        feature.suppressed -> "suppressed"
        evaluation.outcomes[feature.id] == null -> Language.spoken.notApplied()
        meetsNothing(feature) -> Language.spoken.meetsNoVolume()
        else -> null
    }
    val shown = view.shownBy(Selection.Feature(feature.id))
    val opens = opening(this, Selection.Feature(feature.id)) != null
    val retargeted = if (why == null) targetChangeOf(feature.id)?.let { retargetedWords(feature, it) } else null
    val instanceOf = feature.link?.let { part.featureOrNull(it.source)?.name }
    return RowState(
        problem, why, shown, view.isHidden(shown), opens, isLinked(feature.id), retargeted, instanceOf, wayOf(feature),
        outside = outsideContext(feature.element),
    )
}

/** The one piece of a split [feature] acts on alone, if it acts on one alone. */
private fun pieceOf(feature: Feature): BodyId? = (feature.definition as? FaceMoveFeature)?.body

/** The link an edit's row ends in, to the volume it edits, and its tooltip. */
const val EDITED_LINK = "edited-link"
internal val EDITED_LINK_TITLE: String get() = Language.spoken.showWhatItEdits()

/** What [PanelWork] counts each time the rows are listed anew. */
internal const val LISTED = "ListRows"

/**
 * Whether what stands in [element] (null: the part itself) is outside the edit context open: its row is dimmed, never
 * left out, so the tree stands as it does outside any context (regression case 697).
 */
internal fun Session.outsideContext(element: ElementId?): Boolean {
    val context = view.editing ?: return false
    return element == null || element !in part.within(context)
}
