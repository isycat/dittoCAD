package dittocad.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.Dropdown
import com.isycat.compose.components.DropdownOption
import com.isycat.compose.components.SearchField
import com.isycat.compose.components.bringIntoViewClearOfHints
import com.isycat.compose.ui.AppLayout
import com.isycat.compose.ui.AppTabItem
import com.isycat.compose.ui.TabPlacement
import kotlinx.coroutines.launch

/** The switch that serves dittoCAD to MCP clients, what it is called, and what it says it does. */
const val MCP_SWITCH = "mcp-switch"
val MCP_LABEL: String get() = Language.spoken.letAiAssistantsUseDittocadMcp()
val MCP_CAPTION: String get() =
    Language.spoken.offUnlessYouTurnItOn()

/** Marks each command's row in the keys settings, and the place keys are pressed to bind them. */
const val KEY_ROW = "key-row"
const val KEY_RECORDER = "key-recorder"

/** Keys pressed for [command] that another command, [holder], already has. */
// [keys] of [holder] that [command] would take, by [use].
private class Conflict(val command: String, val keys: String, val holder: String, val use: () -> Unit)

/** The settings' pages, each a tab on the rail at the settings' left. */
enum class SettingsSection(private val titleSaid: () -> String, val icon: ImageVector) {
    GENERAL({ Language.spoken.general() }, Icons.Outlined.Tune),
    KEYBINDINGS({ Language.spoken.shortcuts() }, Icons.Outlined.Keyboard),
    QUICK_LISTS({ Language.spoken.quicklists() }, Icons.AutoMirrored.Outlined.PlaylistPlay),
    QUICK_ACTIONS({ dittocad.ui.QUICK_ACTIONS }, Icons.Outlined.Bolt),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()
}

/**
 * The settings, in a tab of their own, a page for each major section down a rail at their left: General, how views and
 * code volumes work and the panels' places, which can be put back; and Shortcuts, every command and the keys that
 * run it, changed by pressing new ones, with a collision with another command's keys shown as it is made.
 */
@Composable
fun SettingsPage(workspace: Workspace, modifier: Modifier = Modifier) {
    var section by remember { mutableStateOf(SettingsSection.GENERAL) }
    var query by remember { mutableStateOf("") }
    // Opened to find one setting, as a command for it does: searched for it.
    LaunchedEffect(workspace.settingsSearched) {
        workspace.settingsSearched?.let {
            query = it
            workspace.settingsSearched = null
        }
    }
    AppLayout(
        tabs = SettingsSection.entries.map { AppTabItem(it.title) { Icon(it.icon, null) } },
        selectedTabIndex = section.ordinal,
        onTabSelected = {
            section = SettingsSection.entries[it]
            query = ""
        },
        modifier = modifier.testTag(SETTINGS_PAGE),
        accentColor = MaterialTheme.colorScheme.primary,
        tabContainerColor = MaterialTheme.colorScheme.background,
        tabPlacement = TabPlacement.Side,
    ) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.widthIn(max = PAGE_WIDTH).fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 20.dp)) {
                SettingsSearchBox(query) { query = it }
            }
            // Searching, every page's settings the search finds, under their pages' and headings' names.
            if (query.isNotBlank()) {
                CompositionLocalProvider(LocalSettingsQuery provides query) { SettingsFound(workspace, query) }
            } else {
                when (section) {
                    SettingsSection.GENERAL -> SettingsColumn { GeneralGroups(workspace) }
                    SettingsSection.KEYBINDINGS -> SettingsColumn { KeysContent(workspace, "") }
                    SettingsSection.QUICK_LISTS -> QuickListSettings(workspace)
                    SettingsSection.QUICK_ACTIONS -> QuickActionSettings(workspace)
                }
            }
        }
    }
}

/** Every setting [query] finds, on whatever page it is: the general ones, then the commands' keys, then the quicklists. */
@Composable
private fun SettingsFound(workspace: Workspace, query: String) = SettingsColumn {
    GeneralGroups(workspace)
    if (workspace.commands.any { keysFound(workspace, it, query) }) {
        SettingsGroup(SettingsSection.KEYBINDINGS.title) { KeysContent(workspace, query) }
    }
    SettingsGroup(SettingsSection.QUICK_LISTS.title) { QuickListsFound(workspace) }
    // The quick actions are found by the page's name, or by a command among them.
    val actions = workspace.quickActions.commands.mapNotNull { id ->
        workspace.commandsById[id]?.lookIn(workspace)?.title
    }
    if (finds(query, listOf(SettingsSection.QUICK_ACTIONS.title) + actions)) {
        SettingsGroup(SettingsSection.QUICK_ACTIONS.title) {
            CompositionLocalProvider(LocalSettingsQuery provides "") { QuickActionsContent(workspace) }
        }
    }
}

/** Whether [query] finds [command] among the keys: by its name, its category, its keys or its other words. */
private fun keysFound(workspace: Workspace, command: Command, query: String): Boolean =
    finds(query, listOfNotNull(command.title, command.category, workspace.keymap.keysFor(command.id)) + command.keywords)

/** Marks the settings. */
const val SETTINGS_PAGE = "settings-page"

/** One page of the settings, as wide as the start page at most; the rail names it. */
@Composable
internal fun SettingsColumn(content: @Composable ColumnScope.() -> Unit) {
    HintedColumn(Modifier.fillMaxSize(), Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = PAGE_WIDTH).fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp), content = content)
    }
}

/** The general settings, each group under its heading. */
@Composable
private fun GeneralGroups(workspace: Workspace) {
    SettingsGroup(Language.spoken.view(), first = true) { ViewSettings(workspace) }
    workspace.motion?.let { input -> SettingsGroup(Language.spoken.t3dMouse2()) { ThreeDMouseSettings(workspace, input) } }
    SettingsGroup(Language.spoken.code()) {
        CodeThemeRow(workspace)
        LanguageRow(workspace)
        SwitchRow(Language.spoken.offerTopLevelValsAsControls(), workspace.viewing.offerValues, OFFER_VALUES) {
            workspace.viewing.offerValues(it, workspace.documents)
        }
    }
    SettingsGroup(Language.spoken.modelling()) { ModellingSettings(workspace) }
    if (workspace.fileTypes.possible) {
        SettingsGroup(Language.spoken.files()) {
            SwitchRow(
                Language.spoken.offerToOpenDittocadSFiles(),
                workspace.fileTypes.offering,
                OFFER_FILE_TYPES_SWITCH,
                workspace.fileTypes::offering,
            )
        }
    }
    SettingsGroup(Language.spoken.meshExport()) { MeshSettingsFields(workspace.meshExporting, files = false) }
    if (workspace.slicers.possible) SettingsGroup(Language.spoken.slicers()) { SlicerSettings(workspace.slicers) }
    workspace.reporting?.let { reporting ->
        SettingsGroup(Language.spoken.bugReports()) {
            ReportsFolderRow(reporting)
            val keys = workspace.keymap.keysFor(ReportCommands.REPORT_BUG)?.let { " ($it)" }.orEmpty()
            SettingNote(
                Language.spoken.savesAScreenshotOfTheWindow(REPORT_TITLE, keys),
            )
        }
    }
    if (workspace.mcp.possible) {
        SettingsGroup("MCP") {
            SwitchRow(MCP_LABEL, workspace.mcp.serving, MCP_SWITCH, workspace.mcp::serve)
            SettingNote(MCP_CAPTION)
            workspace.mcp.address?.let { SettingNote("Address: $it") }
        }
    }
    SettingsGroup(Language.spoken.panels()) {
        SwitchRow(
            Language.spoken.inspectorWithNothingSelected(),
            workspace.panels.inspectorAlways,
            INSPECTOR_ALWAYS_SWITCH,
            workspace.panels::inspectorAlways,
        )
        SwitchRow(Language.spoken.commandBoxInTheTitleBar(), workspace.panels.commandBox, COMMAND_BOX_SWITCH, workspace.panels::commandBox)
        SettingRow(Language.spoken.panelLayout()) { OutlinedButton(onClick = workspace.panels::reset) { Text(Language.spoken.reset()) } }
    }
}

@Composable
private fun ModellingSettings(workspace: Workspace) {
    SwitchRow(Language.spoken.oneSweepPerSeparateRegion(), workspace.modelling.splitsRegions, SPLIT_REGIONS_SWITCH) {
        workspace.modelling.splitsRegions(it, workspace.documents)
    }
    SwitchRow(Language.spoken.lineToolRepeats(), workspace.modelling.lineRepeats, LINE_REPEATS_SWITCH) {
        workspace.modelling.lineRepeats(it, workspace.documents)
    }
    SwitchRow(Language.spoken.rowsThatBuildOnNothingAt(), workspace.modelling.freeRowsFirst, FREE_ROWS_FIRST_SWITCH) {
        workspace.modelling.freeRowsFirst(it, workspace.documents)
    }
    SwitchRow(CHECK_OVERLAPS, workspace.modelling.checksCollisions, CHECK_OVERLAPS_SWITCH) {
        workspace.modelling.checksCollisions(it, workspace.documents)
    }
    SettingRow(Language.spoken.holdTime()) {
        Dropdown(
            HoldTimes.entries.map { DropdownOption(it, it.label) },
            workspace.holdTime.chosen,
            workspace.holdTime::choose,
            Modifier.width(LINKING_WIDTH).testTag(HOLD_TIME),
        )
    }
    SettingRow(Language.spoken.linkWhenSnapping()) {
        Dropdown(
            SnapLinking.entries.map { DropdownOption(it, it.label) },
            workspace.modelling.linking,
            workspace.modelling::choose,
            Modifier.width(LINKING_WIDTH).testTag(SNAP_LINKING),
        )
    }
}

/**
 * The keys of every command [query] finds, under the scheme they are kept in: each changed by pressing new ones, a collision
 * with another command's keys shown as it is made.
 */
@Composable
private fun KeysContent(workspace: Workspace, query: String) {
    var recording by remember { mutableStateOf<String?>(null) }
    var conflict by remember { mutableStateOf<Conflict?>(null) }
    var naming by remember { mutableStateOf<Naming?>(null) }
    var removed by remember { mutableStateOf<RemovedScheme?>(null) }
    val keymap = workspace.keymap

    // A change to a shipped scheme waits for a name for the copy it is made in.
    fun change(action: () -> Unit) {
        if (keymap.scheme.shipped) naming = Naming.Copy(action) else action()
    }

    fun pressed(command: String, keys: String) {
        recording = null
        change {
            val holder = keymap.holderOf(keys, keymap.scopesOf(command), command)
            if (holder == null) keymap.bind(command, keys) else conflict = Conflict(command, keys, holder) { keymap.bind(command, keys) }
        }
    }

    // Keys made to act where another command's same keys act ask first, as keys pressed do.
    fun scoped(command: String, scopes: Set<KeyScope>) {
        change {
            val holder = keymap.keysFor(command)?.let { keys -> keymap.holderOf(keys, scopes, command)?.let { keys to it } }
            if (holder == null) {
                keymap.scope(command, scopes)
            } else {
                conflict = Conflict(command, holder.first, holder.second) { keymap.scope(command, scopes) }
            }
        }
    }
    Column {
        // The scheme's row and the name asked for in its place, at one height, so nothing below moves.
        Box(Modifier.fillMaxWidth().padding(bottom = 12.dp).height(SCHEME_ROW), contentAlignment = Alignment.CenterStart) {
            when (val asked = naming) {
                // The scheme the found commands' keys are kept in shows, whatever is searched for.
                null -> CompositionLocalProvider(LocalSettingsQuery provides "") {
                    SchemeRow(
                        keymap,
                        removed,
                        onCopy = { naming = Naming.Copy() },
                        onRename = { naming = Naming.Rename },
                        onRemove = { removed = keymap.remove(keymap.scheme.name) },
                        onRestore = { gone ->
                            keymap.restore(gone)
                            removed = null
                        },
                    )
                }
                else -> NameRow(
                    keymap,
                    renaming = (asked as? Naming.Rename)?.let { keymap.scheme.name },
                    onName = { name ->
                        naming = null
                        when (asked) {
                            is Naming.Copy -> {
                                keymap.copy(name)
                                asked.then()
                            }
                            Naming.Rename -> keymap.rename(keymap.scheme.name, name)
                        }
                    },
                    onCancel = { naming = null },
                )
            }
        }
        workspace.commands
            .filter { keysFound(workspace, it, query) }
            .forEach { command ->
                KeyRow(
                    workspace,
                    command,
                    recording = recording == command.id,
                    onRecord = {
                        conflict = null
                        recording = command.id
                    },
                    onPressed = { pressed(command.id, it) },
                    onCancel = { if (recording == command.id) recording = null },
                    onScope = { scoped(command.id, it) },
                    change = ::change,
                )
                conflict?.takeIf { it.command == command.id }?.let { collision ->
                    ConflictRow(workspace, collision, onUse = {
                        change(collision.use)
                        conflict = null
                    }, onCancel = { conflict = null })
                }
            }
    }
}

/**
 * The code theme scripts are edited in: chosen among the bundled ones, the scheme this machine's JetBrains IDE uses and
 * those imported, or imported from a file, a JetBrains scheme, a VS Code theme or VS Code settings.
 */
@Composable
private fun CodeThemeRow(workspace: Workspace) {
    val themes = workspace.codeThemes
    val scope = rememberCoroutineScope()
    var failure by remember { mutableStateOf<String?>(null) }
    // The machine's JetBrains scheme is looked for as the settings open, off the window's thread.
    LaunchedEffect(themes) { themes.look() }
    SettingRow(Language.spoken.codeTheme()) {
        Dropdown(
            themes.choices.map { DropdownOption(it.id, if (it.detail.isEmpty()) it.label else "${it.label} · ${it.detail}") },
            themes.chosen,
            { id ->
                themes.choiceOf(id)?.let { choice ->
                    scope.launch {
                        val failed = runCatching { themes.choose(choice) }.exceptionOrNull()
                        failure = failed?.let { Language.spoken.couldNotBeRead(choice.label, it.message.toString()) }
                    }
                }
            },
            Modifier.width(THEME_WIDTH).testTag(CODE_THEME),
        )
        OutlinedButton(
            onClick = { scope.launch { failure = workspace.codeThemes.importFrom(workspace.documentFiles) } },
            modifier = Modifier.padding(start = 8.dp).testTag(IMPORT_CODE_THEME),
        ) { Text(Language.spoken.import()) }
    }
    failure?.let { Caption(it, Modifier.padding(bottom = 6.dp)) }
}

/** The language the interface speaks, each named in itself; a new choice takes effect when dittoCAD next starts. */
@Composable
private fun LanguageRow(workspace: Workspace) {
    val chosen = workspace.language.chosen
    SettingRow(Language.spoken.settingsLanguage()) {
        Dropdown(
            Language.entries.map { DropdownOption(it.tag, it.strings().languageName()) },
            chosen.tag,
            { tag -> Language.withTag(tag)?.let(workspace.language::choose) },
            Modifier.width(LINKING_WIDTH).testTag(LANGUAGE),
        )
    }
}

/** Marks the choice of the interface's language. */
const val LANGUAGE = "language"

/** Marks the code theme's choice, and the button that imports one. */
const val CODE_THEME = "code-theme"
const val IMPORT_CODE_THEME = "import-code-theme"

private val THEME_WIDTH = 300.dp

/** Marks the choice of how long a hold is. */
const val HOLD_TIME = "hold-time"

/** Marks the choice of whether a snap links. */
const val SNAP_LINKING = "snap-linking"

private val LINKING_WIDTH = 160.dp

@Composable
private fun KeyRow(
    workspace: Workspace,
    command: Command,
    recording: Boolean,
    onRecord: () -> Unit,
    onPressed: (String) -> Unit,
    onCancel: () -> Unit,
    onScope: (Set<KeyScope>) -> Unit,
    change: (() -> Unit) -> Unit,
) {
    val keymap = workspace.keymap
    val keys = keymap.keysFor(command.id)
    val scopes = keymap.scopesOf(command.id)
    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT).testTag(KEY_ROW), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(ICON_COLUMN)) {
            command.icon?.let { Icon(it, null, Modifier.size(ICON), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        // A quick list is listed under the name the user gave it.
        val title = if (command in QuickLists.COMMANDS) command.lookIn(workspace).title else command.title
        Text(command.listed(title), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Caption(command.category, Modifier.width(CATEGORY_COLUMN))
        // Where the keys act, any of the scopes, at least one (report 366).
        Row(Modifier.width(SCOPES_COLUMN).testTag(KEY_SCOPES)) {
            KeyScope.entries.forEach { scope ->
                val on = scope in scopes
                PanelButton(scope.icon, scope.title, enabled = !on || scopes.size > 1, selected = on) {
                    onScope(if (on) scopes - scope else scopes + scope)
                }
            }
        }
        Box(Modifier.width(KEYS_COLUMN)) {
            if (recording) {
                Recorder(
                    onPressed,
                    onCancel,
                    command.id in Keymap.HELD,
                )
            } else {
                KeysChip(keys ?: Language.spoken.none(), muted = keys == null, onClick = onRecord)
            }
        }
        Row(Modifier.width(ACTIONS_COLUMN), horizontalArrangement = Arrangement.End) {
            if (!keymap.isDefault(command.id)) {
                val default = Keymap.DEFAULTS[command.id]
                PanelButton(
                    Icons.Outlined.Restore,
                    if (default ==
                        null
                    ) {
                        Language.spoken.putBackNoKeys()
                    } else {
                        Language.spoken.putBack(default)
                    },
                ) { change { keymap.reset(command.id) } }
            }
            if (keys != null) PanelButton(Icons.Outlined.Close, Language.spoken.removeKeys()) { change { keymap.unbind(command.id) } }
        }
    }
}

/** What the name field over the keys is for: a copy of the chosen scheme, [then] a change to make in it; or a new name for it. */
private sealed interface Naming {
    class Copy(val then: () -> Unit = {}) : Naming

    data object Rename : Naming
}

/**
 * The scheme the keys are bound by, to choose; it can be copied, and renamed and removed where it is the user's own. A
 * scheme just [removed] is put back from where its buttons were, while Standard, chosen as it went, is.
 */
@Composable
private fun SchemeRow(
    keymap: Keymap,
    removed: RemovedScheme?,
    onCopy: () -> Unit,
    onRename: () -> Unit,
    onRemove: () -> Unit,
    onRestore: (RemovedScheme) -> Unit,
) {
    SettingRow(Language.spoken.scheme()) {
        Dropdown(
            keymap.schemes.map { DropdownOption(it.name, it.name) },
            keymap.scheme.name,
            keymap::choose,
            Modifier.width(THEME_WIDTH).testTag(KEY_SCHEME),
        )
        OutlinedButton(onClick = onCopy, modifier = Modifier.padding(start = 8.dp).testTag(COPY_KEY_SCHEME)) { Text("Copy") }
        // Room for both is kept on a shipped scheme too, so nothing moves as schemes are chosen.
        Row(Modifier.width(ACTIONS_COLUMN), horizontalArrangement = Arrangement.End) {
            if (!keymap.scheme.shipped) {
                val rename = Modifier.testTag(RENAME_KEY_SCHEME)
                PanelButton(Icons.Outlined.DriveFileRenameOutline, Language.spoken.rename(), modifier = rename, onClick = onRename)
                PanelButton(Icons.Outlined.Delete, "Remove", modifier = Modifier.testTag(REMOVE_KEY_SCHEME), onClick = onRemove)
            } else if (removed != null) {
                val restore = Modifier.testTag(RESTORE_KEY_SCHEME)
                PanelButton(Icons.AutoMirrored.Outlined.Undo, Language.spoken.putBack2(removed.name), modifier = restore) {
                    onRestore(removed)
                }
            }
        }
    }
}

/** A name for a new scheme, or for [renaming]: Enter or the button takes it where no other scheme has it, Escape leaves it. */
@Composable
private fun NameRow(keymap: Keymap, renaming: String?, onName: (String) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(renaming ?: "") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val unchanged = name.trim() == renaming
    val problem = keymap.nameProblem(name, renaming).takeUnless { unchanged }

    fun take() {
        when {
            unchanged -> onCancel()
            problem == null -> onName(name)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Field(
            name,
            { written -> name = written.filter { it != '\n' && it != '\t' } },
            Modifier.weight(
                1f,
            ).focusRequester(focus).testTag(KEY_SCHEME_NAME).dialogKeys(LocalKeys.current, cancel = onCancel, confirm = ::take),
            invalid = problem != null && name.isNotEmpty(),
            trailing = problem.takeIf { name.isNotEmpty() },
            placeholder = if (renaming == null) Language.spoken.nameOfTheCopy() else Language.spoken.newName(),
        )
        TextButton(onClick = ::take, enabled = problem == null) {
            Text(
                if (renaming ==
                    null
                ) {
                    Language.spoken.save()
                } else {
                    Language.spoken.rename()
                },
            )
        }
        TextButton(onClick = onCancel) { Text(Language.spoken.cancel()) }
    }
}

/** Mark the key scheme's choice, its buttons and the field a scheme's name is written in. */
const val KEY_SCHEME = "key-scheme"
const val COPY_KEY_SCHEME = "copy-key-scheme"
const val RENAME_KEY_SCHEME = "rename-key-scheme"
const val REMOVE_KEY_SCHEME = "remove-key-scheme"
const val KEY_SCHEME_NAME = "key-scheme-name"
const val RESTORE_KEY_SCHEME = "restore-key-scheme"

private val SCHEME_ROW = 40.dp

/** A command's keys as a chip; a click starts listening for new ones. */
@Composable
private fun KeysChip(text: String, muted: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.small,
        color = colors.surfaceContainerHigh,
        modifier = Modifier.height(CHIP_HEIGHT),
    ) {
        Box(Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
            Text(text, style = MaterialTheme.typography.labelLarge, color = if (muted) colors.onSurfaceVariant else colors.onSurface)
        }
    }
}

/**
 * Listens for keys: the first key pressed with its modifiers is taken, a modifier on its own is waited past, Escape
 * stops listening, and so does a click elsewhere. For a command [held], a modifier pressed and let go alone is taken.
 */
@Composable
private fun Recorder(onPressed: (String) -> Unit, onCancel: () -> Unit, held: Boolean = false) {
    // The modifier pressed with nothing else yet, to be taken as it is let go.
    var alone by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    // While it listens, every key is its own: the window runs none of them (report 585).
    val recording = LocalRecordingKeys.current
    DisposableEffect(Unit) {
        recording(true)
        onDispose { recording(false) }
    }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.height(CHIP_HEIGHT)
            .border(1.dp, colors.primary, MaterialTheme.shapes.small)
            .testTag(KEY_RECORDER)
            .focusRequester(focus)
            .onFocusChanged { state ->
                if (focused && !state.isFocused) onCancel()
                focused = state.isFocused
            }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    alone = heldName(event.key)?.takeIf { held && isModifier(event.key) }
                    when (val keys = keysOf(event)) {
                        null -> Unit
                        ESCAPE -> onCancel()
                        else -> onPressed(keys)
                    }
                } else if (event.type == KeyEventType.KeyUp && alone != null && alone == heldName(event.key)) {
                    alone?.let(onPressed)
                }
                true
            }
            .focusable()
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(Language.spoken.pressKeys(), style = MaterialTheme.typography.labelLarge, color = colors.primary)
    }
}

@Composable
private fun ConflictRow(workspace: Workspace, conflict: Conflict, onUse: () -> Unit, onCancel: () -> Unit) {
    val holder = workspace.commandsById[conflict.holder]?.title ?: conflict.holder
    val command = workspace.commandsById[conflict.command]?.title ?: conflict.command
    Row(
        Modifier.fillMaxWidth().padding(start = ICON_COLUMN).bringIntoViewClearOfHints(conflict),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            Language.spoken.runs2(conflict.keys, holder),
            style = MaterialTheme.typography.bodySmall,
            color = WarningColour,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onUse) { Text(Language.spoken.useFor(command)) }
        TextButton(onClick = onCancel) { Text(Language.spoken.keep()) }
    }
}

private val ESCAPE: String get() = Language.spoken.escape()
private val ROW_HEIGHT = 40.dp
private val CHIP_HEIGHT = 28.dp
private val ICON = 18.dp
private val ICON_COLUMN = 32.dp
private val CATEGORY_COLUMN = 90.dp
private val KEYS_COLUMN = 150.dp
private val ACTIONS_COLUMN = 64.dp
private val SCOPES_COLUMN = 72.dp

/** Marks each key row's scopes, where its keys act. */
const val KEY_SCOPES = "key-scopes"

/** Marks the setting that has code volumes offer their top-level vals as controls. */
const val OFFER_VALUES = "offer-values"
const val SPLIT_REGIONS_SWITCH = "split-regions"
const val CHECK_OVERLAPS_SWITCH = "check-overlaps"
const val LINE_REPEATS_SWITCH = "line-repeats"
const val FREE_ROWS_FIRST_SWITCH = "free-rows-first"
const val INSPECTOR_ALWAYS_SWITCH = "inspector-always"
const val COMMAND_BOX_SWITCH = "command-box"

/** Marks the switch that has dittoCAD offer to open its files on a double click. */
const val OFFER_FILE_TYPES_SWITCH = "offer-file-types"

/** Marks the switch that locks the view to ortho on coming face-on by orbiting. */
const val ORTHO_LOCK = "ortho-lock"

/** Where bug reports are saved, typed in place; Enter or leaving the field takes it, Escape puts it back, blank gives the default. */
@Composable
private fun ReportsFolderRow(reporting: BugReporting) {
    var typed by remember(reporting.folder) { mutableStateOf(reporting.folder) }
    val take = { if (typed != reporting.folder) reporting.choose(typed) }
    val home = LocalHome.current
    if (!settingShown(FOLDER)) return
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(searched(FOLDER), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 16.dp))
        Field(
            typed,
            { written -> typed = written.filter { it != '\n' && it != '\t' } },
            Modifier.weight(1f).testTag(REPORTS_FOLDER).onFocusChanged { if (!it.isFocused) take() }.valueKeys(
                home,
                take = {
                    take()
                    home?.requestFocus()
                },
                putBack = { typed = reporting.folder },
            ),
        )
    }
}

private val FOLDER: String get() = Language.spoken.directory()

/** Marks the field bug reports' folder is typed in. */
const val REPORTS_FOLDER = "reports-folder"
