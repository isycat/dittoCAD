package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.TextLink

/**
 * A link to something on the model or in the document: [words] in the accent colour; pointing at it lights
 * [target] as its row in the elements panel does, a click picks it. Every name the inspector lists of what is picked, or
 * of what something lies on, is one (report 620).
 */
@Composable
fun PickLink(session: Session, target: Selection, words: String, tag: String = PICK_LINK) =
    TextLink(words, { session.follow(target) }, Modifier.testTag(tag).pointerTarget(), onPoint = { session.point(target, it) })

/** Picks [target], as a link to it does; what pointing at the link lit goes out. */
internal fun Session.follow(target: Selection) {
    point(target, false)
    view.select(target)
}

/** Lights [target] while the pointer is [over] a link to it. */
internal fun Session.point(target: Selection, over: Boolean) {
    if (over) {
        view.pointing = target
    } else if (view.pointing == target) {
        view.pointing = null
    }
}

/** Marks each link to something picked or named in the inspector. */
const val PICK_LINK = "pick-link"
