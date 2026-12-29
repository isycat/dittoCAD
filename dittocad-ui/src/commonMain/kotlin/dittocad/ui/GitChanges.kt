package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.ScrollColumn
import com.isycat.compose.ditto.TextArea

/** What the working tree holds over the last commit, and the message that commits it. */
@Composable
internal fun ColumnScope.GitChangesTab(workspace: Workspace, session: Session, active: ActiveGitProject, snapshot: GitRepoSnapshot) {
    val git = workspace.git
    val (conflicts, others) = snapshot.changes.partition { it.kind == ChangeKind.CONFLICTED }
    val (staged, unstaged) = others.partition { it.staged }
    val itemOf = { change: GitChange -> CadGitMapper.mapPath(change.path, snapshot.projectSubdir, active.rootFileName, session.document) }
    if (session.dirty) {
        UnsavedEdits(
            git.busy,
            onSave = { workspace.files?.request(FileRequest.Save(session, ask = false)) },
            onSaveAndCommit = { git.saveAndCommit(session) },
        )
    }
    ScrollColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
        if (snapshot.merging || conflicts.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f)) { GitHeading(Language.spoken.gitConflictsHeading(conflicts.size)) }
                Button(Language.spoken.gitAbortMerge(), { git.performOp(GitOp.AbortMerge, reloadAfter = true) }, enabled = !git.busy)
            }
            conflicts.forEach { change ->
                ChangePiece(
                    git,
                    session,
                    change,
                    itemOf(change),
                    pieceShape(first = true, last = true),
                    Modifier.testTag("$GIT_CONFLICT_ROW:${change.path}"),
                ) {
                }
                Row(Modifier.padding(start = DIFF_INSET, top = 6.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
                    KeepButton(git, change, Language.spoken.gitKeepOurs(), ConflictResolution.OURS)
                    KeepButton(git, change, Language.spoken.gitKeepTheirs(), ConflictResolution.THEIRS)
                }
            }
        } else if (others.isEmpty()) {
            CleanTree()
        }
        ChangeList(git, session, staged, itemOf, Language.spoken.gitStagedHeading(staged.size), Language.spoken.gitUnstageAll()) {
                change,
                _,
            ->
            PieceButton(git, Icons.Outlined.Remove, Language.spoken.gitUnstage()) { git.performOp(GitOp.Unstage(listOf(change.path))) }
        }
        ChangeList(git, session, unstaged, itemOf, Language.spoken.gitUnstagedHeading(unstaged.size), Language.spoken.gitStageAll()) {
                change,
                item,
            ->
            PieceButton(git, Icons.Outlined.Undo, Language.spoken.gitDiscard()) {
                git.pendingDialog =
                    GitDialogState.DiscardConfirm(item, change)
            }
            PieceButton(git, Icons.Outlined.Add, Language.spoken.gitStage()) { git.performOp(GitOp.Stage(listOf(change.path))) }
        }
    }
    CommitBox(git, staged.size)
}

@Composable
private fun UnsavedEdits(busy: Boolean, onSave: () -> Unit, onSaveAndCommit: () -> Unit) = Column(
    Modifier.fillMaxWidth().background(
        Ditto.raised,
        RoundedCornerShape(10.dp),
    ).padding(horizontal = 10.dp, vertical = 8.dp).testTag(GIT_UNSAVED_BANNER),
    Arrangement.spacedBy(6.dp),
) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Icon(Icons.Outlined.Save, null, Modifier.size(Ditto.sizes.smallIcon), tint = WarningColour)
        Text(Language.spoken.gitUnsavedEdits(), Modifier.weight(1f), style = Ditto.type.body)
    }
    Row(Modifier.padding(start = 24.dp), Arrangement.spacedBy(6.dp)) {
        Button(Language.spoken.gitSaveNow(), onSave, enabled = !busy)
        Button(Language.spoken.gitSaveAndCommit(), onSaveAndCommit, kind = ButtonKind.Main, enabled = !busy)
    }
}

@Composable
private fun CleanTree() = Column(
    Modifier.fillMaxWidth().padding(vertical = 24.dp),
    Arrangement.spacedBy(8.dp),
    Alignment.CenterHorizontally,
) {
    Icon(Icons.Outlined.CheckCircle, null, Modifier.size(24.dp), tint = Ditto.colors.success)
    Text(Language.spoken.gitCleanWorkingTree(), style = Ditto.type.body, color = Ditto.colors.onSurfaceVariant)
}

@Composable
private fun KeepButton(git: GitController, change: GitChange, text: String, keep: ConflictResolution) =
    Button(text, { git.performOp(GitOp.ResolveConflict(change.path, keep), reloadAfter = true) }, enabled = !git.busy)

/** [changes] under [heading], which has [all] to stage or unstage every one of them; each ends with [actions]. */
@Composable
private fun ChangeList(
    git: GitController,
    session: Session,
    changes: List<GitChange>,
    itemOf: (GitChange) -> CadGitItem,
    heading: String,
    all: String,
    actions: @Composable RowScope.(GitChange, CadGitItem) -> Unit,
) {
    if (changes.isEmpty()) return
    GitHeading(heading, all, !git.busy) { git.stageAllChanges(stage = !changes.first().staged) }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
        changes.forEachIndexed { at, change ->
            val item = itemOf(change)
            val shape = pieceShape(at == 0, at == changes.lastIndex)
            ChangePiece(git, session, change, item, shape, Modifier.testTag("$GIT_CHANGE_ROW:${change.path}")) { actions(change, item) }
        }
    }
}

@Composable
private fun PieceButton(git: GitController, icon: ImageVector, name: String, onClick: () -> Unit) =
    IconButton(icon, name, onClick, size = IconSize.Small, enabled = !git.busy)

/** One changed file of the working tree. A press picks what it holds in the view, or unfolds what changed in it. */
@Composable
private fun ChangePiece(
    git: GitController,
    session: Session,
    change: GitChange,
    item: CadGitItem,
    shape: Shape,
    modifier: Modifier,
    actions: @Composable RowScope.() -> Unit,
) {
    val key = GitController.worktreeDiffKey(change.path)
    val open = git.expandedDiffPath == change.path
    ItemPiece(
        item,
        change.kind,
        open,
        { git.toggleChangeDiff(change) },
        { if (!selectCadItemInViewport(session, item)) git.toggleChangeDiff(change) },
        shape,
        modifier,
        Modifier.testTag("$GIT_DIFF_TOGGLE:${change.path}"),
        actions,
    )
    if (open) DiffRows(git.diffsByKey[key], loading = git.loadingKeys[key] == true)
}

/** A changed [item] of the project: what it is, how it changed, and what can be done with it. */
@Composable
internal fun ItemPiece(
    item: CadGitItem,
    change: ChangeKind,
    open: Boolean,
    onFold: () -> Unit,
    onClick: () -> Unit,
    shape: Shape,
    modifier: Modifier = Modifier,
    foldModifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) = Row(
    modifier.fillMaxWidth().height(GIT_PIECE).clip(shape).background(Ditto.raised).pointerTarget().clickable(onClick = onClick)
        .padding(start = 6.dp, end = 6.dp),
    Arrangement.spacedBy(6.dp),
    Alignment.CenterVertically,
) {
    IconButton(
        if (open) Icons.Outlined.KeyboardArrowDown else Icons.AutoMirrored.Outlined.KeyboardArrowRight,
        Language.spoken.gitDiffToggle(),
        onFold,
        foldModifier,
        size = IconSize.Small,
    )
    Icon(iconForItem(item.kind), null, Modifier.size(Ditto.sizes.smallIcon), tint = Ditto.colors.onSurfaceVariant)
    Column(Modifier.weight(1f)) {
        Text(item.displayName, style = Ditto.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(item.kind.title(), style = Ditto.type.caption, color = Ditto.colors.onSurfaceVariant, maxLines = 1)
    }
    val (word, tint) = change.told()
    Text(word, Modifier.padding(end = 6.dp), style = Ditto.type.caption, color = tint, maxLines = 1)
    actions()
}

/** What changed in a file, a line for each value: as it was, struck out, and as it is. */
@Composable
internal fun DiffRows(changes: List<CadPropertyChange>?, loading: Boolean) =
    Column(Modifier.fillMaxWidth().padding(start = DIFF_INSET, end = 10.dp, bottom = 4.dp).testTag(GIT_DIFF_BOX)) {
        when {
            loading || changes == null -> Caption(Language.spoken.gitDiffLoading())
            changes.isEmpty() -> Caption(Language.spoken.gitDiffNone())
            else -> changes.forEach { DiffRow(it) }
        }
    }

@Composable
private fun DiffRow(change: CadPropertyChange) = Row(
    Modifier.fillMaxWidth().padding(vertical = 3.dp),
    Arrangement.spacedBy(6.dp),
    Alignment.CenterVertically,
) {
    Text(
        change.key.replaceFirstChar(Char::uppercase),
        Modifier.weight(1f),
        style = Ditto.type.label,
        color = Ditto.colors.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Row(Modifier.weight(VALUES_SHARE), Arrangement.spacedBy(6.dp, Alignment.End), Alignment.CenterVertically) {
        change.before?.let { DiffValue(it, Ditto.colors.error, TextDecoration.LineThrough) }
        if (change.before != null && change.after != null) {
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, Modifier.size(12.dp), tint = Ditto.colors.onSurfaceVariant)
        }
        change.after?.let { DiffValue(it, Ditto.colors.success) }
    }
}

@Composable
private fun RowScope.DiffValue(text: String, tint: Color, decoration: TextDecoration? = null) = Text(
    text,
    Modifier.weight(1f, fill = false),
    tint,
    style = Ditto.type.label,
    textDecoration = decoration,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
)

@Composable
private fun CommitBox(git: GitController, staged: Int) =
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(8.dp), Alignment.End) {
        TextArea(
            git.commitDraft,
            { git.commitDraft = it },
            Language.spoken.gitCommitPlaceholder(),
            Modifier.fillMaxWidth().testTag(GIT_COMMIT_FIELD),
            placeholder = Language.spoken.gitCommitPlaceholder(),
            least = 2,
            onDraft = { draft -> draft?.let { git.commitDraft = it } },
        )
        Button(
            Language.spoken.gitCommitStagedButton(staged),
            { git.commitStaged() },
            Modifier.testTag(GIT_COMMIT_BUTTON),
            kind = ButtonKind.Main,
            enabled = !git.busy && git.commitDraft.isNotBlank() && staged > 0,
        )
    }

@Composable
private fun ChangeKind.told(): Pair<String, Color> = when (this) {
    ChangeKind.MODIFIED -> Language.spoken.gitKindModified() to WarningColour
    ChangeKind.ADDED -> Language.spoken.gitKindAdded() to Ditto.colors.success
    ChangeKind.DELETED -> Language.spoken.gitKindDeleted() to Ditto.colors.error
    ChangeKind.RENAMED -> Language.spoken.gitKindRenamed() to WarningColour
    ChangeKind.UNTRACKED -> Language.spoken.gitKindUntracked() to Ditto.colors.success
    ChangeKind.CONFLICTED -> Language.spoken.gitKindConflicted() to Ditto.colors.error
}

private fun CadItemKind.title(): String = when (this) {
    CadItemKind.PROJECT -> Language.spoken.gitItemProject()
    CadItemKind.ASSEMBLY -> Language.spoken.gitItemAssembly()
    CadItemKind.PART -> Language.spoken.gitItemPart()
    CadItemKind.ELEMENT -> Language.spoken.gitItemElement()
    CadItemKind.OTHER -> Language.spoken.gitItemOther()
}

private fun iconForItem(kind: CadItemKind): ImageVector = when (kind) {
    CadItemKind.PROJECT -> Icons.Outlined.Inventory2
    CadItemKind.ASSEMBLY -> Icons.Outlined.Widgets
    CadItemKind.PART -> Icons.Outlined.ViewInAr
    CadItemKind.ELEMENT -> Icons.Outlined.Category
    CadItemKind.OTHER -> Icons.Outlined.Description
}

/** A piece of two lines: a name, and what it is. */
internal val GIT_PIECE = 44.dp
private val DIFF_INSET = 34.dp

/** The room of a line of the difference its values have, for each part its name has. */
private const val VALUES_SHARE = 2f
