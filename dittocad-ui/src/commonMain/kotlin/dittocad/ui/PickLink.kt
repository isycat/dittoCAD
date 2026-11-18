package dittocad.ui

import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration

/**
 * A link to something on the model or in the document: [words] in the link colour, underlined; pointing at it lights
 * [target] as its row in the elements panel does, a click picks it. Every name the inspector lists of what is picked, or
 * of what something lies on, is one (report 620).
 */
@Composable
fun PickLink(session: Session, target: Selection, words: String, tag: String = PICK_LINK) = Text(
    words,
    style = MaterialTheme.typography.bodyMedium.copy(textDecoration = TextDecoration.Underline),
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.testTag(tag).pointerHoverIcon(PointerIcon.Hand).pointerTarget()
        .pointerInput(target) {
            awaitPointerEventScope {
                while (true) {
                    when (awaitPointerEvent().type) {
                        PointerEventType.Enter -> session.view.pointing = target
                        PointerEventType.Exit -> if (session.view.pointing == target) session.view.pointing = null
                        else -> Unit
                    }
                }
            }
        }
        .clickable {
            if (session.view.pointing == target) session.view.pointing = null
            session.view.select(target)
        },
)

/** Marks each link to something picked or named in the inspector. */
const val PICK_LINK = "pick-link"
