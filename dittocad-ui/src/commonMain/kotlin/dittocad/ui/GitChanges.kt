package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.IconSize
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.ListItem
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.ScrollColumn
import com.isycat.compose.ditto.TextArea
import com.isycat.compose.ditto.ValueChange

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
        if (snapshot.unfinished || conflicts.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f)) { GitHeading(Language.spoken.gitConflictsHeading(conflicts.size)) }
                if (snapshot.merging) AbortButton(git, Language.spoken.gitAbortMerge(), GitOp.AbortMerge)
                if (snapshot.reverting) AbortButton(git, Language.spoken.gitAbortRevert(), GitOp.AbortRevert)
            }
            conflicts.forEach { change ->
                ChangeItems(git, session, listOf(change to itemOf(change)), GIT_CONFLICT_ROW)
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
    CommitBox(
        git,
        if (snapshot.unfinished) Language.spoken.gitCommitButton() else Language.spoken.gitCommitStagedButton(staged.size),
        ready = conflicts.isEmpty() && (staged.isNotEmpty() || snapshot.merging),
    )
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
        Icon(Icons.Outlined.Save, null, size = Ditto.sizes.smallIcon, tint = WarningColour)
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
    Icon(Icons.Outlined.CheckCircle, null, size = 24.dp, tint = Ditto.colors.success)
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
    actions: @Composable (GitChange, CadGitItem) -> Unit,
) {
    if (changes.isEmpty()) return
    GitHeading(heading, all, !git.busy) { git.stageAllChanges(stage = !changes.first().staged) }
    ChangeItems(git, session, changes.map { it to itemOf(it) }, GIT_CHANGE_ROW, actions)
}

@Composable
private fun PieceButton(git: GitController, icon: ImageVector, name: String, onClick: () -> Unit) =
    IconButton(icon, name, onClick, size = IconSize.Small, enabled = !git.busy)

/** Changed files of the working tree, each marked [tag]. A press picks what one holds in the view, or unfolds what changed in it. */
@Composable
private fun ChangeItems(
    git: GitController,
    session: Session,
    changes: List<Pair<GitChange, CadGitItem>>,
    tag: String,
    actions: @Composable (GitChange, CadGitItem) -> Unit = { _, _ -> },
) {
    val byPath = changes.associateBy { (change, _) -> change.path }
    ItemList(
        changes.map { (change, item) ->
            val key = GitController.worktreeDiffKey(change.path)
            changedItem(change.path, item, change.kind, git.expandedDiffPath == change.path, Modifier.testTag("$tag:${change.path}"), {
                DiffRows(
                    git.diffsByKey[key],
                    loading = git.loadingKeys[key] == true,
                    sides = change.kind == ChangeKind.CONFLICTED,
                )
            }) { actions(change, item) }
        },
        picked = null,
        onPick = { path ->
            path?.let(byPath::get)?.let { (change, item) -> if (!selectCadItemInViewport(session, item)) git.toggleChangeDiff(change) }
        },
        onOpen = { path, _ -> byPath[path]?.let { (change, _) -> git.toggleChangeDiff(change) } },
    )
}

/** A changed [item] of the project in its list: what it is, how it changed, [what] changed in it once [open], and what can be done with it. */
@Composable
internal fun changedItem(
    path: String,
    item: CadGitItem,
    change: ChangeKind,
    open: Boolean,
    modifier: Modifier = Modifier,
    what: @Composable ColumnScope.() -> Unit,
    actions: (@Composable () -> Unit)? = null,
): ListItem<String> {
    val (word, tint) = change.told()
    return ListItem(
        path,
        item.displayName,
        value = word,
        valueColor = tint,
        icon = iconForItem(item.kind),
        about = item.kind.title(),
        settings = what,
        open = open,
        modifier = modifier,
        trail = actions?.let { does -> { Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { does() } } },
    )
}

/**
 * What changed in a file, a line for each value: as it was, struck out, and as it is. Where they are two [sides] to
 * choose between, neither is old: each stands under the value's name.
 */
@Composable
internal fun DiffRows(changes: List<CadPropertyChange>?, loading: Boolean, sides: Boolean = false) =
    Column(Modifier.fillMaxWidth().testTag(GIT_DIFF_BOX)) {
        when {
            loading || changes == null -> Caption(Language.spoken.gitDiffLoading())
            changes.isEmpty() -> Caption(Language.spoken.gitDiffNone())
            else -> changes.zip(namesOf(changes)) { change, name ->
                if (sides) Sides(name, ours = change.after, theirs = change.before) else ValueChange(name, change.before, change.after)
            }
        }
    }

/** The value [name] on both sides; a side without it shows a dash. */
@Composable
private fun Sides(name: String, ours: String?, theirs: String?) = Column(Modifier.fillMaxWidth()) {
    Text(name, style = Ditto.type.caption, color = Ditto.colors.onSurfaceVariant)
    listOf(Language.spoken.gitOurs() to ours, Language.spoken.gitTheirs() to theirs).forEach { (side, value) ->
        PropertyRow(side) { Text(value ?: "–", style = Ditto.type.body) }
    }
}

@Composable
private fun AbortButton(git: GitController, text: String, op: GitOp) =
    Button(text, { git.performOp(op, reloadAfter = true) }, enabled = !git.busy)

/** The message, and the commit under it, its button named [does] and to be pressed once what it commits is [ready]. */
@Composable
private fun CommitBox(git: GitController, does: String, ready: Boolean) =
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.spacedBy(8.dp), Alignment.End) {
        TextArea(
            git.commitDraft,
            { git.commitDraft = it },
            Language.spoken.gitCommitPlaceholder(),
            Modifier.fillMaxWidth().typingField { it.hasFocus }.testTag(GIT_COMMIT_FIELD),
            placeholder = Language.spoken.gitCommitPlaceholder(),
            least = 2,
            onDraft = { draft -> draft?.let { git.commitDraft = it } },
        )
        Button(
            does,
            { git.commitStaged() },
            Modifier.testTag(GIT_COMMIT_BUTTON),
            kind = ButtonKind.Main,
            enabled = !git.busy && git.commitDraft.isNotBlank() && ready,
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

private val DIFF_INSET = 34.dp
