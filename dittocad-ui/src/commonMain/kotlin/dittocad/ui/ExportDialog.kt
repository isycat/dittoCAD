package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.HoverTooltip
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchFeature

/**
 * The sketch [session] would export as DXF: the one open, or else the one selected; null where there is neither, as a
 * DXF file holds one sketch.
 */
fun exportedSketch(session: Session): FeatureId? = session.view.sketch.feature
    ?: (session.view.selection as? Selection.Feature)?.id?.takeIf { session.part.featureOrNull(it)?.definition is SketchFeature }

/**
 * The one way to write a part in another program's form (owner report 296): a dialog over the window listing STEP,
 * STL, 3MF and DXF, the one chosen written where the user then says. DXF holds a sketch, so it is offered only where one
 * is open or selected, and says so otherwise. Enter exports; Escape, the close button or a click outside closes it.
 */
@Composable
fun ExportDialog(workspace: Workspace, session: Session) {
    var chosen by remember { mutableStateOf(workspace.lastExport) }
    val sketch = exportedSketch(session)
    val close = { workspace.exporting = null }
    fun export() {
        val form = chosen.takeIf { it != ExportForm.DXF || sketch != null } ?: return
        val files = workspace.files ?: return
        workspace.lastExport = form
        close()
        files.request(
            if (form == ExportForm.DXF) {
                FileRequest.ExportSketch(session, checkNotNull(sketch))
            } else {
                FileRequest.Save(session, ask = true, form = form.form, withDocument = form == ExportForm.STEP && workspace.exportsDocument)
            },
        )
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize().background(colors.scrim.copy(alpha = SCRIM))
            .pointerInput(Unit) { detectTapGestures { close() } }
            .focusRequester(focus)
            .onPreviewKeyEvent { event ->
                val down = event.type == KeyEventType.KeyDown
                when {
                    down && event.key == Key.Escape -> true.also { close() }
                    down && (event.key == Key.Enter || event.key == Key.NumPadEnter) -> true.also { export() }
                    else -> false
                }
            }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = floatingColour(),
            shadowElevation = 8.dp,
            modifier = Modifier.widthIn(max = WIDTH).testTag(EXPORT_DIALOG).pointerInput(Unit) { detectTapGestures { } },
        ) {
            Column {
                Row(
                    Modifier.fillMaxWidth().height(TITLE_HEIGHT).padding(start = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Export",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    PanelButton(Icons.Outlined.Close, "Close", onClick = close)
                }
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)) {
                    Text("Export ${session.title} as", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                    ExportForm.entries.forEach { form ->
                        val possible = form != ExportForm.DXF || sketch != null
                        val note = if (possible) form.holds else "${form.holds}: open or select the sketch to export"
                        FormRow(form, note, chosen == form, possible) { chosen = form }
                        if (form == ExportForm.STEP && chosen == ExportForm.STEP) DocumentChoice(workspace)
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        OutlinedButton(onClick = close, modifier = Modifier.pointerTarget()) { Text("Cancel") }
                        Button(
                            onClick = ::export,
                            enabled = chosen != ExportForm.DXF || sketch != null,
                            modifier = Modifier.pointerTarget(),
                        ) { Text("Export…") }
                    }
                }
            }
        }
    }
}

/**
 * Whether a STEP export carries the dittoCAD document as a .stepx does (owner report 300), with a warning of what that
 * shares: anyone given the file can open the whole document, not the solids alone.
 */
@Composable
private fun DocumentChoice(workspace: Workspace) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = 40.dp).pointerTarget().clickable { workspace.exportsDocument = !workspace.exportsDocument }
            .testTag(EXPORT_DOCUMENT),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(workspace.exportsDocument, { workspace.exportsDocument = it }, Modifier.pointerTarget())
        Text("Include dittoCAD project data", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f, fill = false))
        HoverTooltip(tooltip = { Tip(DOCUMENT_WARNING) }) {
            Icon(
                Icons.Outlined.WarningAmber,
                DOCUMENT_WARNING,
                Modifier.padding(start = 6.dp).size(18.dp),
                tint = colors.tertiary,
            )
        }
    }
}

/** What carrying the document in a STEP file shares. */
const val DOCUMENT_WARNING =
    "The file carries the whole document: its elements, sketches, parameters and scripts. Anyone you give it to can open " +
        "and edit all of it in dittoCAD, not only the solids other programs read."

/** Marks the choice to carry the document in a STEP export. */
const val EXPORT_DOCUMENT = "export-document"

/** One form to choose, with what it holds under its name. */
@Composable
private fun FormRow(form: ExportForm, note: String, selected: Boolean, possible: Boolean, choose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(
            top = 6.dp,
        ).pointerTarget().clickable(enabled = possible, onClick = choose).testTag(EXPORT_FORM + form.name),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, onClick = choose, enabled = possible, modifier = Modifier.pointerTarget())
        Column {
            Text(
                form.title,
                style = MaterialTheme.typography.bodyMedium,
                color = if (possible) colors.onSurface else colors.onSurfaceVariant,
            )
            Text(note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}

/** Marks the export dialog. */
const val EXPORT_DIALOG = "export-dialog"

/** Marks each form in the export dialog, by its name. */
const val EXPORT_FORM = "export-form-"

private val WIDTH = 440.dp
private val TITLE_HEIGHT = 30.dp
private const val SCRIM = 0.4f
