package dittocad.ui

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Edge
import com.isycat.compose.ditto.LocalPanelsKept
import com.isycat.compose.ditto.OneOffPanel
import com.isycat.compose.ditto.PanelArea
import com.isycat.compose.ditto.PanelPlaces
import com.isycat.compose.ditto.PanelSpec
import com.isycat.compose.ditto.PropertyRows

/**
 * The panels over a view as they are found while it composes: each adds itself, in no order of its own, as every one has
 * its place ([Panel]). What adds them is composed whole or not at all ([NonRestartableComposable]), so none is ever
 * missing or there twice.
 */
internal class PanelStack {
    val panels = mutableListOf<PanelSpec>()

    /** The panel of the tool open, over the others at the right. */
    var tool: (@Composable () -> Unit)? = null

    /** What takes the keyboard where the inspector is given it: the rows of what is picked, or of the tool open. */
    var keys: FocusRequester? = null

    fun add(
        panel: Panel,
        title: String,
        icon: ImageVector? = null,
        actions: @Composable RowScope.() -> Unit = {},
        scrolls: Boolean = true,
        renames: ((String) -> Unit)? = null,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        check(panels.none { it.key == panel.key }) { "two panels in the place of $panel" }
        panels += PanelSpec(panel.key, title, renames, icon, actions, scrolls = scrolls, content = content)
    }
}

/** The panels of [stack] over the view of [room], where [places] has them. */
@Composable
internal fun StackShown(
    stack: PanelStack,
    places: PanelPlaces,
    room: ViewRoom,
    margins: (Edge) -> PaddingValues,
    modifier: Modifier = Modifier,
) {
    val shown = stack.panels.mapTo(LinkedHashSet()) { it.key }
    SideEffect { if (room.panels != shown) room.panels = shown }
    // dittoCAD keeps the places itself, the same for its parts and its drawings ([PanelLayouts]).
    val last = remember { arrayOf<List<PanelSpec>>(emptyList()) }
    last[0] = stack.panels.asIn(last[0])
    CompositionLocalProvider(LocalPanelsKept provides null) { PanelArea(places, last[0], margins, modifier, stack.tool) }
}

/** These panels, each that is as it was in [last] the same object, so that finding them again composes none of their frames. */
private fun List<PanelSpec>.asIn(last: List<PanelSpec>): List<PanelSpec> {
    val before = last.associateBy { it.key }
    val now = map { panel -> before[panel.key]?.takeIf { it.shows(panel) } ?: panel }
    return if (now.size == last.size && now.indices.all { now[it] === last[it] }) last else now
}

private fun PanelSpec.shows(other: PanelSpec) = title == other.title && onRename === other.onRename && icon == other.icon &&
    actions === other.actions && scrolls == other.scrolls && content === other.content

/**
 * The panel of what is picked, by its [icon] and its name [title], with what marks it, [marks], and its own values. While
 * a feature is open as a tool it is that tool's panel, ending in Cancel and Apply. Where it is of one thing with a name,
 * [named], its heading renames that.
 */
@Composable
@NonRestartableComposable
internal fun PanelStack.MainPanel(
    session: Session,
    title: String,
    icon: ImageVector? = null,
    marks: @Composable RowScope.() -> Unit = {},
    named: Selection? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tool = watched(session) { session.openTool() as? OpenTool.Operation }
    // Headed by the tool, not by what it makes, whose name and look its values may change.
    if (tool != null) return ToolPanel(session, tool, tool.title, watched(session, tool) { tool.iconIn(session) } ?: icon, content)
    val awaiting = watched(session) { session.awaitsItsPick?.let(session.part::featureOrNull)?.let { OpenTool.Operation(it) } }
    if (awaiting != null) {
        return WaitPanel(awaiting.title, watched(session, awaiting) { awaiting.iconIn(session) } ?: icon, session::cancelTool, content)
    }
    val keys = keys
    val renames = remember(session, named) { named?.let(session::renames) }
    add(Panel.INSPECTOR, title, icon, marks, renames = renames) { Tagged(MAIN_PANEL, keys, content) }
}

/** What renames the thing [named] is, in its panel's heading. */
private fun Session.renames(named: Selection): ((String) -> Unit)? = when (named) {
    is Selection.Part -> { name -> renamePart(named.id, name) }
    is Selection.Assembly -> { name -> renameAssembly(named.id, name) }
    is Selection.Element -> { name -> renameElement(named.id, name) }
    is Selection.Feature -> { name -> update(named.id) { it.copy(name = name) } }
    else -> null
}

/** The panel of the tool open: its values, then Cancel and Apply; Apply rests while there is nothing to apply. */
@Composable
@NonRestartableComposable
internal fun PanelStack.ToolPanel(
    session: Session,
    tool: OpenTool,
    title: String,
    icon: ImageVector?,
    content: @Composable ColumnScope.() -> Unit,
) = AskingPanel(title, icon, session::applyTool, session::cancelTool, tool.applies, content)

/** The panel while something waits for a place or a pick that finishes it by itself: Cancel alone ends it. */
@Composable
@NonRestartableComposable
internal fun PanelStack.WaitPanel(title: String, icon: ImageVector?, cancel: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    AskingPanel(title, icon, cancel, null, true, content, Ditto.words.cancel)

@Composable
@NonRestartableComposable
internal fun PanelStack.AskingPanel(
    title: String,
    icon: ImageVector?,
    apply: () -> Unit,
    cancel: (() -> Unit)?,
    applies: Boolean,
    content: @Composable ColumnScope.() -> Unit,
    main: String = Ditto.words.apply,
) {
    val keys = keys
    tool = {
        // The window's keys already apply and cancel the tool, and a size just opened on the model is being typed in.
        OneOffPanel(title, apply, cancel, Modifier.fillMaxWidth().testTag(TOOL_PANEL), main, icon, applies, takesKeys = false) {
            Tagged(TOOL_ROWS, keys, content)
        }
    }
}

/** One group of what belongs to the thing picked, in the place of [panel], headed by its [title], with what adds to it, [actions]. */
@Composable
@NonRestartableComposable
internal fun PanelStack.InspectorSection(
    panel: Panel,
    title: String,
    actions: @Composable RowScope.() -> Unit = {},
    icon: ImageVector? = null,
    content: @Composable ColumnScope.() -> Unit,
) = add(panel, title, icon, actions) { Tagged("$INSPECTOR_SECTION:$title", null, content) }

/** The rows of a panel under a [tag] of theirs, the first of them taking the keyboard given to [keys]. */
@Composable
private fun Tagged(tag: String, keys: FocusRequester?, content: @Composable ColumnScope.() -> Unit) {
    val asked = if (keys == null) Modifier else Modifier.focusRequester(keys).focusGroup()
    PropertyRows(asked.fillMaxWidth().testTag(tag), content = content)
}

/** Marks the rows of what is picked where no tool is open, those of the tool open, and those of each group, by its title. */
const val MAIN_PANEL = "main-panel"
const val TOOL_ROWS = "tool-rows"
const val INSPECTOR_SECTION = "inspector-section"
