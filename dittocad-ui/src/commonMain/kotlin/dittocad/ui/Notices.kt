package dittocad.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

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
 * shown only while its tab is (owner report: notices and problems never shift the layout and belong to their tab). A
 * failure says so in the error colour; any other notice is drawn as everything else is. Dismissed by its close button.
 */
@Composable
fun NoticeBanner(workspace: Workspace, tab: Tab, modifier: Modifier = Modifier) {
    val notice = workspace.notices.of(tab) ?: return
    val colors = MaterialTheme.colorScheme
    val tint = if (notice.failed) colors.error else colors.onSurfaceVariant
    FloatingSurface(modifier.widthIn(max = NOTICE_WIDTH).testTag(NOTICE)) {
        Row(Modifier.heightIn(min = NOTICE_HEIGHT).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (notice.failed) Icons.Outlined.ErrorOutline else Icons.Outlined.Info, null, Modifier.size(NOTICE_ICON), tint = tint)
            Text(
                notice.text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (notice.failed) colors.error else colors.onSurface,
                modifier = Modifier.weight(1f, fill = false).padding(horizontal = 8.dp, vertical = 8.dp),
            )
            PanelButton(Icons.Outlined.Close, "Dismiss") { workspace.notices.dismiss(tab) }
        }
    }
}

/** Marks a tab's notice. */
const val NOTICE = "notice"

private val NOTICE_WIDTH = 560.dp
private val NOTICE_HEIGHT = 36.dp
private val NOTICE_ICON = 18.dp
