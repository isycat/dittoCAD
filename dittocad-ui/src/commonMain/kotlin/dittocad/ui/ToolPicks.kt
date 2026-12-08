package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import dittocad.model.document.BlendFeature

/** Marks the button in an open tool's panel that lets go of everything it has picked. */
const val CLEAR_PICKS = "clear-picks"

/** What the button that lets go of a tool's picks is called, as its tooltip says. */
val CLEAR_PICKS_TITLE: String get() = Language.spoken.clearPicks()

/**
 * How many things the open tool works on were picked for it, for every tool that works on picked geometry, the same
 * way (owner, 2026-11-20): a construction tool's or a waiting tool's picks, a fillet's or chamfer's edges, faces and
 * volumes. Null where the tool open picks nothing it can let go of.
 */
internal fun Session.toolPicks(): Int? = when (val tool = openTool()) {
    is OpenTool.Construct, is OpenTool.Awaiting -> view.selection.takeIf { it != Selection.Empty }?.items?.size ?: 0
    is OpenTool.Operation -> (tool.feature.let(::definitionOf) as? BlendFeature)?.let {
        it.edgesNamed.size + it.faces.size +
            it.bodies.size
    }
    else -> null
}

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

/** How many are picked for the open tool and, beside, a small × that lets go of them all without closing it. */
@Composable
internal fun ToolPicksRow(session: Session) {
    val picks = watched(session) { session.toolPicks() } ?: return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Caption(if (picks == 1) Language.spoken.t1Picked2() else "$picks picked")
        InspectorAction(
            CLEAR_PICKS_TITLE,
            Icons.Outlined.Close,
            enabled = picks > 0,
            worded = false,
            modifier = Modifier.testTag(CLEAR_PICKS),
        ) { session.clearToolPicks() }
    }
}
