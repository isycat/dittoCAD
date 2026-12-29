package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SubdirectoryArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.IconButton

/**
 * The mark beside a control whose value comes from somewhere else: an instance's from its source, a part's from the
 * assembly it is in (report 621). A small [icon], its
 * [tooltip] saying where the value is set; a link like any other: pointing at it lights [source], a click selects it.
 * Never a sentence under the control (docs/ux-standards.md, "Inherited values").
 */
@Composable
fun InheritedMark(
    session: Session,
    source: Selection,
    icon: ImageVector = Icons.Outlined.SubdirectoryArrowRight,
    tooltip: String = "$SET_ON ${nameOf(session, source)}",
) = IconButton(
    icon,
    tooltip,
    { session.view.select(source) },
    modifier = Modifier.testTag(INHERITED_MARK).pointerPresses(source) { step ->
        when (step.kind) {
            StepKind.ENTER -> session.view.pointing = source
            StepKind.EXIT -> if (session.view.pointing == source) session.view.pointing = null
            else -> Unit
        }
    },
)

/** The name of what [selection] picks, as its row in the elements panel says it; empty for what has no one name. */
internal fun nameOf(session: Session, selection: Selection): String = when (selection) {
    is Selection.Part -> session.document.partsById[selection.id]?.name
    is Selection.Assembly -> session.document.assembliesById[selection.id]?.name
    is Selection.Element -> session.part.elementsById[selection.id]?.name
    is Selection.Feature -> session.part.featureOrNull(selection.id)?.name
    else -> null
}.orEmpty()

/** Marks an inherited value's mark, and what its tooltip says before the source's name. */
const val INHERITED_MARK = "inherited-mark"
val SET_ON: String get() = Language.spoken.setOn()
