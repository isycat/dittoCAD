package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.isycat.compose.components.CommandPalette
import com.isycat.compose.components.HoverTooltip
import com.isycat.compose.components.PaletteItem
import com.isycat.compose.ui.TitleBarWindow
import dittocad.model.document.ElementId
import dittocad.model.evaluation.makerOf
import dittocad.viewport.FaceKey
import kotlin.math.roundToInt
import kotlin.time.Duration

/** Marks the window's content, which has the keyboard whenever no field does. */
const val APP_ROOT = "app-root"

/** The window's content as a focus target, given back the keyboard when a field or the viewport lets it go. */
val LocalHome = staticCompositionLocalOf<FocusRequester?> { null }

/** Marks the status line, and the selection's actions beside it. */
const val STATUS_LINE = "status-line"
const val SELECTION_ACTIONS = "selection-actions"

/**
 * The window's content, the same on every platform: the title bar (the window's own on the desktop, given [window], with
 * the app's [icon]), then what the tab in front shows: a part, its viewport filling the window with the panels floating
 * over it, a start page or the settings. [quit] ends the app once the user has said what becomes of changes not saved.
 */
@Composable
fun App(workspace: Workspace, window: TitleBarWindow? = null, icon: Painter? = null, quit: () -> Unit = {}) {
    val typing = remember(workspace) { { focused: Boolean -> workspace.typing = focused } }
    // Where the keyboard rests when no field has it, so keys reach the keymap from the start and after any field.
    val home = remember { FocusRequester() }
    LaunchedEffect(home) { home.requestFocus() }
    workspace.files?.let { files -> LaunchedEffect(files) { files.serve() } }
    DittoTheme {
        CompositionLocalProvider(LocalTyping provides typing, LocalHome provides home) {
            val keys = Modifier.focusRequester(home).focusable().onKeyEvent { handleKey(workspace, it) }
            Surface(Modifier.fillMaxSize().testTag(APP_ROOT).then(keys), color = MaterialTheme.colorScheme.background) {
                Box {
                    Column(Modifier.fillMaxSize()) {
                        DittoTitleBar(workspace, window, icon)
                        workspace.files?.let { files -> files.failure?.let { reason -> FailureBar(reason) { files.failure = null } } }
                        when (val tab = workspace.shown) {
                            is Tab.Part -> key(tab.session) { PartScreen(workspace, tab.session) }
                            is Tab.Start -> StartPage(workspace, Modifier.weight(1f))
                            Tab.Settings -> SettingsPage(workspace, Modifier.weight(1f))
                        }
                    }
                    if (workspace.paletteOpen) Palette(workspace)
                    workspace.closing?.let { tab -> ClosingDialog(workspace, tab) }
                    if (workspace.quitting) QuittingDialog(workspace, quit)
                }
            }
        }
    }
}

/**
 * Runs the command a key press is bound to, and says whether one ran. While a text field has the keyboard, only keys
 * with Ctrl or Alt reach the keymap, so typing never runs a command.
 */
fun handleKey(workspace: Workspace, event: KeyEvent): Boolean {
    // Ctrl held while a handle waits shows the planes through the origin, to reach one.
    val ctrl = event.key == Key.CtrlLeft || event.key == Key.CtrlRight
    if (ctrl) workspace.front?.view?.reaching?.planes = event.type == KeyEventType.KeyDown
    if (event.type != KeyEventType.KeyDown) return false
    if (workspace.typing && !event.isCtrlPressed && !event.isAltPressed) return false
    return keysOf(event)?.let(workspace::runKeys) == true
}

/**
 * A part as it is worked on: the viewport under everything, the selection's actions beside the selection, the panels
 * floating at the edges with the view cube, the status line along the bottom, and the right button's menu.
 */
@Composable
private fun ColumnScope.PartScreen(workspace: Workspace, session: Session) {
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    LaunchedEffect(session.view.turning) {
        session.view.turning?.let { direction ->
            turnView(session, direction)
            session.view.turning = null
        }
    }
    LaunchedEffect(session.view.spinning != 0) {
        var made = 0
        while (session.view.spinning != made) {
            val quarters = session.view.spinning - made
            spinView(session, quarters)
            made += quarters
        }
        session.view.spinning = 0
    }
    // A name in a value goes to its parameter, opening the inspector where it is folded away.
    val goTo = { name: String ->
        session.goToParameter(name).also { found ->
            if (found) workspace.panels[Panel.INSPECTOR] = workspace.panels[Panel.INSPECTOR].copy(collapsed = false)
        }
    }
    val area = remember { PanelArea() }
    val names = session.document.parameters.map { it.name }.toSet()
    val rowMenu = { inWindow: Offset -> menuAt = inWindow - area.origin }
    CompositionLocalProvider(
        LocalGoToParameter provides goTo,
        LocalPanelArea provides area,
        LocalParameterNames provides names,
        LocalRowMenu provides rowMenu,
    ) {
        PartArea(workspace, session, menuAt) { menuAt = it }
    }
}

/** The part's viewport with its panels, bars and status line, and the right button's menu at [menuAt], which [menu] moves or closes. */
@Composable
private fun ColumnScope.PartArea(workspace: Workspace, session: Session, menuAt: Offset?, menu: (Offset?) -> Unit) {
    val area = LocalPanelArea.current
    BoxWithConstraints(
        Modifier.weight(1f).fillMaxWidth().onGloballyPositioned {
            area.origin = it.positionInWindow()
            area.size = it.size
        },
    ) {
        // A double click on a face opens what made it; on nothing, it goes back up one level of editing in place.
        Viewport(session, menu = menu, opens = { face ->
            if (face != null) {
                open(session, face)
            } else {
                session.view.editing?.let { session.view.enter(session.document.element(it).parent) }
            }
        }, modifier = Modifier.fillMaxSize())
        StartList(workspace, session, Modifier.align(Alignment.Center))
        val cube = workspace.panels.cube
        Row(Modifier.fillMaxSize().padding(PANEL_GAP)) {
            // A panel or the view cube carried out of a column is drawn over the other column.
            val carried = area.moving?.let { workspace.panels[it].side } ?: cube.side?.takeIf { area.cubeSlot != null }
            Side.entries.forEach { side ->
                if (side == Side.RIGHT) Spacer(Modifier.weight(1f))
                PanelColumn(side, workspace.panels, Modifier.zIndex(if (carried == side) 1f else 0f), ends = { top ->
                    if (cube.at(side, top)) PlacedViewCube(session, workspace.panels)
                }) { panel ->
                    PanelFor(panel, workspace, session)
                }
            }
        }
        if (cube.side == null) Box(Modifier.align(cube.alignment).padding(PANEL_GAP)) { PlacedViewCube(session, workspace.panels) }
        CubeSlot()
        FloatingPanels(workspace.panels, maxWidth, maxHeight) { panel -> PanelFor(panel, workspace, session) }
        // What stands at the top's middle stands under the view cube where that is there.
        val underCube = if (cube == CubePlace.TOP_CENTRE) CUBE_SIZE + PANEL_GAP else 0.dp
        val top = Modifier.align(Alignment.TopCenter).padding(top = PANEL_GAP + underCube)
        if (session.view.sketch.feature !=
            null
        ) {
            SketchBar(workspace, session, top)
        } else {
            EditingPath(session, workspace.keymap.keysFor(Commands.BACK), top)
        }
        HeadsUp(session, Modifier.align(Alignment.TopCenter).padding(top = HEADS_UP_TOP + underCube))
        menuAt?.let { at -> ContextMenu(workspace, at) { menu(null) } }
    }
    StatusLine(workspace, session)
}

/**
 * Opens what a double click on [face] reaches: the element of the part, or of the element being edited, that the face
 * was made in, for editing in place; or, for a face made by one of its own features, that feature in the inspector.
 */
private fun open(session: Session, face: FaceKey) {
    val feature = makerOf(face.face.name)
    val element = session.document.childOf(session.view.editing, feature)
    if (element == null) session.view.select(Selection.Feature(feature)) else session.view.enter(element)
}

/**
 * Where editing in place is, at the top of the viewport: the part, then each element down to the one being edited, a
 * click on any going back to it, and a button that goes back up one, as [keys] do.
 */
@Composable
private fun EditingPath(session: Session, keys: String?, modifier: Modifier) {
    val editing = session.view.editing ?: return
    val document = session.document
    val path = (listOf(editing) + document.ancestors(editing)).reversed()
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = BAR_SHADOW,
        modifier = modifier.testTag(EDITING_PATH),
    ) {
        Row(Modifier.padding(start = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Crumb(PART, current = false) { session.view.enter(null) }
            path.forEach { id ->
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    null,
                    Modifier.size(PATH_ARROW),
                    tint = MaterialTheme.colorScheme.outline,
                )
                Crumb(document.element(id).name, current = id == editing) { session.view.enter(id) }
            }
            val up = document.element(editing).parent?.let { document.element(it).name } ?: PART
            PanelButton(Icons.Outlined.Close, "Back to $up" + keys?.let { " ($it)" }.orEmpty()) {
                session.view.enter(document.element(editing).parent)
            }
        }
    }
}

@Composable
private fun Crumb(text: String, current: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (current) colors.onSurface else colors.primary,
        modifier = Modifier.clip(
            MaterialTheme.shapes.small,
        ).clickable(enabled = !current, onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
    )
}

/**
 * The open sketch's tools at the top of the viewport: its name, each drawing tool with its keys, the one drawing lit,
 * how defined the sketch is, and the ways out: sweeping it, or finishing.
 */
@Composable
private fun SketchBar(workspace: Workspace, session: Session, modifier: Modifier) {
    val mode = session.view.sketch
    val feature = mode.feature ?: return
    val solved = session.evaluation.sketches[feature]
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerHigh,
        shadowElevation = BAR_SHADOW,
        modifier = modifier.testTag(SKETCH_BAR),
    ) {
        Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                session.document.feature(feature).name,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            SketchTool.entries.forEach { tool ->
                val keys = workspace.keymap.keysFor(SketchCommands.toolCommand(tool))?.let { " ($it)" }.orEmpty()
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (mode.tool ==
                        tool
                    ) {
                        colors.secondaryContainer
                    } else {
                        Color.Transparent
                    },
                ) {
                    PanelButton(SketchCommands.toolIcon(tool), tool.title + keys) { mode.use(tool) }
                }
            }
            val state = when {
                solved == null -> "not solved"
                solved.conflicting.isNotEmpty() -> "conflict"
                solved.freedom.count == 0 -> "fully defined"
                else -> "${solved.freedom.count} free"
            }
            Caption(state, Modifier.padding(horizontal = 10.dp))
            TextButton(onClick = { session.extrudeSketch(feature) }) { Text("Extrude") }
            TextButton(onClick = { mode.open(null) }) { Text("Finish") }
        }
    }
}

/** Marks the open sketch's tools. */
const val SKETCH_BAR = "sketch-bar"

/** Marks where editing in place is, at the top of the viewport. */
const val EDITING_PATH = "editing-path"

@Composable
private fun ColumnScope.PanelFor(panel: Panel, workspace: Workspace, session: Session) {
    val share = Modifier.weight(1f, fill = false)
    when (panel) {
        // Titled by what it shows: the part's name is on its tab, and where editing in place is, in the path above.
        Panel.ELEMENTS -> FloatingPanel(panel, workspace.panels, share) { ElementsContent(session) }
        Panel.INSPECTOR -> FloatingPanel(
            panel,
            workspace.panels,
            share,
            title = inspectorTitle(session, session.view.selection),
            heading = faceHeading(session),
        ) {
            InspectorContent(session)
        }
    }
}

/**
 * The status line: whether the part evaluated and how long that took, or its first problem, which a click selects;
 * the selection in words; and at its very end, the view menu.
 */
@Composable
private fun StatusLine(workspace: Workspace, session: Session) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().height(
            STATUS_HEIGHT,
        ).background(colors.surfaceContainerLow).padding(start = 16.dp, end = 4.dp).testTag(STATUS_LINE),
    ) {
        Status(session, Modifier.align(Alignment.CenterStart).fillMaxWidth(STATUS_SHARE))
        SelectionActions(workspace, Modifier.align(Alignment.Center))
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
            ViewMenu(workspace)
        }
    }
}

/** Whether the part evaluated and how long that took, or its first problem, which a click selects; and the selection in words. */
@Composable
private fun Status(session: Session, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val problems = session.evaluation.problems
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (session.evaluating) {
            CircularProgressIndicator(Modifier.size(STATUS_SPINNER), strokeWidth = 1.5.dp, color = colors.primary)
        } else {
            Box(Modifier.size(STATUS_DOT).background(if (problems.isEmpty()) Included else colors.error, CircleShape))
        }
        val first = problems.firstOrNull()
        val state = when {
            session.evaluating -> "Evaluating; the last result is shown until it is done"
            first == null -> "Evaluated in ${duration(session.evaluationTime)}"
            else -> "${problems.size} ${if (problems.size == 1) "problem" else "problems"}: ${first.message}"
        }
        Text(
            state,
            style = MaterialTheme.typography.bodySmall,
            color = if (first == null) colors.onSurfaceVariant else colors.error,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp).then(
                first?.feature?.let { feature -> Modifier.clickable { session.view.select(Selection.Feature(feature)) } } ?: Modifier,
            ),
        )
        describe(session, session.view.selection)?.let { Caption(" · $it", Modifier.padding(start = 4.dp)) }
    }
}

/**
 * The selection's actions, in the middle of the status line: below the viewport, never over the model, each with its
 * keys in its tooltip. They are the keys' second way in, not where work happens.
 */
@Composable
private fun SelectionActions(workspace: Workspace, modifier: Modifier) {
    val actions = workspace.commands.filter { it.forSelection && it.available(workspace) }
    Row(modifier.testTag(SELECTION_ACTIONS), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        actions.forEach { command ->
            val keys = workspace.keymap.keysFor(command.id)?.let { " ($it)" }.orEmpty()
            val icon = checkNotNull(command.icon) { "${command.id} is offered by the selection without an icon" }
            HoverTooltip(tooltip = { Tip(command.title + keys) }) {
                IconButton(onClick = { workspace.runCommand(command.id) }, modifier = Modifier.size(ACTION_BUTTON)) {
                    Icon(icon, command.title + keys, Modifier.size(ACTION_ICON), tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

/** A short duration in whole milliseconds, which is as fine as the status line needs. */
private fun duration(time: Duration): String = time.inWholeMilliseconds.let { if (it == 0L) "under 1 ms" else "$it ms" }

/** The right button's menu at [at]: the selection's actions first, then the view's, then what can be added. */
@Composable
private fun ContextMenu(workspace: Workspace, at: Offset, close: () -> Unit) {
    val groups = listOf(
        workspace.commands.filter { it.forSelection && it.available(workspace) },
        listOf(Commands.FRAME_ALL, Commands.SHOW_ALL, Commands.CLEAR_SELECTION).map { id -> workspace.commands.first { it.id == id } },
        listOf(Commands.ADD_BOX, Commands.ADD_CYLINDER).map { id -> workspace.commands.first { it.id == id } },
    ).filter { it.isNotEmpty() }
    Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }) {
        DropdownMenu(expanded = true, onDismissRequest = close) {
            groups.forEachIndexed { index, group ->
                if (index > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                group.forEach { CommandMenuItem(workspace, it, close) }
            }
        }
    }
}

/** Why an open or save did not happen, across the top of the window until dismissed. */
@Composable
private fun FailureBar(reason: String, dismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().background(colors.errorContainer).padding(start = 16.dp, end = 4.dp).testTag(FAILURE_BAR),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(reason, style = MaterialTheme.typography.bodyMedium, color = colors.onErrorContainer, modifier = Modifier.weight(1f))
        PanelButton(Icons.Outlined.Close, "Dismiss", onClick = dismiss)
    }
}

/** Asks what becomes of a part's changes before its tab closes: saved first, lost, or the tab kept open. */
@Composable
private fun ClosingDialog(workspace: Workspace, tab: Tab.Part) {
    val files = workspace.files
    Confirmation("Save the changes to ${tab.session.title}?", "Closing its tab without saving loses them.", { workspace.closing = null }) {
        TextButton(onClick = { workspace.closing = null }) { Text("Cancel") }
        TextButton(onClick = { workspace.close(tab) }) { Text("Close without saving") }
        if (files != null) {
            Button(onClick = {
                workspace.closing = null
                files.request(FileRequest.Save(tab.session, ask = false, thenClose = true))
            }) { Text("Save") }
        }
    }
}

/** Asks before the window closes on parts with changes not saved. */
@Composable
private fun QuittingDialog(workspace: Workspace, quit: () -> Unit) {
    val unsaved = workspace.parts.filter { it.dirty }.joinToString { it.title }
    Confirmation("Quit with changes not saved?", "Changes to $unsaved are lost if you quit now.", { workspace.quitting = false }) {
        TextButton(onClick = { workspace.quitting = false }) { Text("Cancel") }
        Button(onClick = quit) { Text("Quit without saving") }
    }
}

/** A question over the dimmed window, with its [answers]; a click outside it or Escape [dismiss]es it. */
@Composable
private fun Confirmation(question: String, detail: String, dismiss: () -> Unit, answers: @Composable RowScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Box(
        Modifier.fillMaxSize()
            .background(colors.scrim.copy(alpha = SCRIM))
            .pointerInput(Unit) { detectTapGestures { dismiss() } }
            .focusRequester(focus)
            .onPreviewKeyEvent { event ->
                val escape = event.type == KeyEventType.KeyDown && event.key == Key.Escape
                if (escape) dismiss()
                escape
            }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colors.surfaceContainerHigh,
            shadowElevation = DIALOG_SHADOW,
            modifier = Modifier.widthIn(max = DIALOG_WIDTH).testTag(CONFIRMATION).pointerInput(Unit) { detectTapGestures { } },
        ) {
            Column(Modifier.padding(24.dp)) {
                Text(question, style = MaterialTheme.typography.titleMedium)
                Text(
                    detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    content = answers,
                )
            }
        }
    }
}

/** Marks the bar that says why a file could not be opened or saved, and the questions asked over the window. */
const val FAILURE_BAR = "failure-bar"
const val CONFIRMATION = "confirmation"

/** Every command, those not available now greyed out, the selection's actions first, each with its menu, icon and keys. */
@Composable
private fun Palette(workspace: Workspace) {
    val (forSelection, rest) = workspace.commands.partition { it.forSelection && it.available(workspace) }
    val items = (forSelection + rest).map { command ->
        PaletteItem(
            command.title,
            detail = command.category,
            icon = command.icon,
            shortcut = workspace.keymap.keysFor(command.id),
            enabled = command.available(workspace),
        ) { workspace.runCommand(command.id) }
    }
    val found = workspace.front?.let(::partItems).orEmpty()
    CommandPalette(items + found, onDismiss = {
        workspace.paletteOpen = false
    }, placeholder = "Search commands, elements, features and parameters")
}

/**
 * What of [session]'s part the palette finds by name: its elements and features, which it selects, leaving an element
 * open in place when what is chosen is outside it, and its parameters, which it shows in the part's inspector.
 */
private fun partItems(session: Session): List<PaletteItem> {
    val document = session.document
    val view = session.view
    fun reach(element: ElementId?) {
        val open = view.editing
        if (open != null && (element == null || element !in document.within(open))) view.enter(null)
    }
    val elements = document.elements.map { element ->
        PaletteItem(element.name, detail = "Element", kind = "Element", icon = Icons.Outlined.Category, verb = "selects") {
            reach(element.id)
            view.select(Selection.Element(element.id))
        }
    }
    val features = document.features.map { feature ->
        val inside = feature.element?.let { " in ${document.element(it).name}" }.orEmpty()
        PaletteItem(feature.name, detail = kindOf(feature) + inside, kind = "Feature", icon = Icons.Outlined.Layers, verb = "selects") {
            reach(feature.element)
            view.select(Selection.Feature(feature.id))
        }
    }
    val values = session.evaluation.parameters.inScope
    val parameters = document.parameters.map { parameter ->
        val value = values[parameter.name]?.let { " = $it" }.orEmpty()
        PaletteItem(parameter.name, detail = parameter.expression + value, kind = "Parameter", icon = Icons.Outlined.Tune, verb = "shows") {
            view.enter(null)
        }
    }
    return elements + features + parameters
}

private val STATUS_HEIGHT = 40.dp

// The share of the status line its words may take, so they never run under the actions in its middle.
private const val STATUS_SHARE = 0.38f

// Where the heads-up readout sits: at the very top of the viewport.
private val HEADS_UP_TOP = 6.dp
private val DIALOG_WIDTH = 460.dp
private val DIALOG_SHADOW = 12.dp
private const val SCRIM = 0.45f
private val STATUS_DOT = 8.dp
private val STATUS_SPINNER = 10.dp
private val ACTION_BUTTON = 34.dp
private val ACTION_ICON = 20.dp
private val BAR_SHADOW = 6.dp
private val PATH_ARROW = 18.dp
