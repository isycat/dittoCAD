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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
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
import androidx.compose.ui.input.key.KeyEventType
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

/** Marks each command's row in the keys settings, and the place keys are pressed to bind them. */
const val KEY_ROW = "key-row"
const val KEY_RECORDER = "key-recorder"

/** Keys pressed for [command] that another command, [holder], already has. */
private data class Conflict(val command: String, val keys: String, val holder: String)

/** The settings' pages, each a tab on the rail at the settings' left. */
enum class SettingsSection(val title: String, val icon: ImageVector) {
    GENERAL("General", Icons.Outlined.Tune),
    KEYBINDINGS("Keybindings", Icons.Outlined.Keyboard),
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
        }
    }
}

/** One page of the settings, as wide as the start page at most; the rail names it. */
@Composable
private fun SettingsColumn(content: @Composable ColumnScope.() -> Unit) {
    HintedColumn(MaterialTheme.colorScheme.background, Modifier.fillMaxSize(), Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = PAGE_WIDTH).fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp), content = content)
    }
}

@Composable
private fun GeneralSettings(workspace: Workspace) = SettingsColumn {
    Heading("View")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Ortho when orbited face-on", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
            checked = workspace.viewing.orthoWhenFaceOn,
            onCheckedChange = { workspace.viewing.orthoWhenFaceOn(it, workspace.documents) },
            modifier = Modifier.testTag(ORTHO_LOCK),
        )
    }
    NumberField("Within", workspace.viewing.orthoWithin, ::orthoWithinCheck, { workspace.viewing.orthoWithin(it, workspace.documents) })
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
        Text("Separate regions swept apart", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(
            checked = workspace.modelling.splitsRegions,
            onCheckedChange = { workspace.modelling.splitsRegions(it, workspace.documents) },
            modifier = Modifier.testTag(SPLIT_REGIONS_SWITCH),
        )
    }
    Heading("Panels", Modifier.padding(top = 24.dp))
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
    val typing = LocalTyping.current
    val keymap = workspace.keymap
    fun pressed(command: String, keys: String) {
        recording = null
        val holder = keymap.commandFor(keys)
        if (holder == null || holder == command) keymap.bind(command, keys) else conflict = Conflict(command, keys, holder)
    }
    SettingsColumn {
        SearchField(
            query,
            { query = it },
            Modifier.fillMaxWidth().padding(bottom = 12.dp).onFocusChanged { typing(it.hasFocus) },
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
                )
                conflict?.takeIf { it.command == command.id }?.let { clash ->
                    ConflictRow(workspace, clash, onUse = {
                        keymap.bind(clash.command, clash.keys)
                        conflict = null
                    }, onCancel = { conflict = null })
                }
            }
    }
}

/**
 * The code theme scripts are edited in: chosen among the bundled ones, those this machine's IDEs have and those
 * imported, or imported from a file, a JetBrains scheme, a VS Code theme or VS Code settings.
 */
@Composable
private fun CodeThemeRow(workspace: Workspace) {
    val themes = workspace.codeThemes
    val scope = rememberCoroutineScope()
    var failure by remember { mutableStateOf<String?>(null) }
    // The machine's IDEs' themes are looked for as the settings open, off the window's thread.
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

@Composable
private fun KeyRow(
    workspace: Workspace,
    command: Command,
    recording: Boolean,
    onRecord: () -> Unit,
    onPressed: (String) -> Unit,
    onCancel: () -> Unit,
) {
    val keymap = workspace.keymap
    val keys = keymap.keysFor(command.id)
    Row(Modifier.fillMaxWidth().height(ROW_HEIGHT).testTag(KEY_ROW), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(ICON_COLUMN)) {
            command.icon?.let { Icon(it, null, Modifier.size(ICON), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(command.title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Caption(command.category, Modifier.width(CATEGORY_COLUMN))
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
                ) { keymap.reset(command.id) }
            }
            if (keys != null) PanelButton(Icons.Outlined.Close, "Remove keys") { keymap.unbind(command.id) }
        }
    }
}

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

/** Marks the setting that has code volumes offer their top-level vals as controls. */
const val OFFER_VALUES = "offer-values"
const val SPLIT_REGIONS_SWITCH = "split-regions"

/** Marks the switch that locks the view to ortho on coming face-on by orbiting. */
const val ORTHO_LOCK = "ortho-lock"
