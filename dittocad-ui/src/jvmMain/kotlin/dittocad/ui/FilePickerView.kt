package dittocad.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DesktopWindows
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Usb
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.DialogAnswer
import com.isycat.compose.components.SlimDialog
import com.isycat.compose.components.inFrameOfItsOwn
import com.isycat.compose.components.outerShadow
import dittocad.ui.FilePicker.Companion.baseOf
import java.nio.file.Path
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/**
 * The file picker over the whole window while it asks (docs/ux-standards.md, File pickers): the window dimmed behind a
 * card holding, across its top, Back, Forward and Up, the location (each folder a step to click; a click past them, or
 * Ctrl+L, types or pastes a location), a search of the directory, New directory, hidden files and Refresh; down its side, the
 * system's places; the folder's rows, folders first, sorted by name, date or size; and at its foot, saving, the name and
 * its type, then Cancel and the main button. It is modal: every key is its own, read from the keymap, and files dropped
 * on it from the system's file manager are taken as a typed location is.
 */
@Composable
fun FilePickerView(picker: FilePicker) {
    val now = picker.asking ?: return
    val keysFor = LocalKeys.current
    val keys by rememberUpdatedState(keysFor)
    // Escape, the keys that reach the window and the mouse's back and forward buttons go to the picker alone while it
    // shows: nothing behind it acts.
    ModalSurface(picker::back, keys = { pressed -> picker.key(pressed, keys) || true }) { back ->
        picker.act(if (back) PickerAction.BACK else PickerAction.FORWARD)
    }
    val browser = now.browser
    // Closing, it gives the keyboard back to the window, so its shortcuts act at once: the field that had it is gone.
    val focusManager = LocalFocusManager.current
    DisposableEffect(now) { onDispose { focusManager.clearFocus(force = true) } }
    LaunchedEffect(browser, browser.folder) { browser.load() }
    val focus = remember(now) { PickerArea.entries.associateWith { FocusRequester() } }
    LaunchedEffect(now, now.area, now.editingLocation, browser.edits.renaming) {
        if (browser.edits.renaming == null) runCatching { focus.getValue(now.area).requestFocus() }
    }
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        Modifier.fillMaxSize().background(colors.scrim.copy(alpha = SCRIM)).taps(Unit) {}
            // Its keys come before the field that has the keyboard: a field keeps only what it types and edits with. A key
            // that moves the keyboard (Ctrl+L, Alt+N, Tab) moves it at once, before the window draws again, so what is
            // typed straight after reaches where it went, never the field it left.
            .onPreviewKeyEvent { event ->
                val taken = event.type == KeyEventType.KeyDown && keysOf(event)?.let { picker.key(it, keys) } == true
                val moved = taken && picker.asking === now && browser.edits.renaming == null
                if (moved) runCatching { focus.getValue(now.area).requestFocus() }
                taken
            }
            .fileDrops(now::dropped)
            .testTag(FILE_PICKER),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = colors.surfaceContainer,
            modifier = Modifier.size(minOf(maxWidth - MARGIN, WIDTH), minOf(maxHeight - MARGIN, HEIGHT)).taps(Unit) {}
                .outerShadow(8.dp, MaterialTheme.shapes.medium),
        ) {
            Column {
                TitleRow(now.request.title, picker::cancel)
                Toolbar(picker, now, focus, keysFor)
                Rule()
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    Places(now, focus.getValue(PickerArea.PLACES))
                    UprightRule(Modifier.fillMaxHeight())
                    Rows(now, focus.getValue(PickerArea.LIST), Modifier.weight(1f).fillMaxHeight())
                }
                Rule()
                Foot(picker, now, focus)
            }
        }
        browser.choice.replacing?.let { file ->
            SlimDialog(
                FilePicker.REPLACE,
                Language.spoken.pickerIsAlreadyThere(file.fileName),
                Language.spoken.pickerReplaceIt(),
                listOf(
                    DialogAnswer(Language.spoken.pickerCancel(), onClick = picker::back),
                    DialogAnswer(FilePicker.REPLACE, primary = true, letterAt = 0, onClick = picker::replace),
                ),
                picker::back,
                Modifier.testTag(FILE_PICKER_REPLACE),
            )
        }
    }
}

@Composable
private fun TitleRow(title: String, cancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(TITLE_HEIGHT).padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Folder, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f), maxLines = 1)
        PanelButton(Icons.Outlined.Close, Language.spoken.pickerCancel(), onClick = cancel)
    }
}

/** An action's name with the keys that do it now, as every tooltip says them. */
private fun said(action: PickerAction, keysFor: (String) -> String?): String =
    keysFor(action.id)?.let { "${action.title} ($it)" } ?: action.title

@Composable
private fun Toolbar(picker: FilePicker, now: FilePicker.Asking, focus: Map<PickerArea, FocusRequester>, keysFor: (String) -> String?) {
    val browser = now.browser
    Row(
        Modifier.fillMaxWidth().height(TOOLBAR_HEIGHT).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        PanelButton(PickerAction.BACK.icon, said(PickerAction.BACK, keysFor), enabled = browser.history.canGoBack) {
            picker.act(PickerAction.BACK)
        }
        PanelButton(PickerAction.FORWARD.icon, said(PickerAction.FORWARD, keysFor), enabled = browser.history.canGoForward) {
            picker.act(PickerAction.FORWARD)
        }
        PanelButton(PickerAction.UP.icon, said(PickerAction.UP, keysFor), enabled = browser.history.canGoUp) { picker.act(PickerAction.UP) }
        Spacer(Modifier.width(4.dp))
        Box(Modifier.weight(1f)) {
            // The field is always there, under the steps while they show, so Ctrl+L gives it the keyboard at once. Under
            // them it holds what Ctrl+L puts in it, the folder all selected, so keys typed before it is drawn again edit that.
            val idle = browser.folder?.toString().orEmpty().let { TextFieldValue(it, TextRange(0, it.length)) }
            Field(
                if (now.editingLocation) now.location else idle,
                { now.location = it },
                Modifier.fillMaxWidth().alpha(if (now.editingLocation) 1f else 0f).focusRequester(focus.getValue(PickerArea.LOCATION))
                    .then(if (now.editingLocation) Modifier.testTag(FILE_PICKER_LOCATION) else Modifier),
                FieldLook(placeholder = Language.spoken.pickerDirectoryOrFile()),
            )
            if (!now.editingLocation) Steps(browser) { now.moveTo(PickerArea.LOCATION) }
        }
        Spacer(Modifier.width(4.dp))
        // As tall as the location beside it, and as far from it as from the buttons after it.
        SearchBox(
            browser.query,
            browser::search,
            Language.spoken.pickerSearchDirectory(),
            focus.getValue(PickerArea.SEARCH),
            Modifier.width(SEARCH_WIDTH).onFocusChanged { if (it.hasFocus) now.moveTo(PickerArea.SEARCH) }.testTag(FILE_PICKER_SEARCH),
            height = FIELD_HEIGHT.value.toInt(),
        )
        Spacer(Modifier.width(4.dp))
        PanelButton(PickerAction.NEW_FOLDER.icon, said(PickerAction.NEW_FOLDER, keysFor), enabled = browser.folder != null) {
            picker.act(PickerAction.NEW_FOLDER)
        }
        PanelButton(
            if (browser.showHidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
            if (browser.showHidden) Language.spoken.pickerHideHidden() else Language.spoken.pickerShowHidden(),
            selected = browser.showHidden,
        ) { browser.showHidden = !browser.showHidden }
        PanelButton(PickerAction.REFRESH.icon, said(PickerAction.REFRESH, keysFor)) { picker.act(PickerAction.REFRESH) }
    }
}

/** The open folder's location as steps, each folder a step that opens it; a click past the last types the location. */
@Composable
private fun Steps(browser: FileBrowser, edit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    val steps = remember(browser.folder) { stepsOf(browser.folder) }
    // A long location shows its end, the folder open.
    LaunchedEffect(steps) {
        inFrameOfItsOwn()
        scroll.scrollTo(scroll.maxValue)
    }
    Row(
        Modifier.fillMaxWidth().height(FIELD_HEIGHT).clip(MaterialTheme.shapes.small).background(colors.surfaceContainerHighest)
            .clickable(onClick = edit).pointerTarget().padding(horizontal = 4.dp).testTag(FILE_PICKER_STEPS),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f, fill = false).horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
            Step(Icons.Outlined.Computer, Language.spoken.pickerThisComputer(), browser.folder == null) { browser.history.go(null) }
            steps.forEachIndexed { index, (path, name) ->
                Icon(Icons.Outlined.ChevronRight, null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
                Step(null, name, index == steps.lastIndex) { browser.history.go(path) }
            }
        }
        Spacer(Modifier.weight(1f, fill = true))
    }
}

@Composable
private fun Step(icon: ImageVector?, name: String, last: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.height(
            FIELD_HEIGHT - 6.dp,
        ).clip(MaterialTheme.shapes.small).clickable(onClick = open).pointerTarget().padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(icon, name, Modifier.size(15.dp), tint = colors.onSurfaceVariant)
        } else {
            Text(
                name,
                style = MaterialTheme.typography.bodyMedium,
                color = if (last) colors.onSurface else colors.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun Places(now: FilePicker.Asking, focus: FocusRequester) {
    val colors = MaterialTheme.colorScheme
    val here = now.area == PickerArea.PLACES
    Column(
        // As wide as its longest place, never less: a drive's name is never cut short.
        Modifier.width(
            IntrinsicSize.Max,
        ).widthIn(min = PLACES_WIDTH).fillMaxHeight().background(colors.surfaceContainerLow).focusRequester(focus).focusable()
            .verticalScroll(rememberScrollState()).padding(6.dp).testTag(FILE_PICKER_PLACES),
    ) {
        now.places.forEach { group ->
            Text(
                group.title,
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp, top = 6.dp, bottom = 4.dp),
            )
            group.places.forEach { place ->
                val keyed = here && now.allPlaces.getOrNull(now.placeCursor) == place
                PlaceRow(place, now.browser.folder == place.path, keyed) {
                    now.open(place)
                    now.moveTo(PickerArea.PLACES)
                }
            }
        }
    }
}

@Composable
private fun PlaceRow(place: FilePlace, open: Boolean, keyed: Boolean, choose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(ROW_HEIGHT).clip(MaterialTheme.shapes.small)
            .background(if (open) colors.secondaryContainer else Color.Transparent)
            .then(if (keyed) Modifier.border(1.dp, colors.primary, MaterialTheme.shapes.small) else Modifier)
            .clickable(onClick = choose).pointerTarget().padding(horizontal = 6.dp).testTag(FILE_PICKER_PLACE + place.name),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(iconOf(place.kind), null, Modifier.size(16.dp), tint = if (open) colors.primary else colors.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(place.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun Rows(now: FilePicker.Asking, focus: FocusRequester, modifier: Modifier) {
    val browser = now.browser
    val colors = MaterialTheme.colorScheme
    val rows = browser.shown
    val list = rememberLazyListState()
    LaunchedEffect(browser.folder) {
        inFrameOfItsOwn()
        list.scrollToItem(0)
    }
    LaunchedEffect(browser.cursor, rows) {
        // The row selected stays in view.
        inFrameOfItsOwn()
        val cursor = browser.cursor
        val visible = list.layoutInfo.visibleItemsInfo
        if (cursor < 0 || visible.isEmpty()) return@LaunchedEffect
        if (cursor <= visible.first().index) {
            list.scrollToItem(cursor)
        } else if (cursor >= visible.last().index) {
            list.scrollToItem(maxOf(0, cursor - visible.size + 2))
        }
    }
    // The right button's menu on empty space: what is done in the folder itself.
    var spaceMenu by remember { mutableStateOf<Offset?>(null) }
    Column(modifier.focusRequester(focus).focusable().testTag(FILE_PICKER_LIST)) {
        Row(Modifier.fillMaxWidth().height(HEADER_HEIGHT).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SortHeader(browser, FileSort.NAME, Language.spoken.pickerName(), Modifier.weight(1f).padding(start = 24.dp))
            SortHeader(browser, FileSort.MODIFIED, Language.spoken.pickerModified(), Modifier.width(DATE_WIDTH))
            SortHeader(browser, FileSort.SIZE, Language.spoken.pickerSize(), Modifier.width(SIZE_WIDTH), end = true)
        }
        Rule()
        Box(
            Modifier.weight(1f).fillMaxWidth().pointerPresses(browser) { step ->
                if (step.kind == StepKind.PRESS && step.buttons.isSecondaryPressed) spaceMenu = step.position
            },
        ) {
            LazyColumn(Modifier.fillMaxSize(), state = list) {
                itemsIndexed(rows, key = { _, row -> row.path.toString() }) { index, row ->
                    FileRow(now, row, index)
                }
            }
            val empty = when {
                browser.loading || rows.isNotEmpty() -> null
                browser.query.isNotBlank() -> Language.spoken.pickerNothingNamed(browser.query.trim())
                browser.entries.isEmpty() && browser.problem == null -> Language.spoken.pickerDirectoryEmpty()
                browser.mode == PickerMode.FOLDER -> Language.spoken.pickerNoDirectories()
                browser.type != null -> Language.spoken.pickerNoKindHere(browser.type?.name.orEmpty())
                else -> Language.spoken.pickerOnlyHidden()
            }
            if (empty != null) Text(empty, Modifier.align(Alignment.Center).padding(24.dp), color = colors.onSurfaceVariant)
            browser.problem?.let { problem ->
                ProblemBanner(problem, Modifier.align(Alignment.BottomCenter)) { browser.problem = null }
            }
            spaceMenu?.let { at -> RowMenu(now, null, at) { spaceMenu = null } }
        }
    }
}

/**
 * The right button's menu on [row], or on the folder's empty space where it is null, at [at] within what was clicked:
 * Open, Rename, New directory, Refresh, and hidden files shown or not; each row's letter runs it, as every right-click
 * menu's does (docs/ux-standards.md §4), and its keys stand at its end.
 */
@Composable
private fun RowMenu(now: FilePicker.Asking, row: FileEntry?, at: Offset, close: () -> Unit) {
    val browser = now.browser
    val keysFor = LocalKeys.current
    val picker = now.picker
    val rows: List<Triple<String, String?, () -> Unit>> = if (row != null) {
        listOf(
            Triple(if (row.folder) Language.spoken.pickerOpen() else now.request.confirm, null) {
                browser.shown.indexOf(row).takeIf { it >= 0 }?.let(now::activate)
                    ?: Unit
            },
            Triple(PickerAction.RENAME.title, keysFor(PickerAction.RENAME.id)) { picker.act(PickerAction.RENAME) },
            Triple(PickerAction.NEW_FOLDER.title, keysFor(PickerAction.NEW_FOLDER.id)) { picker.act(PickerAction.NEW_FOLDER) },
        )
    } else {
        listOf(
            Triple(PickerAction.NEW_FOLDER.title, keysFor(PickerAction.NEW_FOLDER.id)) { picker.act(PickerAction.NEW_FOLDER) },
            Triple(PickerAction.REFRESH.title, keysFor(PickerAction.REFRESH.id)) { picker.act(PickerAction.REFRESH) },
            Triple(if (browser.showHidden) Language.spoken.pickerHideHidden() else Language.spoken.pickerShowHidden(), null) {
                browser.showHidden =
                    !browser.showHidden
            },
        )
    }
    val letters = mnemonicsOf(rows.map { it.first })
    val run = { keys: String ->
        val letter = keys.singleOrNull()?.uppercaseChar()
        val chosen = rows.indices.firstOrNull { i -> letters[i]?.let { rows[i].first[it].uppercaseChar() } == letter }
        chosen?.let {
            close()
            rows[it].third()
        } != null
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { runCatching { focus.requestFocus() } }
    Box(Modifier.offset { IntOffset(at.x.roundToInt(), at.y.roundToInt()) }) {
        DropdownMenu(
            expanded = true,
            onDismissRequest = close,
            // Its letters reach it as every open menu's do, through the window's keys to the newest popup (ClosesOnEscape).
            modifier = Modifier.focusRequester(focus).focusable().testTag(FILE_PICKER_MENU),
        ) {
            ClosesOnEscape(close, run)
            rows.forEachIndexed { i, (title, keys, action) ->
                MenuRow(
                    title,
                    onClick = {
                        close()
                        action()
                    },
                    letterAt = letters[i],
                    trailing = keys?.let {
                        {
                            Text(
                                it,
                                Modifier.padding(start = 24.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SortHeader(browser: FileBrowser, by: FileSort, title: String, modifier: Modifier, end: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val sorted = browser.sort == by
    Row(
        modifier.fillMaxHeight().clickable { browser.sortBy(by) }.pointerTarget(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (end) Arrangement.End else Arrangement.Start,
    ) {
        Text(title, style = MaterialTheme.typography.labelSmall, color = if (sorted) colors.onSurface else colors.onSurfaceVariant)
        if (sorted) {
            Text(
                if (browser.descending) " \u2193" else " \u2191",
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FileRow(now: FilePicker.Asking, row: FileEntry, index: Int) {
    val browser = now.browser
    val colors = MaterialTheme.colorScheme
    val selected = index == browser.cursor
    val renaming = browser.edits.renaming == row.path
    val at by rememberUpdatedState(index)
    // When the row was last pressed: pressed again within a double click's time, it opens.
    var last by remember { mutableLongStateOf(0L) }
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    Box {
        Row(
            Modifier.fillMaxWidth().height(ROW_HEIGHT).padding(horizontal = 4.dp).clip(MaterialTheme.shapes.small)
                .background(if (selected) colors.secondaryContainer else Color.Transparent)
                // Being renamed, the field's own outline is the one outline: none round it.
                .then(
                    if (selected && !renaming && now.area == PickerArea.LIST) {
                        Modifier.border(1.dp, colors.primary, MaterialTheme.shapes.small)
                    } else {
                        Modifier
                    },
                )
                .pointerPresses(row.path) { step ->
                    // Presses on the row being renamed are its field's: a double click selects a word, never opens the row.
                    if (step.kind != StepKind.PRESS || browser.edits.renaming == row.path) return@pointerPresses
                    // A press on another row leaves a rename, taking what was typed.
                    browser.edits.leave()
                    if (step.buttons.isSecondaryPressed) {
                        browser.click(at)
                        now.moveTo(PickerArea.LIST)
                        menuAt = step.position
                        step.consume()
                        return@pointerPresses
                    }
                    if (!step.buttons.isPrimaryPressed) return@pointerPresses
                    if (step.uptimeMillis - last < viewConfiguration.doubleTapTimeoutMillis) {
                        last = 0L
                        now.activate(at)
                    } else {
                        last = step.uptimeMillis
                        browser.click(at)
                        now.moveTo(PickerArea.LIST)
                    }
                }
                .testTag(FILE_PICKER_ROW + row.name)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (row.folder) Icons.Outlined.Folder else Icons.AutoMirrored.Outlined.InsertDriveFile,
                null,
                Modifier.size(16.dp),
                tint = if (row.folder) colors.primary else colors.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
            if (renaming) {
                val renameFocus = remember { FocusRequester() }
                LaunchedEffect(Unit) { renameFocus.requestFocus() }
                // Once it has had the keyboard, losing it takes what is typed, as Enter does (docs/ux-standards.md §8).
                var had by remember { mutableStateOf(false) }
                Field(
                    browser.edits.renameText,
                    { browser.edits.renameText = it },
                    Modifier.weight(1f).focusRequester(renameFocus).onFocusChanged { state ->
                        if (state.isFocused) {
                            had = true
                        } else if (had) {
                            browser.edits.leave()
                        }
                    }.testTag(FILE_PICKER_RENAME),
                )
            } else {
                Text(
                    row.name,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (row.hidden) colors.onSurfaceVariant else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                if (row.modified > 0) DATES.format(Instant.ofEpochMilli(row.modified)) else "",
                Modifier.width(DATE_WIDTH),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                if (row.folder) "" else sizeOf(row.size),
                Modifier.width(SIZE_WIDTH),
                style = MaterialTheme.typography.bodySmall.copy(textAlign = TextAlign.End),
                color = colors.onSurfaceVariant,
                maxLines = 1,
            )
        }
        menuAt?.let { inRow -> RowMenu(now, row, inRow) { menuAt = null } }
    }
}

/** Compact warning banner docked over the bottom of the directory list when a picker action is refused. */
@Composable
private fun ProblemBanner(problem: String, modifier: Modifier = Modifier, dismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth().padding(8.dp).testTag(FILE_PICKER_PROBLEM),
        shape = MaterialTheme.shapes.small,
        color = colors.surfaceContainerHighest,
        border = BorderStroke(1.dp, WarningColour),
        shadowElevation = 4.dp,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Outlined.WarningAmber, null, Modifier.size(16.dp), tint = WarningColour)
            Text(
                problem,
                Modifier.weight(1f),
                color = colors.onSurface,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            PanelButton(Icons.Outlined.Close, Language.spoken.pickerDismiss(), onClick = dismiss)
        }
    }
}

@Composable
private fun Foot(picker: FilePicker, now: FilePicker.Asking, focus: Map<PickerArea, FocusRequester>) {
    val browser = now.browser
    val colors = MaterialTheme.colorScheme
    val letters = now.mnemonics.toMap()
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (now.request.offerGit) GitSetupSection(now, focus.getValue(PickerArea.GIT_REMOTE))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            when (browser.mode) {
                PickerMode.SAVE -> {
                    Text(
                        underlinedMark(markedAt(FilePicker.NAME_LABEL, letters[FilePicker.NAME_LABEL])),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    // Away from it, it holds the selection reaching it gives, so keys typed straight after Alt+N, before it is
                    // drawn again, replace the name as they do once it is.
                    Field(
                        TextFieldValue(browser.name, if (now.area == PickerArea.NAME) now.nameSelection else baseOf(browser.name)),
                        { typed ->
                            browser.name = typed.text
                            now.nameSelection = typed.selection
                            browser.problem = null
                        },
                        Modifier.weight(1f).focusRequester(focus.getValue(PickerArea.NAME))
                            .onFocusChanged { if (it.isFocused) now.moveTo(PickerArea.NAME) }.testTag(FILE_PICKER_NAME),
                    )
                }
                PickerMode.OPEN -> Text(
                    browser.selected?.name ?: "",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                PickerMode.FOLDER -> Text(
                    (browser.selected?.path ?: browser.folder)?.toString().orEmpty(),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (now.request.types.isNotEmpty()) TypeChoice(browser)
            Row(
                Modifier.focusRequester(focus.getValue(PickerArea.BUTTONS)).focusable().testTag(FILE_PICKER_BUTTONS),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val keyed = now.area == PickerArea.BUTTONS
                val shape = MaterialTheme.shapes.extraLarge
                val ring = { button: PickerButton ->
                    if (keyed &&
                        now.button == button
                    ) {
                        Modifier.border(2.dp, colors.primary, shape)
                    } else {
                        Modifier
                    }
                }
                OutlinedButton(onClick = picker::cancel, modifier = ring(PickerButton.CANCEL).pointerTarget()) {
                    Text(Language.spoken.pickerCancel())
                }
                Button(
                    onClick = picker::confirm,
                    modifier = ring(PickerButton.CONFIRM).pointerTarget().testTag(FILE_PICKER_CONFIRM),
                ) { Text(underlinedMark(markedAt(now.request.confirm, letters[now.request.confirm]))) }
            }
        }
    }
}

@Composable
private fun GitSetupSection(now: FilePicker.Asking, remoteFocus: FocusRequester) {
    val colors = MaterialTheme.colorScheme
    val toggle = { enabled: Boolean ->
        now.setUpGit = enabled
        now.browser.problem = null
        if (!enabled && now.area == PickerArea.GIT_REMOTE) now.moveTo(PickerArea.NAME)
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.clip(MaterialTheme.shapes.small).clickable { toggle(!now.setUpGit) }.pointerTarget().padding(end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Switch(checked = now.setUpGit, onCheckedChange = toggle, modifier = Modifier.testTag(FILE_PICKER_GIT_TOGGLE))
            Text(Language.spoken.pickerSetUpGit(), style = MaterialTheme.typography.bodyMedium)
        }
        AnimatedVisibility(visible = now.setUpGit) {
            val parsed = ProjectGit.parseRemote(now.gitRemote)
            Column(Modifier.fillMaxWidth().testTag(FILE_PICKER_GIT_SETTINGS), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(Language.spoken.pickerGitRemoteUrl(), style = MaterialTheme.typography.bodyMedium)
                    Field(
                        now.gitRemote,
                        { typed ->
                            now.gitRemote = typed
                            now.browser.problem = null
                        },
                        Modifier.weight(1f).focusRequester(remoteFocus)
                            .onFocusChanged { if (it.hasFocus) now.moveTo(PickerArea.GIT_REMOTE) }
                            .testTag(FILE_PICKER_GIT_URL),
                        code = true,
                        invalid = parsed is RemoteInput.Invalid,
                        placeholder = Language.spoken.pickerGitRemotePlaceholder(),
                    )
                }
                when (parsed) {
                    RemoteInput.None -> Unit
                    RemoteInput.Invalid -> Text(
                        Language.spoken.pickerGitRemoteInvalid(),
                        color = WarningColour,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    is RemoteInput.Valid -> if (!parsed.url.equals(now.gitRemote.trim(), ignoreCase = true)) {
                        Text(
                            Language.spoken.pickerGitRemoteOrigin(parsed.url),
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Which of the asked types shows and is saved as, or every file: as wide as the widest of them whichever is chosen, so
 * choosing another moves nothing beside it (the layout never shifts with what it holds).
 */
@Composable
private fun TypeChoice(browser: FileBrowser) {
    var listing by remember { mutableStateOf(false) }
    val options: List<FileType?> = browser.request.types + listOf(null)
    Box {
        TextButton(onClick = { listing = true }, modifier = Modifier.pointerTarget().testTag(FILE_PICKER_TYPE)) {
            Box {
                options.forEach { option ->
                    Text(option?.label ?: ALL_FILES, Modifier.alpha(0f).clearAndSetSemantics {}, maxLines = 1)
                }
                Text(browser.type?.label ?: ALL_FILES, maxLines = 1)
            }
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp))
        }
        DropdownMenu(listing, onDismissRequest = { listing = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(option?.label ?: ALL_FILES) }, onClick = {
                    browser.choose(option)
                    listing = false
                })
            }
        }
    }
}

/** [folder]'s steps from its drive down: each the folder it opens and its name; none for the drives. */
internal fun stepsOf(folder: Path?): List<Pair<Path, String>> {
    folder ?: return emptyList()
    val root = folder.root ?: return listOf(folder to folder.toString())
    return listOf(root to root.toString().removeSuffix("\\").removeSuffix("/").ifEmpty { "/" }) +
        folder.runningFold(root) { at, name -> at.resolve(name) }.drop(1).map { it to it.fileName.toString() }
}

/** A file's size as Windows Explorer gives it: whole kilobytes, rounded up, grouped as the user's language groups. */
internal fun sizeOf(bytes: Long): String = if (bytes < 0) "" else "${NumberFormat.getIntegerInstance().format((bytes + KB - 1) / KB)} KB"

private fun iconOf(kind: PlaceKind): ImageVector = when (kind) {
    PlaceKind.HOME -> Icons.Outlined.Home
    PlaceKind.DESKTOP -> Icons.Outlined.DesktopWindows
    PlaceKind.DOCUMENTS -> Icons.Outlined.Description
    PlaceKind.DOWNLOADS -> Icons.Outlined.Download
    PlaceKind.DRIVE, PlaceKind.VOLUME -> Icons.Outlined.Storage
    PlaceKind.REMOVABLE -> Icons.Outlined.Usb
    PlaceKind.NETWORK -> Icons.Outlined.Lan
}

private const val KB = 1024L
private const val SCRIM = 0.4f
private val ALL_FILES: String get() = Language.spoken.pickerAllFiles()
private val DATES: DateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())
private val WIDTH = 980.dp
private val HEIGHT = 640.dp
private val MARGIN = 48.dp
private val TITLE_HEIGHT = 34.dp
private val TOOLBAR_HEIGHT = 44.dp
private val FIELD_HEIGHT = 32.dp
private val HEADER_HEIGHT = 26.dp
private val ROW_HEIGHT = 28.dp
private val PLACES_WIDTH = 200.dp
private val SEARCH_WIDTH = 200.dp
private val DATE_WIDTH = 140.dp
private val SIZE_WIDTH = 84.dp

/** Marks the file picker. */
const val FILE_PICKER = "file-picker"
const val FILE_PICKER_LOCATION = "file-picker-location"
const val FILE_PICKER_STEPS = "file-picker-steps"
const val FILE_PICKER_SEARCH = "file-picker-search"
const val FILE_PICKER_PLACES = "file-picker-places"
const val FILE_PICKER_PLACE = "file-picker-place-"
const val FILE_PICKER_LIST = "file-picker-list"
const val FILE_PICKER_ROW = "file-picker-row-"
const val FILE_PICKER_RENAME = "file-picker-rename"
const val FILE_PICKER_MENU = "file-picker-menu"
const val FILE_PICKER_NAME = "file-picker-name"
const val FILE_PICKER_TYPE = "file-picker-type"
const val FILE_PICKER_BUTTONS = "file-picker-buttons"
const val FILE_PICKER_CONFIRM = "file-picker-confirm"
const val FILE_PICKER_PROBLEM = "file-picker-problem"
const val FILE_PICKER_REPLACE = "file-picker-replace"
const val FILE_PICKER_GIT_TOGGLE = "file-picker-git-toggle"
const val FILE_PICKER_GIT_SETTINGS = "file-picker-git-settings"
const val FILE_PICKER_GIT_URL = "file-picker-git-url"
