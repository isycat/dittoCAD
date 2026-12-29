package dittocad.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.NoticeBar
import com.isycat.compose.ditto.Tone

/** What the user should know about a tab: what happened, and whether it went wrong, which alone takes the error colour. */
data class Notice(val text: String, val failed: Boolean)

/** What each tab has to tell the user, one notice a tab, until it is dismissed or the tab closes. */
class Notices {
    private val byTab = mutableStateMapOf<Tab, Notice>()

    /** What [tab] has to tell the user, if anything. */
    fun of(tab: Tab): Notice? = byTab[tab]

    /** Tells the user [notice] in [tab], in place of what it told before. */
    fun notify(tab: Tab, notice: Notice) {
        byTab[tab] = notice
    }

    /** Takes [tab]'s notice away. */
    fun dismiss(tab: Tab) {
        byTab -= tab
    }
}

/**
 * [tab]'s notice in [workspace], floating over the tab's content where it is put, so nothing moves as it comes and goes,
 * shown only while its tab is (owner report: notices and problems never shift the layout and belong to their tab). Red
 * marks a failure alone. It stays until its close button is pressed or a newer one takes its place.
 */
@Composable
fun NoticeBanner(workspace: Workspace, tab: Tab, modifier: Modifier = Modifier) {
    val notice = workspace.notices.of(tab) ?: return
    NoticeBar(
        notice.text,
        modifier.widthIn(max = NOTICE_WIDTH).testTag(NOTICE),
        if (notice.failed) Tone.Failed else Tone.Quiet,
        onClose = { workspace.notices.dismiss(tab) },
    )
}

/** Marks a tab's notice. */
const val NOTICE = "notice"

/** The widest a notice is: longer words go on in a second line. */
internal val NOTICE_WIDTH = 560.dp

/** How far under the title bar notices hang, in the middle of the window, and how far apart. */
internal val NOTICE_GAP = 8.dp
