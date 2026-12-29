package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.isycat.compose.ditto.AroundView
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * What everything dittoCAD draws reads, round [content]: its theme, the hold time chosen, and the window's locals (the
 * keymap's keys, the model's drawing, the popups, the code theme, the materials). Where dittoCAD runs on the editor
 * module host, each document's content and each layer it draws over the host's window are wrapped in it.
 */
@Composable
fun DittoLocals(workspace: Workspace, content: @Composable () -> Unit) {
    val typing = remember(workspace) { { focused: Boolean -> workspace.typing = focused } }
    val typingPlace = remember { TypingPlace() }
    // Made again only when the device or the user's choices change: everything below reads it.
    val flight = workspace.motionSettings.flight
    val motion = remember(workspace.motion, flight) { workspace.motion?.let { Motion(it, flight) } }
    // Every drag in the window is followed, so a list scrolls while one is held at its end (scrollsWhileDragging).
    val drag = remember { WindowDrag() }
    // Every hold, a key's, a button's or a press on the model's, reads the long-press time chosen (regression case 626).
    val platform = LocalViewConfiguration.current
    val heldFor = remember(platform, workspace.holdTime.chosen) { HeldFor(platform, workspace.holdTime.chosen.millis) }
    // One painter for each icon, however many places in the window draw it.
    val painters = LocalIconPainters.current ?: remember { IconPainters() }
    DittoOnHost {
        CompositionLocalProvider(
            LocalViewConfiguration provides heldFor,
            LocalIconPainters provides painters,
            LocalWindowDrag provides drag,
            LocalTyping provides typing,
            LocalTypingPlace provides typingPlace,
            LocalCodeTheme provides workspace.codeThemes.theme,
            LocalModelDrawing provides workspace.modelDrawing,
            LocalMotion provides motion,
            LocalPopups provides workspace.popups,
            LocalKeys provides workspace.keymap::writtenFor,
            LocalConfirmTool provides { workspace.front?.takeIf { it.toolOpen }?.applyTool() },
            LocalMaterials provides workspace.materials,
            LocalHistoryKeys provides remember(workspace) { historyKeysOf(workspace) },
            LocalReportFault provides workspace.reporting?.let { reporting -> { reporting.start(workspace) } },
            content = content,
        )
    }
}

/**
 * What runs while dittoCAD's window is open, whatever window holds it: its files and reports served, imports watched,
 * held keys recognised, work kept till the model shows handed on, the code theme and file types looked at, and keys the platform delivers no event for taken.
 */
@Composable
fun DittoServices(workspace: Workspace) {
    workspace.files?.let { files ->
        LaunchedEffect(files) {
            launch { files.watchImports() }
            files.serve()
        }
    }
    workspace.reporting?.let { reporting ->
        LaunchedEffect(reporting) { reporting.serve { workspace.notices.notify(workspace.shown, it) } }
    }
    LaunchedEffect(workspace.git) { workspace.git.serve() }
    LaunchedEffect(workspace) { workspace.handOnOncePictured() }
    // A tool's key still down at the hold time chosen is a hold (docs/ux-standards.md §2).
    val pressing = workspace.heldKeys.held
    val longPress = workspace.holdTime.chosen.millis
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
}

/**
 * dittoCAD's locals and the keyboard's home round [content]: a window's whole content, or a document's where dittoCAD
 * runs on the editor module host ([hosted]), so the keys pressed in it reach dittoCAD's keymap. A document kept composed
 * behind the one shown ([shown] false) never takes the keyboard.
 */
@Composable
fun DittoKeyed(
    workspace: Workspace,
    modifier: Modifier,
    hosted: Boolean = false,
    shown: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    // Where the keyboard rests when no field has it, so keys reach the keymap from the start and after any field.
    val home = remember { FocusRequester() }
    // Whether the keyboard is anywhere in the content, home or a field in it, as it was told last.
    val holds = remember { booleanArrayOf(false) }
    val scope = rememberCoroutineScope()
    // In a document of the host's, the keyboard went elsewhere in the window may have gone to the host's own field, as
    // quick search's, or to what dittoCAD draws over the window: it comes home a frame later only if nothing took it, in
    // the content or out of it.
    val shownNow by androidx.compose.runtime.rememberUpdatedState(shown)

    // Nothing else holds the keyboard: not the content, not a field, not what is drawn over the window.
    fun free() = !holds[0] && !toolkit.ui.TextFocus.typing && !workspace.keysInLayer
    val regain: () -> Unit = if (!hosted) {
        { home.requestFocus() }
    } else {
        {
            scope.launch {
                withFrameNanos {}
                if (shownNow && free()) home.requestFocus()
            }
        }
    }
    if (hosted) LaunchedEffect(home, shown) { if (shown) home.requestFocus() }
    // A dialog or anything else drawn over the window that had the keyboard and closed leaves it with nothing, and the
    // content, which lost it when that opened, hears nothing of it: the keyboard comes home from there too. From a dialog
    // it does at once, in the frame the dialog goes, so a key pressed right after is not lost.
    val inLayer = workspace.keysInLayer
    if (hosted) LaunchedEffect(inLayer) { if (!inLayer) regain() }
    if (hosted && shown) {
        DisposableEffect(workspace, home) {
            val back = { if (!holds[0] && !toolkit.ui.TextFocus.typing) home.requestFocus() }
            workspace.popups.modalGone = back
            onDispose { if (workspace.popups.modalGone === back) workspace.popups.modalGone = null }
        }
    }
    DittoLocals(workspace) {
        val typingPlace = LocalTypingPlace.current
        val drag = LocalWindowDrag.current
        CompositionLocalProvider(LocalHome provides home) {
            // Whatever held the keyboard and went, as a closed palette or menu or a value box on a tab left does, leaves it
            // home at once, never with nothing: a key pressed before the next frame reaches the keymap all the same.
            val keys = Modifier.onFocusChanged {
                holds[0] = it.hasFocus
                workspace.keysAway = it.hasFocus && !it.isFocused
                if (!it.hasFocus) regain()
            }.focusRequester(home).focusable(enabled = shown)
                // Every key the content hears is offered to the keymap in it, whatever in it takes the key: the host,
                // handed it too as left over, never runs it again.
                .onPreviewKeyEvent {
                    workspace.heardKeys.heard(it)
                    shortcut(workspace, it)
                }
                .onKeyEvent { handleKey(workspace, it) }
            // Where the content stands in the window, as a document's does below the host's tabs: fields are placed in the window.
            val origin = remember { arrayOf(Offset.Zero) }
            val placed = Modifier.onGloballyPositioned { origin[0] = it.positionInWindow() }
            val sideButtons = Modifier.stepOnSideButtons(workspace).confirmOnPressOff(typingPlace, home) { origin[0] }
                .keyboardStaysHome(workspace, home)
            // Files dropped anywhere on the window, the start page and the title bar too, open each in a tab; the open file
            // picker takes them instead.
            val drops = workspace.files?.takeIf { !workspace.picking }?.let { files -> Modifier.fileDrops(files::openDropped) } ?: Modifier
            Surface(
                modifier.testTag(APP_ROOT).then(placed).then(keys).then(sideButtons).then(drops).followsDrags(checkNotNull(drag)) {
                    origin[0]
                },
                color = MaterialTheme.colorScheme.background,
            ) {
                AroundView(panels = workspace.overViews, onTab = false) { Box(content = content) }
            }
        }
    }
}

/**
 * What dittoCAD draws over its window's content: the opening's bar, a notice of a tab other than a part's, the palette,
 * the dialogs open and the file picker, over everything else. [quit] ends the app once the user has said what becomes of
 * changes not saved.
 */
@Composable
fun BoxScope.DittoLayers(workspace: Workspace) {
    SpeaksAsChosen(workspace.interfaceSettings)
    OpeningBar(workspace, Modifier.align(Alignment.Center))
    // A part's tab shows its notice over its model, under the path of what is open; the others here.
    val shown = workspace.shown
    Column(
        Modifier.align(Alignment.TopCenter).padding(horizontal = NOTICE_MARGIN, vertical = NOTICE_GAP),
        Arrangement.spacedBy(NOTICE_GAP),
        Alignment.CenterHorizontally,
    ) {
        FileTypesBar(workspace.fileTypes)
        if (shown !is Tab.Part) NoticeBanner(workspace, shown)
    }
    if (workspace.paletteOpen) Palette(workspace)
    workspace.exporting?.let { exporting -> ExportDialog(workspace, exporting) }
    workspace.reporting?.let { reporting ->
        reporting.draft?.let { draft ->
            // A layer of its own over everything, a host's dialog such as Preferences too: the newest layer is on top.
            Popup(popupPositionProvider = WindowOrigin, properties = PopupProperties(focusable = true)) {
                Box(Modifier.onKeyEvent { handleKey(workspace, it) }) {
                    BugReportDialog(reporting, draft, workspace::runMarkupKeys)
                }
            }
        }
    }
    workspace.stepOpenings.asking?.let { StepOpeningDialog(it) }
    workspace.closing?.let { tab -> ClosingDialog(workspace, tab) }
    workspace.git.pendingDialog?.let { dialog -> GitDialogHost(workspace, dialog) }
    // Over everything else: what is asked of the files waits on it.
    workspace.documentFiles?.Picker()
}

/** A popup laid out from the window's own top left corner, whatever it is opened from. */
private object WindowOrigin : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ) = IntOffset.Zero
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
            // A drag is no click: what has the keyboard keeps it (regression case 644).
            StepKind.DRAGGED -> primary = false
            StepKind.RELEASE -> if (primary && !workspace.typing) home.requestFocus()
            else -> Unit
        }
    }
}

/**
 * A key held with Ctrl, Alt or Cmd reaches the keymap before whatever has the keyboard (regression case 585), so no button,
 * row, card or panel that holds it can swallow a shortcut: Ctrl+Space, Ctrl+Tab, Ctrl+Alt+Left, Ctrl+Z. A text field keeps
 * its own Ctrl keys (copy, paste, select all) but Ctrl+Space and Ctrl+Tab. Space or Enter held with any of them never
 * presses the button, row or card that has the keyboard: a shortcut is never a click.
 */
internal fun shortcut(workspace: Workspace, event: KeyEvent): Boolean {
    if (!(event.isCtrlPressed || event.isAltPressed || event.isMetaPressed)) return false
    // While a field or anything else has the keyboard, its keys are its own: only the chords no field uses go past it
    // (report 640).
    val ran = (!workspace.keysElsewhere || passesFields(event)) && handleKey(workspace, event)
    return ran || (!workspace.keysElsewhere && (event.key == Key.Spacebar || event.key == Key.Enter || event.key == Key.NumPadEnter))
}

/**
 * Whether [event] is one of the few chords no text field uses, which reach the keymap whatever has the keyboard:
 * Ctrl+Space, Ctrl+Tab and Ctrl+Shift+Tab. Ctrl+Alt is AltGr on many layouts, typing a character, so it never is.
 */
internal fun passesFields(event: KeyEvent): Boolean = event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed &&
    ((event.key == Key.Spacebar && !event.isShiftPressed) || event.key == Key.Tab)

/**
 * A press that starts off the text field that has the keyboard and leaves it there once it is done confirms the field,
 * as Enter would, by taking the keyboard [home] (regression case 279), the press placed in the window by the content's
 * [origin]; the press does what it does all the same, so a click
 * on another row picks it. A press into another field takes the keyboard there itself, so it is left to do so.
 */
private fun Modifier.confirmOnPressOff(place: TypingPlace, home: FocusRequester, origin: () -> Offset): Modifier {
    var held: Any? = null
    return pointerPresses(place, PointerEventPass.Final) { step ->
        when (step.kind) {
            StepKind.PRESS -> held = place.owner?.takeIf { place.off(origin() + step.position) }
            // A drag, as one turning or moving the view, is no click: the field keeps the keyboard (regression case 644).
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
    workspace.stepBy(back)
    step.consume()
}

/** The mouse's back ([back]) or forward button: an open dialog's or picker's step, else back or forward through where the user has been. */
fun Workspace.stepBy(back: Boolean) {
    if (popups.modal) popups.step(back) else runCommand(if (back) Commands.PREVIOUS else Commands.NEXT)
}

/**
 * Runs the command a key press is bound to, and says whether one ran. While a text field has the keyboard, only keys
 * with Ctrl or Alt reach the keymap, so typing never runs a command.
 */
fun handleKey(workspace: Workspace, event: KeyEvent): Boolean {
    // A dialog or the file picker open takes every key: nothing behind it runs.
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
    if (event.key == Key.Escape && (workspace.paletteOpen || !workspace.typing)) return workspace.popups.closeNewest()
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
    // What has the keyboard keeps every key it did not take but the chords no field uses (regression case 640).
    // Escape still reaches the keymap from what is no text field, as a menu or a button the keyboard was tabbed to.
    val escapes = event.key == Key.Escape && !workspace.typing
    if (workspace.keysElsewhere && !passesFields(event) && !escapes) return false
    // A size typed while a sketch tool draws takes the keys it types first; a heads-up question's letters come next.
    return workspace.front?.let { typedSize(it, event) } == true ||
        keysOf(event)?.let { workspace.keysTaken(it, keyName(event.key)) } == true ||
        hidesPanels(workspace, event)
}

/** Tab alone, which nothing else took while the view has the keyboard, hides every panel over it, or shows them again. */
private fun hidesPanels(workspace: Workspace, event: KeyEvent): Boolean =
    event.key == Key.Tab && !event.isShiftPressed && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed &&
        (workspace.shown is Tab.Part || workspace.shown is Tab.Drawing) && workspace.overViews.hideOrShow()

/** Asks what becomes of a part's changes before its tab closes: saved first, lost, or the tab kept open. */
@Composable
private fun ClosingDialog(workspace: Workspace, tab: Tab.Part) {
    val files = workspace.files
    val close = { workspace.closing = null }
    val save: (() -> Unit)? = files?.let {
        {
            close()
            it.request(FileRequest.Save(tab.session, ask = false, thenClose = true))
        }
    }
    val lose = { workspace.close(tab) }
    AnswerDialog(
        Language.spoken.saveTheChangesTo(tab.session.title),
        close,
        if (save == null) Language.spoken.donTSave() else Language.spoken.save(),
        save ?: lose,
        Modifier.testTag(CONFIRMATION),
        kind = if (save == null) ButtonKind.Danger else ButtonKind.Main,
        others = { if (save != null) Button(Language.spoken.donTSave(), lose, kind = ButtonKind.Danger) },
    ) { Asked(Language.spoken.yourChangesAreLostIfYou()) }
}

/** Asks whether a .step that carries a dittoCAD document opens as the document or as STEP (regression case 299). */
@Composable
private fun StepOpeningDialog(opening: StepOpening) = AnswerDialog(
    Language.spoken.carriesADittocadDocument(opening.name),
    { opening.answer.complete(null) },
    Language.spoken.openTheDocument(),
    { opening.answer.complete(true) },
    Modifier.testTag(CONFIRMATION),
    cancels = false,
    aside = { Button(Language.spoken.openAsStep(), { opening.answer.complete(false) }) },
) { Asked(Language.spoken.openTheDocumentToEditIt()) }

/** Undo and Redo by the keys the keymap binds them to, from a field too (report 576). */
private fun historyKeysOf(workspace: Workspace) = HistoryKeys(
    takes = { keys -> workspace.keymap.commandFor(keys, workspace.keyScopes()) in HISTORY_COMMANDS },
    runs = { keys -> workspace.runKeys(keys) },
)

private val HISTORY_COMMANDS = setOf(Commands.UNDO, Commands.REDO)
