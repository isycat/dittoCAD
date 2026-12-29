package dittocad.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The inspector of [session] alone, in the column its panels stand in. */
@Composable
internal fun InspectorContent(session: Session) = CompositionLocalProvider(LocalOpening provides inspectorOpening(session)) {
    PanelsAlone { InspectorPanels(session) }
}

/** The panels that [add] adds, alone over nothing, their column [width] wide. */
@Composable
internal inline fun PanelsAlone(width: Dp = 300.dp, add: @Composable PanelStack.() -> Unit) {
    val stack = PanelStack()
    stack.add()
    StackShown(stack, remember { dittoPanels("width|Right|${width.value}") }, remember { ViewRoom() }, { PaddingValues(0.dp) })
}

/** Something in the inspector: the rows of one of its panels, or of the tool open. */
internal fun inInspector(): SemanticsMatcher = hasAnyAncestor(
    SemanticsMatcher("a panel of the inspector") { node ->
        node.config.getOrNull(SemanticsProperties.TestTag)?.let {
            it == MAIN_PANEL || it == TOOL_PANEL || it.startsWith(INSPECTOR_SECTION)
        } ==
            true
    },
)

/** Where [panel] is drawn over the front tab of [workspace]. */
internal fun Workspace.at(panel: Panel): Rect = checkNotNull(panels.bounds(panel)) { "$panel does not show" }

/** The middle of [panel]'s heading, on its name. */
internal fun Workspace.headingOf(panel: Panel): Offset = at(panel).let { Offset(it.left + HEADING_NAME, it.top + HEADING_MIDDLE) }

/** A click on [panel]'s heading. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.pressHeading(workspace: Workspace, panel: Panel) {
    val at = workspace.headingOf(panel)
    onAllNodes(isRoot())[0].performMouseInput { click(at) }
    waitForIdle()
}

/** [panel] carried by its heading until the pointer is at [to], and let go where [drops]. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.carry(workspace: Workspace, panel: Panel, to: Offset, drops: Boolean = true) {
    val from = workspace.headingOf(panel)
    onAllNodes(isRoot())[0].performMouseInput {
        moveTo(from)
        press()
        (1..CARRY_STEPS).forEach { moveTo(from + (to - from) * (it / CARRY_STEPS.toFloat())) }
        if (drops) release()
    }
    waitForIdle()
}

/** Every panel folded, so that nothing on the model stands under one, whatever the window's size. */
internal fun Workspace.foldPanels() = Panel.entries.forEach { panels.fold(it, true) }

private const val HEADING_NAME = 40f
private const val HEADING_MIDDLE = 18f
private const val CARRY_STEPS = 6
