package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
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
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CenterFocusStrong
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Widgets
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.isycat.compose.ditto.BarPlace
import com.isycat.compose.ditto.BesidePanels
import com.isycat.compose.ditto.Breadcrumbs
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Crumb
import com.isycat.compose.ditto.CubeLanding
import com.isycat.compose.ditto.CubePlace
import com.isycat.compose.ditto.CubeSpot
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.Edge
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.LocalParameters
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.PanelPlaces
import com.isycat.compose.ditto.Parameters
import com.isycat.compose.ditto.ViewCubeSize
import com.isycat.compose.ditto.floating
import dittocad.model.document.AssemblyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.ElementId
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.assembly
import kotlin.math.roundToInt
import kotlin.time.Duration
import com.isycat.compose.ditto.Text as SharedText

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
    // A name in a value goes to its parameter, whose panel opens where it is folded away.
    val goTo = { name: String ->
        session.goToParameter(name)
    }
    val area = remember { ViewRoom() }
    // Read by value: an edit that names no parameter anew, as each step of a drag, composes none of the part again.
    val names = remember(session) {
        derivedStateOf(structuralEqualityPolicy()) { (session.part.parameters + session.document.parameters).map { it.name }.toSet() }
    }.value
    val rowMenu = { inWindow: Offset -> menuAt = inWindow - area.origin }
    CompositionLocalProvider(
        LocalOpenFile provides { place: String -> workspace.files?.request(FileRequest.OpenAt(place)) },
        LocalPartFiles provides workspace.files,
        LocalViewRoom provides area,
        LocalPanelPlaces provides workspace.layouts.of(session),
        LocalParameterNames provides names,
        LocalParameters provides remember(names, session) { Parameters(names) { goTo(it) } },
        LocalRowMenu provides rowMenu,
        LocalValueSession provides session,
    ) {
        PartArea(workspace, session, menuAt) { menuAt = it }
    }
}

/** The part's viewport with its panels, bars and status line, and the right button's menu at [menuAt], which [menu] moves or closes. */
@Composable
private fun ColumnScope.PartArea(workspace: Workspace, session: Session, menuAt: Offset?, menu: (Offset?) -> Unit) {
    val area = LocalViewRoom.current
    val places = workspace.layouts.of(session)
    BoxWithConstraints(
        Modifier.weight(1f).fillMaxWidth().onGloballyPositioned {
            area.origin = it.positionInWindow()
            area.size = it.size
        },
    ) {
        // A double click climbs one level: to what the click is on belongs to, whole, then into it (regression case 292).
        Viewport(session, menu = menu, opens = { pick, before -> climb(session, pick, before) }, modifier = Modifier.fillMaxSize())
        StartList(workspace, session, Modifier.align(Alignment.Center))
        val cube = workspace.places.cube
        val spot = remember(cube) { CubeSpot(cube) { workspace.places.cube = it } }
        val carried = if (spot.carried) CARRIED else 0f
        val barAt = workspace.places.bar.at
        // How wide what stands at the bottom's middle is, so the status at the left's foot ends before it.
        val footMiddle = if (barAt == BarPlace.At.Bottom) area.bar else 0.dp
        val wide = maxWidth
        val anchored = @Composable { side: Edge?, top: Boolean -> if (cube.at(side, top)) PlacedViewCube(session, spot) }
        // A tool that opens, and what is to take the keys in the inspector, show there even where the panels are hidden or folded.
        val toolOpen = watched(session) { session.openTool() != null }
        LaunchedEffect(toolOpen) { if (toolOpen) places.hidden = false }
        val focusing = session.view.focusing != null
        LaunchedEffect(focusing) { if (focusing) places.show(Panel.INSPECTOR) }
        val density = LocalDensity.current
        val eyeRoom = eyeRoom(cube.at(Edge.Right, false))
        SideEffect { places.eyeRoom = eyeRoom }
        // No status bar (regression case 229): the status floats at the left's foot, the eye at the right's.
        Column(
            Modifier.align(Alignment.BottomStart).padding(PANEL_EDGE).zIndex(carried),
            verticalArrangement = Arrangement.spacedBy(PANEL_GAP),
        ) {
            anchored(Edge.Left, false)
            // Standing over the model, so what is written on it keeps clear of it as of the panels.
            val standing = standingOver(area, STATUS_LINE) { true }
            FloatingStatus(session, standing.widthIn(max = ((wide - footMiddle) / 2 + area.barShift - PANEL_EDGE).coerceAtLeast(0.dp)))
        }
        EyeCorner(
            workspace,
            places,
            Modifier.zIndex(carried),
            if (cube.at(Edge.Right, false)) ({ anchored(Edge.Right, false) }) else null,
        )
        // At a top corner the cube stands beside the panels there that come as high.
        SIDES.forEach { side ->
            BesidePanels(places, side, low = false, Modifier.zIndex(carried), PaddingValues(PANEL_EDGE, PANEL_GAP)) { anchored(side, true) }
        }
        // In the middle of an edge the cube stands inside the action bar there.
        fun inside(top: Boolean) =
            if (barAt == (if (top) BarPlace.At.Top else BarPlace.At.Bottom)) ACTION_BAR_EDGE + ACTION_BAR_HEIGHT + PANEL_GAP else PANEL_EDGE
        listOf(true, false).forEach { top ->
            Box(
                Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter)
                    .padding(top = if (top) inside(true) else 0.dp, bottom = if (top) 0.dp else inside(false)).zIndex(carried),
            ) { anchored(null, top) }
        }
        DockedActionBar(workspace, session, besidePanels(places, area.panels), Modifier.fillMaxSize())
        // A hold menu opened by its key stands over the middle of the bar, or where the bar would be.
        Box(Modifier.align(Alignment.BottomCenter).offset(x = area.barShift).padding(bottom = ACTION_BAR_EDGE).height(ACTION_BAR_HEIGHT)) {
            KeyedHoldMenu(workspace)
        }
        CubeLanding(spot) { place ->
            when (place) {
                CubePlace.TopLeft -> PaddingValues(start = places.pastAtTop(Edge.Left, area, density), top = PANEL_GAP)
                CubePlace.TopRight -> PaddingValues(end = places.pastAtTop(Edge.Right, area, density), top = PANEL_GAP)
                CubePlace.Top -> PaddingValues(top = inside(true))
                CubePlace.Bottom -> PaddingValues(bottom = inside(false))
                CubePlace.BottomLeft -> PaddingValues(start = PANEL_EDGE, bottom = PANEL_EDGE + FLOATING_STATUS + PANEL_GAP)
                CubePlace.BottomRight -> PaddingValues(end = places.eyeEdge(), bottom = OVER_EYE)
            }
        }
        FrameRateShown(workspace, places, area, Modifier.align(Alignment.TopStart))
        val foot = PANEL_EDGE + FLOATING_STATUS + PANEL_GAP + if (cube.at(Edge.Left, false)) ViewCubeSize + PANEL_GAP else 0.dp
        PartPanels(workspace, session, places) { side -> margins(if (side == Edge.Left) foot else PANEL_EDGE + eyeRoom) }
        LargerCode(session, maxWidth, maxHeight)
        val overMiddle =
            (if (cube.at(null, true)) ViewCubeSize + PANEL_GAP else 0.dp) +
                if (barAt == BarPlace.At.Top) ACTION_BAR_HEIGHT + PANEL_GAP else 0.dp
        // What stands at the top's middle stands under the view cube and the action bar where they are there.
        val top = Modifier.align(Alignment.TopCenter).padding(top = PATH_TOP + overMiddle)
        EditingPath(session, top)
        // What the tab has to tell, then the heads-up under it, over the model, so nothing moves for them.
        Column(
            Modifier.align(Alignment.TopCenter).padding(top = HEADS_UP_TOP + overMiddle)
                .padding(horizontal = NOTICE_MARGIN).graphicsLayer(),
            Arrangement.spacedBy(NOTICE_GAP),
            Alignment.CenterHorizontally,
        ) {
            PartNotices(workspace, session)
            HeadsUp(session, Modifier) { workspace.notices.notify(Tab.Part(session), it) }
        }
        menuAt?.let { at -> ContextMenu(workspace, at) { menu(null) } }
    }
}

/** The room at the view's sides that its docked panels take, with a gap round them, for what docks inside of them. */
private fun besidePanels(places: PanelPlaces, shown: Set<String>): PaddingValues {
    val taken = { side: Edge -> PANEL_EDGE + if (places.docked(side, shown)) places.width(side) + PANEL_GAP else 0.dp }
    return PaddingValues(taken(Edge.Left), PANEL_EDGE, taken(Edge.Right), PANEL_EDGE)
}

/** The margins the panels at one side keep, [foot] of it under them. */
private fun margins(foot: Dp) = PaddingValues(PANEL_EDGE, PANEL_EDGE, PANEL_EDGE, foot)

private val SIDES = listOf(Edge.Left, Edge.Right)

// The view cube carried is drawn over all else that stands over the view.
private const val CARRIED = 1f

/** The panels over the part: its elements, what is picked with what belongs to it, and Git's where its project is in a repository. */
@Composable
private fun PartPanels(workspace: Workspace, session: Session, places: PanelPlaces, margins: (Edge) -> PaddingValues) {
    PanelsKept(workspace.layouts)
    val stack = PanelStack()
    // Titled by what it shows: the part's name is on its tab, and where editing in place is, in the path above.
    // One plus at the top of the hierarchy adds to what this panel lists; New drawing, which opens a sheet of its own, is
    // in the menu (docs/ux-standards.md §13).
    // Both made once: made anew as the inspector's panels are found, at each step of a drag, they would compose the list again.
    val adds = remember<@Composable RowScope.() -> Unit>(session) {
        {
            IconButton(Icons.Outlined.Tune, PARAMETERS_BUTTON, { session.showParameters() }, modifier = Modifier.testTag(PARAMETERS_BUTTON))
            AddMenu(session)
        }
    }
    val lists = remember<@Composable ColumnScope.() -> Unit>(workspace, session) {
        { ElementsContent(session) { workspace.openDrawing(session, it) } }
    }
    stack.add(Panel.ELEMENTS, Language.spoken.elements(), Icons.Outlined.AccountTree, adds, scrolls = false, content = lists)
    // The inspector stands down with nothing selected, unless the settings keep it (regression case 324) or a tool is open.
    if (watched(session, workspace) { inspectorShows(workspace, session) }) stack.InspectorPanels(session)
    // The Git panel shows only for open project directories inside a Git repository (Decision 16).
    stack.GitPanel(workspace, session)
    CompositionLocalProvider(LocalOpening provides inspectorOpening(session)) {
        StackShown(stack, places, LocalViewRoom.current, margins, Modifier.fillMaxSize())
    }
}

/**
 * The frame rate's readout at the viewport's top left, beside what stands docked at the top of the left edge (its panels,
 * and the view cube where it is there) as ditto3D's stands beside its docked panels, while Show
 * FPS is on and the GPU counts its frames. Where they stand is read from [area] as the readout is placed, so a panel
 * resized or moved moves it without composing anything again; the status at the edge's foot is not among them.
 */
@Composable
private fun FrameRateShown(workspace: Workspace, places: PanelPlaces, area: ViewRoom, modifier: Modifier) {
    val rate = (workspace.modelDrawing as? ModelSurface)?.frameRate ?: return
    val shown = workspace.viewing.fps
    SideEffect { rate.shown = shown }
    if (!shown) return
    FrameRateReadout(
        rate,
        modifier.offset {
            val foot = area.origin.y + (FPS_TOP + ACTION_BAR_HEIGHT).toPx()
            val panels = area.panels.filter { places.docked(Edge.Left, listOf(it)) }.mapNotNull(places::bounds).filter { it.top < foot }
            val cube = area.over[VIEW_CUBE].takeIf { workspace.places.cube.at(Edge.Left, true) }
            val docked = (panels + listOfNotNull(cube)).maxOfOrNull { it.right - area.origin.x }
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
 * Where editing is, from the outside in, each step going back out to it: the document of several parts or the assemblies
 * open, the part, the elements, then the operation and the sketch open. While isolating, that is said beside it, with the way out.
 */
@Composable
private fun EditingPath(session: Session, modifier: Modifier) {
    // By value: an edit that leaves where editing is as it was composes none of it again.
    val steps = watched(session) { pathSteps(session) }
    if (steps.size < 2 && !session.view.isolated) return
    Row(modifier.graphicsLayer().testTag(EDITING_PATH), Arrangement.spacedBy(PATH_GAP), Alignment.CenterVertically) {
        if (steps.size >
            1
        ) {
            Breadcrumbs(steps.map { step -> Crumb(step.name) { session.goTo(step.place) } }, Modifier.weight(1f, fill = false))
        }
        if (session.view.isolated) Isolation(session)
    }
}

@Composable
private fun Isolation(session: Session) = Row(
    Modifier.floating(Floating.Bar, CircleShape).height(Ditto.sizes.control).testTag(ISOLATION).padding(start = 12.dp, end = 4.dp),
    Arrangement.spacedBy(4.dp),
    Alignment.CenterVertically,
) {
    Icon(Icons.Outlined.CenterFocusStrong, null, size = PATH_ICON, tint = Ditto.colors.primary)
    SharedText(ISOLATED, style = Ditto.type.small)
    Button(STOP_ISOLATING, session.view::stopIsolating, modifier = Modifier.pointerTarget(), kind = ButtonKind.Text)
}

/** A step of the path to where editing is: its [name], and the [place] a press on it goes to. */
private data class PathStep(val name: String, val place: PathPlace)

/** Where a step of the path is. */
private sealed interface PathPlace {
    /** The whole document of several parts. */
    data object Whole : PathPlace

    data class Assembly(val id: AssemblyId) : PathPlace

    /** The part, or the element [id] in it. */
    data class Inside(val id: ElementId?) : PathPlace

    /** The operation open, with no sketch open in it. */
    data object Operation : PathPlace

    data object Sketch : PathPlace
}

private fun Session.goTo(place: PathPlace) = when (place) {
    PathPlace.Whole -> view.enterPart(null)
    is PathPlace.Assembly -> view.enterAssembly(place.id)
    is PathPlace.Inside -> view.enter(place.id)
    PathPlace.Operation -> view.sketch.open(null)
    PathPlace.Sketch -> Unit
}

private fun pathSteps(session: Session): List<PathStep> {
    val view = session.view
    // The assemblies open, the outermost first: the one looked at whole, or the ones holding the part.
    val assemblies = view.assembly?.let { open ->
        generateSequence(open) { session.document.assembly(it).parent }.toList().reversed()
    }.orEmpty()
    val whole = PathStep(session.title, PathPlace.Whole).takeIf {
        session.document.parts.size > 1 &&
            (view.inPart || assemblies.isNotEmpty())
    }
    val outside = listOfNotNull(whole) + assemblies.map { PathStep(session.document.assembly(it).name, PathPlace.Assembly(it)) }
    if (!view.inPart) return outside
    val part = session.part
    val elements = view.editing?.let {
        (listOf(it) + part.ancestors(it)).reversed()
    }.orEmpty().map { PathStep(part.element(it).name, PathPlace.Inside(it)) }
    return outside + PathStep(part.name, PathPlace.Inside(null)) + elements + listOfNotNull(
        view.operation?.let(part::featureOrNull)?.let { PathStep(it.name, PathPlace.Operation) },
        view.sketch.feature?.let(part::featureOrNull)?.let { PathStep(it.name, PathPlace.Sketch) },
    )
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

/**
 * The plus at the top of the hierarchy: a part, an assembly, or a part or assembly of another file kept linked to it.
 */
@Composable
private fun AddMenu(session: Session) {
    var open by remember { mutableStateOf(false) }
    val files = LocalPartFiles.current
    Box {
        IconButton(Icons.Outlined.Add, ADD, { open = true }, modifier = Modifier.testTag(ADD_BUTTON))
        if (open) {
            OpenMenu({ open = false }, ADD_MENU) {
                listOf(
                    MenuItem(ADD_PART_TITLE, Icons.Outlined.ViewInAr) { session.addPart() },
                    MenuItem(ADD_ASSEMBLY_TITLE, Icons.Outlined.Widgets) { session.addAssembly() },
                    MenuItem(IMPORT_FROM_FILE, DittoIcons.FolderOpen) { files?.request(FileRequest.ImportDocument(session)) },
                )
            }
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

/**
 * Whether the part evaluated and how long that took, or its first problem, which a click selects, and the selection in
 * words: floating over the model's foot rather than on a bar of its own (regression case 229).
 */
@Composable
private fun FloatingStatus(session: Session, modifier: Modifier) {
    // No surface behind it (regression case 274): a subtle indicator, read over any model by its halo.
    Box(
        modifier.graphicsLayer().height(FLOATING_STATUS).widthIn(max = STATUS_WIDTH).testTag(STATUS_LINE),
        contentAlignment = Alignment.CenterStart,
    ) { Status(session, Modifier) }
}

/** Whether the part evaluated and how long that took, or its first problem, which a click selects; and the selection in words. */
@Composable
private fun Status(session: Session, modifier: Modifier) {
    val colors = Ditto.colors
    // A feature only paused is a warning, behind the sign, never a problem (regression case 693).
    val problems = session.failedProblems()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // The warnings wait here, never written on the model (regression case 573).
        // Composed only where there are warnings: with none, an edit composes none of it again.
        if (session.warnings().isNotEmpty()) WarningsSign(session)
        StatusMark(session)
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
                style = Ditto.type.small.copy(shadow = halo(colors.surface)),
                color = if (first == null) colors.onSurfaceVariant else colors.error,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 8.dp).testTag(STATUS_PROBLEMS).then(
                    if (first == null) Modifier else Modifier.pointerTarget().clickable { listed = !listed },
                ),
            )
            if (listed && problems.isNotEmpty()) ProblemsList(session, problems) { listed = false }
        }
        StopWorking(session)
        describe(session, session.view.selection)?.let {
            Text(
                " · $it",
                style = Ditto.type.small.copy(shadow = halo(colors.surface)),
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
private fun ProblemsList(session: Session, problems: List<Problem>, close: () -> Unit) = OpenPopover(
    close,
    Modifier.width(PROBLEMS_LIST_WIDTH).heightIn(max = PROBLEMS_LIST_HEIGHT).testTag(PROBLEMS_LIST),
) {
    problems.forEach { problem ->
        val failure = session.failureOf(problem)
        Box(
            Modifier.fillMaxWidth().padding(vertical = 3.dp).pointerTarget().clickable {
                failure.feature?.let { session.view.select(Selection.Feature(it)) }
                close()
            },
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
internal fun LetteredMenu(workspace: Workspace, groups: List<List<Command>>, close: () -> Unit) =
    OpenMenu(close, lettered = true) { menuEntriesOf(workspace, groups) }

/**
 * What the right button's menu holds, by what it was opened on (report 260): on an item, only what acts on that item ([menuOrder]);
 * on the void, the view's commands and what can be made in the context. Nothing appears where it does not apply.
 */
internal fun menuGroups(workspace: Workspace): List<List<Command>> {
    val view = workspace.front?.view
    val onItem = view != null && (view.selection != Selection.Empty || view.sketch.feature != null)
    val void = listOf(VOID_VIEW, VOID_CREATE).map { group -> group.mapNotNull { id -> workspace.commandsById[id] } }
    val construction = workspace.front?.let {
        (it.view.selection as? Selection.Feature)?.id?.let(it.part::featureOrNull)
    }?.definition is ConstructionFeature
    val groups = if (onItem) menuOrder(workspace.selectionActions(), construction) else void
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
internal val FLOATING_STATUS = 20.dp
private val STATUS_WIDTH = 420.dp

// Where the heads-up readout sits: at the top of the viewport, under the bar there.
private val HEADS_UP_TOP = 56.dp

// Where the path of what is edited stands under the view's top.
private val PATH_TOP = 14.dp
private val PATH_ICON = 16.dp
private val PATH_GAP = 8.dp

/** How far a notice stands from the edge of what it is over. */
internal val NOTICE_MARGIN = 16.dp
