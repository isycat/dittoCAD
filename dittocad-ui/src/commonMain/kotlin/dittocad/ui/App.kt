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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import dittocad.model.evaluation.Problem
import dittocad.model.evaluation.assembly
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
    // Every hold, a key's, a button's or a press on the model's, reads the long-press time chosen (owner report 626).
    val platform = LocalViewConfiguration.current
    val heldFor = remember(platform, workspace.holdTime.chosen) { HeldFor(platform, workspace.holdTime.chosen.millis) }
    // One painter for each icon, however many places in the window draw it.
    val painters = LocalIconPainters.current ?: remember { IconPainters() }
    CompositionLocalProvider(LocalViewConfiguration provides heldFor, LocalIconPainters provides painters) {
        WindowContent(workspace, window, icon, quit)
    }
}

@Composable
private fun WindowContent(workspace: Workspace, window: TitleBarWindow?, icon: Painter?, quit: () -> Unit) {
    val typing = remember(workspace) { { focused: Boolean -> workspace.typing = focused } }
    val typingPlace = remember { TypingPlace() }
    // Where the keyboard rests when no field has it, so keys reach the keymap from the start and after any field.
    val home = remember { FocusRequester() }
    workspace.files?.let { files ->
        LaunchedEffect(files) {
            launch { files.watchImports() }
            files.serve()
        }
    }
    workspace.reporting?.let { reporting ->
        LaunchedEffect(reporting) { reporting.serve { workspace.notices.notify(workspace.shown, it) } }
    }
    // A tool's key still down at the long-press time is a hold (docs/ux-standards.md §2).
    val pressing = workspace.heldKeys.held
    val longPress = LocalViewConfiguration.current.longPressTimeoutMillis
    LaunchedEffect(pressing) {
        pressing?.let {
            delay(longPress)
            workspace.heldKeys.recognise(workspace, it)
        }
    }
    // The code theme is made once, as the window opens, and again only when another is chosen.
    LaunchedEffect(workspace.codeThemes) { workspace.codeThemes.load() }
    LaunchedEffect(workspace.fileTypes) { workspace.fileTypes.look() }
    // Keys the platform delivers no key event for go to the keymap as any other keys do.
    DisposableEffect(workspace) {
        val stop = UndeliveredKeys.take(workspace::runKeys)
        onDispose { stop() }
    }
    // Made again only when the device or the user's choices change: everything below reads it.
    val flight = workspace.motionSettings.flight
    val motion = remember(workspace.motion, flight) { workspace.motion?.let { Motion(it, flight) } }
    // Every drag in the window is followed, so a list scrolls while one is held at its end (scrollsWhileDragging).
    val drag = remember { WindowDrag() }
    DittoTheme {
        CompositionLocalProvider(
            LocalWindowDrag provides drag,
            LocalTyping provides typing,
            LocalTypingPlace provides typingPlace,
            LocalHome provides home,
            LocalCodeTheme provides workspace.codeThemes.theme,
            LocalModelDrawing provides workspace.modelDrawing,
            LocalMotion provides motion,
            LocalPopups provides workspace.popups,
            LocalKeys provides workspace.keymap::keysFor,
            LocalRecordingKeys provides { workspace.recordingKeys = it },
            LocalConfirmTool provides { workspace.front?.takeIf { it.toolOpen }?.applyTool() },
            LocalMaterials provides workspace.materials,
            LocalHistoryKeys provides remember(workspace) { historyKeysOf(workspace) },
            LocalReportFault provides workspace.reporting?.let { reporting -> { reporting.start(workspace) } },
        ) {
            // Whatever held the keyboard and went, as a closed palette or menu or a value box on a tab left does, leaves it
            // home at once, never with nothing: a key pressed before the next frame reaches the keymap all the same.
            val keys = Modifier.onFocusChanged {
                workspace.keysAway = it.hasFocus && !it.isFocused
                if (!it.hasFocus) home.requestFocus()
            }.focusRequester(home).focusable()
                .onPreviewKeyEvent { shortcut(workspace, it) }
                .onKeyEvent { handleKey(workspace, it) }
            val sideButtons = Modifier.stepOnSideButtons(workspace).confirmOnPressOff(typingPlace, home)
                .keyboardStaysHome(workspace, home)
            // Files dropped anywhere on the window, the start page and the title bar too, open each in a tab; the open file
            // picker takes them instead.
            val drops = workspace.files?.takeIf { !workspace.picking }?.let { files -> Modifier.fileDrops(files::openDropped) } ?: Modifier
            Surface(
                Modifier.fillMaxSize().testTag(APP_ROOT).then(keys).then(sideButtons).then(drops).followsDrags(drag),
                color = MaterialTheme.colorScheme.background,
            ) {
                Box {
                    Column(Modifier.fillMaxSize()) {
                        DittoTitleBar(workspace, window, icon)
                        FileTypesBar(workspace.fileTypes)
                        // The part last shown stays composed while another tab shows, laid out and drawn only once it
                        // shows again: coming back to it from the start page composed and laid its whole screen out
                        // anew, a frame of 18 to 30 ms on the RC buggy (PERF-18). A closed part's tab goes with it.
                        val tab = workspace.shown
                        val kept = remember { KeptPart() }
                        kept.tab = (tab as? Tab.Part ?: kept.tab)?.takeIf { it in workspace.tabs }
                        ShownOrKept(tab is Tab.Part, Modifier.weight(1f).fillMaxWidth()) {
                            Column(Modifier.fillMaxSize()) {
                                kept.tab?.let { part -> key(part.session) { KeptPartScreen(workspace, part.session, tab == part) } }
                            }
                            Column(Modifier.fillMaxSize()) {
                                when (tab) {
                                    is Tab.Part -> Unit
                                    is Tab.Drawing -> key(tab) { DrawingScreen(workspace, tab, Modifier.weight(1f)) }
                                    Tab.Start -> StartPage(workspace, Modifier.weight(1f))
                                    Tab.Settings -> SettingsPage(workspace, Modifier.weight(1f))
                                    // An empty view while the file is read, the opening's bar over it.
                                    is Tab.Reading -> Box(Modifier.weight(1f).fillMaxWidth())
                                }
                            }
                        }
                    }
                    OpeningBar(workspace, Modifier.align(Alignment.Center))
                    // A part's tab shows its notice over its model, clear of what stands at its foot; the others here.
                    val shown = workspace.shown
                    if (shown !is Tab.Part) NoticeBanner(workspace, shown, Modifier.align(Alignment.BottomCenter).padding(NOTICE_MARGIN))
                    if (workspace.paletteOpen) Palette(workspace)
                    workspace.exporting?.let { exporting -> ExportDialog(workspace, exporting) }
                    workspace.reporting?.let { reporting ->
                        reporting.draft?.let { BugReportDialog(reporting, it, workspace::runMarkupKeys) }
                    }
                    workspace.stepOpenings.asking?.let { StepOpeningDialog(it) }
                    workspace.closing?.let { tab -> ClosingDialog(workspace, tab) }
                    if (workspace.quitting) QuittingDialog(workspace, quit)
                    // Over everything else: what is asked of the files waits on it.
                    workspace.FilePickerShown()
                }
            }
        }
    }
}

/**
 * A click on anything but a text field leaves the keyboard with the window, whatever was clicked or where the press was
 * let go (report 585): no button, row or card keeps it to take the
 * next keys, so a click cancelled by moving off a card leaves nothing to press. Tab still moves the keyboard between them.
 */
private fun Modifier.keyboardStaysHome(workspace: Workspace, home: FocusRequester): Modifier {
    // The other button opens a menu, which takes the keyboard for its own letters: its press is left to it.
    var primary = false
    return pointerPresses(workspace, PointerEventPass.Final) { step ->
        when (step.kind) {
            StepKind.PRESS -> primary = step.buttons.isPrimaryPressed
            // A drag is no click: what has the keyboard keeps it (owner report 644).
            StepKind.DRAGGED -> primary = false
            StepKind.RELEASE -> if (primary && !workspace.typing) home.requestFocus()
            else -> Unit
        }
    }
}

/**
 * A key held with Ctrl, Alt or Cmd reaches the keymap before whatever has the keyboard (owner report 585), so no button,
 * row, card or panel that holds it can swallow a shortcut: Ctrl+Space, Ctrl+Tab, Ctrl+Alt+Left, Ctrl+Z. A text field keeps
 * its own Ctrl keys (copy, paste, select all) but Ctrl+Space and Ctrl+Tab. Space or Enter held with any of them never
 * presses the button, row or card that has the keyboard: a shortcut is never a click.
 */
internal fun shortcut(workspace: Workspace, event: KeyEvent): Boolean {
    if (workspace.recordingKeys) return false
    if (!(event.isCtrlPressed || event.isAltPressed || event.isMetaPressed)) return false
    // While a field or anything else has the keyboard, its keys are its own: only the chords no field uses go past it
    // (report 640).
    val ran = (!workspace.keysOwned || passesFields(event)) && handleKey(workspace, event)
    return ran || (!workspace.keysOwned && (event.key == Key.Spacebar || event.key == Key.Enter || event.key == Key.NumPadEnter))
}

/**
 * Whether [event] is one of the few chords no text field uses, which reach the keymap whatever has the keyboard:
 * Ctrl+Space, Ctrl+Tab and Ctrl+Shift+Tab. Ctrl+Alt is AltGr on many layouts, typing a character, so it never is.
 */
internal fun passesFields(event: KeyEvent): Boolean = event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed &&
    ((event.key == Key.Spacebar && !event.isShiftPressed) || event.key == Key.Tab)

/**
 * A press that starts off the text field that has the keyboard and leaves it there once it is done confirms the field,
 * as Enter would, by taking the keyboard [home] (owner report 279); the press does what it does all the same, so a click
 * on another row picks it. A press into another field takes the keyboard there itself, so it is left to do so.
 */
private fun Modifier.confirmOnPressOff(place: TypingPlace, home: FocusRequester): Modifier {
    var held: Any? = null
    return pointerPresses(place, PointerEventPass.Final) { step ->
        when (step.kind) {
            StepKind.PRESS -> held = place.owner?.takeIf { place.off(step.position) }
            // A drag, as one turning or moving the view, is no click: the field keeps the keyboard (owner report 644).
            StepKind.DRAGGED -> held = null
            StepKind.RELEASE -> {
                if (held != null && place.owner === held) home.requestFocus()
                held = null
            }
            else -> Unit
        }
    }
}

/**
 * The mouse's back and forward buttons, pressed anywhere in the window, step back and forward through where the user has
 * been, as the keys bound to the same commands do; nothing under the pointer sees the press. While a dialog or the file
 * picker is open they are its own: the picker goes back and forward through its folders, and nothing behind it moves.
 */
private fun Modifier.stepOnSideButtons(workspace: Workspace): Modifier = pointerPresses(workspace, PointerEventPass.Initial) { step ->
    if (step.kind != StepKind.PRESS) return@pointerPresses
    val back = when (step.button) {
        PointerButton.Back -> true
        PointerButton.Forward -> false
        else -> return@pointerPresses
    }
    if (workspace.popups.modal) workspace.popups.step(back) else workspace.runCommand(if (back) Commands.PREVIOUS else Commands.NEXT)
    step.consume()
}

/**
 * Runs the command a key press is bound to, and says whether one ran. While a text field has the keyboard, only keys
 * with Ctrl or Alt reach the keymap, so typing never runs a command.
 */
fun handleKey(workspace: Workspace, event: KeyEvent): Boolean {
    // A dialog or the file picker open takes every key: nothing behind it runs (owner, 2026-12-02).
    if (workspace.popups.modal) return modalKey(workspace, event)
    // Ctrl held while a handle waits shows the planes through the origin, to reach one.
    val ctrl = event.key == Key.CtrlLeft || event.key == Key.CtrlRight
    if (ctrl) workspace.front?.view?.reaching?.planes = event.type == KeyEventType.KeyDown
    // A key held for what acts while it is held, as Ctrl to look under the tool open (report 648).
    if (workspace.holdKey(event)) return true
    return when (event.type) {
        KeyEventType.KeyDown -> keyDown(workspace, event)
        // A tool's key let go ends what its hold began, or acts as its tap (docs/ux-standards.md §2).
        KeyEventType.KeyUp -> keyName(event.key)?.let { workspace.heldKeys.up(workspace, it) } == true
        else -> false
    }
}

/**
 * A key reaching the window while a dialog or the file picker is open: Escape closes the newest popup, any other key
 * goes to the newest popup alone. A key it does not take does nothing: the keymap, tools, holds and questions behind it
 * never see it, and keys the platform handles itself, as Tab between a dialog's fields, are left to it.
 */
private fun modalKey(workspace: Workspace, event: KeyEvent): Boolean {
    if (event.type != KeyEventType.KeyDown) return false
    if (event.key == Key.Escape && !workspace.typing) return workspace.popups.closeNewest()
    return keysOf(event)?.let(workspace.popups::keys) == true
}

/**
 * A key pressed: Escape closes the newest popup first (report 328), an open menu takes its rows' letters, then an open
 * hold menu's keys run its rows, a heads-up question's keys answer it, a construction tool's way letters choose its way,
 * then the keymap runs, as [handleKey] says.
 */
private fun keyDown(workspace: Workspace, event: KeyEvent): Boolean {
    if (event.key == Key.Escape && workspace.popups.closeNewest()) return true
    // A menu open over the window takes its rows' letters first.
    if (keysOf(event)?.let(workspace.popups::keys) == true) return true
    // What has the keyboard keeps every key it did not take but the chords no field uses (owner report 640).
    // Escape still reaches the keymap from what is no text field, as a menu or a button the keyboard was tabbed to.
    val escapes = event.key == Key.Escape && !workspace.typing
    if (workspace.keysOwned && !passesFields(event) && !escapes) return false
    // A size typed while a sketch tool draws takes the keys it types first; a heads-up question's letters come next.
    return workspace.front?.let { typedSize(it, event) } == true ||
        keysOf(event)?.let { workspace.keysTaken(it, keyName(event.key)) } == true
}

/**
 * [keys], their key [name], taken by the first that takes them: the held tool's key repeating, which does nothing (a
 * hold is one input, owner 2026-11-20), an open hold menu, a question, the open tool's way, a tool's key, the keymap.
 */
internal fun Workspace.keysTaken(keys: String, name: String?): Boolean = name?.let(heldKeys::repeats) == true ||
    holdMenus.keys(this, keys) || answerQuestion(keys) || front?.wayKey(keys) == true || pressTool(keys, name) || runKeys(keys)

/** The part last shown, kept composed while another tab shows: see [ShownOrKept]. */
private class KeptPart {
    var tab: Tab.Part? = null
}

/**
 * The kept part's screen, [shown] or not: left for another tab, it gives up the keyboard, which goes home as it went
 * when the part's screen was let go, and tells the semantics nothing.
 */
@Composable
private fun ColumnScope.KeptPartScreen(workspace: Workspace, session: Session, shown: Boolean) {
    var holdsKeys by remember { mutableStateOf(false) }
    val home = LocalHome.current
    if (!shown && holdsKeys) SideEffect { home?.requestFocus() }
    // Hidden, nothing of it is told to the semantics: not to a screen reader, not to a test.
    val told = if (shown) Modifier else Modifier.clearAndSetSemantics {}
    Column(
        Modifier.weight(1f).fillMaxWidth().then(told).onFocusChanged {
            holdsKeys = it.hasFocus
        },
    ) { PartScreen(workspace, session, shown) }
}

/**
 * The kept part's screen, first, and the screen of the tab shown otherwise, second: only the one showing is measured,
 * placed and drawn. Unplaced, the part's screen takes no pointer, draws nothing, and its viewport asks nothing of the
 * GPU, while what it composed waits for its return.
 */
@Composable
private fun ShownOrKept(partShown: Boolean, modifier: Modifier, content: @Composable () -> Unit) =
    Layout(content, modifier) { screens, constraints ->
        val shown = screens.getOrNull(if (partShown) 0 else 1)?.measure(constraints)
        layout(constraints.maxWidth, constraints.maxHeight) { shown?.place(0, 0) }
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
        // A double click climbs one level: to what the click is on belongs to, whole, then into it (owner report 292).
        Viewport(session, menu = menu, opens = { pick, before -> climb(session, pick, before) }, modifier = Modifier.fillMaxSize())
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
        // The inspector stands down with nothing selected, unless the settings keep it (owner report 324) or a tool is
        // open, which opens it where it was folded: an open tool always shows its panel.
        val shows = { panel: Panel -> panel != Panel.INSPECTOR || inspectorShows(workspace, session) }
        val toolOpen = watched(session) { session.openTool() != null }
        LaunchedEffect(toolOpen) { if (toolOpen) workspace.panels.unfold(Panel.INSPECTOR) }
        // What is to take the keys in the inspector is shown, as an open tool's panel is.
        val focusing = session.view.focusing != null
        LaunchedEffect(focusing) { if (focusing) workspace.panels.unfold(Panel.INSPECTOR) }
        Row(Modifier.fillMaxSize().padding(PANEL_GAP)) {
            // A panel, the view cube or the action bar carried out of a column is drawn over the other column.
            val carried = area.moving?.let { workspace.panels[it].side } ?: area.anchorSlot?.from
            Side.entries.forEach { side ->
                if (side == Side.RIGHT) Spacer(Modifier.weight(1f))
                PanelColumn(
                    side,
                    workspace.panels,
                    Modifier.zIndex(if (carried == side) 1f else 0f),
                    shows = shows,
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
        FloatingPanels(workspace.panels, maxWidth, maxHeight, anchoredAt, shows) { panel -> PanelFor(panel, workspace, session) }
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
        Crumb(Icons.Outlined.Widgets, "Assembly", session.document.assembly(id).name, current = !view.inPart && id == view.assembly) {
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
    Crumb(Icons.Outlined.ViewInAr, "Part", part, current = editing == null && operation == null && sketch == null) {
        session.view.enter(null)
    }
    path.forEach { (id, name) ->
        PathArrow()
        Crumb(Icons.Outlined.Category, "Element", name, current = id == editing && operation == null && sketch == null) {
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
    session.view.selection != Selection.Empty || workspace.panels.inspectorAlways || session.openTool() != null ||
        session.view.parametersShown

/** Marks where editing in place is, at the top of the viewport. */
const val EDITING_PATH = "editing-path"

/** Marks what the path says while isolating, and its way out. */
const val ISOLATION = "isolation"

private const val ISOLATED = "Isolated view"

/** The way out of isolating, on the path. */
const val STOP_ISOLATING = "Exit isolated view"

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
const val PARAMETERS_BUTTON = "Parameters"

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
const val ADD = "Add"
const val ADD_MENU = "add-menu"
const val ADD_BUTTON = "add-button"
const val ADD_PART_TITLE = "Add part"
const val ADD_ASSEMBLY_TITLE = "Add assembly"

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
    // A feature only paused is a warning, behind the sign, never a problem (owner report 693).
    val problems = session.failedProblems()
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        // The warnings wait here, never written on the model (owner report 573).
        // Composed only where there are warnings: with none, an edit composes none of it again.
        if (session.warnings().isNotEmpty()) WarningsSign(session)
        if (session.evaluating) {
            CircularProgressIndicator(Modifier.size(STATUS_SPINNER), strokeWidth = 1.5.dp, color = colors.primary)
        } else {
            Box(Modifier.size(STATUS_DOT).background(if (problems.isEmpty()) Included else colors.error, CircleShape))
        }
        val first = problems.firstOrNull()?.let { session.failureOf(it, fixing = false) }
        val state = when {
            session.evaluating -> "Evaluating; the last result is shown until it is done"
            first == null -> "Evaluated in ${duration(session.evaluationTime)}"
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

/** A tool's [keys] pressed, by its key [name], taken by [Workspace.heldKeys] where they are a tool's; returns whether they were. */
private fun Workspace.pressTool(keys: String, name: String?): Boolean {
    name ?: return false
    return keymap.commandFor(keys, keyScopes())?.let { heldKeys.down(this, name, it) } == true
}

/** A short duration in whole milliseconds, which is as fine as the status line needs. */
private fun duration(time: Duration): String = time.inWholeMilliseconds.let { if (it == 0L) "under 1 ms" else "$it ms" }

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
            if (index > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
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

/** Asks whether a .step that carries a dittoCAD document opens as the document or as STEP (owner report 299). */
@Composable
private fun StepOpeningDialog(opening: StepOpening) {
    val answers = listOf(
        DialogAnswer("Open as STEP") { opening.answer.complete(false) },
        DialogAnswer("Open the document", primary = true) { opening.answer.complete(true) },
    )
    Confirmation(
        "Open STEP",
        "${opening.name} carries a dittoCAD document",
        "Open the document to edit it and save it back into this .step, or open as STEP to import its solids alone.",
        answers,
    ) { opening.answer.complete(null) }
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

/**
 * The app's one dialog (owner report 271): compose-lib's slim one, opaque, as a question over the whole window is; only
 * what floats over the model is see-through (owner report 332).
 */
@Composable
private fun Confirmation(title: String, question: String, detail: String, answers: List<DialogAnswer>, close: () -> Unit) {
    ModalSurface(close)
    // Every answer has a key: its underlined letter, from its label as shown (docs/ux-standards.md §4).
    val letters = mnemonicsOf(answers.map { it.label })
    SlimDialog(
        title,
        question,
        detail,
        answers.mapIndexed { i, answer ->
            answer.copy(letterAt = letters[i])
        },
        close,
        Modifier.testTag(CONFIRMATION),
    )
}

/** Marks the questions asked over the window. */
const val CONFIRMATION = "confirmation"

/**
 * The commands that can run where the window is now, and only those (owner, 2026-11-18): the selection's actions first,
 * then those run from it last, each with its menu, icon and keys.
 */
@Composable
private fun Palette(workspace: Workspace) {
    val list = workspace.paletteList?.let(workspace.quickLists::at)
    val listed = list?.commands?.mapNotNull { id -> workspace.commandsById[id]?.takeIf { it.available(workspace) } }
        ?: paletteCommands(workspace)
    val item = { command: Command ->
        val look = command.lookIn(workspace)
        PaletteItem(
            command.listed(look.title),
            detail = command.category,
            icon = look.icon,
            shortcut = keysReaching(workspace, command.id),
            keywords = command.keywords,
            enabled = command.available(workspace),
        ) {
            workspace.recentCommands.ran(command.id)
            workspace.runCommand(command.id)
        }
    }
    val items = listed.map(item)
    // The quick actions stand first while nothing is typed, numbered; one that cannot run here stands greyed, keeping its number.
    val quick = if (list == null) {
        workspace.quickActions.commands.mapNotNull { id -> workspace.commandsById[id] }.map(item)
    } else {
        emptyList()
    }
    val found = if (list == null) workspace.front?.let(::partItems).orEmpty() else emptyList()
    val close = {
        workspace.paletteOpen = false
        workspace.paletteList = null
    }
    ClosesOnEscape(close)
    CommandPalette(
        items + found,
        onDismiss = close,
        placeholder =
        list?.let { "Search ${it.name}" } ?: "Search commands, elements and parameters",
        quick = quick,
    )
}

/**
 * What the palette lists where [workspace] is now: each command that can run, the selection's actions first; a way that
 * would only open as an operation waiting for its picks is not one of them.
 */
internal fun paletteCommands(workspace: Workspace): List<Command> {
    val runnable = workspace.commands.filter { it.available(workspace) }
    val (forSelection, rest) = runnable.partition { it.forSelection && it.offeredFor(workspace) }
    return forSelection + workspace.recentCommands.first(rest) { it.id }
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

/** Undo and Redo by the keys the keymap binds them to, from a field too (report 576). */
private fun historyKeysOf(workspace: Workspace) = HistoryKeys(
    takes = { keys -> workspace.keymap.commandFor(keys, workspace.keyScopes()) in HISTORY_COMMANDS },
    runs = { keys -> workspace.runKeys(keys) },
)

private val HISTORY_COMMANDS = setOf(Commands.UNDO, Commands.REDO)
