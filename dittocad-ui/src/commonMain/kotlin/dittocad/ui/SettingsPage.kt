package dittocad.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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

/** Marks each command's row among the keys a settings search finds. */
const val KEY_ROW = "key-row"

/** The switch that serves dittoCAD to MCP clients, what it is called, and what it says it does. */
const val MCP_SWITCH = "mcp-switch"
val MCP_LABEL: String get() = Language.spoken.letAiAssistantsUseDittocadMcp()
val MCP_CAPTION: String get() =
    Language.spoken.offUnlessYouTurnItOn()

/** The settings' pages, each a tab on the rail at the settings' left. */
enum class SettingsSection(private val titleSaid: () -> String, val icon: ImageVector) {
    GENERAL({ Language.spoken.general() }, Icons.Outlined.Tune),
    KEYBINDINGS({ Language.spoken.shortcuts() }, Icons.Outlined.Keyboard),
    QUICK_LISTS({ Language.spoken.quicklists() }, Icons.AutoMirrored.Outlined.PlaylistPlay),
    QUICK_ACTIONS({ dittocad.ui.QUICK_ACTIONS }, Icons.Outlined.Bolt),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()

    companion object {
        /** The pages this platform has: the keys' only where the host's keys page runs ([HAS_KEYS_PAGE]). */
        val shown: List<SettingsSection> get() = entries.filter { it != KEYBINDINGS || HAS_KEYS_PAGE }
    }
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
        tabs = SettingsSection.shown.map { AppTabItem(it.title) { Icon(it.icon, null) } },
        selectedTabIndex = SettingsSection.shown.indexOf(section),
        onTabSelected = {
            section = SettingsSection.shown[it]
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
                CompositionLocalProvider(LocalSettingsQuery provides query) {
                    SettingsFound(workspace, query) {
                        section = SettingsSection.KEYBINDINGS
                        query = ""
                    }
                }
            } else {
                when (section) {
                    SettingsSection.GENERAL -> SettingsColumn { GeneralGroups(workspace) }
                    SettingsSection.KEYBINDINGS -> KeysPage(workspace, Modifier.widthIn(max = PAGE_WIDTH).fillMaxSize())
                    SettingsSection.QUICK_LISTS -> QuickListSettings(workspace)
                    SettingsSection.QUICK_ACTIONS -> QuickActionSettings(workspace)
                }
            }
        }
    }
}

/** Every setting [query] finds, on whatever page it is: the general ones, then the commands' keys, then the quicklists. */
@Composable
private fun SettingsFound(workspace: Workspace, query: String, openKeys: () -> Unit) = SettingsColumn {
    GeneralGroups(workspace)
    val found = if (HAS_KEYS_PAGE) workspace.commands.filter { keysFound(workspace, it, query) } else emptyList()
    if (found.isNotEmpty()) SettingsGroup(SettingsSection.KEYBINDINGS.title) { FoundKeys(workspace, found, openKeys) }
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

/** Whether [query] finds [command] among the keys: by its name, its category, its keys or its other words. */
private fun keysFound(workspace: Workspace, command: Command, query: String): Boolean =
    finds(query, listOfNotNull(command.title, command.category, workspace.keymap.keysFor(command.id)) + command.keywords)

/** The commands [found] by a search, each with its keys; a click opens the keys page, where keys are changed. */
@Composable
private fun FoundKeys(workspace: Workspace, found: List<Command>, open: () -> Unit) {
    for (command in found) {
        Row(
            Modifier.fillMaxWidth().height(FOUND_KEY_ROW).clickable(onClick = open).testTag(KEY_ROW),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(command.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Text(
                workspace.keymap.keysFor(command.id).orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

private val FOUND_KEY_ROW = 36.dp
