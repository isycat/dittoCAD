package dittocad.ui

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup

/** The row of the [at]th thing in the list under a press held over [session]'s model; one of several alike is numbered. */
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.heldRow(session: Session, at: Int): SemanticsNodeInteraction =
    onNode(hasText(heldName(session, at)) and hasClickAction() and hasAnyAncestor(isPopup()))

/** What the [at]th row of the list under a press held over [session]'s model reads. */
internal fun heldName(session: Session, at: Int): String {
    val things = session.view.held.things
    val alike = things.indices.filter { things[it].name == things[at].name && things[it].detail == things[at].detail }
    return if (alike.size == 1) things[at].name else "${things[at].name} ${alike.indexOf(at) + 1}"
}
