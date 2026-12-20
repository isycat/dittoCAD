package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallMerge
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddLink
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.isycat.compose.components.HoverTooltip
import com.isycat.compose.components.outerShadow
import dittocad.model.document.AssemblyId
import dittocad.model.document.Document
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId
import kotlinx.coroutines.launch

/** Test tags exposed by the CAD Git panel and its dialogs. */
const val GIT_PANEL_CONTENT = "git-panel-content"
const val GIT_BRANCH_PILL = "git-branch-pill"
const val GIT_TAB_PREFIX = "git-tab"
const val GIT_UNSAVED_BANNER = "git-unsaved-banner"
const val GIT_CONFLICT_BANNER = "git-conflict-banner"
const val GIT_CHANGE_ROW = "git-change-row"
const val GIT_DIFF_TOGGLE = "git-diff-toggle"
const val GIT_DIFF_BOX = "git-diff-box"
const val GIT_COMMIT_FIELD = "git-commit-field"
const val GIT_COMMIT_BUTTON = "git-commit-button"
const val GIT_BRANCH_FILTER = "git-branch-filter"
const val GIT_BRANCH_ROW = "git-branch-row"
const val GIT_COMMIT_ROW = "git-commit-row"
const val GIT_LOAD_MORE = "git-load-more"
const val GIT_DIALOG = "git-dialog"

/**
 * Bottom-left docked tabbed CAD Git panel wrapped in [FloatingPanel]. Visible only when [workspace.git.activeFor]
 * confirms the open session belongs to a dittoCAD project directory inside a Git repository (Decision 16).
 */
@Composable
fun ColumnScope.GitPanel(workspace: Workspace, session: Session, modifier: Modifier = Modifier) {
    val git = workspace.git
    val active = git.activeFor(session) ?: return
    val snapshot = git.snapshot
    val dirty = session.dirty || snapshot?.changes.orEmpty().isNotEmpty()
    FloatingPanel(
        panel = Panel.GIT,
        places = workspace.panels,
        modifier = modifier,
        heading = { GitBranchHeading(snapshot, dirty, git.busy) },
        actions = { GitHeaderActions(git, snapshot) },
    ) {
        GitPanelContent(workspace, session, active)
    }
}

@Composable
private fun GitBranchHeading(snapshot: GitRepoSnapshot?, dirty: Boolean, busy: Boolean) {
    val colors = MaterialTheme.colorScheme
    val label = when {
        snapshot == null -> Language.spoken.gitPanelTitle()
        snapshot.branch != null -> snapshot.branch
        snapshot.detachedHash != null -> Language.spoken.gitDetachedHead(snapshot.detachedHash)
        else -> Language.spoken.gitNoBranch()
    }
    Row(
        Modifier.testTag(GIT_BRANCH_PILL),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(Icons.Outlined.AccountTree, null, Modifier.size(15.dp), tint = colors.primary)
        Text(
            label,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = colors.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (dirty) {
            Box(Modifier.size(6.dp).background(WarningColour, CircleShape))
        }
        if (busy) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = colors.primary)
        }
    }
}

@Composable
private fun GitHeaderActions(git: GitController, snapshot: GitRepoSnapshot?) {
    val hasRemote = snapshot?.remoteUrl != null
    val behind = snapshot?.behind ?: 0
    val ahead = snapshot?.ahead ?: 0
    if (hasRemote) {
        PanelButton(
            Icons.Outlined.Sync,
            Language.spoken.gitFetch(),
            enabled = !git.busy,
            size = HEADER_BTN,
            iconSize = HEADER_ICON,
        ) { git.performOp(GitOp.Fetch) }
        CountedHeaderButton(
            icon = Icons.Outlined.ArrowDownward,
            description = if (behind > 0) Language.spoken.gitPullCount(behind) else Language.spoken.gitPull(),
            badge = behind.takeIf { it > 0 }?.let { "↓$it" },
            enabled = !git.busy,
        ) { git.performOp(GitOp.Pull, reloadAfter = true) }
        CountedHeaderButton(
            icon = Icons.Outlined.ArrowUpward,
            description = if (ahead > 0) Language.spoken.gitPushCount(ahead) else Language.spoken.gitPush(),
            badge = ahead.takeIf { it > 0 }?.let { "↑$it" },
            enabled = !git.busy,
        ) { git.performOp(GitOp.Push) }
    } else {
        PanelButton(
            Icons.Outlined.Refresh,
            Language.spoken.gitRefresh(),
            enabled = !git.busy,
            size = HEADER_BTN,
            iconSize = HEADER_ICON,
        ) { git.requestRefresh() }
        PanelButton(
            Icons.Outlined.AddLink,
            Language.spoken.gitAddRemote(),
            enabled = !git.busy,
            size = HEADER_BTN,
            iconSize = HEADER_ICON,
        ) { git.pendingDialog = GitDialogState.AddRemote(snapshot?.remoteUrl) }
    }
}

@Composable
private fun CountedHeaderButton(icon: ImageVector, description: String, badge: String?, enabled: Boolean, onClick: () -> Unit) {
    if (badge == null) {
        PanelButton(icon, description, enabled = enabled, size = HEADER_BTN, iconSize = HEADER_ICON, onClick = onClick)
    } else {
        val colors = MaterialTheme.colorScheme
        HoverTooltip(tooltip = { Tip(description) }) {
            Row(
                Modifier.height(HEADER_BTN).clip(MaterialTheme.shapes.small)
                    .background(colors.primaryContainer.copy(alpha = 0.65f))
                    .pointerTarget()
                    .clickable(enabled = enabled, onClick = onClick)
                    .padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(badge, style = MaterialTheme.typography.labelSmall, color = colors.onPrimaryContainer, maxLines = 1)
            }
        }
    }
}

/**
 * Body of the Git panel: segmented tabs (Changes, Branches, History) and the selected tab's content.
 * Deliberately reads neither `session.view.camera` nor `session.view.pointing` so orbiting and hovering cause zero
 * recompositions ([PanelWorkTest]).
 */
@Composable
internal fun ColumnScope.GitPanelContent(workspace: Workspace, session: Session, active: ActiveGitProject) {
    PanelWork.seen("GitPanelContent")
    val git = workspace.git
    val snapshot = git.snapshot
    val changeCount = snapshot?.changes?.map { it.path }?.distinct()?.size ?: 0
    Column(Modifier.weight(1f, fill = false).fillMaxWidth().testTag(GIT_PANEL_CONTENT)) {
        GitTabBar(git.selectedTab, changeCount) { git.selectedTab = it }
        git.problem?.let { message ->
            GitProblemBanner(message) { git.problem = null }
        }
        if (snapshot == null) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                Caption(Language.spoken.gitLoading())
            }
        } else {
            when (git.selectedTab) {
                GitTab.CHANGES -> GitChangesTab(workspace, session, active, snapshot)
                GitTab.BRANCHES -> GitBranchesTab(git, snapshot)
                GitTab.HISTORY -> GitHistoryTab(workspace, session, active, snapshot)
            }
        }
    }
}

@Composable
private fun GitTabBar(selected: GitTab, changeCount: Int, onSelect: (GitTab) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            .background(FieldFill, MaterialTheme.shapes.small)
            .border(1.dp, colors.outlineVariant, MaterialTheme.shapes.small)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        GitTab.entries.forEach { tab ->
            val active = tab == selected
            val title = when (tab) {
                GitTab.CHANGES -> if (changeCount >
                    0
                ) {
                    "${Language.spoken.gitTabChanges()} ($changeCount)"
                } else {
                    Language.spoken.gitTabChanges()
                }
                GitTab.BRANCHES -> Language.spoken.gitTabBranches()
                GitTab.HISTORY -> Language.spoken.gitTabHistory()
            }
            Surface(
                onClick = { onSelect(tab) },
                color = if (active) colors.secondaryContainer else Color.Transparent,
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier.weight(1f).height(26.dp).pointerTarget().testTag("$GIT_TAB_PREFIX:${tab.name}"),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 4.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun GitProblemBanner(message: String, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            .background(colors.error.copy(alpha = 0.14f), MaterialTheme.shapes.small)
            .border(1.dp, colors.error.copy(alpha = 0.45f), MaterialTheme.shapes.small)
            .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = colors.error,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        PanelButton(Icons.Outlined.Close, Language.spoken.close(), size = TINY_BTN, iconSize = TINY_ICON, onClick = onDismiss)
    }
}

@Composable
private fun ColumnScope.GitChangesTab(workspace: Workspace, session: Session, active: ActiveGitProject, snapshot: GitRepoSnapshot) {
    val git = workspace.git
    val document = session.document
    val conflicts = snapshot.changes.filter { it.kind == ChangeKind.CONFLICTED }
    val staged = snapshot.changes.filter { it.staged && it.kind != ChangeKind.CONFLICTED }
    val unstaged = snapshot.changes.filter { !it.staged && it.kind != ChangeKind.CONFLICTED }

    if (session.dirty) {
        UnsavedEditsBanner(
            busy = git.busy,
            onSave = { workspace.files?.request(FileRequest.Save(session, ask = false)) },
            onSaveAndCommit = { git.saveAndCommit(session) },
        )
    }
    if (snapshot.merging || conflicts.isNotEmpty()) {
        ConflictBanner(
            conflicts = conflicts,
            active = active,
            snapshot = snapshot,
            document = document,
            busy = git.busy,
            onResolve = { path, res -> git.performOp(GitOp.ResolveConflict(path, res), reloadAfter = true) },
            onAbort = { git.performOp(GitOp.AbortMerge, reloadAfter = true) },
        )
    }

    HintedColumn(Modifier.weight(1f, fill = false).fillMaxWidth().padding(horizontal = 8.dp), after = PANEL_FOOT) {
        if (staged.isEmpty() && unstaged.isEmpty() && conflicts.isEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.CheckCircle, null, Modifier.size(16.dp), tint = Included)
                Caption(Language.spoken.gitCleanWorkingTree())
            }
        }
        if (staged.isNotEmpty()) {
            ChangeSectionHeader(
                title = Language.spoken.gitStagedHeading(staged.size),
                actionIcon = Icons.Outlined.Remove,
                actionLabel = Language.spoken.gitUnstageAll(),
                enabled = !git.busy,
                onAction = { git.stageAllChanges(stage = false) },
            )
            staged.forEach { change ->
                val item = CadGitMapper.mapPath(change.path, snapshot.projectSubdir, active.rootFileName, document)
                CadChangeRow(git, session, change, item)
            }
        }
        if (unstaged.isNotEmpty()) {
            ChangeSectionHeader(
                title = Language.spoken.gitUnstagedHeading(unstaged.size),
                actionIcon = Icons.Outlined.Add,
                actionLabel = Language.spoken.gitStageAll(),
                enabled = !git.busy,
                onAction = { git.stageAllChanges(stage = true) },
            )
            unstaged.forEach { change ->
                val item = CadGitMapper.mapPath(change.path, snapshot.projectSubdir, active.rootFileName, document)
                CadChangeRow(git, session, change, item)
            }
        }
    }

    Rule(Modifier.padding(horizontal = 8.dp))
    CommitBox(git, staged.size)
}

@Composable
private fun UnsavedEditsBanner(busy: Boolean, onSave: () -> Unit, onSaveAndCommit: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            .background(WarningContainer.copy(alpha = 0.7f), MaterialTheme.shapes.small)
            .border(1.dp, WarningColour.copy(alpha = 0.55f), MaterialTheme.shapes.small)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag(GIT_UNSAVED_BANNER),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(Icons.Outlined.WarningAmber, null, Modifier.size(14.dp), tint = WarningColour)
            Text(
                Language.spoken.gitUnsavedEdits(),
                style = MaterialTheme.typography.labelSmall,
                color = WarningColour,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactChipButton(Language.spoken.gitSaveNow(), Icons.Outlined.Save, enabled = !busy, onClick = onSave)
            CompactChipButton(Language.spoken.gitSaveAndCommit(), null, enabled = !busy, primary = true, onClick = onSaveAndCommit)
        }
    }
}

@Composable
private fun ConflictBanner(
    conflicts: List<GitChange>,
    active: ActiveGitProject,
    snapshot: GitRepoSnapshot,
    document: Document,
    busy: Boolean,
    onResolve: (String, ConflictResolution) -> Unit,
    onAbort: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
            .background(colors.error.copy(alpha = 0.14f), MaterialTheme.shapes.small)
            .border(1.dp, colors.error.copy(alpha = 0.5f), MaterialTheme.shapes.small)
            .padding(8.dp)
            .testTag(GIT_CONFLICT_BANNER),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                Language.spoken.gitConflictsHeading(conflicts.size),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = colors.error,
                modifier = Modifier.weight(1f),
            )
            CompactChipButton(Language.spoken.gitAbortMerge(), null, enabled = !busy, onClick = onAbort)
        }
        conflicts.forEach { conflict ->
            val item = CadGitMapper.mapPath(conflict.path, snapshot.projectSubdir, active.rootFileName, document)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    item.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                CompactChipButton(Language.spoken.gitKeepOurs(), null, enabled = !busy) {
                    onResolve(conflict.path, ConflictResolution.OURS)
                }
                CompactChipButton(Language.spoken.gitKeepTheirs(), null, enabled = !busy) {
                    onResolve(conflict.path, ConflictResolution.THEIRS)
                }
            }
        }
    }
}

@Composable
private fun ChangeSectionHeader(title: String, actionIcon: ImageVector, actionLabel: String, enabled: Boolean, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        PanelButton(actionIcon, actionLabel, enabled = enabled, size = TINY_BTN, iconSize = TINY_ICON, onClick = onAction)
    }
}

@Composable
private fun CadChangeRow(git: GitController, session: Session, change: GitChange, item: CadGitItem) {
    val colors = MaterialTheme.colorScheme
    val expanded = git.expandedDiffPath == change.path
    val diffKey = GitController.worktreeDiffKey(change.path)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .pointerTarget()
                .clickable {
                    if (!selectCadItemInViewport(session, item)) git.toggleChangeDiff(change)
                }
                .padding(horizontal = 4.dp, vertical = 3.dp)
                .testTag("$GIT_CHANGE_ROW:${change.path}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PanelButton(
                if (expanded) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                Language.spoken.gitDiffToggle(),
                size = CHEVRON_BTN,
                iconSize = TINY_ICON,
                modifier = Modifier.testTag("$GIT_DIFF_TOGGLE:${change.path}"),
            ) { git.toggleChangeDiff(change) }
            StatusBadge(change.kind)
            Icon(iconForItem(item.kind), null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(
                    item.displayName,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                item.parentPath?.let { parent ->
                    Text(
                        parent,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (change.staged) {
                PanelButton(
                    Icons.Outlined.Remove,
                    Language.spoken.gitUnstage(),
                    enabled = !git.busy,
                    size = TINY_BTN,
                    iconSize = TINY_ICON,
                ) {
                    git.performOp(GitOp.Unstage(listOf(change.path)))
                }
            } else {
                PanelButton(Icons.Outlined.Add, Language.spoken.gitStage(), enabled = !git.busy, size = TINY_BTN, iconSize = TINY_ICON) {
                    git.performOp(GitOp.Stage(listOf(change.path)))
                }
                PanelButton(Icons.Outlined.Undo, Language.spoken.gitDiscard(), enabled = !git.busy, size = TINY_BTN, iconSize = TINY_ICON) {
                    git.pendingDialog = GitDialogState.DiscardConfirm(item, change)
                }
            }
        }
        if (expanded) {
            CadDiffBox(git.diffsByKey[diffKey], loading = git.loadingKeys[diffKey] == true)
        }
    }
}

@Composable
private fun CadDiffBox(changes: List<CadPropertyChange>?, loading: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, bottom = 4.dp)
            .background(FieldFill, MaterialTheme.shapes.small)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.6f), MaterialTheme.shapes.small)
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .testTag(GIT_DIFF_BOX),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        when {
            loading || changes == null -> Caption(Language.spoken.gitDiffLoading())
            changes.isEmpty() -> Caption(Language.spoken.gitDiffNone())
            else -> changes.forEach { prop ->
                val line = when (prop.kind) {
                    PropertyChangeKind.ADDED -> "+ ${prop.key}: ${prop.after.orEmpty()}"
                    PropertyChangeKind.REMOVED -> "- ${prop.key}: ${prop.before.orEmpty()}"
                    PropertyChangeKind.MODIFIED -> "${prop.key}: ${prop.before.orEmpty()} → ${prop.after.orEmpty()}"
                }
                val tint = when (prop.kind) {
                    PropertyChangeKind.ADDED -> Included
                    PropertyChangeKind.REMOVED -> CutRed
                    PropertyChangeKind.MODIFIED -> colors.primary
                }
                Text(
                    line,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = tint,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun CommitBox(git: GitController, stagedCount: Int) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Field(
            value = git.commitDraft,
            onValueChange = { git.commitDraft = it },
            singleLine = false,
            placeholder = Language.spoken.gitCommitPlaceholder(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 34.dp, max = 68.dp).testTag(GIT_COMMIT_FIELD),
        )
        val canCommit = !git.busy && git.commitDraft.isNotBlank() && stagedCount > 0
        Button(
            onClick = { git.commitStaged() },
            enabled = canCommit,
            shape = MaterialTheme.shapes.small,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            modifier = Modifier.fillMaxWidth().height(30.dp).pointerTarget().testTag(GIT_COMMIT_BUTTON),
        ) {
            Text(
                if (stagedCount > 0) Language.spoken.gitCommitStagedButton(stagedCount) else Language.spoken.gitCommitButton(),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
private fun ColumnScope.GitBranchesTab(git: GitController, snapshot: GitRepoSnapshot) {
    val colors = MaterialTheme.colorScheme
    var filter by remember { mutableStateOf("") }
    var remotesOpen by remember { mutableStateOf(false) }
    var tagsOpen by remember { mutableStateOf(false) }

    val localBranches = snapshot.branches.filter { !it.isRemote }
    val remoteBranches = snapshot.branches.filter { it.isRemote }
    val showFilter = localBranches.size + remoteBranches.size > BRANCH_FILTER_THRESHOLD
    val query = filter.trim().lowercase()
    val filteredLocal = if (query.isEmpty()) localBranches else localBranches.filter { query in it.name.lowercase() }
    val filteredRemote = if (query.isEmpty()) remoteBranches else remoteBranches.filter { query in it.name.lowercase() }

    HintedColumn(Modifier.weight(1f, fill = false).fillMaxWidth().padding(horizontal = 8.dp), after = PANEL_FOOT) {
        // Current branch card
        Column(
            Modifier.fillMaxWidth().padding(vertical = 4.dp)
                .background(colors.primaryContainer.copy(alpha = 0.55f), MaterialTheme.shapes.small)
                .border(1.dp, colors.primary.copy(alpha = 0.4f), MaterialTheme.shapes.small)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Caption(Language.spoken.gitCurrentBranch())
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    snapshot.branch ?: snapshot.detachedHash?.let { Language.spoken.gitDetachedHead(it) } ?: Language.spoken.gitNoBranch(),
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                CompactChipButton(
                    Language.spoken.gitNewBranch(),
                    Icons.Outlined.Add,
                    enabled = !git.busy,
                    primary = true,
                ) { git.pendingDialog = GitDialogState.NewBranch(startPoint = null) }
            }
            snapshot.upstream?.let { up ->
                val sync = aheadBehindText(snapshot.ahead, snapshot.behind)
                Caption(if (sync != null) "$up · $sync" else up)
            }
        }

        if (showFilter) {
            Field(
                value = filter,
                onValueChange = { filter = it },
                placeholder = Language.spoken.gitFilterBranches(),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag(GIT_BRANCH_FILTER),
            )
        }

        SectionLabel(Language.spoken.gitLocalBranches(filteredLocal.size))
        filteredLocal.forEach { branch ->
            LocalBranchRow(git, branch, currentBranch = snapshot.branch)
        }

        if (remoteBranches.isNotEmpty()) {
            CollapsibleHeader(Language.spoken.gitRemoteBranches(filteredRemote.size), remotesOpen) {
                remotesOpen = !remotesOpen
            }
            if (remotesOpen) {
                filteredRemote.forEach { branch ->
                    RemoteBranchRow(git, branch)
                }
            }
        }

        CollapsibleHeader(
            title = Language.spoken.gitTagsHeading(snapshot.tags.size),
            open = tagsOpen,
            trailing = {
                PanelButton(Icons.Outlined.Add, Language.spoken.gitNewTag(), enabled = !git.busy, size = TINY_BTN, iconSize = TINY_ICON) {
                    git.pendingDialog = GitDialogState.NewTag(target = null)
                }
            },
        ) { tagsOpen = !tagsOpen }
        if (tagsOpen) {
            if (snapshot.tags.isEmpty()) {
                Caption(Language.spoken.gitNoTags(), Modifier.padding(start = 18.dp, bottom = 4.dp))
            } else {
                snapshot.tags.forEach { tag -> TagRow(git, tag) }
            }
        }
    }
}

@Composable
private fun LocalBranchRow(git: GitController, branch: GitBranch, currentBranch: String?) {
    val colors = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(if (branch.isCurrent) colors.secondaryContainer.copy(alpha = 0.5f) else Color.Transparent)
            .pointerTarget()
            .clickable(enabled = !branch.isCurrent && !git.busy) {
                git.requestSwitchBranch(branch.name, isRemote = false)
            }
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .testTag("$GIT_BRANCH_ROW:${branch.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            Icons.AutoMirrored.Outlined.CallSplit,
            null,
            Modifier.size(14.dp),
            tint = if (branch.isCurrent) colors.primary else colors.onSurfaceVariant,
        )
        Text(
            branch.name,
            style = MaterialTheme.typography.bodySmall.copy(
                fontWeight = if (branch.isCurrent) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (branch.isCurrent) colors.primary else colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        aheadBehindText(branch.ahead, branch.behind)?.let { badge ->
            Text(badge, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        Box {
            PanelButton(
                Icons.Outlined.MoreVert,
                Language.spoken.gitMoreActions(),
                enabled = !git.busy,
                size = TINY_BTN,
                iconSize = TINY_ICON,
            ) {
                menuOpen = true
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                ClosesOnEscape { menuOpen = false }
                if (!branch.isCurrent) {
                    MenuRow(Language.spoken.gitSwitch(), onClick = {
                        menuOpen = false
                        git.requestSwitchBranch(branch.name, isRemote = false)
                    })
                    if (currentBranch != null) {
                        MenuRow(
                            Language.spoken.gitMergeInto(currentBranch),
                            leading = { Icon(Icons.AutoMirrored.Outlined.CallMerge, null, Modifier.size(MENU_ICON)) },
                            onClick = {
                                menuOpen = false
                                git.performOp(GitOp.MergeBranch(branch.name), reloadAfter = true)
                            },
                        )
                    }
                }
                MenuRow(
                    Language.spoken.gitNewBranchHere(),
                    leading = { Icon(Icons.Outlined.Add, null, Modifier.size(MENU_ICON)) },
                    onClick = {
                        menuOpen = false
                        git.pendingDialog = GitDialogState.NewBranch(startPoint = branch.name)
                    },
                )
                MenuRow(
                    Language.spoken.gitRename(),
                    leading = { Icon(Icons.Outlined.DriveFileRenameOutline, null, Modifier.size(MENU_ICON)) },
                    onClick = {
                        menuOpen = false
                        git.pendingDialog = GitDialogState.RenameBranch(branch.name)
                    },
                )
                if (!branch.isCurrent) {
                    MenuRow(
                        Language.spoken.gitDelete(),
                        leading = { Icon(Icons.Outlined.Delete, null, Modifier.size(MENU_ICON)) },
                        onClick = {
                            menuOpen = false
                            git.pendingDialog = GitDialogState.DeleteBranch(branch.name)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun RemoteBranchRow(git: GitController, branch: GitBranch) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .pointerTarget()
            .clickable(enabled = !git.busy) { git.requestSwitchBranch(branch.name, isRemote = true) }
            .padding(start = 14.dp, end = 4.dp, top = 3.dp, bottom = 3.dp)
            .testTag("$GIT_BRANCH_ROW:${branch.name}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            branch.name,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        CompactChipButton(Language.spoken.gitCheckoutLocally(), null, enabled = !git.busy) {
            git.requestSwitchBranch(branch.name, isRemote = true)
        }
    }
}

@Composable
private fun TagRow(git: GitController, tag: GitTag) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(Icons.Outlined.LocalOffer, null, Modifier.size(13.dp), tint = WarningColour)
        Text(
            tag.name,
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(tag.hash, style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace), color = colors.onSurfaceVariant)
        PanelButton(
            Icons.AutoMirrored.Outlined.CallSplit,
            Language.spoken.gitBranchFromTag(),
            enabled = !git.busy,
            size = TINY_BTN,
            iconSize = TINY_ICON,
        ) {
            git.pendingDialog = GitDialogState.NewBranch(startPoint = tag.name)
        }
    }
}

@Composable
private fun ColumnScope.GitHistoryTab(workspace: Workspace, session: Session, active: ActiveGitProject, snapshot: GitRepoSnapshot) {
    val git = workspace.git
    val rows = remember(snapshot.commits) { CadGitMapper.computeGraphLanes(snapshot.commits) }
    if (rows.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(18.dp), contentAlignment = Alignment.Center) {
            Caption(Language.spoken.gitNoCommits())
        }
        return
    }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    HintedLazyColumn(
        Modifier.weight(1f, fill = false).fillMaxWidth().padding(horizontal = 6.dp),
        after = PANEL_FOOT,
    ) {
        items(rows, key = { it.commit.hash }) { row ->
            val selected = git.selectedCommitHash == row.commit.hash
            CommitGraphItem(
                row = row,
                selected = selected,
                onClick = { git.toggleCommit(row.commit.hash) },
            )
            if (selected) {
                CommitInspector(
                    git = git,
                    session = session,
                    active = active,
                    snapshot = snapshot,
                    commit = row.commit,
                    onCopyHash = {
                        scope.launch {
                            clipboard.putPlainText(row.commit.hash)
                            workspace.notices.notify(
                                workspace.shown,
                                Notice(Language.spoken.gitHashCopied(row.commit.shortHash), failed = false),
                            )
                        }
                    },
                )
            }
        }
        if (snapshot.hasMoreCommits) {
            item(key = "load-more") {
                Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
                    OutlinedButton(
                        onClick = {
                            git.commitPage += GitController.COMMIT_PAGE
                            git.requestRefresh()
                        },
                        enabled = !git.busy,
                        shape = MaterialTheme.shapes.small,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                        modifier = Modifier.height(28.dp).pointerTarget().testTag(GIT_LOAD_MORE),
                    ) {
                        Text(Language.spoken.gitLoadMore(), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun CommitGraphItem(row: GraphRow, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val graphWidth = (row.laneCount.coerceAtMost(GRAPH_LANES_SHOWN) * LANE_STEP_DP + GRAPH_PAD_DP).dp
    Row(
        Modifier.fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clip(MaterialTheme.shapes.small)
            .background(if (selected) colors.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent)
            .pointerTarget()
            .clickable(onClick = onClick)
            .padding(end = 6.dp)
            .testTag("$GIT_COMMIT_ROW:${row.commit.shortHash}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CommitLaneCanvas(row, Modifier.width(graphWidth).fillMaxHeight().heightIn(min = 38.dp))
        Column(Modifier.weight(1f).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    row.commit.subject,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    ),
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (row.commit.refs.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    row.commit.refs.take(REF_PILLS_SHOWN).forEach { RefBadge(it) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.commit.shortHash,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp),
                    color = colors.primary,
                )
                Text(
                    row.commit.author,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    compactDate(row.commit.dateIso),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CommitLaneCanvas(row: GraphRow, modifier: Modifier) {
    val palette = GRAPH_PALETTE
    val outline = MaterialTheme.colorScheme.surfaceContainer
    Canvas(modifier) {
        val stepPx = LANE_STEP_DP.dp.toPx()
        val startX = GRAPH_OFFSET_DP.dp.toPx()
        val midY = size.height / 2f
        val stroke = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
        fun laneX(lane: Int): Float = startX + lane.coerceAtMost(GRAPH_LANES_SHOWN - 1) * stepPx

        row.incomingEdges.forEach { edge ->
            val fromX = laneX(edge.fromLane)
            val toX = laneX(edge.toLane)
            val color = palette[edge.colorIndex % palette.size]
            if (edge.fromLane == edge.toLane) {
                drawLine(color, Offset(fromX, 0f), Offset(toX, midY), strokeWidth = stroke.width, cap = StrokeCap.Round)
            } else {
                val curve = Path().apply {
                    moveTo(fromX, 0f)
                    cubicTo(fromX, midY * 0.6f, toX, midY * 0.4f, toX, midY)
                }
                drawPath(curve, color, style = stroke)
            }
        }
        row.outgoingEdges.forEach { edge ->
            val fromX = laneX(edge.fromLane)
            val toX = laneX(edge.toLane)
            val color = palette[edge.colorIndex % palette.size]
            if (edge.fromLane == edge.toLane) {
                drawLine(color, Offset(fromX, midY), Offset(toX, size.height), strokeWidth = stroke.width, cap = StrokeCap.Round)
            } else {
                val curve = Path().apply {
                    moveTo(fromX, midY)
                    cubicTo(fromX, midY + (size.height - midY) * 0.55f, toX, midY + (size.height - midY) * 0.45f, toX, size.height)
                }
                drawPath(curve, color, style = stroke)
            }
        }
        val cx = laneX(row.lane)
        val nodeColor = palette[row.colorIndex % palette.size]
        drawCircle(outline, radius = 4.6.dp.toPx(), center = Offset(cx, midY))
        drawCircle(nodeColor, radius = 3.2.dp.toPx(), center = Offset(cx, midY))
    }
}

@Composable
private fun RefBadge(ref: GitRef) {
    val colors = MaterialTheme.colorScheme
    val (bg, fg) = when (ref.kind) {
        GitRefKind.HEAD -> colors.primary to colors.onPrimary
        GitRefKind.LOCAL_BRANCH -> colors.primaryContainer to colors.onPrimaryContainer
        GitRefKind.REMOTE_BRANCH -> colors.secondaryContainer to colors.onSecondaryContainer
        GitRefKind.TAG -> WarningContainer to WarningColour
    }
    Box(
        Modifier.background(bg, RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
    ) {
        Text(
            ref.name,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.Medium),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommitInspector(
    git: GitController,
    session: Session,
    active: ActiveGitProject,
    snapshot: GitRepoSnapshot,
    commit: GitCommit,
    onCopyHash: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val files = git.commitFilesBySha[commit.hash]
    val loading = git.loadingKeys[commit.hash] == true
    Column(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 6.dp)
            .background(FieldFill, MaterialTheme.shapes.small)
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), MaterialTheme.shapes.small)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            CompactChipButton(Language.spoken.gitBranchHere(), Icons.AutoMirrored.Outlined.CallSplit, enabled = !git.busy) {
                git.pendingDialog = GitDialogState.NewBranch(startPoint = commit.hash)
            }
            CompactChipButton(Language.spoken.gitTagCommit(), Icons.Outlined.LocalOffer, enabled = !git.busy) {
                git.pendingDialog = GitDialogState.NewTag(target = commit.hash)
            }
            CompactChipButton(Language.spoken.gitRevert(), Icons.Outlined.Restore, enabled = !git.busy) {
                git.pendingDialog = GitDialogState.RevertConfirm(commit)
            }
            CompactChipButton(Language.spoken.gitCopyHash(), Icons.Outlined.ContentCopy, enabled = true, onClick = onCopyHash)
        }
        when {
            loading || files == null -> Caption(Language.spoken.gitLoading())
            else -> {
                Caption(Language.spoken.gitChangedItems(files.size))
                files.forEach { file ->
                    val item = CadGitMapper.mapPath(file.path, snapshot.projectSubdir, active.rootFileName, session.document)
                    val expanded = git.expandedCommitFile == (commit.hash to file.path)
                    val diffKey = GitController.commitDiffKey(commit.hash, file.path)
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(MaterialTheme.shapes.small)
                            .pointerTarget()
                            .clickable {
                                selectCadItemInViewport(session, item)
                                git.toggleCommitFileDiff(commit, file)
                            }
                            .padding(vertical = 2.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        StatusBadge(file.kind)
                        Icon(iconForItem(item.kind), null, Modifier.size(13.dp), tint = colors.onSurfaceVariant)
                        Text(
                            item.displayName,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (expanded) {
                        CadDiffBox(git.diffsByKey[diffKey], loading = git.loadingKeys[diffKey] == true)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(kind: ChangeKind) {
    val (letter, tint) = when (kind) {
        ChangeKind.MODIFIED -> "M" to WarningColour
        ChangeKind.ADDED -> "A" to Included
        ChangeKind.DELETED -> "D" to CutRed
        ChangeKind.RENAMED -> "R" to MaterialTheme.colorScheme.primary
        ChangeKind.UNTRACKED -> "?" to Included
        ChangeKind.CONFLICTED -> "!" to MaterialTheme.colorScheme.error
    }
    Text(
        letter,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace),
        color = tint,
        modifier = Modifier.width(12.dp),
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
    )
}

@Composable
private fun CollapsibleHeader(title: String, open: Boolean, trailing: (@Composable () -> Unit)? = null, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp)
            .clip(MaterialTheme.shapes.small)
            .pointerTarget()
            .clickable(onClick = onToggle)
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            if (open) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
            null,
            Modifier.size(15.dp),
            tint = colors.onSurfaceVariant,
        )
        Text(
            title,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = colors.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

@Composable
private fun CompactChipButton(text: String, icon: ImageVector?, enabled: Boolean, primary: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val bg = if (primary) colors.primary else colors.surfaceContainerHighest
    val fg = if (primary) colors.onPrimary else colors.onSurface
    Row(
        Modifier.clip(RoundedCornerShape(6.dp))
            .background(if (enabled) bg else bg.copy(alpha = 0.45f))
            .pointerTarget()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(13.dp), tint = fg)
        }
        Text(text, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1)
    }
}

private fun iconForItem(kind: CadItemKind): ImageVector = when (kind) {
    CadItemKind.PROJECT -> Icons.Outlined.Inventory2
    CadItemKind.ASSEMBLY -> Icons.Outlined.Widgets
    CadItemKind.PART -> Icons.Outlined.ViewInAr
    CadItemKind.ELEMENT -> Icons.Outlined.Category
    CadItemKind.OTHER -> Icons.Outlined.Description
}

private fun aheadBehindText(ahead: Int, behind: Int): String? = when {
    ahead > 0 && behind > 0 -> Language.spoken.gitAheadBehind(ahead, behind)
    ahead > 0 -> Language.spoken.gitAheadOnly(ahead)
    behind > 0 -> Language.spoken.gitBehindOnly(behind)
    else -> null
}

private fun compactDate(iso: String): String = iso.take(DATE_PREFIX_LEN)

/** Renders modal confirmation and input dialogs requested by [GitController] over the window in [DittoLayers]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GitDialogHost(workspace: Workspace, dialog: GitDialogState) {
    val git = workspace.git
    val close = { git.pendingDialog = null }
    when (dialog) {
        is GitDialogState.DirtySwitch -> GitModalBox(
            title = Language.spoken.gitDirtySwitchTitle(),
            close = close,
            confirm = { git.confirmDirtySwitch(dialog.branch, dialog.isRemote, DirtySwitchChoice.SAVE_AND_SWITCH) },
            buttons = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    DialogButton(Language.spoken.cancel(), close)
                    DialogButton(Language.spoken.gitDiscardAndSwitch(), {
                        git.confirmDirtySwitch(dialog.branch, dialog.isRemote, DirtySwitchChoice.DISCARD_AND_SWITCH)
                    })
                    DialogButton(Language.spoken.gitStashAndSwitch(), {
                        git.confirmDirtySwitch(dialog.branch, dialog.isRemote, DirtySwitchChoice.STASH_AND_SWITCH)
                    })
                    DialogButton(Language.spoken.gitSaveAndSwitch(), {
                        git.confirmDirtySwitch(dialog.branch, dialog.isRemote, DirtySwitchChoice.SAVE_AND_SWITCH)
                    }, primary = true)
                }
            },
        ) {
            Text(
                Language.spoken.gitDirtySwitchQuestion(dialog.branch),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Caption(Language.spoken.gitDirtySwitchDetail())
        }
        is GitDialogState.NewBranch -> {
            var name by remember(dialog) { mutableStateOf("") }
            val valid = GitController.isValidRefName(name.trim())
            GitModalBox(
                title = Language.spoken.gitNewBranchTitle(),
                close = close,
                confirm = {
                    if (valid) git.performOp(GitOp.CreateBranch(name.trim(), dialog.startPoint, checkout = true), reloadAfter = true)
                },
                buttons = {
                    DialogButton(Language.spoken.cancel(), close)
                    DialogButton(Language.spoken.gitCreate(), {
                        git.performOp(GitOp.CreateBranch(name.trim(), dialog.startPoint, checkout = true), reloadAfter = true)
                    }, primary = true, enabled = valid)
                },
            ) {
                dialog.startPoint?.let { start ->
                    Caption(Language.spoken.gitNewBranchFrom(start), Modifier.padding(bottom = 6.dp))
                }
                Field(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = Language.spoken.gitBranchNamePlaceholder(),
                    invalid = name.isNotEmpty() && !valid,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (name.isNotEmpty() && !valid) {
                    Text(
                        Language.spoken.gitBranchNameInvalid(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        is GitDialogState.RenameBranch -> {
            var name by remember(dialog) { mutableStateOf(dialog.oldName) }
            val valid = GitController.isValidRefName(name.trim()) && name.trim() != dialog.oldName
            GitModalBox(
                title = Language.spoken.gitRenameBranchTitle(),
                close = close,
                confirm = { if (valid) git.performOp(GitOp.RenameBranch(dialog.oldName, name.trim())) },
                buttons = {
                    DialogButton(Language.spoken.cancel(), close)
                    DialogButton(Language.spoken.gitRename(), {
                        git.performOp(GitOp.RenameBranch(dialog.oldName, name.trim()))
                    }, primary = true, enabled = valid)
                },
            ) {
                Caption(Language.spoken.gitRenameBranchFrom(dialog.oldName), Modifier.padding(bottom = 6.dp))
                Field(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = Language.spoken.gitBranchNamePlaceholder(),
                    invalid = name.isNotEmpty() && !GitController.isValidRefName(name.trim()),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        is GitDialogState.DeleteBranch -> GitModalBox(
            title = Language.spoken.gitDeleteBranchTitle(),
            close = close,
            confirm = { git.performOp(GitOp.DeleteBranch(dialog.name)) },
            buttons = {
                DialogButton(Language.spoken.cancel(), close)
                DialogButton(Language.spoken.gitDelete(), { git.performOp(GitOp.DeleteBranch(dialog.name)) }, primary = true)
            },
        ) {
            Text(
                Language.spoken.gitDeleteBranchQuestion(dialog.name),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Caption(Language.spoken.gitDeleteBranchDetail())
        }
        is GitDialogState.NewTag -> {
            var name by remember(dialog) { mutableStateOf("") }
            val valid = GitController.isValidRefName(name.trim())
            GitModalBox(
                title = Language.spoken.gitNewTagTitle(),
                close = close,
                confirm = { if (valid) git.performOp(GitOp.CreateTag(name.trim(), dialog.target)) },
                buttons = {
                    DialogButton(Language.spoken.cancel(), close)
                    DialogButton(Language.spoken.gitCreate(), {
                        git.performOp(GitOp.CreateTag(name.trim(), dialog.target))
                    }, primary = true, enabled = valid)
                },
            ) {
                dialog.target?.let { target ->
                    Caption(Language.spoken.gitNewTagAt(target.take(TAG_HASH_LEN)), Modifier.padding(bottom = 6.dp))
                }
                Field(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = Language.spoken.gitTagNamePlaceholder(),
                    invalid = name.isNotEmpty() && !valid,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (name.isNotEmpty() && !valid) {
                    Text(
                        Language.spoken.gitTagNameInvalid(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
        is GitDialogState.DiscardConfirm -> GitModalBox(
            title = Language.spoken.gitDiscardTitle(),
            close = close,
            confirm = { git.performOp(discardOp(dialog.change), reloadAfter = true) },
            buttons = {
                DialogButton(Language.spoken.cancel(), close)
                DialogButton(Language.spoken.gitDiscard(), { git.performOp(discardOp(dialog.change), reloadAfter = true) }, primary = true)
            },
        ) {
            Text(
                Language.spoken.gitDiscardQuestion(dialog.item.displayName),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Caption(Language.spoken.gitDiscardDetail())
        }
        is GitDialogState.RevertConfirm -> GitModalBox(
            title = Language.spoken.gitRevertTitle(),
            close = close,
            confirm = { git.performOp(GitOp.RevertCommit(dialog.commit.hash), reloadAfter = true) },
            buttons = {
                DialogButton(Language.spoken.cancel(), close)
                DialogButton(Language.spoken.gitRevert(), {
                    git.performOp(GitOp.RevertCommit(dialog.commit.hash), reloadAfter = true)
                }, primary = true)
            },
        ) {
            Text(
                Language.spoken.gitRevertQuestion(dialog.commit.shortHash, dialog.commit.subject),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(6.dp))
            Caption(Language.spoken.gitRevertDetail())
        }
        is GitDialogState.AddRemote -> {
            var url by remember(dialog) { mutableStateOf(dialog.currentUrl.orEmpty()) }
            val parsed = ProjectGit.parseRemote(url)
            val valid = parsed is RemoteInput.Valid
            GitModalBox(
                title = Language.spoken.gitRemoteTitle(),
                close = close,
                confirm = { if (valid) git.saveRemote(url) },
                buttons = {
                    DialogButton(Language.spoken.cancel(), close)
                    DialogButton(Language.spoken.gitRemoteSave(), { git.saveRemote(url) }, primary = true, enabled = valid)
                },
            ) {
                Caption(Language.spoken.gitRemoteUrlLabel(), Modifier.padding(bottom = 6.dp))
                Field(
                    value = url,
                    onValueChange = { url = it },
                    placeholder = Language.spoken.gitRemotePlaceholder(),
                    invalid = parsed == RemoteInput.Invalid,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (parsed == RemoteInput.Invalid) {
                    Text(
                        Language.spoken.gitRemoteInvalid(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GitModalBox(
    title: String,
    close: () -> Unit,
    confirm: (() -> Unit)? = null,
    buttons: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalSurface(close)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxSize()
            .background(colors.scrim.copy(alpha = GIT_DIALOG_SCRIM))
            .taps(Unit) { close() }
            .focusRequester(focus)
            .dialogKeys(LocalKeys.current, cancel = close, confirm = confirm)
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = floatingColour(),
            modifier = Modifier.widthIn(min = GIT_DIALOG_MIN, max = GIT_DIALOG_WIDE)
                .testTag(GIT_DIALOG)
                .taps(Unit) {}
                .outerShadow(8.dp, MaterialTheme.shapes.medium),
        ) {
            DialogFrame(title = title, close = close, buttons = buttons, content = content)
        }
    }
}

private fun discardOp(change: GitChange): GitOp.Discard = if (change.kind == ChangeKind.UNTRACKED) {
    GitOp.Discard(paths = emptyList(), untracked = listOf(change.path))
} else {
    GitOp.Discard(paths = listOf(change.path), untracked = emptyList())
}

private fun selectCadItemInViewport(session: Session, item: CadGitItem): Boolean = when {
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

private val HEADER_BTN = 24.dp
private val HEADER_ICON = 16.dp
private val TINY_BTN = 22.dp
private val TINY_ICON = 15.dp
private val CHEVRON_BTN = 18.dp
private val GIT_DIALOG_MIN = 340.dp
private val GIT_DIALOG_WIDE = 520.dp
private const val GIT_DIALOG_SCRIM = 0.4f
private const val BRANCH_FILTER_THRESHOLD = 6
private const val GRAPH_LANES_SHOWN = 5
private const val LANE_STEP_DP = 11
private const val GRAPH_PAD_DP = 10
private const val GRAPH_OFFSET_DP = 8
private const val REF_PILLS_SHOWN = 3
private const val DATE_PREFIX_LEN = 10
private const val TAG_HASH_LEN = 7
private val GRAPH_PALETTE = listOf(
    DittoColorScheme.primary,
    Included,
    WarningColour,
    Color(0xFF7FD1E8),
    Color(0xFFE89AC7),
)
