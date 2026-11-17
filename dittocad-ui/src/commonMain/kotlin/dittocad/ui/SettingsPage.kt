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
const val MCP_LABEL = "Let AI assistants use dittoCAD (MCP server)"
const val MCP_CAPTION =
    "Off by default. On, an MCP client such as Claude can run every dittoCAD command on the open documents, at the address below."

/** Marks each command's row in the keys settings, and the place keys are pressed to bind them. */
const val KEY_ROW = "key-row"
const val KEY_RECORDER = "key-recorder"

/** Keys pressed for [command] that another command, [holder], already has. */
// [keys] of [holder] that [command] would take, by [use].
private class Conflict(val command: String, val keys: String, val holder: String, val use: () -> Unit)

/** The settings' pages, each a tab on the rail at the settings' left. */
enum class SettingsSection(val title: String, val icon: ImageVector) {
    GENERAL("General", Icons.Outlined.Tune),
    KEYBINDINGS("Keybindings", Icons.Outlined.Keyboard),
    QUICK_LISTS("Quick lists", Icons.AutoMirrored.Outlined.PlaylistPlay),
}

/**
 * The settings, in a tab of their own, a page for each major section down a rail at their left: General, how views and
 * code volumes work and the panels' places, which can be put back; and Keybindings, every command and the keys that
 * run it, changed by pressing new ones, with a clash with another command's keys shown as it is made.
 */
@Composable
fun SettingsPage(workspace: Workspace, modifier: Modifier = Modifier) {
    var section by remember { mutableStateOf(SettingsSection.GENERAL) }
    AppLayout(
        tabs = SettingsSection.entries.map { AppTabItem(it.title) { Icon(it.icon, null) } },
        selectedTabIndex = section.ordinal,
        onTabSelected = { section = SettingsSection.entries[it] },
        modifier = modifier,
        accentColor = MaterialTheme.colorScheme.primary,
        tabContainerColor = MaterialTheme.colorScheme.background,
        tabPlacement = TabPlacement.Side,
    ) {
        when (section) {
            SettingsSection.GENERAL -> GeneralSettings(workspace)
            SettingsSection.KEYBINDINGS -> KeySettings(workspace)
            SettingsSection.QUICK_LISTS -> QuickListSettings(workspace)
        }
    }
}

/** One page of the settings, as wide as the start page at most; the rail names it. */
@Composable
internal fun SettingsColumn(content: @Composable ColumnScope.() -> Unit) {
    HintedColumn(Modifier.fillMaxSize(), Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = PAGE_WIDTH).fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp), content = content)
    }
}

@Composable
private fun GeneralSettings(workspace: Workspace) = SettingsColumn {
    Heading("View")
    ViewSettings(workspace)
    workspace.motion?.let { input ->
        Heading("3D mouse", Modifier.padding(top = 24.dp))
        ThreeDMouseSettings(workspace, input)
    }
    Heading("Code", Modifier.padding(top = 24.dp))
    CodeThemeRow(workspace)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Offer top-level vals as controls", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
            checked = workspace.viewing.offerValues,
            onCheckedChange = { workspace.viewing.offerValues(it, workspace.documents) },
            modifier = Modifier.testTag(OFFER_VALUES),
        )
    }
    Heading("Modelling", Modifier.padding(top = 24.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("One sweep per separate region", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
            checked = workspace.modelling.splitsRegions,
            onCheckedChange = { workspace.modelling.splitsRegions(it, workspace.documents) },
            modifier = Modifier.testTag(SPLIT_REGIONS_SWITCH),
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Line tool repeats", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
            checked = workspace.modelling.lineRepeats,
            onCheckedChange = { workspace.modelling.lineRepeats(it, workspace.documents) },
            modifier = Modifier.testTag(LINE_REPEATS_SWITCH),
        )
    }
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Link when snapping", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Dropdown(
            SnapLinking.entries.map { DropdownOption(it, it.label) },
            workspace.modelling.linking,
            workspace.modelling::choose,
            Modifier.width(LINKING_WIDTH).testTag(SNAP_LINKING),
        )
    }
    if (workspace.fileTypes.possible) {
        Heading("Files", Modifier.padding(top = 24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Offer to open dittoCAD's files on a double click",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Switch(
                checked = workspace.fileTypes.offering,
                onCheckedChange = workspace.fileTypes::offering,
                modifier = Modifier.testTag(OFFER_FILE_TYPES_SWITCH),
            )
        }
    }
    workspace.reporting?.let { reporting ->
        Heading("Bug reports", Modifier.padding(top = 24.dp))
        ReportsFolderRow(reporting)
        val keys = workspace.keymap.keysFor(ReportCommands.REPORT_BUG)?.let { " ($it)" }.orEmpty()
        Caption(
            "$REPORT_TITLE$keys saves a screenshot of the window, what you write, the document and what the app logged here, " +
                "a numbered folder for each",
        )
    }
    if (workspace.mcp.possible) {
        Heading("MCP", Modifier.padding(top = 24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(MCP_LABEL, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(
                checked = workspace.mcp.serving,
                onCheckedChange = workspace.mcp::serve,
                modifier = Modifier.testTag(MCP_SWITCH),
            )
        }
        Caption(MCP_CAPTION)
        workspace.mcp.address?.let { Caption("Address: $it") }
    }
    Heading("Panels", Modifier.padding(top = 24.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Inspector with nothing selected", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
            checked = workspace.panels.inspectorAlways,
            onCheckedChange = workspace.panels::inspectorAlways,
            modifier = Modifier.testTag(INSPECTOR_ALWAYS_SWITCH),
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Panel layout", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = workspace.panels::reset) { Text("Reset") }
    }
}

@Composable
private fun KeySettings(workspace: Workspace) {
    var query by remember { mutableStateOf("") }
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
    SettingsColumn {
        // The scheme's row and the name asked for in its place, at one height, so nothing below moves.
        Box(Modifier.fillMaxWidth().padding(bottom = 12.dp).height(SCHEME_ROW), contentAlignment = Alignment.CenterStart) {
            when (val asked = naming) {
                null -> SchemeRow(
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
        SearchField(
            query,
            { query = it },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).typingField { it.hasFocus },
            placeholder = "Find a command or keys",
        )
        val wanted = query.trim().lowercase()
        workspace.commands
            .filter { command ->
                wanted.isEmpty() ||
                    listOfNotNull(command.title, command.category, keymap.keysFor(command.id)).any { wanted in it.lowercase() }
            }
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
                conflict?.takeIf { it.command == command.id }?.let { clash ->
                    ConflictRow(workspace, clash, onUse = {
                        change(clash.use)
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
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Code theme", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Dropdown(
            themes.choices.map { DropdownOption(it.id, if (it.detail.isEmpty()) it.label else "${it.label} · ${it.detail}") },
            themes.chosen,
            { id ->
                themes.choices.firstOrNull { it.id == id }?.let { choice ->
                    scope.launch {
                        val failed = runCatching { themes.choose(choice) }.exceptionOrNull()
                        failure = failed?.let { "${choice.label} could not be read: ${it.message}" }
                    }
                }
            },
            Modifier.width(THEME_WIDTH).testTag(CODE_THEME),
        )
        OutlinedButton(
            onClick = { scope.launch { failure = workspace.importCodeTheme() } },
            modifier = Modifier.padding(start = 8.dp).testTag(IMPORT_CODE_THEME),
        ) { Text("Import") }
    }
    failure?.let { Caption(it, Modifier.padding(bottom = 6.dp)) }
}

/** Marks the code theme's choice, and the button that imports one. */
const val CODE_THEME = "code-theme"
const val IMPORT_CODE_THEME = "import-code-theme"

private val THEME_WIDTH = 300.dp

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
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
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
            if (recording) Recorder(onPressed, onCancel) else KeysChip(keys ?: "None", muted = keys == null, onClick = onRecord)
        }
        Row(Modifier.width(ACTIONS_COLUMN), horizontalArrangement = Arrangement.End) {
            if (!keymap.isDefault(command.id)) {
                val default = Keymap.DEFAULTS[command.id]
                PanelButton(
                    Icons.Outlined.Restore,
                    if (default ==
                        null
                    ) {
                        "Put back: no keys"
                    } else {
                        "Put back $default"
                    },
                ) { change { keymap.reset(command.id) } }
            }
            if (keys != null) PanelButton(Icons.Outlined.Close, "Remove keys") { change { keymap.unbind(command.id) } }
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
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Scheme", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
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
                PanelButton(Icons.Outlined.DriveFileRenameOutline, "Rename", modifier = rename, onClick = onRename)
                PanelButton(Icons.Outlined.Delete, "Remove", modifier = Modifier.testTag(REMOVE_KEY_SCHEME), onClick = onRemove)
            } else if (removed != null) {
                val restore = Modifier.testTag(RESTORE_KEY_SCHEME)
                PanelButton(Icons.AutoMirrored.Outlined.Undo, "Put back ${removed.name}", modifier = restore) { onRestore(removed) }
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
            Modifier.weight(1f).focusRequester(focus).testTag(KEY_SCHEME_NAME).onPreviewKeyEvent { event ->
                when {
                    event.type != KeyEventType.KeyDown -> false
                    event.key == Key.Enter -> true.also { take() }
                    event.key == Key.Escape -> true.also { onCancel() }
                    else -> false
                }
            },
            invalid = problem != null && name.isNotEmpty(),
            trailing = problem.takeIf { name.isNotEmpty() },
            placeholder = if (renaming == null) "Name of the copy" else "New name",
        )
        TextButton(onClick = ::take, enabled = problem == null) { Text(if (renaming == null) "Save" else "Rename") }
        TextButton(onClick = onCancel) { Text("Cancel") }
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
            Text(text, style = MaterialTheme.typography.labelLarge, color = if (muted) colors.outline else colors.onSurface)
        }
    }
}

/**
 * Listens for keys: the first key pressed with its modifiers is taken, a modifier on its own is waited past, Escape
 * stops listening, and so does a click elsewhere.
 */
@Composable
private fun Recorder(onPressed: (String) -> Unit, onCancel: () -> Unit) {
    val focus = remember { FocusRequester() }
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
                    when (val keys = keysOf(event)) {
                        null -> Unit
                        ESCAPE -> onCancel()
                        else -> onPressed(keys)
                    }
                }
                true
            }
            .focusable()
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("Press keys", style = MaterialTheme.typography.labelLarge, color = colors.primary)
    }
}

@Composable
private fun ConflictRow(workspace: Workspace, conflict: Conflict, onUse: () -> Unit, onCancel: () -> Unit) {
    val holder = workspace.commands.firstOrNull { it.id == conflict.holder }?.title ?: conflict.holder
    val command = workspace.commands.firstOrNull { it.id == conflict.command }?.title ?: conflict.command
    Row(
        Modifier.fillMaxWidth().padding(start = ICON_COLUMN).bringIntoViewClearOfHints(conflict),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${conflict.keys} runs $holder.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onUse) { Text("Use for $command") }
        TextButton(onClick = onCancel) { Text("Keep") }
    }
}

private const val ESCAPE = "Escape"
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
const val LINE_REPEATS_SWITCH = "line-repeats"
const val INSPECTOR_ALWAYS_SWITCH = "inspector-always"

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
    Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Folder", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 16.dp))
        Field(
            typed,
            { written -> typed = written.filter { it != '\n' && it != '\t' } },
            Modifier.weight(1f).testTag(REPORTS_FOLDER).onFocusChanged { if (!it.isFocused) take() }.onPreviewKeyEvent { event ->
                when {
                    event.type != KeyEventType.KeyDown -> false
                    event.key == Key.Enter -> true.also {
                        take()
                        home?.requestFocus()
                    }
                    event.key == Key.Escape -> true.also {
                        typed = reporting.folder
                        home?.requestFocus()
                    }
                    else -> false
                }
            },
        )
    }
}

/** Marks the field bug reports' folder is typed in. */
const val REPORTS_FOLDER = "reports-folder"
