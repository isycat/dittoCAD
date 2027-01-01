package dittocad.ui

import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.Option
import com.isycat.compose.ditto.PathField
import com.isycat.compose.ditto.SelectField
import com.isycat.compose.ditto.SettingsSection
import com.isycat.compose.ditto.settingWidth
import kotlinx.coroutines.launch
import toolkit.appshell.PreferencesPage
import toolkit.appshell.filesSection
import toolkit.appshell.interfaceSection

/** The switch that serves dittoCAD to MCP clients, what it is called, and what it says it does. */
const val MCP_SWITCH = "mcp-switch"
val MCP_LABEL: String get() = Language.spoken.letAiAssistantsUseDittocadMcp()
val MCP_CAPTION: String get() =
    Language.spoken.offUnlessYouTurnItOn()

/**
 * dittoCAD's own pages of the host's Preferences, each named by its [id]: General, Quicklists and
 * Quick actions, every setting found by the host's search over all of them. The keys are on the host's Keyboard page ([KEYBOARD_PAGE]).
 */
enum class SettingsPages(val id: String, private val titleSaid: () -> String, private val holdsSaid: () -> String, val icon: ImageVector) {
    GENERAL("general", { Language.spoken.general() }, { Language.spoken.generalPageHolds() }, Icons.Outlined.Tune),
    QUICK_LISTS("quicklists", {
        Language.spoken.quicklists()
    }, { Language.spoken.quicklistsPageHolds() }, Icons.AutoMirrored.Outlined.PlaylistPlay),
    QUICK_ACTIONS("quick-actions", { dittocad.ui.QUICK_ACTIONS }, { Language.spoken.quickActionsPageHolds() }, Icons.Outlined.Bolt),
    ;

    /** The words, in the language spoken now. */
    val title: String get() = titleSaid()

    /** What the page holds, as its tab's tip says. */
    val holds: String get() = holdsSaid()
}

/** The host's Keyboard page, by its id, where every command's keys are changed. */
const val KEYBOARD_PAGE = "keyboard"

/**
 * dittoCAD's pages of the host's Preferences ([SettingsPages]), each setting in dittoCAD's look; General begins with what
 * every program on the host has. The pages of lists the person made have nothing to put back.
 */
fun dittoPreferencesPages(workspace: Workspace, shared: List<PreferencesPage> = emptyList()): List<PreferencesPage> {
    val sharedIds = shared.mapTo(mutableSetOf()) { it.id }
    return shared + SettingsPages.entries.map { page -> preferencesPage(workspace, page, page.id in sharedIds) }
}

internal const val CAD_SETTINGS = "dittocad"

private fun preferencesPage(workspace: Workspace, page: SettingsPages, shared: Boolean): PreferencesPage {
    val title = if (shared) APP_NAME else page.title
    val id = if (shared) CAD_SETTINGS else page.id
    return PreferencesPage.of(title, page.icon, page.holds, id, resets = page == SettingsPages.GENERAL) {
        when (page) {
            SettingsPages.GENERAL -> generalSections(workspace, shared)
            SettingsPages.QUICK_LISTS -> listOf(settingsUnder(workspace, page.title) { quickLists(workspace) })
            SettingsPages.QUICK_ACTIONS -> listOf(settingsUnder(workspace, page.title) { quickActions(workspace) })
        }
    }
}

/** The general settings, each group under its heading. */
internal fun generalSections(workspace: Workspace, shared: Boolean = false) = listOfNotNull(
    if (shared) null else interfaceSection(workspace.interfaceSettings),
    filesSection(workspace, shared),
    settingsUnder(workspace, Language.spoken.view()) { viewSettings(workspace) },
    settingsUnder(workspace, Language.spoken.modelling()) { modellingSettings(workspace) },
    workspace.motion?.let { input -> threeDMouseSection(workspace, input) },
    settingsUnder(workspace, Language.spoken.code()) {
        val chosen = workspace.codeThemes.choiceOf(workspace.codeThemes.chosen)?.label.orEmpty()
        row(Language.spoken.codeTheme(), listOf(chosen)) { CodeThemeChoice(workspace) }
        switch(
            Language.spoken.offerTopLevelValsAsControls(),
            workspace.viewing.offerValues,
            FIRST_VIEWING.offerValues,
            OFFER_VALUES,
        ) { workspace.viewing.offerValues(it, workspace.documents) }
    },
    settingsUnder(workspace, Language.spoken.meshExport()) { meshSettings(workspace.meshExporting) },
    slicersSection(workspace),
    workspace.reporting?.kept?.let { reportsSection(workspace, it) },
    mcpSection(workspace),
    settingsUnder(workspace, Language.spoken.panels()) { panelSettings(workspace) },
)

/** What the host keeps of files, and whether dittoCAD offers to open its own on a double click, where it can. */
private fun filesSection(workspace: Workspace, shared: Boolean): SettingsSection? {
    val hosts = filesSection(workspace.interfaceSettings)
    val types = workspace.fileTypes
    if (!types.possible) return hosts.takeUnless { shared }
    val own = settingsUnder(workspace, hosts.name) {
        switch(Language.spoken.offerToOpenDittocadSFiles(), types.offering, true, OFFER_FILE_TYPES_SWITCH, onChange = types::offering)
    }
    return if (shared) own else SettingsSection(hosts.name, hosts.settings + own.settings)
}

private fun slicersSection(workspace: Workspace) = if (!workspace.slicers.possible) {
    null
} else {
    settingsUnder(workspace, Language.spoken.slicers()) {
        whole(Language.spoken.slicers(), workspace.slicers.entries.map { it.name }) { SlicerSettings(workspace.slicers) }
    }
}

private fun reportsSection(workspace: Workspace, reports: KeptReports) = settingsUnder(
    workspace,
    Language.spoken.bugReports(),
    listOf(
        Language.spoken.savesAScreenshotOfTheWindow(REPORT_TITLE, ""),
    ),
    keys = workspace.keymap.chordsFor(ReportCommands.REPORT_BUG).firstOrNull()?.let { keyCaps(keysText(it)) }.orEmpty(),
) { row(FOLDER) { ReportsFolderField(workspace, reports) } }

private fun mcpSection(workspace: Workspace) = if (!workspace.mcp.possible) {
    null
} else {
    settingsUnder(
        workspace,
        "MCP",
        listOfNotNull(MCP_CAPTION, workspace.mcp.address?.let { "Address: $it" }),
    ) { switch(MCP_LABEL, workspace.mcp.serving, false, MCP_SWITCH, onChange = workspace.mcp::serve) }
}

private fun SettingRows.panelSettings(workspace: Workspace) {
    val places = workspace.places
    switch(
        Language.spoken.inspectorWithNothingSelected(),
        places.inspectorAlways,
        false,
        INSPECTOR_ALWAYS_SWITCH,
        onChange = places::inspectorAlways,
    )
    row(Language.spoken.panelLayout()) { Button(Language.spoken.reset(), workspace::resetLayout) }
}

private fun SettingRows.modellingSettings(workspace: Workspace) {
    val modelling = workspace.modelling
    val parts = workspace.documents
    val first = FIRST_MODELLING
    switch(Language.spoken.oneSweepPerSeparateRegion(), modelling.splitsRegions, first.splitsRegions, SPLIT_REGIONS_SWITCH) {
        modelling.splitsRegions(it, parts)
    }
    switch(Language.spoken.lineToolRepeats(), modelling.lineRepeats, first.lineRepeats, LINE_REPEATS_SWITCH) {
        modelling.lineRepeats(it, parts)
    }
    switch(Language.spoken.rowsThatBuildOnNothingAt(), modelling.freeRowsFirst, first.freeRowsFirst, FREE_ROWS_FIRST_SWITCH) {
        modelling.freeRowsFirst(it, parts)
    }
    switch(CHECK_OVERLAPS, modelling.checksCollisions, first.checksCollisions, CHECK_OVERLAPS_SWITCH) {
        modelling.checksCollisions(it, parts)
    }
    select(
        Language.spoken.holdTime(),
        HoldTimes.entries.map { it to it.label },
        Chosen(workspace.holdTime.chosen, HoldTime(RunPreferences()).chosen),
        HOLD_TIME,
        workspace.holdTime::choose,
    )
    select(
        Language.spoken.linkWhenSnapping(),
        SnapLinking.entries.map { it to it.label },
        Chosen(modelling.linking, first.linking),
        SNAP_LINKING,
        modelling::choose,
    )
}

/** How modelling goes until anything is chosen, which a changed setting goes back to. */
private val FIRST_MODELLING = Modelling(RunPreferences())

/**
 * The code theme scripts are edited in: chosen among the bundled ones, the scheme this machine's JetBrains IDE uses and
 * those imported, or imported from a file, a JetBrains scheme, a VS Code theme or VS Code settings, at the list's foot.
 */
@Composable
private fun CodeThemeChoice(workspace: Workspace) {
    val themes = workspace.codeThemes
    val scope = rememberCoroutineScope()
    var failure by remember { mutableStateOf<String?>(null) }
    // The machine's JetBrains scheme is looked for as the settings open, off the window's thread.
    LaunchedEffect(themes) { themes.look() }
    SelectField(
        themes.choices.map { Option(it.id, it.label, detail = it.detail) },
        themes.chosen,
        { id ->
            themes.choiceOf(id)?.let { choice ->
                scope.launch {
                    val failed = runCatching { themes.choose(choice) }.exceptionOrNull()
                    failure = failed?.let { Language.spoken.couldNotBeRead(choice.label, it.message.toString()) }
                }
            }
        },
        Language.spoken.codeTheme(),
        Modifier.width(settingWidth).testTag(CODE_THEME),
        error = failure,
        actions = listOf(
            MenuItem(Language.spoken.import(), Icons.Outlined.FileOpen) {
                scope.launch { failure = themes.importFrom(workspace.documentFiles) }
            },
        ),
    )
}

/** Marks the code theme's choice. */
const val CODE_THEME = "code-theme"

/** Marks the choice of how long a hold is. */
const val HOLD_TIME = "hold-time"

/** Marks the choice of whether a snap links. */
const val SNAP_LINKING = "snap-linking"

/** Marks the setting that has code volumes offer their top-level vals as controls. */
const val OFFER_VALUES = "offer-values"
const val SPLIT_REGIONS_SWITCH = "split-regions"
const val CHECK_OVERLAPS_SWITCH = "check-overlaps"
const val LINE_REPEATS_SWITCH = "line-repeats"
const val FREE_ROWS_FIRST_SWITCH = "free-rows-first"
const val INSPECTOR_ALWAYS_SWITCH = "inspector-always"

/** Marks the switch that has dittoCAD offer to open its files on a double click. */
const val OFFER_FILE_TYPES_SWITCH = "offer-file-types"

/** Marks the switch that locks the view to ortho on coming face-on by orbiting. */
const val ORTHO_LOCK = "ortho-lock"

/** Where bug reports are saved: typed, or chosen; blank gives the default. */
@Composable
private fun ReportsFolderField(workspace: Workspace, reports: KeptReports) {
    val scope = rememberCoroutineScope()
    PathField(
        reports.folder,
        reports::choose,
        { scope.launch { (workspace.documentFiles as? PlacedFiles)?.chooseFolder(FOLDER)?.let(reports::choose) } },
        FOLDER,
        Modifier.width(FOLDER_WIDTH).typingField { it.hasFocus }.testTag(REPORTS_FOLDER),
    )
}

private val FOLDER_WIDTH = 340.dp

private val FOLDER: String get() = Language.spoken.directory()

/** Marks the field bug reports' folder is typed in. */
const val REPORTS_FOLDER = "reports-folder"
