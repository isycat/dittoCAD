package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.Print
import dittocad.model.document.PartId
import dittocad.model.evaluation.partsWithin

/**
 * The parts [picked] stands for, as a mesh is made of them: a part picked whole, every part an assembly holds, or all of
 * those of several rows; null where what is picked is not parts or assemblies, as nothing picked.
 */
internal fun Session.pickedParts(picked: Selection = view.selection): Set<PartId>? = when (picked) {
    is Selection.Part -> setOf(picked.id).takeIf { picked.id in document.partsById }
    is Selection.Assembly -> document.partsWithin(picked.id).mapTo(LinkedHashSet()) { it.id }.takeIf { it.isNotEmpty() }
    is Selection.Rows -> picked.items.map {
        pickedParts(it) ?: return null
    }.flatten().toCollection(LinkedHashSet()).takeIf { it.isNotEmpty() }
    else -> null
}

/** What sending a mesh to the slicer last chosen in Export is called: Print, on Ctrl+P. */
val PRINT_TITLE: String get() = Language.spoken.print()

/** Whether what is picked is for a mesh of its own: parts or assemblies, one or several, or nothing, for the whole document. */
private fun Workspace.meshesPicks(): Boolean = front?.let { it.view.selection == Selection.Empty || it.pickedParts() != null } == true

/**
 * Send to slicer and Export mesh, listed under [category]: the parts or assemblies picked, or the whole document with
 * nothing picked, meshed as the mesh export settings say. Send to slicer writes one file and opens it in the slicer
 * last chosen in Export; Export mesh opens the export dialog with the mesh forms alone. In the right-click menu, not on the bar.
 */
internal fun slicerCommands(category: String) = listOf(
    Command(
        Commands.SEND_TO_SLICER,
        PRINT_TITLE,
        category,
        Icons.Outlined.Print,
        forSelection = true,
        inBar = false,
        available = { it.files != null && it.slicers.chosen != null && it.hasPart() },
        offeredFor = { it.meshesPicks() },
    ) { workspace ->
        val session = workspace.session
        val slicer = workspace.slicers.chosen ?: return@Command
        checkNotNull(workspace.files).request(FileRequest.SendToSlicer(session, slicer, session.pickedParts()))
    },
    Command(
        Commands.EXPORT_MESH,
        Language.spoken.exportMesh(),
        category,
        Icons.Outlined.IosShare,
        forSelection = true,
        inBar = false,
        available = { it.files != null && it.hasPart() },
        offeredFor = { it.meshesPicks() },
    ) { workspace -> workspace.exporting = Exporting(workspace.session, workspace.session.pickedParts()) },
)
