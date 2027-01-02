package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Architecture
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.LinkOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.DittoColors
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.TreeItem
import com.isycat.compose.ditto.TreeMark
import com.isycat.compose.ditto.matched
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BlendFeature
import dittocad.model.document.DocumentLink
import dittocad.model.document.FaceConstraintFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.SketchFeature
import dittocad.model.document.boardAnchor
import dittocad.model.evaluation.makerOf
import dittocad.model.evaluation.sourceOf

/**
 * How each of the rows [listed] looks in the shared tree. What a row says is read by value, for itself alone: a part made
 * anew, as each step of a drag makes it, draws again only the rows that say something else for it.
 */
internal class RowLooks(
    private val session: Session,
    private val listed: State<List<ListRow>>,
    private val colors: DittoColors,
    private val files: PartFiles?,
    private val openFile: (String) -> Unit,
) {
    private val rows by derivedStateOf { HashMap<String, ListRow>().also { map -> listed.value.forEach { map[it.key] = it } } }
    private val looks = HashMap<String, State<RowLook?>>()
    private val items = HashMap<String, Pair<RowLook, TreeItem<String>>>()

    fun at(key: String): ListRow? = rows[key]

    /** The row [key] as the tree draws it: the same one for as long as it looks the same. */
    fun item(key: String): TreeItem<String> {
        // Rows gone from the list are dropped once they outnumber those in it. Read without being watched: a row draws
        // again for what it says, not for the list's length.
        if (looks.size > 2 * Snapshot.withoutReadObservation { rows.size }) {
            looks.keys.retainAll { it == key || it in Snapshot.withoutReadObservation { rows } }
            items.keys.retainAll(looks.keys)
        }
        val look = looks.getOrPut(key) { derivedStateOf(structuralEqualityPolicy()) { rows[key]?.let(::lookOf) } }.value
        val was = items[key]
        // Gone from the list, a row stays as it was until the list is drawn without it.
        if (look == null) return was?.second ?: TreeItem(key, "")
        return was?.takeIf { it.first === look }?.second ?: itemOf(key, look).also { items[key] = look to it }
    }

    private fun itemOf(key: String, look: RowLook): TreeItem<String> {
        PanelWork.seen("TreeRow")
        PanelWork.seen(look.counted)
        return TreeItem(
            key,
            look.name,
            look.level,
            look.icon,
            look.color,
            look.detail,
            look.open,
            look.hidden,
            suppressed = look.why.isNotEmpty(),
            wrong = look.wrong,
            troubled = look.troubled,
            inactive = look.inactive,
            hits = look.hits,
            modifier = Modifier.testTag(look.tag),
            trail = look.leads?.let { leads -> { LeadsTo(session, leads) } },
            onEdit = look.edits?.let { edited -> { edit(edited) } },
            note = look.why.ifEmpty { look.note },
            signs = look.signs.map(::markOf),
            holds = look.holds,
            bar = look.bar,
        )
    }

    private fun edit(row: Selection) = when (row) {
        is Selection.Part -> session.view.enterPart(row.id)
        is Selection.Assembly -> session.view.enterAssembly(row.id)
        is Selection.Element -> session.view.enter(row.id)
        else -> Unit
    }

    private fun markOf(sign: RowSign): TreeMark = when (sign) {
        is RowSign.Instance -> TreeMark(Icons.Outlined.Link, instanceCaption(sign.of))
        RowSign.Linked -> TreeMark(Icons.Outlined.Link, LINKED, Modifier.testTag(LINK_MARK))
        // Said, never a button, and never there for being picked: Lock and Unlock are on the menu, the action bar and Ctrl+L.
        RowSign.Locked -> TreeMark(Icons.Outlined.Lock, LOCKED_TIP, Modifier.testTag(LOCK_MARK))
        is RowSign.Imported -> TreeMark(Icons.AutoMirrored.Outlined.OpenInNew, sign.tip, Modifier.testTag(IMPORT_MARK)) {
            sign.from.openFromMark(files, openFile)
        }
        is RowSign.Half -> TreeMark(
            if (sign.linked) Icons.Outlined.Link else Icons.Outlined.LinkOff,
            if (sign.linked) Language.spoken.linkedToUnlinkToGiveIt(sign.name) else Language.spoken.itsOwnSizeLinkItTo(sign.name),
            Modifier.testTag(if (sign.linked) HALF_LINKED else HALF_UNLINKED),
        ) {
            session.blendHalvesOf(sign.blend).firstOrNull { it.at == sign.at }
                ?.let { if (it.linked) session.unlinkHalf(it) else session.relinkHalf(it) }
        }
    }

    private fun lookOf(listed: ListRow): RowLook? {
        val row = (listed as? ListRow.Proxied)?.shown ?: listed
        val look = when (row) {
            is ListRow.OfPart -> partLook(row)
            is ListRow.OfAssembly -> assemblyLook(row)
            is ListRow.OfDrawing -> RowLook(
                "DrawingRow",
                "$DRAWING_ROW:${row.drawing.id}",
                row.drawing.name,
                Icons.Outlined.Architecture,
                detail = DRAWING_KIND,
            )
            is ListRow.OfElement -> elementLook(row)
            is ListRow.OfVolume -> volumeLook(row)
            is ListRow.OfLine -> session.lineLook(row.sketch, row.item)?.let { line ->
                val color = if (line.conflict) colors.error else Color.Unspecified
                RowLook("LineRow", "$SKETCH_ELEMENT_ROW:${row.item}", valueText(line.text).text, line.icon, color, troubled = line.conflict)
            }
            is ListRow.OfPieces -> pieceLook(row, row.name, Icons.Outlined.Category)
            is ListRow.OfPiece -> pieceLook(row, row.name, Icons.Outlined.ViewInAr)
            is ListRow.OfHalf -> halfLook(row)
            is ListRow.InPart -> otherPartLook(row)
            is ListRow.Proxied -> null
        } ?: return null
        val query = session.view.folds.search
        return look.copy(
            level = listed.depth,
            open = listed.fold,
            hits = if (query.isBlank()) emptyList() else matched(look.name, query).orEmpty(),
            // What is picked on the model lives here: lit faintly, so the row says where (regression case 257).
            holds = row.stands?.let(session::holdsPick) == true,
        )
    }

    private fun partLook(row: ListRow.OfPart): RowLook {
        val shown = session.view.shownBy(Selection.Part(row.id))
        // Imported from a file that could not be read, it shows failed as a feature that failed does, the inspector saying why.
        val unread = row.imported?.let { importProblem(session.document.partsById[row.id]) }
        return RowLook(
            "PartRow",
            PART_ROW,
            row.name,
            Icons.Outlined.ViewInAr,
            if (row.editing) colors.primary else Color.Unspecified,
            PART_KIND,
            hidden = session.view.isHidden(shown),
            wrong = unread.orEmpty(),
            signs = listOfNotNull(
                // An instance is a part as its source is, marked only as linked to it.
                row.source?.let(RowSign::Instance),
                RowSign.Locked.takeIf { session.document.partsById[row.id]?.locked == true },
                // Imported from another document, which alone changes it (report 516): marked so, its document a press away.
                row.imported?.let { RowSign.Imported(it, unread ?: importCaption(it.name)) },
            ),
            edits = row.stands.takeIf { !row.editing && row.imported == null },
        )
    }

    private fun importProblem(part: Part?): String? {
        val problem = part?.let { session.importFailureOf(it, files?.unreadable.orEmpty()) {} } ?: return null
        return listOfNotNull(problem.what, problem.why).joinToString(": ")
    }

    private fun assemblyLook(row: ListRow.OfAssembly): RowLook {
        val anchor = session.document.boardAnchor(row.id)
        return RowLook(
            "AssemblyRow",
            ASSEMBLY_ROW,
            row.name,
            Icons.Outlined.Widgets,
            if (row.editing) colors.primary else Color.Unspecified,
            ASSEMBLY_KIND,
            hidden = session.view.isHidden(session.view.shownBy(Selection.Assembly(row.id))),
            wrong = importProblem(anchor).orEmpty(),
            signs = listOfNotNull(
                row.source?.let(RowSign::Instance),
                anchor?.from?.let { RowSign.Imported(it, importCaption(it.name)) },
            ),
            edits = row.stands.takeIf { !row.editing },
        )
    }

    private fun elementLook(row: ListRow.OfElement): RowLook {
        val state = session.elementRowState(row.element.id)
        val problem = state.problem.orEmpty()
        return RowLook(
            "ElementRow",
            ELEMENT_ROW,
            row.element.name,
            Icons.Outlined.Category,
            colors.primary,
            ELEMENT,
            hidden = state.hidden,
            // What failed inside it says why on its row while the row that failed is folded away, and is marked while it shows.
            wrong = problem.takeIf { row.fold != true }.orEmpty(),
            troubled = problem.isNotEmpty() && row.fold == true,
            inactive = state.empty || state.outside,
            signs = listOfNotNull(state.source?.let(RowSign::Instance), RowSign.Locked.takeIf { state.locked }),
            bar = barOf(Selection.Element(row.element.id)),
            edits = row.stands,
        )
    }

    private fun volumeLook(row: ListRow.OfVolume): RowLook? {
        val feature = session.part.featureOrNull(row.id) ?: return null
        val state = session.rowState(feature)
        val definition = feature.definition
        val holds = definition as? FaceConstraintFeature
        val leads = when {
            // What holds faces to each other shows nothing of its own to hide: it leads to the faces it holds.
            holds != null -> RowLead.ToFaces(listOf(holds.held, holds.moved))
            // An edit of faces another feature made has no volume of its own to hide: it leads to the one it edits (regression case 473).
            definition.facesMoved.isNotEmpty() -> RowLead.ToEdited(feature.id, definition.facesMoved)
            else -> null
        }
        return RowLook(
            "VolumeRow",
            VOLUME_ROW,
            shownName(feature, state.way),
            iconOf(feature, state.way),
            // Never the theme's to change: it says what the volume does.
            colors.tintOf(feature, state.way),
            kindOf(feature, state.way),
            // A sketch is drawn on, never a volume to look past: its row has an eye only while it is hidden.
            hidden = state.hidden.takeIf { leads == null && (definition !is SketchFeature || state.hidden) },
            wrong = state.problem.orEmpty(),
            why = state.why.takeIf { state.problem == null }.orEmpty(),
            note = state.retargeted.orEmpty(),
            inactive = state.outside,
            signs = listOfNotNull(
                // A linked copy, as Clone for each interaction makes, is marked as any instance is.
                state.instanceOf?.let(RowSign::Instance) ?: RowSign.Linked.takeIf { state.linked },
                RowSign.Locked.takeIf { feature.locked },
            ),
            bar = barOf(Selection.Feature(feature.id)),
            leads = leads,
        )
    }

    private fun pieceLook(row: ListRow, name: String, icon: ImageVector): RowLook = RowLook(
        "PieceRow",
        PIECE_ROW,
        name,
        icon,
        Included,
        hidden = row.stands?.let { session.view.isHidden(session.view.shownBy(it)) },
    )

    /** A half of a blend a cut divided: the blend's own icon, its size at its end, and the link to the blend's size, which unlinks it or links it back. */
    private fun halfLook(row: ListRow.OfHalf): RowLook? {
        val feature = session.part.featureOrNull(row.blend) ?: return null
        return RowLook(
            "HalfRow",
            HALF_ROW,
            row.name,
            iconOf(feature),
            colors.tintOf(feature),
            (feature.definition as? BlendFeature)?.sizeAt(row.at).orEmpty(),
            note = if (row.linked) Language.spoken.linkedToBlend(feature.name) else Language.spoken.itsOwnSize(),
            inactive = feature.suppressed,
            signs = listOf(RowSign.Half(row.blend, row.at, feature.name, row.linked)),
        )
    }

    /** A row of a part not being edited, as the same row looks while it is: read only, with nothing to press but the row. */
    private fun otherPartLook(row: ListRow.InPart): RowLook? {
        val part = session.document.partsById[session.document.sourceOf(row.part)] ?: return null
        return when (val shown = row.row) {
            is ListRow.OfElement -> RowLook(
                "OtherPartRow",
                ELEMENT_ROW,
                shown.element.name,
                Icons.Outlined.Category,
                colors.primary,
                ELEMENT,
            )
            is ListRow.OfVolume -> part.featureOrNull(shown.id)?.let {
                RowLook("OtherPartRow", VOLUME_ROW, it.name, iconOf(it), colors.tintOf(it), kindOf(it), inactive = it.suppressed)
            }
            is ListRow.OfPiece -> RowLook("OtherPartRow", PIECE_ROW, shown.name, Icons.Outlined.ViewInAr, Included)
            is ListRow.OfPieces -> RowLook("OtherPartRow", PIECE_ROW, shown.name, Icons.Outlined.Category, Included)
            else -> null
        }
    }

    /** The colour that says how [row] stands to the row picked at its level: built on by it, or building on it. */
    private fun barOf(row: Selection): Color {
        val part = session.part
        val scope = when (row) {
            is Selection.Feature -> part.featureOrNull(row.id)?.element
            is Selection.Element -> part.elementsById[row.id]?.parent
            else -> null
        }
        return when (session.relations(scope)[row]) {
            RowRelation.BUILT_ON -> colors.primary
            RowRelation.BUILDS_ON -> colors.tertiary
            null -> Color.Unspecified
        }
    }
}

/** All that a row of the elements panel shows, compared by value: a size changed draws it again only where it shows something else. */
internal data class RowLook(
    /** What [PanelWork] counts it as. */
    val counted: String,
    val tag: String,
    val name: String,
    val icon: ImageVector,
    val color: Color = Color.Unspecified,
    val detail: String = "",
    val level: Int = 0,
    val open: Boolean? = null,
    val hidden: Boolean? = null,
    val wrong: String = "",
    val troubled: Boolean = false,
    /** Why it takes no part, as suppressed or waiting for what it acts on: said under its name. */
    val why: String = "",
    val note: String = "",
    val inactive: Boolean = false,
    val hits: List<Int> = emptyList(),
    val signs: List<RowSign> = emptyList(),
    val holds: Boolean = false,
    val bar: Color = Color.Unspecified,
    val edits: Selection? = null,
    val leads: RowLead? = null,
)

/** What a row's marks after its name say it is besides. */
internal sealed interface RowSign {
    data class Instance(val of: String) : RowSign

    data object Linked : RowSign

    data object Locked : RowSign

    data class Imported(val from: DocumentLink, val tip: String) : RowSign

    data class Half(val blend: FeatureId, val at: FaceReference, val name: String, val linked: Boolean) : RowSign
}

/** What the link at a row's end leads to, where the row has nothing of its own to hide. */
internal sealed interface RowLead {
    data class ToFaces(val faces: List<FaceReference>) : RowLead

    data class ToEdited(val by: FeatureId, val faces: List<FaceReference>) : RowLead
}

@Composable
private fun LeadsTo(session: Session, leads: RowLead) = when (leads) {
    // The faces it holds, lit in the viewport and their rows lit, as a press on them there would.
    is RowLead.ToFaces -> IconButton(Icons.Outlined.Link, Language.spoken.showWhatItHolds(), {
        val names = leads.faces.map { it.value }.toSet()
        val found = session.view.shown.faces.filter { key -> !ofAnotherPart(key.body) && key.origins.any { it.value in names } }
        if (found.isNotEmpty()) session.view.select(Selection.Faces(found))
    }, size = IconSize.Small)
    // The features that made the faces it moves, turns, drafts or deletes, as a press on their rows would.
    is RowLead.ToEdited -> IconButton(Icons.Outlined.Link, EDITED_LINK_TITLE, {
        val makers = leads.faces.map { makerOf(FaceName(it.value)) }.distinct().filter { it != leads.by }
        if (makers.isNotEmpty()) session.view.select(rowsOf(makers.map(Selection::Feature)))
    }, Modifier.testTag(EDITED_LINK), IconSize.Small)
}
