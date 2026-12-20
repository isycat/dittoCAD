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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.isycat.compose.ui.TitleBarWindow
import com.isycat.editormodule.extension.PanelSide
import com.isycat.editormodule.frame.OverPanelColumn
import com.isycat.editormodule.frame.OverPanelsFloating
import com.isycat.editormodule.host.OverPanel
import dittocad.model.document.ElementId
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.assembly
import kotlin.math.roundToInt
import kotlin.time.Duration

/** Marks the window's content, which has the keyboard whenever no field does. */
const val APP_ROOT = "app-root"

/** The window's content as a focus target, given back the keyboard when a field or the viewport lets it go. */
val LocalHome = staticCompositionLocalOf<FocusRequester?> { null }

/** Marks the status line, and the selection's actions beside it. */
const val STATUS_LINE = "status-line"

/**
 * The kept part's screen, [shown] or not: left for another tab, it gives up the keyboard, which goes home as it went
 * when the part's screen was let go, and tells the semantics nothing.
 */
@Composable
internal fun ColumnScope.KeptPartScreen(workspace: Workspace, session: Session, shown: Boolean) {
    var holdsKeys by remember { mutableStateOf(false) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    // Let go, never handed to a part of itself: what shows takes the keyboard, or the window's home does.
    if (!shown && holdsKeys) SideEffect { focus.clearFocus(force = true) }
    // Hidden, nothing of it is told to the semantics: not to a screen reader, not to a test.
    val told = if (shown) Modifier else Modifier.clearAndSetSemantics {}
    Column(
        Modifier.weight(1f).fillMaxWidth().then(told).onFocusChanged {
            holdsKeys = it.hasFocus
        },
    ) { PartScreen(workspace, session, shown) }
}

/**
 * A part as it is worked on: the viewport under everything, the selection's actions beside the selection, the panels
 * floating at the edges with the view cube, the status line along the bottom, and the right button's menu.
 */
@Composable
private fun ColumnScope.PartScreen(workspace: Workspace, session: Session, shown: Boolean) {
    // Every size is shown to the places the document shown sets.
    val decimals = remember(session) { derivedStateOf { session.document.decimals } }.value
    if (shown) SideEffect { Units.decimals = decimals }
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    // Its menu closes as it is left for another tab, as it did when the part was composed only while it showed.
    LaunchedEffect(shown) { if (!shown) menuAt = null }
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
    // Read by value: an edit that names no parameter anew, as each step of a drag, composes none of the part again.
    val names = remember(session) {
        derivedStateOf(structuralEqualityPolicy()) { (session.part.parameters + session.document.parameters).map { it.name }.toSet() }
    }.value
    val rowMenu = { inWindow: Offset -> menuAt = inWindow - area.origin }
    CompositionLocalProvider(
        LocalOpenFile provides { place: String -> workspace.files?.request(FileRequest.OpenAt(place)) },
        LocalPartFiles provides workspace.files,
        LocalGoToParameter provides goTo,
        LocalPanelArea provides area,
        LocalParameterNames provides names,
        LocalRowMenu provides rowMenu,
        LocalValueSession provides session,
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
        // A double click climbs one level: to what the click is on belongs to, whole, then into it (regression case 292).
        Viewport(session, menu = menu, opens = { pick, before -> climb(session, pick, before) }, modifier = Modifier.fillMaxSize())
        StartList(workspace, session, Modifier.align(Alignment.Center))
        val (cube, bar) = workspace.places.cube to workspace.places.bar
        // How wide what stands at the bottom's middle is, so the status at the left's foot ends before it.
        var footMiddle by remember { mutableStateOf(0.dp) }
        val density = LocalDensity.current
        val wide = maxWidth
        // What stands at an edge's end: the view cube and the action bar, the one the user put there at the edge.
        val cubeFirst = workspace.places.cubeAtEdge
        val anchored = @Composable { side: PanelSide?, top: Boolean ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(PANEL_GAP)) {
                val cubeHere = cube.at(side, top)
                if (cubeHere && cubeFirst == top) PlacedViewCube(session, workspace.places)
                if (bar.at(side, top)) DockedActionBar(workspace, session)
                if (cubeHere && cubeFirst != top) PlacedViewCube(session, workspace.places)
            }
        }
        // The inspector stands down with nothing selected, unless the settings keep it (regression case 324) or a tool is
        // open, which opens it where it was folded: an open tool always shows its panel.
        // The Git panel shows only for open project directories inside a Git repository (Decision 16).
        val shows = { panel: OverPanel ->
            when (panel) {
                Panel.INSPECTOR.over -> inspectorShows(workspace, session)
                Panel.GIT.over -> workspace.git.activeFor(session) != null
                else -> true
            }
        }
        val toolOpen = watched(session) { session.openTool() != null }
        LaunchedEffect(toolOpen) { if (toolOpen) workspace.panels.unfold(Panel.INSPECTOR) }
        // What is to take the keys in the inspector is shown, as an open tool's panel is.
        val focusing = session.view.focusing != null
        LaunchedEffect(focusing) { if (focusing) workspace.panels.unfold(Panel.INSPECTOR) }
        Row(Modifier.fillMaxSize().padding(PANEL_GAP)) {
            // A panel, the view cube or the action bar carried out of a column is drawn over the other column.
            val carried = workspace.panels.moving?.let { workspace.panels[it].side } ?: area.anchorSlot?.from
            PANEL_EDGES.forEach { side ->
                if (side == PanelSide.RIGHT) Spacer(Modifier.weight(1f))
                OverPanelColumn(
                    side,
                    workspace.panels,
                    PANEL_GAP,
                    Modifier.zIndex(if (carried == side) 1f else 0f),
                    shows = shows,
                    top = { anchored(side, true) },
                    // No status bar (regression case 229): the status floats at the left's foot, the view menu at the right's.
                    bottom = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(PANEL_GAP)) {
                            anchored(side, false)
                            // Standing over the model, so what is written on it keeps clear of them as of the panels.
                            val standing = standingOver(area, "foot:$side") { true }
                            if (side == PanelSide.LEFT) {
                                FloatingStatus(session, standing.widthIn(max = ((wide - footMiddle) / 2 - PANEL_GAP).coerceAtLeast(0.dp)))
                            } else {
                                ViewMenu(workspace, standing)
                            }
                        }
                    },
                ) { panel -> PanelFor(Panel.of(panel), workspace, session) }
            }
        }
        listOf(true, false).forEach { top ->
            val measured = if (top) Modifier else Modifier.onSizeChanged { footMiddle = with(density) { it.width.toDp() } }
            Box(Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter).then(measured).padding(PANEL_GAP)) {
                anchored(null, top)
            }
        }
        AnchorSlotShown()
        FrameRateShown(workspace, area, Modifier.align(Alignment.TopStart))
        // How tall what stands at an edge's end is there: the view cube and the action bar where they stand there.
        val anchoredAt = { side: PanelSide?, top: Boolean ->
            (if (cube.at(side, top)) CUBE_SIZE + PANEL_GAP else 0.dp) +
                (if (bar.at(side, top) && actionBarShows(workspace, session)) ACTION_BAR_HEIGHT + PANEL_GAP else 0.dp) +
                (if (side != null && !top) FLOATING_STATUS + PANEL_GAP else 0.dp)
        }
        OverPanelsFloating(workspace.panels, maxWidth, maxHeight, PANEL_GAP, HEADER, {
            area.origin.y
        }, dockPreview(), anchoredAt, shows) { panel ->
            PanelFor(Panel.of(panel), workspace, session)
        }
        // What stands at the top's middle stands under the view cube and the action bar where they are there.
        val top = Modifier.align(Alignment.TopCenter).padding(top = PANEL_GAP + anchoredAt(null, true))
        EditingPath(session, workspace.keymap.keysFor(Commands.BACK), top)
        HeadsUp(session, Modifier.align(Alignment.TopCenter).padding(top = HEADS_UP_TOP + anchoredAt(null, true))) {
            workspace.notices.notify(Tab.Part(session), it)
        }
        // A hold menu opened by keys whose tool's button is not on the bar opens at the heads-up place.
        UnanchoredHoldMenu(workspace, Modifier.align(Alignment.TopCenter).padding(top = HEADS_UP_TOP + anchoredAt(null, true)))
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
 * The frame rate's readout at the viewport's top left, beside what stands docked at the top of the left edge (its panels,
 * and the view cube or the action bar where they are there) as ditto3D's stands beside its docked panels, while Show
 * FPS is on and the GPU counts its frames. Where they stand is read from [area] as the readout is placed, so a panel
 * resized or moved moves it without composing anything again; the status at the edge's foot is not among them.
 */
@Composable
private fun FrameRateShown(workspace: Workspace, area: PanelArea, modifier: Modifier) {
    val rate = (workspace.modelDrawing as? ModelSurface)?.frameRate ?: return
    val shown = workspace.viewing.fps
    SideEffect { rate.shown = shown }
    if (!shown) return
    FrameRateReadout(
        rate,
        modifier.offset {
            val docked = area.over.filterKeys { key ->
                when (key) {
                    is Panel -> workspace.panels[key].let { it.side == PanelSide.LEFT && it.at == null && !it.bottom }
                    Docked.CUBE -> workspace.places.cube.at(PanelSide.LEFT, true)
                    Docked.BAR -> workspace.places.bar.at(PanelSide.LEFT, true)
                    else -> false
                }
            }.values.maxOfOrNull { it.right - area.origin.x }
            val inset = docked?.let { it.roundToInt() + PANEL_GAP.roundToPx() } ?: FPS_EDGE.roundToPx()
            IntOffset(inset + FPS_INSET.roundToPx(), FPS_TOP.roundToPx())
        }.testTag(FPS_READOUT),
    )
}

/** Marks the frame rate's readout. */
const val FPS_READOUT = "fps-readout"

// Where the readout stands, as in ditto3D: past the edge's panels, or this far from the edge without any.
private val FPS_EDGE = 12.dp
private val FPS_INSET = 10.dp
private val FPS_TOP = 12.dp

/**
 * Where editing is, at the top of the viewport, while an element is edited in place or one part of several is: the
 * document, the part, then each element down to the one being edited, a click on any going back to it, and a button
 * that goes back up one, as [keys] do; and while isolating, that only what was isolated shows, with a button that stops it.
 */
@Composable
private fun EditingPath(session: Session, keys: String?, modifier: Modifier) {
    // Whether it shows, by value: an edit that leaves where editing is as it was composes none of it again.
    val pathShown = watched(session) {
        val part = session.part
        // A sketch open is the innermost edit context, the last step of the path, as an element or an operation is.
        val inside = session.view.editing != null || session.view.operation?.let(part::featureOrNull) != null ||
            session.view.sketch.feature?.let(part::featureOrNull) != null
        session.view.assembly != null || (session.view.inPart && (inside || session.document.parts.size > 1))
    }
    if (!pathShown && !session.view.isolated) return
    FloatingSurface(modifier.testTag(EDITING_PATH)) {
        Row(Modifier.padding(start = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (pathShown) Path(session, keys)
            // While isolating, the path says so, with the way out beside it (report 362).
            if (session.view.isolated) Isolation(session)
        }
    }
}

@Composable
private fun Isolation(session: Session) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.testTag(ISOLATION).padding(start = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(Icons.Outlined.CenterFocusStrong, null, Modifier.size(PATH_ARROW), tint = colors.primary)
        Text(ISOLATED, style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
        TextButton(onClick = session.view::stopIsolating, modifier = Modifier.pointerTarget()) { Text(STOP_ISOLATING) }
    }
}

@Composable
private fun Path(session: Session, keys: String?) {
    val view = session.view
    // The assemblies open, the outermost first, each a step in: the one looked at whole, or the ones holding the part.
    val assemblies = view.assembly?.let { open ->
        generateSequence(open) { session.document.assembly(it).parent }.toList().reversed()
    }.orEmpty()
    assemblies.forEachIndexed { at, id ->
        if (at > 0) PathArrow()
        Crumb(
            Icons.Outlined.Widgets,
            Language.spoken.assembly(),
            session.document.assembly(id).name,
            current =
            !view.inPart && id == view.assembly,
        ) {
            view.enterAssembly(id)
        }
    }
    if (view.inPart) {
        if (assemblies.isNotEmpty()) PathArrow()
        PartPath(session, keys)
    } else {
        val parent = view.assembly?.let { session.document.assembly(it).parent }
        val up = parent?.let { session.document.assembly(it).name } ?: session.title
        PanelButton(Icons.Outlined.Close, "Back to $up" + keys?.let { " ($it)" }.orEmpty()) { view.leaveAssembly() }
    }
}

@Composable
private fun PartPath(session: Session, keys: String?) {
    // Read by value: an edit that leaves every name on the path as it was composes none of it again.
    val crumbs = watched(session) { partCrumbs(session) }
    val (part, path, operation, sketch) = crumbs
    val editing = path.lastOrNull()?.first
    // No document crumb: its name is on its tab already (docs/ux-standards.md §13, no repeating context already shown);
    // the way back out to it is the close button's, and Escape's.
    Crumb(Icons.Outlined.ViewInAr, Language.spoken.part(), part, current = editing == null && operation == null && sketch == null) {
        session.view.enter(null)
    }
    path.forEach { (id, name) ->
        PathArrow()
        Crumb(Icons.Outlined.Category, Language.spoken.element(), name, current = id == editing && operation == null && sketch == null) {
            session.view.enter(id)
        }
    }
    operation?.let {
        PathArrow()
        Crumb(it.icon, it.kind, it.name, current = sketch == null) { session.view.sketch.open(null) }
    }
    sketch?.let {
        PathArrow()
        Crumb(it.icon, it.kind, it.name, current = true) {}
    }
    PanelButton(Icons.Outlined.Close, "Back to ${crumbs.up}" + keys?.let { " ($it)" }.orEmpty()) {
        when {
            sketch != null -> session.view.sketch.open(null)
            operation != null -> session.cancelOperation()
            editing == null -> session.view.enterPart(null)
            else -> session.view.enter(crumbs.parent)
        }
    }
}

/** What the path to where editing is in a part says: each step's name, and what its close button goes back to. */
private data class PartCrumbs(
    val part: String,
    val path: List<Pair<ElementId, String>>,
    val operation: FeatureCrumb?,
    val sketch: FeatureCrumb?,
    val up: String,
    val parent: ElementId?,
)

/** A feature on the path, as it is shown there. */
private data class FeatureCrumb(val icon: ImageVector, val kind: String, val name: String)

private fun partCrumbs(session: Session): PartCrumbs {
    val part = session.part
    val editing = session.view.editing
    val operation = session.view.operation?.let(part::featureOrNull)
    val sketch = session.view.sketch.feature?.let(part::featureOrNull)
    val parent = editing?.let { part.element(it).parent }
    val up = when {
        sketch != null -> operation?.name ?: editing?.let { part.element(it).name } ?: part.name
        operation != null -> editing?.let { part.element(it).name } ?: part.name
        editing == null -> session.view.assembly?.let { session.document.assembly(it).name } ?: session.title
        parent == null -> part.name
        else -> part.element(parent).name
    }
    return PartCrumbs(
        part.name,
        editing?.let { (listOf(it) + part.ancestors(it)).reversed() }.orEmpty().map { it to part.element(it).name },
        operation?.let { FeatureCrumb(iconOf(it), kindOf(it), it.name) },
        sketch?.let { FeatureCrumb(iconOf(it), kindOf(it), it.name) },
        up,
        parent,
    )
}

@Composable
private fun PathArrow() =
    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, Modifier.size(PATH_ARROW), tint = MaterialTheme.colorScheme.outline)

@Composable
private fun Crumb(icon: ImageVector, level: String, text: String, current: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tint = if (current) colors.onSurface else colors.primary
    Row(
        Modifier.clip(MaterialTheme.shapes.small).pointerTarget().clickable(enabled = !current, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, level, Modifier.size(PATH_ARROW), tint = tint)
        Text(text, style = MaterialTheme.typography.labelLarge, color = tint)
    }
}

/** Whether the inspector shows: something is selected, or the settings keep it for nothing selected too. */
fun inspectorShows(workspace: Workspace, session: Session): Boolean =
    session.view.selection != Selection.Empty || workspace.places.inspectorAlways || session.openTool() != null ||
        session.view.parametersShown

/** Marks where editing in place is, at the top of the viewport. */
const val EDITING_PATH = "editing-path"

/** Marks what the path says while isolating, and its way out. */
const val ISOLATION = "isolation"

private val ISOLATED: String get() = Language.spoken.isolatedView()

/** The way out of isolating, on the path. */
val STOP_ISOLATING: String get() = Language.spoken.exitIsolatedView()

/** The plus at the top of the hierarchy: a part, an assembly (owner, 2026-11-16), or a part or assembly of another file kept linked to it. */
@Composable
private fun AddMenu(session: Session) {
    var open by remember { mutableStateOf(false) }
    val files = LocalPartFiles.current
    Box {
        PanelButton(Icons.Outlined.Add, ADD, modifier = Modifier.testTag(ADD_BUTTON)) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.testTag(ADD_MENU)) {
            ClosesOnEscape { open = false }
            MenuRow(ADD_PART_TITLE, onClick = {
                open = false
                session.addPart()
            })
            MenuRow(ADD_ASSEMBLY_TITLE, onClick = {
                open = false
                session.addAssembly()
            })
            MenuRow(IMPORT_FROM_FILE, onClick = {
                open = false
                files?.request(FileRequest.ImportDocument(session))
            })
        }
    }
}

/** The button beside the plus that shows the parameters of what is being worked in. */
val PARAMETERS_BUTTON: String get() = Language.spoken.parameters()

/**
 * Shows the parameters of where the work is in the inspector: a part or assembly picked keeps its own, with those above
 * it; else the pick is let go and the part being edited, or the document, shows its own.
 */
fun Session.showParameters() {
    val picked = view.selection
    if (picked !is Selection.Part && picked !is Selection.Assembly) view.select(Selection.Empty)
    view.parametersShown = true
}

/** The plus at the top of the elements panel, its menu, and what it adds. */
val ADD: String get() = Language.spoken.add()
const val ADD_MENU = "add-menu"
const val ADD_BUTTON = "add-button"
val ADD_PART_TITLE: String get() = Language.spoken.addPart()
val ADD_ASSEMBLY_TITLE: String get() = Language.spoken.addAssembly()

@Composable
private fun ColumnScope.PanelFor(panel: Panel, workspace: Workspace, session: Session) {
    val share = Modifier.weight(1f, fill = false)
    when (panel) {
        // Titled by what it shows: the part's name is on its tab, and where editing in place is, in the path above.
        Panel.ELEMENTS -> FloatingPanel(
            panel,
            workspace.panels,
            share,
            // One plus at the top of the hierarchy adds to what this panel lists; New drawing, which opens a sheet of its
            // own, is in the menu (docs/ux-standards.md §13).
            actions = {
                PanelButton(Icons.Outlined.Tune, PARAMETERS_BUTTON, modifier = Modifier.testTag(PARAMETERS_BUTTON)) {
                    session.showParameters()
                }
                AddMenu(session)
            },
        ) { ElementsContent(session) { workspace.openDrawing(session, it) } }
        Panel.INSPECTOR -> {
            // Its title by value: an edit that leaves the title as it was composes none of the panel again from here.
            val title by remember(session) {
                derivedStateOf { sketchPicksTitle(session) ?: inspectorTitle(session, session.view.selection) }
            }
            FloatingPanel(panel, workspace.panels, share, title = title, heading = pickHeading(session)) {
                InspectorContent(session)
            }
        }
        Panel.GIT -> GitPanel(workspace, session, share)
    }
}

/**
 * Whether the part evaluated and how long that took, or its first problem, which a click selects, and the selection in
 * words: floating over the model's foot rather than on a bar of its own (regression case 229).
 */
@Composable
private fun FloatingStatus(session: Session, modifier: Modifier) {
    // No surface behind it (regression case 274): a subtle indicator, read over any model by its halo.
    Box(
        modifier.height(FLOATING_STATUS).widthIn(max = STATUS_WIDTH).padding(horizontal = 4.dp).testTag(STATUS_LINE),
        contentAlignment = Alignment.CenterStart,
    ) { Status(session, Modifier) }
}

/** Whether the part evaluated and how long that took, or its first problem, which a click selects; and the selection in words. */
@Composable
private fun Status(session: Session, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    // A feature only paused is a warning, behind the sign, never a problem (regression case 693).
    val problems = session.failedProblems()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // The warnings wait here, never written on the model (regression case 573).
        // Composed only where there are warnings: with none, an edit composes none of it again.
        if (session.warnings().isNotEmpty()) WarningsSign(session)
        if (session.evaluating) {
            CircularProgressIndicator(Modifier.size(STATUS_SPINNER), strokeWidth = 1.5.dp, color = colors.primary)
        } else {
            Box(Modifier.size(STATUS_DOT).background(if (problems.isEmpty()) Included else colors.error, CircleShape))
        }
        val first = problems.firstOrNull()?.let { session.failureOf(it, fixing = false) }
        val state = when {
            session.evaluating -> Language.spoken.evaluatingTheLastResultIsShown()
            first == null -> Language.spoken.evaluatedIn(duration(session.evaluationTime))
            else -> "${problems.size} ${if (problems.size == 1) "problem" else "problems"}: ${first.what}"
        }
        // Clicked, the problems open in a list, each its failure card, read in full where they are counted (report 694).
        var listed by remember { mutableStateOf(false) }
        Box {
            Text(
                state,
                style = MaterialTheme.typography.bodySmall.copy(shadow = halo(colors.background)),
                color = if (first == null) colors.onSurfaceVariant else colors.error,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp).testTag(STATUS_PROBLEMS).then(
                    if (first == null) Modifier else Modifier.pointerTarget().clickable { listed = !listed },
                ),
            )
            if (listed && problems.isNotEmpty()) ProblemsList(session, problems) { listed = false }
        }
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

/**
 * The part's problems, listed over the status line that counts them: each its failure card, which picks what failed
 * when clicked, and the list closed.
 */
@Composable
private fun ProblemsList(session: Session, problems: List<Problem>, close: () -> Unit) = DropdownMenu(
    expanded = true,
    onDismissRequest = close,
    modifier = Modifier.width(PROBLEMS_LIST_WIDTH).heightIn(max = PROBLEMS_LIST_HEIGHT).testTag(PROBLEMS_LIST),
) {
    problems.forEach { problem ->
        val failure = session.failureOf(problem)
        Box(
            Modifier.fillMaxWidth().pointerTarget().clickable {
                failure.feature?.let { session.view.select(Selection.Feature(it)) }
                close()
            }.padding(horizontal = 12.dp),
        ) { FailureCard(failure, inline = true) }
    }
}

/** Marks the status line's words, which open the list of problems where there are any, and that list. */
const val STATUS_PROBLEMS = "status-problems"
const val PROBLEMS_LIST = "problems-list"
private val PROBLEMS_LIST_WIDTH = 360.dp
private val PROBLEMS_LIST_HEIGHT = 480.dp

/** A short duration in whole milliseconds, which is as fine as the status line needs. */
private fun duration(time: Duration): String = time.inWholeMilliseconds.let { if (it == 0L) Language.spoken.under1Ms() else "$it ms" }

/** The right button's menu at [at]: the selection's actions first, then the view's, then what can be added. */
@Composable
private fun ContextMenu(workspace: Workspace, at: Offset, close: () -> Unit) {
    val groups = menuGroups(workspace)
    if (groups.isEmpty()) return close()
    Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }) {
        LetteredMenu(workspace, groups, close)
    }
}

/**
 * A menu of [groups] of commands, a divider between groups: each row's letter, from its title as shown, runs it while
 * the menu is open, where it can run (docs/ux-standards.md §4). The right button's menu and the title bar's are each one.
 */
@Composable
internal fun LetteredMenu(workspace: Workspace, groups: List<List<Command>>, close: () -> Unit) {
    val rows = groups.flatten()
    val titles = rows.map { it.lookIn(workspace).title }
    val letters = mnemonicsOf(titles)
    val byLetter = rows.indices.mapNotNull { row -> letters[row]?.let { titles[row][it].uppercaseChar() to rows[row] } }.toMap()
    val run = { keys: String ->
        keys.singleOrNull()?.uppercaseChar()?.let(byLetter::get)?.takeIf { workspace.available(it.id) }?.let { command ->
            close()
            workspace.runCommand(command.id)
            true
        } == true
    }
    // The menu has the keyboard while open: its letters are read where it is, and through the popups otherwise.
    // It takes the keyboard as it opens, so a letter reaches it before any row is reached with the arrows.
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val letterKeys = Modifier
        .onPreviewKeyEvent { event -> event.type == KeyEventType.KeyDown && keysOf(event)?.let(run) == true }
        .focusRequester(focus)
        .focusable()
    DropdownMenu(expanded = true, onDismissRequest = close, modifier = letterKeys) {
        ClosesOnEscape(close, run)
        var row = 0
        groups.forEachIndexed { index, group ->
            if (index > 0) Rule(Modifier.padding(vertical = 4.dp))
            group.forEach { CommandMenuItem(workspace, it, letters[row++], close) }
        }
    }
}

/**
 * What the right button's menu holds, by what it was opened on (report 260): on an item, only what acts on that item;
 * on the void, the view's commands and what can be made in the context. Nothing appears where it does not apply.
 */
internal fun menuGroups(workspace: Workspace): List<List<Command>> {
    val view = workspace.front?.view
    val onItem = view != null && (view.selection != Selection.Empty || view.sketch.feature != null)
    val void = listOf(VOID_VIEW, VOID_CREATE).map { group -> group.mapNotNull { id -> workspace.commandsById[id] } }
    val groups = if (onItem) listOf(workspace.selectionActions()) else void
    return groups.map { group -> group.filter { it.available(workspace) } }.filter { it.isNotEmpty() }
}

// The void's menu: the view's commands, then what can be made.
private val VOID_VIEW = listOf(Commands.FRAME_ALL, Commands.SHOW_ALL)
private val VOID_CREATE = listOf(
    SketchCommands.NEW_SKETCH,
    Commands.ADD_BOX,
    Commands.ADD_CYLINDER,
    Commands.ADD_PRISM,
    Commands.ADD_SPHERE,
    Commands.ADD_CODE,
    Commands.ADD_PLANE,
    Commands.ADD_LINE,
    Commands.ADD_POINT,
    Commands.NEW_ELEMENT,
)

/** Marks the questions asked over the window. */
const val CONFIRMATION = "confirmation"

/**
 * What the palette lists where [workspace] is now: each command that can run, the selection's actions first; a way that
 * would only open as an operation waiting for its picks is not one of them.
 */
internal fun paletteCommands(workspace: Workspace): List<Command> {
    val runnable = workspace.commands.filter { it.available(workspace) }
    val (forSelection, rest) = runnable.partition { it.forSelection && it.offeredFor(workspace) }
    return forSelection + workspace.recentCommands.first(rest) { it.id }
}

/** How tall the floating status stands. */
internal val FLOATING_STATUS = 36.dp
private val STATUS_WIDTH = 420.dp

// Where the heads-up readout sits: at the top of the viewport, under the bar there.
private val HEADS_UP_TOP = 56.dp
private val STATUS_DOT = 8.dp
private val STATUS_SPINNER = 10.dp
private val PATH_ARROW = 18.dp

/** How far a notice stands from the edge of what it is over. */
internal val NOTICE_MARGIN = 16.dp
