// It walks the edges of solids where they stand, answering keys ([InPart]).
@file:OptIn(InPart::class)

package dittocad.ui

import androidx.compose.runtime.Composable
import dittocad.kernel.blend.Blends
import dittocad.kernel.topology.Edge
import dittocad.model.document.BlendFeature
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.EdgeKey
import dittocad.viewport.InPart
import dittocad.viewport.keyOf

/**
 * "Select tangent edges" (owner, 2026-11-20): with it on, a click on an edge in a tool that picks edges picks every edge
 * that edge runs on into smoothly with it, through corners where they carry on tangent. It acts only on the click: what
 * is picked already stays as it is when it is switched, and switching it is no edit, so undo and redo pass it by.
 */
const val SELECT_TANGENT = "Select tangent edges"
const val SELECT_TANGENT_TIP = "A click on an edge also picks the edges it runs on into smoothly. Edges already picked stay as they are."

/** Whether the tool open picks edges: a fillet or a chamfer waiting for its picks, or a blend open in its edit context. */
internal val Session.picksEdges: Boolean get() = when (val tool = openTool()) {
    is OpenTool.Operation -> definitionOf(tool.feature) is BlendFeature
    is OpenTool.Awaiting -> tool.tool.command.id.let { it == Commands.FILLET || it == Commands.CHAMFER }
    else -> false
}

/**
 * The edges a click on [key] picks: with "Select tangent edges" on in a tool that picks edges, [key] and every edge of
 * its volume as shown that it runs on into smoothly, short of the faces blend [own] made; else [key] alone.
 */
internal fun Session.edgesClicked(key: EdgeKey, own: FeatureId? = null): List<EdgeKey> {
    if (!view.selectTangentEdges || !picksEdges) return listOf(key)
    val shown = view.shown.body(key.body)?.body ?: return listOf(key)
    val faces = { edge: Edge -> shown.facesOn(edge).map { it.name }.toSet() }
    // In a blend's edit context, the run stops at the blend's own rounds: what lies past them is not what was clicked.
    val joins = { edge: Edge -> own == null || faces(edge).none { makerOf(it) == own } }
    return Blends.tangentEdges(shown, listOf(key.edge), joins).map { edge ->
        if (edge ==
            key.edge
        ) {
            key
        } else {
            view.shown.keyOf(key.body, edge, faces(edge))
        }
    }
}

/**
 * The edges a click on [key] picks, as the pointer over it lights them: in a blend's edit context, its run short of the
 * blend's own rounds, as the click adds it ([edgesClicked]).
 */
fun Session.edgesUnder(key: EdgeKey): List<EdgeKey> =
    edgesClicked(key, view.inContext?.feature?.takeIf { definitionOf(it) is BlendFeature })

/** The switch for "Select tangent edges", in a tool that picks edges. */
@Composable
internal fun TangentPickSwitch(session: Session) {
    TippedSwitch(SELECT_TANGENT, SELECT_TANGENT_TIP, session.view.selectTangentEdges) { session.view.selectTangentEdges = it }
}
