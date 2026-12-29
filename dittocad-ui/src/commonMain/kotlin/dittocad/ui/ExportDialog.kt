package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChangeHistory
import androidx.compose.material.icons.outlined.Grid3x3
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Polyline
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.AnswerRow
import com.isycat.compose.ditto.DialogFrame
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.LabelColumn
import com.isycat.compose.ditto.PropertyRows
import com.isycat.compose.ditto.ScrollColumn
import com.isycat.compose.ditto.SwitchRow
import com.isycat.compose.ditto.Tooltip
import dittocad.model.document.FeatureId
import dittocad.model.document.SketchFeature

/**
 * The sketch [session] would export as DXF: the one open, or else the one selected; null where there is neither, as a
 * DXF file holds one sketch.
 */
fun exportedSketch(session: Session): FeatureId? = session.view.sketch.feature
    ?: (session.view.selection as? Selection.Feature)?.id?.takeIf { session.part.featureOrNull(it)?.definition is SketchFeature }

/**
 * The one way to write a part in another program's form (regression case 296): a dialog over the window listing STEP,
 * STL, 3MF, OBJ and DXF at its left, the one chosen written where the user then says, and what it holds and asks at its
 * right. DXF holds a sketch, so it is offered only where one is open or selected, and says so otherwise. A STEP file may
 * carry the document; a mesh form shows how the volumes are meshed ([MeshSettingsFields]); opened for parts picked
 * ([Exporting.parts]), it offers the mesh forms alone. Enter exports; Escape, Cancel or the cross closes it.
 */
@Composable
fun ExportDialog(workspace: Workspace, exporting: Exporting) {
    val session = exporting.session
    val forms = exporting.forms
    var chosen by remember { mutableStateOf(workspace.lastExport.takeIf { it in forms } ?: forms.first()) }
    val sketch = exportedSketch(session)
    val close = { workspace.exporting = null }
    val possible = (chosen != ExportForm.DXF || sketch != null) && (chosen.mesh == null || workspace.meshExporting.settings.problem == null)
    fun export() {
        if (!possible) return
        val form = chosen
        val files = workspace.files ?: return
        workspace.lastExport = form
        close()
        val mesh = form.mesh
        files.request(
            when {
                form == ExportForm.DXF -> FileRequest.ExportSketch(session, checkNotNull(sketch))
                mesh != null -> FileRequest.ExportMesh(session, mesh, exporting.parts)
                else -> FileRequest.Save(
                    session,
                    ask = true,
                    form = form.form,
                    withDocument =
                    form == ExportForm.STEP && workspace.exportsDocument,
                )
            },
        )
    }
    WindowDialog(close) {
        DialogFrame(
            Language.spoken.export2(),
            close,
            Modifier.width(WIDTH).testTag(EXPORT_DIALOG),
            under = if (exporting.parts == null) "" else exportedName(session, exporting),
            closes = true,
            onEnter = { export() },
            foot = {
                AnswerRow(Language.spoken.export2(), {
                    export()
                }, onCancel = close, cancel = Language.spoken.cancel(), enabled = possible, gap = 8.dp)
            },
        ) {
            val colors = Ditto.colors
            Rule(color = colors.line)
            Box(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = LEAST_HEIGHT)) {
                Row(Modifier.matchParentSize()) {
                    Spacer(Modifier.width(FORMS_WIDTH).fillMaxHeight().background(colors.surfaceContainer))
                    UprightRule(Modifier, colors.line)
                    Spacer(Modifier.weight(1f).fillMaxHeight().background(colors.surface))
                }
                Row {
                    Column(
                        Modifier.width(FORMS_WIDTH).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
                        Arrangement.spacedBy(1.dp),
                    ) {
                        forms.forEach { form ->
                            val offered = form != ExportForm.DXF || sketch != null
                            FormRow(form, chosen == form, offered) { chosen = form }
                        }
                    }
                    ScrollColumn(Modifier.weight(1f)) {
                        PropertyRows(Modifier.padding(20.dp), remember { LabelColumn(MESH_LABEL_WIDTH) }) {
                            Caption(chosen.holds, Modifier.padding(bottom = 4.dp))
                            if (chosen == ExportForm.STEP) {
                                SwitchRow(
                                    Language.spoken.includeDittocadProjectData(),
                                    workspace.exportsDocument,
                                    { workspace.exportsDocument = it },
                                    Modifier.testTag(EXPORT_DOCUMENT),
                                    about = DOCUMENT_WARNING,
                                )
                            }
                            if (chosen.mesh != null) {
                                Column(Modifier.testTag(EXPORT_MESH_SETTINGS), Arrangement.spacedBy(Ditto.sizes.gap)) {
                                    MeshSettingsFields(workspace.meshExporting)
                                }
                            }
                        }
                    }
                }
            }
            Rule(color = colors.line)
        }
    }
}

/** What carrying the document in a STEP file shares: anyone given the file can open the whole document. */
val DOCUMENT_WARNING: String get() =
    Language.spoken.theFileCarriesTheWholeDocument()

/** Marks the choice to carry the document in a STEP export. */
const val EXPORT_DOCUMENT = "export-document"

/** One form to choose, with its file's ending under its name; one not [possible] now says why in its tooltip. */
@Composable
private fun FormRow(form: ExportForm, selected: Boolean, possible: Boolean, choose: () -> Unit) {
    val colors = Ditto.colors
    val why = if (possible) "" else Language.spoken.openOrSelectTheSketchTo(form.holds)
    val ink = if (selected) colors.onSecondaryContainer else colors.onSurface
    Tooltip(why) {
        Row(
            Modifier.fillMaxWidth().height(FORM_HEIGHT).clip(FORM_SHAPE)
                .background(if (selected) colors.secondaryContainer else Color.Transparent)
                .pointerTarget()
                .selectable(selected, enabled = possible, role = Role.RadioButton, onClick = choose)
                .semantics { if (why.isNotEmpty()) stateDescription = why }
                .testTag(EXPORT_FORM + form.name)
                .alpha(if (possible) 1f else NOT_OFFERED)
                .padding(horizontal = 10.dp),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
        ) {
            Icon(form.icon, null, Modifier.size(18.dp), tint = ink)
            Column {
                Text(form.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = ink)
                Text(".${form.form.extension}", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

private val ExportForm.icon: ImageVector get() = when (this) {
    ExportForm.STEP -> Icons.Outlined.ViewInAr
    ExportForm.STL -> Icons.Outlined.ChangeHistory
    ExportForm.THREE_MF -> Icons.Outlined.Layers
    ExportForm.OBJ -> Icons.Outlined.Grid3x3
    ExportForm.DXF -> Icons.Outlined.Polyline
}

/** What the export dialog says it exports: the one part picked, how many parts are, or the document. */
private fun exportedName(session: Session, exporting: Exporting): String {
    val parts = exporting.parts ?: return session.title
    return parts.singleOrNull()?.let { id -> session.document.partsById[id]?.name } ?: "${parts.size} parts"
}

/** Marks the mesh settings in the export dialog. */
const val EXPORT_MESH_SETTINGS = "export-mesh-settings"

/** Marks the export dialog. */
const val EXPORT_DIALOG = "export-dialog"

/** Marks each form in the export dialog, by its name. */
const val EXPORT_FORM = "export-form-"

private val WIDTH = 720.dp
private val FORMS_WIDTH = 228.dp
private val LEAST_HEIGHT = 280.dp
private val MESH_LABEL_WIDTH = 128.dp
private val FORM_HEIGHT = 44.dp
private val FORM_SHAPE = RoundedCornerShape(12.dp)
private const val NOT_OFFERED = 0.45f
