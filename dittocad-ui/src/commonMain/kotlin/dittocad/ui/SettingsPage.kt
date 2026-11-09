package dittocad.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.outlined.Restore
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.SearchField
import com.isycat.compose.components.bringIntoViewClearOfHints

/** Marks each command's row in the keys settings, and the place keys are pressed to bind them. */
const val KEY_ROW = "key-row"
const val KEY_RECORDER = "key-recorder"

/** Keys pressed for [command] that another command, [holder], already has. */
private data class Conflict(val command: String, val keys: String, val holder: String)

/**
 * The settings, in a tab of their own: every command and the keys that run it, changed by pressing new ones, with a
 * clash with another command's keys shown as it is made; and the panels' places, which can be put back.
 */
@Composable
fun SettingsPage(workspace: Workspace, modifier: Modifier = Modifier) {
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
    HintedColumn(MaterialTheme.colorScheme.background, modifier.fillMaxSize(), Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = PAGE_WIDTH).fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp)) {
            Text(SETTINGS_TITLE, style = MaterialTheme.typography.headlineSmall)
            Heading("Keys", Modifier.padding(top = 20.dp))
            SearchField(
                query,
                { query = it },
                Modifier.fillMaxWidth().padding(vertical = 12.dp).onFocusChanged { typing(it.hasFocus) },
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
            Heading("Code", Modifier.padding(top = 24.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Offer top-level vals as controls", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Switch(
                    checked = workspace.viewing.offerValues,
                    onCheckedChange = { workspace.viewing.offerValues(it, workspace.parts) },
                    modifier = Modifier.testTag(OFFER_VALUES),
                )
            }
            Heading("Panels", Modifier.padding(top = 24.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Panel layout", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = workspace.panels::reset) { Text("Reset") }
            }
        }
    }
}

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
