package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.isycat.compose.components.CommandPalette
import com.isycat.compose.components.DialogAnswer
import com.isycat.compose.components.PaletteItem
import com.isycat.compose.components.SlimDialog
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
    // Whatever held the keyboard and went, as a closed palette or menu does, leaves it home, never with nothing.
    var held by remember { mutableStateOf(false) }
    LaunchedEffect(held) { if (!held) home.requestFocus() }
    workspace.files?.let { files -> LaunchedEffect(files) { files.serve() } }
    // The code theme is made once, as the window opens, and again only when another is chosen.
    LaunchedEffect(workspace.codeThemes) { workspace.codeThemes.load() }
    DittoTheme {
        CompositionLocalProvider(
            LocalTyping provides typing,
            LocalHome provides home,
            LocalCodeTheme provides workspace.codeThemes.theme,
            LocalOrdering provides workspace.ordering,
        ) {
            val keys = Modifier.onFocusChanged { held = it.hasFocus }.focusRequester(home).focusable()
                .onKeyEvent { handleKey(workspace, it) }
            val sideButtons = Modifier.pointerInput(workspace) { stepOnSideButtons(workspace) }
            Surface(Modifier.fillMaxSize().testTag(APP_ROOT).then(keys).then(sideButtons), color = MaterialTheme.colorScheme.background) {
                Box {
                    Column(Modifier.fillMaxSize()) {
                        DittoTitleBar(workspace, window, icon)
                        when (val tab = workspace.shown) {
                            is Tab.Part -> key(tab.session) { PartScreen(workspace, tab.session) }
                            is Tab.Start -> StartPage(workspace, Modifier.weight(1f))
                            Tab.Settings -> SettingsPage(workspace, Modifier.weight(1f))
                        }
                    }
                    // A part's tab shows its notice over its model, clear of what stands at its foot; the others here.
                    val shown = workspace.shown
                    if (shown !is Tab.Part) NoticeBanner(workspace, shown, Modifier.align(Alignment.BottomCenter).padding(NOTICE_MARGIN))
                    if (workspace.paletteOpen) Palette(workspace)
                    workspace.closing?.let { tab -> ClosingDialog(workspace, tab) }
                    if (workspace.quitting) QuittingDialog(workspace, quit)
                }
            }
        }
    }
}

/**
 * The mouse's back and forward buttons, pressed anywhere in the window, step back and forward through where the user has
 * been, as the keys bound to the same commands do; nothing under the pointer sees the press.
 */
@OptIn(ExperimentalComposeUiApi::class)
private suspend fun PointerInputScope.stepOnSideButtons(workspace: Workspace) = awaitPointerEventScope {
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val command = when (event.button.takeIf { event.type == PointerEventType.Press }) {
            PointerButton.Back -> Commands.PREVIOUS
            PointerButton.Forward -> Commands.NEXT
            else -> continue
        }
        workspace.runCommand(command)
        event.changes.forEach { it.consume() }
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
    // A size typed while a sketch tool draws takes the keys it types first.
    return workspace.front?.let { typedSize(it, event) } == true || keysOf(event)?.let(workspace::runKeys) == true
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
            turnView(session, direction, session.view.turningRight)
            session.view.turning = null
            session.view.turningRight = null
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
    val names = (session.part.parameters + session.document.parameters).map { it.name }.toSet()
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
        // A double click on a face opens what made it; on nothing, it goes back up one level: out of the element being
        // edited in place, or out of the part to the document as a whole.
        Viewport(session, menu = menu, opens = { face ->
            when {
                face != null -> open(session, face)
                !session.view.inPart -> Unit
                session.view.operation != null -> session.view.enter(session.view.editing)
                else -> session.view.editing?.let { session.view.enter(session.part.element(it).parent) } ?: session.view.enterPart(null)
            }
        }, modifier = Modifier.fillMaxSize())
        StartList(workspace, session, Modifier.align(Alignment.Center))
        val (cube, bar) = workspace.panels.cube to workspace.panels.bar
        // How wide what stands at the bottom's middle is, so the status at the left's foot ends before it.
        var footMiddle by remember { mutableStateOf(0.dp) }
        val density = LocalDensity.current
        val wide = maxWidth
        // What stands at an edge's end: the view cube and the action bar, the one the user put there at the edge.
        val cubeFirst = workspace.panels.cubeAtEdge
        val anchored = @Composable { side: Side?, top: Boolean ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(PANEL_GAP)) {
                val cubeHere = cube.at(side, top)
                if (cubeHere && cubeFirst == top) PlacedViewCube(session, workspace.panels)
                if (bar.at(side, top)) DockedActionBar(workspace, session)
                if (cubeHere && cubeFirst != top) PlacedViewCube(session, workspace.panels)
            }
        }
        Row(Modifier.fillMaxSize().padding(PANEL_GAP)) {
            // A panel, the view cube or the action bar carried out of a column is drawn over the other column.
            val carried = area.moving?.let { workspace.panels[it].side } ?: area.anchorSlot?.from
            Side.entries.forEach { side ->
                if (side == Side.RIGHT) Spacer(Modifier.weight(1f))
                PanelColumn(
                    side,
                    workspace.panels,
                    Modifier.zIndex(if (carried == side) 1f else 0f),
                    top = { anchored(side, true) },
                    // No status bar (owner report 229): the status floats at the left's foot, the view menu at the right's.
                    bottom = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(PANEL_GAP)) {
                            anchored(side, false)
                            // Standing over the model, so what is written on it keeps clear of them as of the panels.
                            val standing = standingOver(area, "foot:$side") { true }
                            if (side == Side.LEFT) {
                                FloatingStatus(session, standing.widthIn(max = ((wide - footMiddle) / 2 - PANEL_GAP).coerceAtLeast(0.dp)))
                            } else {
                                ViewMenu(workspace, standing)
                            }
                        }
                    },
                ) { panel -> PanelFor(panel, workspace, session) }
            }
        }
        listOf(true, false).forEach { top ->
            val measured = if (top) Modifier else Modifier.onSizeChanged { footMiddle = with(density) { it.width.toDp() } }
            Box(Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter).then(measured).padding(PANEL_GAP)) {
                anchored(null, top)
            }
        }
        AnchorSlotShown()
        // How tall what stands at an edge's end is there: the view cube and the action bar where they stand there.
        val anchoredAt = { side: Side?, top: Boolean ->
            (if (cube.at(side, top)) CUBE_SIZE + PANEL_GAP else 0.dp) +
                (if (bar.at(side, top) && actionBarShows(workspace, session)) ACTION_BAR_HEIGHT + PANEL_GAP else 0.dp) +
                (if (side != null && !top) FLOATING_STATUS + PANEL_GAP else 0.dp)
        }
        FloatingPanels(workspace.panels, maxWidth, maxHeight, anchoredAt) { panel -> PanelFor(panel, workspace, session) }
        // What stands at the top's middle stands under the view cube and the action bar where they are there.
        val top = Modifier.align(Alignment.TopCenter).padding(top = PANEL_GAP + anchoredAt(null, true))
        EditingPath(session, workspace.keymap.keysFor(Commands.BACK), top)
        HeadsUp(session, Modifier.align(Alignment.TopCenter).padding(top = HEADS_UP_TOP + anchoredAt(null, true)))
        // Over the model at the bottom's middle, above what stands there and the status, so nothing moves for it.
        val foot = maxOf(anchoredAt(null, false), FLOATING_STATUS + PANEL_GAP)
        NoticeBanner(
            workspace,
            Tab.Part(session),
            Modifier.align(Alignment.BottomCenter).padding(bottom = PANEL_GAP + foot).padding(horizontal = NOTICE_MARGIN),
        )
        menuAt?.let { at -> ContextMenu(workspace, at) { menu(null) } }
    }
}

/**
 * Opens what a double click on [face] reaches: the element of the part, or of the element being edited, that the face
 * was made in, for editing in place; or, for a face made by one of its own features, that feature in the inspector.
 */
private fun open(session: Session, face: FaceKey) {
    if (!session.view.inPart) return session.view.enterPart(session.view.drawing.partOf(face.body))
    val feature = makerOf(face.face.name)
    val element = session.part.childOf(session.view.editing, feature)
    when {
        element != null -> session.view.enter(element)
        session.view.operation == null && session.hasContext(feature) -> session.view.enter(session.view.editing, feature)
        else -> session.view.select(Selection.Feature(feature))
    }
}

/**
 * Where editing is, at the top of the viewport, while an element is edited in place or one part of several is: the
 * document, the part, then each element down to the one being edited, a click on any going back to it, and a button
 * that goes back up one, as [keys] do.
 */
@Composable
private fun EditingPath(session: Session, keys: String?, modifier: Modifier) {
    val editing = session.view.editing
    val operation = session.view.operation?.let { id -> session.part.features.firstOrNull { it.id == id } }
    // A sketch open is the innermost edit context, the last step of the path, as an element or an operation is.
    val sketch = session.view.sketch.feature?.let { id -> session.part.features.firstOrNull { it.id == id } }
    val inside = editing != null || operation != null || sketch != null
    if (!session.view.inPart || (!inside && session.document.parts.size < 2)) return
    val part = session.part
    val path = editing?.let { (listOf(it) + part.ancestors(it)).reversed() }.orEmpty()
    FloatingSurface(modifier.testTag(EDITING_PATH)) {
        Row(Modifier.padding(start = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Crumb(session.title, current = false) { session.view.enterPart(null) }
            PathArrow()
            Crumb(part.name, current = editing == null && operation == null && sketch == null) { session.view.enter(null) }
            path.forEach { id ->
                PathArrow()
                Crumb(part.element(id).name, current = id == editing && operation == null && sketch == null) { session.view.enter(id) }
            }
            operation?.let {
                PathArrow()
                Crumb(it.name, current = sketch == null) { session.view.sketch.open(null) }
            }
            sketch?.let {
                PathArrow()
                Crumb(it.name, current = true) {}
            }
            val parent = editing?.let { part.element(it).parent }
            val up = when {
                sketch != null -> operation?.name ?: editing?.let { part.element(it).name } ?: part.name
                operation != null -> editing?.let { part.element(it).name } ?: part.name
                editing == null -> session.title
                parent == null -> part.name
                else -> part.element(parent).name
            }
            PanelButton(Icons.Outlined.Close, "Back to $up" + keys?.let { " ($it)" }.orEmpty()) {
                when {
                    sketch != null -> session.view.sketch.open(null)
                    operation != null -> session.view.enter(editing)
                    editing == null -> session.view.enterPart(null)
                    else -> session.view.enter(parent)
                }
            }
        }
    }
}

@Composable
private fun PathArrow() =
    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(PATH_ARROW), tint = MaterialTheme.colorScheme.outline)

@Composable
private fun Crumb(text: String, current: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = if (current) colors.onSurface else colors.primary,
        modifier = Modifier.clip(
            MaterialTheme.shapes.small,
        ).pointerTarget().clickable(enabled = !current, onClick = onClick).padding(horizontal = 8.dp, vertical = 8.dp),
    )
}

/** Marks where editing in place is, at the top of the viewport. */
const val EDITING_PATH = "editing-path"

@Composable
private fun ColumnScope.PanelFor(panel: Panel, workspace: Workspace, session: Session) {
    val share = Modifier.weight(1f, fill = false)
    when (panel) {
        // Titled by what it shows: the part's name is on its tab, and where editing in place is, in the path above.
        Panel.ELEMENTS -> FloatingPanel(
            panel,
            workspace.panels,
            share,
            actions = { PanelButton(Icons.Outlined.Add, "Add part") { session.addPart() } },
        ) { ElementsContent(session) }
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
 * Whether the part evaluated and how long that took, or its first problem, which a click selects, and the selection in
 * words: floating over the model's foot rather than on a bar of its own (owner report 229).
 */
@Composable
private fun FloatingStatus(session: Session, modifier: Modifier) {
    // No surface behind it (owner report 274): a subtle indicator, read over any model by its halo.
    Box(
        modifier.height(FLOATING_STATUS).widthIn(max = STATUS_WIDTH).padding(horizontal = 4.dp).testTag(STATUS_LINE),
        contentAlignment = Alignment.CenterStart,
    ) { Status(session, Modifier) }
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
            style = MaterialTheme.typography.bodySmall.copy(shadow = halo(colors.background)),
            color = if (first == null) colors.onSurfaceVariant else colors.error,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 8.dp).then(
                first?.feature?.let { feature -> Modifier.pointerTarget().clickable { session.view.select(Selection.Feature(feature)) } }
                    ?: Modifier,
            ),
        )
        describe(session, session.view.selection)?.let {
            Text(
                " · $it",
                style = MaterialTheme.typography.bodySmall.copy(shadow = halo(colors.background)),
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).padding(start = 4.dp),
            )
        }
    }
}

/** A short duration in whole milliseconds, which is as fine as the status line needs. */
private fun duration(time: Duration): String = time.inWholeMilliseconds.let { if (it == 0L) "under 1 ms" else "$it ms" }

/** The right button's menu at [at]: the selection's actions first, then the view's, then what can be added. */
@Composable
private fun ContextMenu(workspace: Workspace, at: Offset, close: () -> Unit) {
    val groups = menuGroups(workspace)
    if (groups.isEmpty()) return close()
    Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }) {
        DropdownMenu(expanded = true, onDismissRequest = close) {
            groups.forEachIndexed { index, group ->
                if (index > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                group.forEach { CommandMenuItem(workspace, it, close) }
            }
        }
    }
}

/**
 * What the right button's menu holds, by what it was opened on: on an item, only what acts on that item; on the void, the view's commands and
 * what can be made in the context. Nothing appears where it does not apply.
 */
internal fun menuGroups(workspace: Workspace): List<List<Command>> {
    val view = workspace.front?.view
    val onItem = view != null && (view.selection != Selection.Empty || view.sketch.feature != null)
    val void = listOf(VOID_VIEW, VOID_CREATE).map { group -> group.mapNotNull { id -> workspace.commands.firstOrNull { it.id == id } } }
    val groups = if (onItem) listOf(workspace.selectionActions()) else void
    return groups.map { group -> group.filter { it.available(workspace) } }.filter { it.isNotEmpty() }
}

// The void's menu: the view's commands, then what can be made.
private val VOID_VIEW = listOf(Commands.FRAME_ALL, Commands.SHOW_ALL)
private val VOID_CREATE = listOf(
    SketchCommands.NEW_SKETCH,
    Commands.ADD_BOX,
    Commands.ADD_CYLINDER,
    Commands.ADD_PLANE,
    Commands.ADD_LINE,
    Commands.ADD_RAY,
    Commands.ADD_POINT,
    Commands.NEW_ELEMENT,
)

/** Asks what becomes of a part's changes before its tab closes: saved first, lost, or the tab kept open. */
@Composable
private fun ClosingDialog(workspace: Workspace, tab: Tab.Part) {
    val files = workspace.files
    val answers = listOf(
        DialogAnswer("Don't save") { workspace.close(tab) },
        DialogAnswer("Cancel") { workspace.closing = null },
    ) + listOfNotNull(
        files?.let {
            DialogAnswer("Save", primary = true) {
                workspace.closing = null
                it.request(FileRequest.Save(tab.session, ask = false, thenClose = true))
            }
        },
    )
    Confirmation("Unsaved changes", "Save the changes to ${tab.session.title}?", "Your changes are lost if you don't save them.", answers) {
        workspace.closing = null
    }
}

/** Asks before the window closes on parts with changes not saved. */
@Composable
private fun QuittingDialog(workspace: Workspace, quit: () -> Unit) {
    val unsaved = workspace.documents.filter { it.dirty }.joinToString { it.title }
    val answers = listOf(
        DialogAnswer("Quit without saving", onClick = quit),
        DialogAnswer("Cancel", primary = true) { workspace.quitting = false },
    )
    Confirmation("Unsaved changes", "Quit with changes not saved?", "Changes to $unsaved are lost if you quit now.", answers) {
        workspace.quitting = false
    }
}

/** The app's one dialog (owner report 271): compose-lib's slim one, on the floating surface. */
@Composable
private fun Confirmation(title: String, question: String, detail: String, answers: List<DialogAnswer>, close: () -> Unit) =
    SlimDialog(title, question, detail, answers, close, Modifier.testTag(CONFIRMATION), surface = floatingColour())

/** Marks the questions asked over the window. */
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
    val part = session.part
    val view = session.view
    fun reach(element: ElementId?) {
        val open = view.editing
        if (open != null && (element == null || element !in part.within(open))) view.enter(null)
    }
    val elements = part.elements.map { element ->
        PaletteItem(element.name, detail = "Element", kind = "Element", icon = Icons.Outlined.Category, verb = "selects") {
            reach(element.id)
            view.select(Selection.Element(element.id))
        }
    }
    val features = part.features.map { feature ->
        val inside = feature.element?.let { " in ${part.element(it).name}" }.orEmpty()
        PaletteItem(feature.name, detail = kindOf(feature) + inside, kind = "Feature", icon = iconOf(feature), verb = "selects") {
            reach(feature.element)
            view.select(Selection.Feature(feature.id))
        }
    }
    val values = session.evaluation.parameters.inScope
    val parameters = part.parameters.map { parameter ->
        val value = values[parameter.name]?.let { " = $it" }.orEmpty()
        PaletteItem(parameter.name, detail = parameter.expression + value, kind = "Parameter", icon = Icons.Outlined.Tune, verb = "shows") {
            view.enter(null)
        }
    }
    return elements + features + parameters
}

/** How tall the floating status stands. */
internal val FLOATING_STATUS = 36.dp
private val NOTICE_MARGIN = 16.dp
private val STATUS_WIDTH = 420.dp

// Where the heads-up readout sits: at the top of the viewport, under the bar there.
private val HEADS_UP_TOP = 56.dp
private val STATUS_DOT = 8.dp
private val STATUS_SPINNER = 10.dp
private val PATH_ARROW = 18.dp
