package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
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
 * Its line is a [NoticeLine], as a [NoticeBar]'s is.
 */
@Composable
fun NoticeBanner(workspace: Workspace, tab: Tab, modifier: Modifier = Modifier) {
    val notice = workspace.notices.of(tab) ?: return
    // It only tells: a press or drag on it, but for its close button, is the model's under it.
    SeeThroughSurface(modifier.widthIn(max = NOTICE_WIDTH).testTag(NOTICE)) {
        NoticeLine(notice.text, notice.failed, emptyList(), Modifier.padding(start = 12.dp, end = 4.dp)) { workspace.notices.dismiss(tab) }
    }
}

/** One of a notice's inline actions: its [name], said as a link, and what it does. */
class NoticeAction(val name: String, val enabled: Boolean = true, val act: () -> Unit)

/**
 * A notice across the whole window under its title bar, as IDEs make offers that wait for an answer (owner report: the
 * file types offer's buttons were far too big for such a bar): one compact line, its height only while it stands, a
 * [NoticeLine] on the window's chrome with a hairline under it, put away by its own actions. Every bar of this kind is one of these
 * (docs/ux-standards.md, Notices and notice bars).
 */
@Composable
fun NoticeBar(text: String, failed: Boolean, actions: List<NoticeAction>, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        NoticeLine(
            text,
            failed,
            actions,
            Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(horizontal = 12.dp),
            icon,
        )
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant))
    }
}

/**
 * What every notice says, on one line: its icon, its words (in the error colour for a failure), its actions as small
 * links right after them, and a close button. Shared by the floating notice and the notice bar, so they read alike.
 */
@Composable
fun NoticeLine(
    text: String,
    failed: Boolean,
    actions: List<NoticeAction>,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    dismiss: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val tint = if (failed) colors.error else colors.onSurfaceVariant
    Row(modifier.heightIn(min = NOTICE_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon ?: if (failed) Icons.Outlined.ErrorOutline else Icons.Outlined.Info, null, Modifier.size(NOTICE_ICON), tint = tint)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (failed) colors.error else colors.onSurface,
            // Compact whatever it says: a notice of a file's every blend once stood 1100 pixels tall over the model.
            maxLines = NOTICE_LINES,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false).padding(horizontal = 8.dp, vertical = 6.dp),
        )
        actions.forEach { action -> NoticeLink(action) }
        if (dismiss != null) PanelButton(Icons.Outlined.Close, Language.spoken.dismiss(), onClick = dismiss)
    }
}

/** A notice's action: its name in the accent colour, small, clicked as a link. */
@Composable
private fun NoticeLink(action: NoticeAction) {
    val colors = MaterialTheme.colorScheme
    Text(
        action.name,
        style = MaterialTheme.typography.bodyMedium,
        color = if (action.enabled) colors.primary else colors.onSurfaceVariant.copy(alpha = DISABLED_ALPHA),
        maxLines = 1,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .pointerTarget()
            .clickable(enabled = action.enabled, role = Role.Button, onClick = action.act)
            .padding(horizontal = 6.dp, vertical = 4.dp),
    )
}

/** Marks a tab's notice. */
const val NOTICE = "notice"

private val NOTICE_WIDTH = 560.dp

/** The most lines a notice's words take: what is longer ends in an ellipsis, so a notice stays compact. */
internal const val NOTICE_LINES = 2
private val NOTICE_HEIGHT = 36.dp
private val NOTICE_ICON = 18.dp
private const val DISABLED_ALPHA = 0.5f
