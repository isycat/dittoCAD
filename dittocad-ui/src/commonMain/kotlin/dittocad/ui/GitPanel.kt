package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.AddLink
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Choice
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.LoadingMark
import com.isycat.compose.ditto.NoticeBar
import com.isycat.compose.ditto.SegmentedChoice
import com.isycat.compose.ditto.Tone
import dittocad.model.document.AssemblyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId

/** Test tags of the Git panel and its dialogs. */
const val GIT_PANEL_CONTENT = "git-panel-content"
const val GIT_TABS = "git-tabs"
const val GIT_UNSAVED_BANNER = "git-unsaved-banner"
const val GIT_CONFLICT_ROW = "git-conflict-row"
const val GIT_CHANGE_ROW = "git-change-row"
const val GIT_DIFF_BOX = "git-diff-box"
const val GIT_COMMIT_FIELD = "git-commit-field"
const val GIT_COMMIT_BUTTON = "git-commit-button"
const val GIT_BRANCH_LIST = "git-branch-list"
const val GIT_COMMIT_ROW = "git-commit-row"
const val GIT_COMMIT_DETAIL = "git-commit-detail"
const val GIT_LOAD_MORE = "git-load-more"
const val GIT_DIALOG = "git-dialog"

/** The Git panel, in its place over the view, while the open document is a project inside a Git repository. */
@Composable
@NonRestartableComposable
internal fun PanelStack.GitPanel(workspace: Workspace, session: Session) {
    val git = workspace.git
    val active = git.activeFor(session) ?: return
    // Both made once, as the Elements panel's are.
    val marks = remember<@Composable RowScope.() -> Unit>(git) {
        { if (git.busy) LoadingMark(size = 16.dp) }
    }
    val holds = remember<@Composable ColumnScope.() -> Unit>(workspace, session, active) { { GitPanelContent(workspace, session, active) } }
    add(
        Panel.GIT,
        Language.spoken.gitPanelTitle(),
        Icons.Outlined.AccountTree,
        actions = marks,
        scrolls = false,
        content = holds,
    )
}

/** What the Git panel holds. Reads neither the camera nor what is pointed at, so orbiting and hovering compose nothing. */
@Composable
internal fun ColumnScope.GitPanelContent(workspace: Workspace, session: Session, active: ActiveGitProject) {
    PanelWork.seen("GitPanelContent")
    val git = workspace.git
    val snapshot = git.snapshot
    Column(
        Modifier.weight(1f, fill = false).fillMaxWidth().testTag(GIT_PANEL_CONTENT)
            .padding(start = Ditto.sizes.padding, end = Ditto.sizes.padding, bottom = Ditto.sizes.padding),
        Arrangement.spacedBy(Ditto.sizes.gap),
    ) {
        if (snapshot == null) {
            Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { Caption(Language.spoken.gitLoading()) }
            return@Column
        }
        snapshot.onGitHub?.let { RepositoryLine(it) }
        BranchLine(git, snapshot)
        // Without git, a repository on GitHub is worked on in one branch.
        val tabs = if (snapshot.onGitHub == null) GitTab.entries else GitTab.entries - GitTab.BRANCHES
        val tab = git.selectedTab.takeIf { it in tabs } ?: GitTab.CHANGES
        SegmentedChoice(
            tabs.map { Choice(it, it.title()) },
            tab,
            { git.selectedTab = it },
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp).testTag(GIT_TABS),
            fill = true,
        )
        git.problem?.let { NoticeBar(it, tone = Tone.Failed, onClose = { git.problem = null }, inPanel = true) }
        when (tab) {
            GitTab.CHANGES -> GitChangesTab(workspace, session, active, snapshot)
            GitTab.BRANCHES -> GitBranchesTab(git, snapshot)
            GitTab.HISTORY -> GitHistoryTab(workspace, session, active, snapshot)
        }
    }
}

internal fun GitTab.title(): String = when (this) {
    GitTab.CHANGES -> Language.spoken.gitTabChanges()
    GitTab.BRANCHES -> Language.spoken.gitTabBranches()
    GitTab.HISTORY -> Language.spoken.gitTabHistory()
}

/** The branch the project is on, or where it is with none checked out. */
private fun GitRepoSnapshot.branchName(): String =
    branch ?: detachedHash?.let { Language.spoken.gitDetachedHead(it) } ?: Language.spoken.gitNoBranch()

/** The repository on GitHub the project is in, which one worked on with git on this computer has no line for. */
@Composable
private fun RepositoryLine(name: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
    Icon(Icons.Outlined.Cloud, null, size = Ditto.sizes.smallIcon, tint = Ditto.colors.onSurfaceVariant)
    Text(
        name,
        Modifier.weight(1f),
        style = Ditto.type.body,
        color = Ditto.colors.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The branch, and what goes between it and its remote. */
@Composable
private fun BranchLine(git: GitController, snapshot: GitRepoSnapshot) =
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Icon(Icons.Outlined.AccountTree, null, size = Ditto.sizes.smallIcon, tint = Ditto.colors.onSurfaceVariant)
        Text(
            snapshot.branchName(),
            Modifier.weight(1f),
            style = Ditto.type.body,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val (ahead, behind) = snapshot.ahead to snapshot.behind
        if (snapshot.remoteUrl != null) {
            LineButton(git, Icons.Outlined.Sync, Language.spoken.gitFetch()) { git.performOp(GitOp.Fetch) }
            LineButton(
                git,
                Icons.Outlined.ArrowDownward,
                if (behind > 0) Language.spoken.gitPullCount(behind) else Language.spoken.gitPull(),
            ) { git.performOp(GitOp.Pull, reloadAfter = true) }
            if (behind > 0) Count(Language.spoken.gitBehindOnly(behind))
            if (snapshot.onGitHub == null) {
                LineButton(
                    git,
                    Icons.Outlined.ArrowUpward,
                    if (ahead > 0) Language.spoken.gitPushCount(ahead) else Language.spoken.gitPush(),
                ) { git.performOp(GitOp.Push) }
            }
            if (ahead > 0) Count(Language.spoken.gitAheadOnly(ahead))
        }
        LineButton(git, Icons.Outlined.Refresh, Language.spoken.gitRefresh(), git::requestRefresh)
        if (snapshot.remoteUrl == null) {
            LineButton(git, Icons.Outlined.AddLink, Language.spoken.gitAddRemote()) { git.pendingDialog = GitDialogState.AddRemote(null) }
        }
    }

@Composable
private fun LineButton(git: GitController, icon: ImageVector, name: String, onClick: () -> Unit) =
    IconButton(icon, name, onClick, enabled = !git.busy)

@Composable
private fun Count(text: String) = Text(text, style = Ditto.type.caption, color = Ditto.colors.onSurfaceVariant, maxLines = 1)

/** The name of a list in the panel, and the one thing done with all of it. */
@Composable
internal fun GitHeading(text: String, action: String = "", enabled: Boolean = true, onAction: () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().heightIn(min = Ditto.sizes.control), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = Ditto.type.label, color = Ditto.colors.primary, fontWeight = FontWeight.SemiBold)
        if (action.isNotEmpty()) Button(action, onAction, kind = ButtonKind.Text, enabled = enabled)
    }

internal fun discardOp(change: GitChange): GitOp.Discard = if (change.kind == ChangeKind.UNTRACKED) {
    GitOp.Discard(paths = emptyList(), untracked = listOf(change.path))
} else {
    GitOp.Discard(paths = listOf(change.path), untracked = emptyList())
}

internal fun selectCadItemInViewport(session: Session, item: CadGitItem): Boolean = when {
    item.assemblyId != null -> selectAssembly(session, item.assemblyId)
    item.elementId != null && item.partId != null -> selectElement(session, item.partId, item.elementId)
    item.featureId != null && item.partId != null -> selectFeature(session, item.partId, item.featureId)
    item.partId != null -> selectPart(session, item.partId)
    else -> false
}

private fun selectAssembly(session: Session, id: AssemblyId): Boolean {
    if (id !in session.document.assembliesById) return false
    if (session.view.inPart) session.view.enterPart(null)
    session.view.select(Selection.Assembly(id))
    return true
}

private fun selectElement(session: Session, partId: PartId, elementId: ElementId): Boolean {
    val part = session.document.partsById[partId] ?: return false
    if (elementId !in part.elementsById) return false
    if (!session.view.inPart || session.active != partId) session.view.enterPart(partId)
    session.view.select(Selection.Element(elementId))
    return true
}

private fun selectFeature(session: Session, partId: PartId, featureId: FeatureId): Boolean {
    val part = session.document.partsById[partId] ?: return false
    if (part.featureOrNull(featureId) == null) return false
    if (!session.view.inPart || session.active != partId) session.view.enterPart(partId)
    session.view.select(Selection.Feature(featureId))
    return true
}

private fun selectPart(session: Session, partId: PartId): Boolean {
    if (partId !in session.document.partsById) return false
    session.view.select(Selection.Part(partId))
    return true
}
