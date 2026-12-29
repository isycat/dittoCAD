package dittocad.desktop

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import dittocad.ui.NUMBER_FIELD
import dittocad.ui.OVERLAP_THRESHOLD
import dittocad.ui.Selection

internal const val LABELS_WHOLE_CHECK = "labels-whole"

/**
 * `labels-whole`: a new document, looked at whole with nothing picked, the inspector kept for nothing picked (a setting),
 * so it shows the document's rows. No text of the inspector is cut short, the overlap warning threshold's label among
 * them; its value and
 * the decimals' end at the same place.
 */
internal fun UiRun.labelsWhole(): String {
    val (session, _) = boxDocument()
    // With nothing picked, the inspector shows only where the settings keep it for nothing picked too, as here.
    step("the document looked at whole, nothing picked, the inspector kept") {
        workspace.places.inspectorAlways(true)
        session.view.enterPart(null)
        session.view.select(Selection.Empty)
    }
    val threshold = "$NUMBER_FIELD:$OVERLAP_THRESHOLD"
    if (!settles("the document's rows shown") { nodesTagged(threshold).isNotEmpty() }) {
        fail("$name: the inspector shows no $OVERLAP_THRESHOLD")
    }
    val cut = step("reading the inspector's texts") { inspectorNodes().filter(::cutShort).map(::textOf) }
    if (cut.isNotEmpty()) fail("$name: cut short in the inspector: $cut")
    if (step("finding the label") { inspectorNodes().none { textOf(it) == OVERLAP_THRESHOLD } }) {
        fail("$name: the label $OVERLAP_THRESHOLD is not shown whole")
    }
    val box = step("measuring the value") { nodesTagged(threshold).first().boundsInRoot }
    val decimals = step("measuring the decimals") { nodesTagged("$NUMBER_FIELD:$DECIMALS_NAME").firstOrNull()?.boundsInRoot }
        ?: fail("$name: the inspector shows no $DECIMALS_NAME")
    if (kotlin.math.abs(box.right - decimals.right) > 1f) {
        fail("$name: the threshold's value ends at ${box.right}, the decimals at ${decimals.right}: not both at the row's end")
    }
    return "no text of the document's inspector cut short; the threshold's value ${box.width} wide at the row's end, " +
        "with the decimals"
}

/** Whether [node]'s text is cut short: ellipsized, or a line running past the width it was given. */
private fun cutShort(node: SemanticsNode): Boolean {
    val layouts = mutableListOf<TextLayoutResult>()
    node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
    return layouts.any { laid -> (0 until laid.lineCount).any { laid.isLineEllipsized(it) || laid.getLineRight(it) > laid.size.width + 1 } }
}

private fun textOf(node: SemanticsNode): String = node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()

private const val DECIMALS_NAME = "Decimals"
