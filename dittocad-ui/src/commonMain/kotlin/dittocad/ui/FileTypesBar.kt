package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.NoticeAction
import com.isycat.compose.ditto.NoticeBar
import com.isycat.compose.ditto.Progress
import com.isycat.compose.ditto.Tone
import kotlinx.coroutines.launch

/**
 * dittoCAD's offer to open its files on a double click ([FileTypesOffer]), as a notice under the title bar: the question,
 * then Open them with dittoCAD, Not now and Don't ask again. A failure to take the files says why in its place, with its
 * close button alone.
 */
@Composable
fun FileTypesBar(offer: FileTypesOffer, modifier: Modifier = Modifier) {
    if (!offer.asking) return
    val scope = rememberCoroutineScope()
    val failure = offer.failure
    val actions = listOf(
        NoticeAction(Language.spoken.donTAskAgain(), onClick = offer::dontAskAgain),
        NoticeAction(Language.spoken.notNow(), onClick = offer::decline),
        NoticeAction(Language.spoken.openThemWithDittocad(), ButtonKind.Main) { scope.launch { offer.accept() } },
    )
    NoticeBar(
        failure ?: offer.question,
        modifier.testTag(FILE_TYPES_BAR),
        if (failure == null) Tone.Quiet else Tone.Failed,
        actions = actions.takeIf { failure == null && !offer.working }.orEmpty(),
        onClose = (offer::decline).takeIf { failure != null },
        progress = Progress().takeIf { offer.working },
        icon = Icons.Outlined.FolderOpen.takeIf { failure == null && !offer.working },
    )
}

/** Marks the bar that offers to open dittoCAD's files. */
const val FILE_TYPES_BAR = "file-types-bar"
