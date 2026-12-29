package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChangeHistory
import androidx.compose.material.icons.outlined.Grid3x3
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Polyline
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.AnswerRow
import com.isycat.compose.ditto.DialogKind
import com.isycat.compose.ditto.DialogKinds
import com.isycat.compose.ditto.DialogKindsWidth
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.LabelColumn
import com.isycat.compose.ditto.ListDialogFrame
import com.isycat.compose.ditto.PropertyRows
import com.isycat.compose.ditto.ScrollColumn
import com.isycat.compose.ditto.SwitchRow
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
 * ([Exporting.parts]), it offers the mesh forms alone. Last, where slicers can be started, Slicer meshes in one file and
 * opens it in the slicer picked there, which Print then uses too. Enter exports; Escape, Cancel or the cross closes it.
 */
@Composable
fun ExportDialog(workspace: Workspace, exporting: Exporting) {
    val session = exporting.session
    val forms = exporting.forms
    val slicers = workspace.slicers
    // The slicer used last, until another is picked here: that one is used only once Export is pressed.
    var slicer by remember { mutableStateOf(slicers.chosen.takeIf { slicers.possible }) }
    val kinds: List<ExportKind> = if (slicer == null) forms else forms + SlicerExport
    var chosen by remember { mutableStateOf(workspace.lastExport.takeIf { it in kinds } ?: forms.first()) }
    // What is written: the form chosen, or the one the slicer takes.
    val form = chosen as? ExportForm ?: slicer?.let { ExportForm.of(it.form) } ?: forms.first()
    val sketch = exportedSketch(session)
    val close = { workspace.exporting = null }
    val possible = (form != ExportForm.DXF || sketch != null) && (form.mesh == null || workspace.meshExporting.settings.problem == null)
    fun export() {
        if (!possible) return
        val files = workspace.files ?: return
        workspace.lastExport = chosen
        close()
        if (chosen == SlicerExport) slicer?.let(slicers::choose)
        val mesh = form.mesh
        files.request(
            when {
                chosen == SlicerExport -> FileRequest.SendToSlicer(session, checkNotNull(slicer), exporting.parts)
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
        ListDialogFrame(
            Language.spoken.export2(),
            close,
            Modifier.size(WIDTH, HEIGHT).testTag(EXPORT_DIALOG),
            DialogKindsWidth,
            onEnter = { export() },
            heading = { if (exporting.parts != null) Caption(exportedName(session, exporting)) },
            answers = {
                AnswerRow(Language.spoken.export2(), {
                    export()
                }, onCancel = close, cancel = Language.spoken.cancel(), enabled = possible, gap = 8.dp)
            },
            list = {
                val offered = forms.map { it.offered(it != ExportForm.DXF || sketch != null) }
                DialogKinds(if (slicers.possible) offered + slicerOffered(slicer) else offered, chosen, { chosen = it })
            },
        ) {
            ScrollColumn {
                PropertyRows(Modifier.padding(20.dp), remember { LabelColumn(MESH_LABEL_WIDTH) }) {
                    Caption(form.holds, Modifier.padding(bottom = 4.dp))
                    if (chosen == ExportForm.STEP) {
                        SwitchRow(
                            Language.spoken.includeDittocadProjectData(),
                            workspace.exportsDocument,
                            { workspace.exportsDocument = it },
                            Modifier.testTag(EXPORT_DOCUMENT),
                            about = DOCUMENT_WARNING,
                        )
                    }
                    if (form.mesh != null) {
                        Column(Modifier.testTag(EXPORT_MESH_SETTINGS), Arrangement.spacedBy(Ditto.sizes.gap)) {
                            if (chosen == SlicerExport) slicer?.let { used -> SlicerChoice(slicers, used) { slicer = it } }
                            MeshSettingsFields(workspace.meshExporting, files = chosen != SlicerExport)
                        }
                    }
                }
            }
        }
    }
}

/** What carrying the document in a STEP file shares: anyone given the file can open the whole document. */
val DOCUMENT_WARNING: String get() =
    Language.spoken.theFileCarriesTheWholeDocument()

/** Marks the choice to carry the document in a STEP export. */
const val EXPORT_DOCUMENT = "export-document"

/** This form in the dialog's list, with its file's ending under its name; one not [possible] now says why in its tooltip. */
@Composable
private fun ExportForm.offered(possible: Boolean): DialogKind<ExportKind> {
    val why = if (possible) "" else Language.spoken.openOrSelectTheSketchTo(holds)
    val says = if (possible) Modifier else Modifier.semantics { stateDescription = why }
    return DialogKind(this, title, icon, ".${form.extension}", enabled = possible, tip = why, modifier = says.testTag(EXPORT_FORM + name))
}

/** The dialog's last kind, with the ending of the file [slicer] takes; with no slicer in Preferences its tooltip says so. */
private fun slicerOffered(slicer: Slicer?): DialogKind<ExportKind> {
    val why = if (slicer == null) Language.spoken.noSlicerInPreferences() else ""
    val says = if (slicer == null) Modifier.semantics { stateDescription = why } else Modifier
    val ending = slicer?.let { ".${it.form.extension}" }.orEmpty()
    val name = Language.spoken.slicer()
    return DialogKind(
        SlicerExport,
        name,
        Icons.Outlined.Print,
        ending,
        enabled = slicer != null,
        tip = why,
        modifier = says.testTag(EXPORT_SLICER),
    )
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

/** Marks the export dialog's slicer kind. */
const val EXPORT_SLICER = "export-slicer"

/** Marks each form in the export dialog, by its name. */
const val EXPORT_FORM = "export-form-"

private val WIDTH = 720.dp
private val HEIGHT = 424.dp
private val MESH_LABEL_WIDTH = 128.dp
