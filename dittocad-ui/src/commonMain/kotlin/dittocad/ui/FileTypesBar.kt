package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.launch

/**
 * dittoCAD's offer to open its files on a double click ([FileTypesOffer]), as a [NoticeBar] under the title bar: the
 * question, then Open them with dittoCAD, Not now and Don't ask again as its links. It takes its height only while the
 * offer stands; a failure to take the files says why in its place, with Close.
 */
@Composable
fun FileTypesBar(offer: FileTypesOffer) {
    if (!offer.asking) return
    val scope = rememberCoroutineScope()
    val failure = offer.failure
    val waiting = !offer.working
    val actions = if (failure == null) {
        listOf(
            NoticeAction(Language.spoken.openThemWithDittocad(), waiting) { scope.launch { offer.accept() } },
            NoticeAction(Language.spoken.notNow(), waiting, offer::decline),
            NoticeAction(Language.spoken.donTAskAgain(), waiting, offer::dontAskAgain),
        )
    } else {
        listOf(NoticeAction(Language.spoken.close(), act = offer::decline))
    }
    NoticeBar(
        failure ?: offer.question,
        failed = failure != null,
        actions = actions,
        modifier = Modifier.testTag(FILE_TYPES_BAR),
        icon = if (failure == null) Icons.Outlined.FolderOpen else null,
    )
}

/** Marks the bar that offers to open dittoCAD's files. */
const val FILE_TYPES_BAR = "file-types-bar"
