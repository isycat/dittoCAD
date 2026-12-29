package dittocad.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.toSize
import com.isycat.compose.ditto.Edge
import dittocad.ui.Panel
import dittocad.ui.TOOL_PANEL
import dittocad.ui.bounds

/** Where the inspector's panels stand, one for each group of what is picked, and the tool's. */
internal fun UiRun.inspectorPanels(): List<Rect> = nodesTagged(TOOL_PANEL).take(1).map { it.boundsInRoot } +
    Panel.entries.filter { it.side == Edge.Right }.mapNotNull(workspace.panels::bounds)

/** Every node shown in the inspector's panels, their headings' among them. */
internal fun UiRun.inspectorNodes(): List<SemanticsNode> = inspectorPanels().let { panels ->
    nodes.filter { node -> panels.any { node.layoutInfo.isPlaced && it.contains(Rect(node.positionInRoot, node.size.toSize()).center) } }
}

/** Where the first text of the inspector that reads [text] is, to be read within a [UiRun.step]; null where none does. */
internal fun UiRun.inspectorText(text: String): Rect? = inspectorNodes()
    .firstOrNull { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { shown -> shown.text == text } }
    ?.boundsInRoot

/** The texts the inspector shows, top to bottom. */
internal fun UiRun.inspectorTexts(): List<String> = step("reading the inspector") {
    inspectorNodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
}
