package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.ReferenceField
import dittocad.model.document.BlendFeature
import dittocad.model.document.FaceReference
import dittocad.model.evaluation.Names

/** Marks the field of an open tool's panel that says how much it has picked, its button letting go of all of it. */
const val TOOL_PICKED = "tool-picked"

/** Marks the list of what the open tool has picked. */
const val TOOL_PICKS = "tool-picks"

/** What the button that lets go of a tool's picks is called, as its tooltip says. */
val CLEAR_PICKS_TITLE: String get() = Language.spoken.clearPicks()

/** One thing picked for the open tool: how it is [named], and what [lets] go of it alone. */
internal class ToolPick(val named: String, val lets: () -> Unit)

/**
 * What was picked for the open tool to work on, for every tool that works on picked geometry, the same way (owner,
 * 2026-11-20): a construction tool's or a waiting tool's picks, a fillet's or chamfer's edges, faces and volumes. Null
 * where the tool open picks nothing it can let go of.
 */
internal fun Session.toolPicks(): List<ToolPick>? = when (val tool = openTool()) {
    is OpenTool.Construct, is OpenTool.Awaiting -> {
        val picked = view.selection.singles()
        picked.map { one ->
            ToolPick(describe(this, one).orEmpty()) {
                view.select(selectionOf(picked - one))
                constructPicked()
            }
        }
    }
    is OpenTool.Operation -> (definitionOf(tool.feature) as? BlendFeature)?.let { blend ->
        val faceNamed = { face: FaceReference -> Names.ofFace(part, face.value, evaluation) }
        val letsGo = { input: Input -> { toggleInput(tool.feature, input) } }
        blend.edgesNamed.map {
            ToolPick(Language.spoken.edgeBetweenAnd(faceNamed(it.first), faceNamed(it.second)), letsGo(Input.Edge(it)))
        } +
            blend.faces.map { ToolPick(faceNamed(it), letsGo(Input.Face(it))) } +
            blend.bodies.map { ToolPick(bodyName(this, it.value), letsGo(Input.Volume(it))) }
    }
    else -> null
}

/** Each thing it picks, alone. */
private fun Selection.singles(): List<Selection> = items.flatMap { item ->
    when (item) {
        Selection.Empty -> emptyList()
        is Selection.Faces -> item.faces.map { Selection.Faces(listOf(it)) }
        is Selection.Edges -> item.edges.map { Selection.Edges(listOf(it)) }
        is Selection.Vertices -> item.vertices.map { Selection.Vertices(listOf(it)) }
        is Selection.Regions -> item.regions.map { Selection.Regions(item.sketch, listOf(it)) }
        is Selection.Mixed -> item.faces.map { Selection.Faces(listOf(it)) } + item.edges.map { Selection.Edges(listOf(it)) } +
            item.vertices.map { Selection.Vertices(listOf(it)) } + item.datums.map(Selection::Feature)
        else -> listOf(item)
    }
}

/** [singles] picked together, as clicks on them one after another pick them. */
private fun selectionOf(singles: List<Selection>): Selection {
    val faces = singles.filterIsInstance<Selection.Faces>().flatMap { it.faces }
    val edges = singles.filterIsInstance<Selection.Edges>().flatMap { it.edges }
    val vertices = singles.filterIsInstance<Selection.Vertices>().flatMap { it.vertices }
    val others = singles.filter { it !is Selection.Faces && it !is Selection.Edges && it !is Selection.Vertices }
    return when {
        others.size == singles.size -> rowsOf(singles.filter { it !is Selection.Regions } + regionsOf(singles))
        faces.size == singles.size -> Selection.Faces(faces)
        edges.size == singles.size -> Selection.Edges(edges)
        vertices.size == singles.size -> Selection.Vertices(vertices)
        else -> Selection.Mixed(faces, edges, vertices, others.filterIsInstance<Selection.Feature>().map { it.id })
    }
}

/** The regions among [singles], those of one sketch together. */
private fun regionsOf(singles: List<Selection>): List<Selection> = singles.filterIsInstance<Selection.Regions>().groupBy { it.sketch }
    .map { (sketch, regions) -> Selection.Regions(sketch, regions.flatMap { it.regions }) }

/**
 * Lets go of everything the open tool has picked, and leaves it open to pick again: nothing picked is a state a tool
 * passes through, as 0 is for a size (owner, 2026-11-20). One change, undone as one.
 */
fun Session.clearToolPicks() {
    when (val tool = openTool()) {
        is OpenTool.Construct -> {
            view.select(Selection.Empty)
            constructPicked()
        }
        is OpenTool.Awaiting -> view.select(Selection.Empty)
        is OpenTool.Operation -> update(tool.feature) { feature ->
            (feature.definition as? BlendFeature)?.let {
                feature.copy(definition = it.copy(edges = emptyList(), chains = emptyList(), faces = emptyList(), bodies = emptyList()))
            } ?: feature
        }
        else -> Unit
    }
}

/**
 * What is picked for the open tool, with a small × that lets go of all of it without closing it, and opened a list that
 * lets go of one; and in a tool that picks edges, how a click on one picks. Nothing where no tool picks.
 */
@Composable
internal fun PickRows(session: Session) {
    val named = watched(session) { session.toolPicks()?.map { it.named } }
    if (named != null) {
        var listed by remember { mutableStateOf(false) }
        PropertyRow(Language.spoken.picked()) {
            Box(Modifier.weight(1f)) {
                ReferenceField(
                    if (named.size > 1) Language.spoken.countPicked(named.size) else named.singleOrNull(),
                    { listed = named.isNotEmpty() },
                    Language.spoken.picked(),
                    Modifier.fillMaxWidth().testTag(TOOL_PICKED),
                    placeholder = Language.spoken.clickOnTheModel(),
                    // It takes what is clicked on the model for as long as the tool is open.
                    open = true,
                    onClear = (session::clearToolPicks).takeIf { named.isNotEmpty() },
                )
                if (listed) {
                    OpenMenu({ listed = false }, TOOL_PICKS) {
                        named.mapIndexed { at, name ->
                            MenuItem(name, Icons.Outlined.Close) { session.toolPicks()?.getOrNull(at)?.lets?.invoke() }
                        }
                    }
                }
            }
        }
    }
    if (watched(session) { session.picksEdges }) {
        OnOffRow(SELECT_TANGENT, session.view.selectTangentEdges, { session.view.selectTangentEdges = it }, tip = SELECT_TANGENT_TIP)
    }
}
