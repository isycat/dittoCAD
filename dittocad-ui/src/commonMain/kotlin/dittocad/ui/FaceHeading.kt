package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import dittocad.kernel.geometry.Plane
import dittocad.model.evaluation.makerOf

/**
 * The inspector's title for one picked face: "Face of" what made it, that name a link that selects it; a face that is
 * not flat says what surface it is. Null for any other selection, whose title is plain.
 */
fun faceHeading(session: Session): (@Composable RowScope.() -> Unit)? {
    val face = (session.view.selection as? Selection.Faces)?.faces?.singleOrNull() ?: return null
    val maker = session.part.features.firstOrNull { it.id == makerOf(face.face.name) } ?: return null
    val kind = if (face.face.surface is Plane) "Face" else surfaceKind(face).replaceFirstChar(Char::uppercase) + " face"
    return {
        val style = MaterialTheme.typography.titleSmall
        Text("$kind of ", style = style, color = MaterialTheme.colorScheme.primary, maxLines = 1)
        Text(
            maker.name,
            style = style.copy(textDecoration = TextDecoration.Underline),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.pointerHoverIcon(PointerIcon.Hand).pointerTarget().clickable {
                session.view.select(Selection.Feature(maker.id))
            }
                .testTag(MADE_BY),
        )
    }
}
