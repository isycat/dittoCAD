package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import dittocad.model.evaluation.Names

/** The cut tool while it is open: the volumes it cuts, and what it cuts them with, or that it waits for that. */
@Composable
@NonRestartableComposable
internal fun PanelStack.CutToolInspector(session: Session, tool: CutTool) {
    val open = OpenTool.Cut(tool)
    ToolPanel(session, open, open.title, open.icon) {
        ReadRow(CUTS_LABEL, tool.targets.joinToString(", ") { bodyName(session, it.value) })
        ReadRow(WITH_LABEL, tool.cutter?.let { session.cutterName(it) } ?: PICK_CUTTER)
    }
}

/** What [cutter] is, in the part's words: a plane's or a sketch's name, a face by its place on what made it. */
internal fun Session.cutterName(cutter: Cutter): String = when (cutter) {
    is Cutter.OnPlane -> part.featureOrNull(cutter.plane)?.name.orEmpty()
    is Cutter.OnProfile -> part.featureOrNull(cutter.sketch)?.name.orEmpty()
    is Cutter.OnFace -> Names.ofFace(part, cutter.face.name.value, evaluation)
}

/** The cut tool's name, as its command and its heading say it. */
val CUT_TITLE: String get() = Language.spoken.cut()
private val CUTS_LABEL: String get() = Language.spoken.cuts()
private val WITH_LABEL: String get() = Language.spoken.with()
