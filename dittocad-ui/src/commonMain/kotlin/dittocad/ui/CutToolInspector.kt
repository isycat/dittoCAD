package dittocad.ui

import androidx.compose.runtime.Composable
import dittocad.model.evaluation.Names

/**
 * The cut tool in the inspector while it is open: its Apply, once it has something to cut with, and Cancel, named with
 * their keys, the volumes it cuts, and what it cuts them with, or that it waits for that.
 */
@Composable
internal fun CutToolInspector(session: Session, tool: CutTool) {
    ToolHead(session, OpenTool.Cut(tool))
    ReadOnlyRow(CUTS_LABEL, tool.targets.joinToString(", ") { bodyName(session, it.value) })
    ReadOnlyRow(WITH_LABEL, tool.cutter?.let { session.cutterName(it) } ?: PICK_CUTTER)
}

/** What [cutter] is, in the part's words: a plane's or a sketch's name, a face by its place on what made it. */
internal fun Session.cutterName(cutter: Cutter): String = when (cutter) {
    is Cutter.OnPlane -> part.featureOrNull(cutter.plane)?.name.orEmpty()
    is Cutter.OnProfile -> part.featureOrNull(cutter.sketch)?.name.orEmpty()
    is Cutter.OnFace -> Names.ofFace(part, cutter.face.face.name.value, evaluation)
}

/** The cut tool's name, as its command and its heading say it. */
const val CUT_TITLE = "Cut"
private const val CUTS_LABEL = "Cuts"
private const val WITH_LABEL = "With"
