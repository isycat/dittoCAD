package dittocad.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.DialogWidth
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Icon
import com.isycat.compose.ditto.PropertyRow

/** What the Git panel asks before it goes on, over the window: a name, an address, or whether to lose or undo something. */
@Composable
fun GitDialogHost(workspace: Workspace, dialog: GitDialogState) {
    val git = workspace.git
    val close = { git.pendingDialog = null }
    val tagged = Modifier.testTag(GIT_DIALOG)
    when (dialog) {
        is GitDialogState.DirtySwitch -> {
            val switch = { choice: DirtySwitchChoice -> git.confirmDirtySwitch(dialog.branch, dialog.isRemote, choice) }
            AnswerDialog(
                Language.spoken.gitDirtySwitchTitle(),
                close,
                Language.spoken.gitSaveAndSwitch(),
                { switch(DirtySwitchChoice.SAVE_AND_SWITCH) },
                tagged,
                width = DialogWidth.Form,
                others = {
                    Button(Language.spoken.gitDiscardAndSwitch(), {
                        switch(DirtySwitchChoice.DISCARD_AND_SWITCH)
                    }, kind = ButtonKind.Danger)
                    // GitHub has no place to put changes aside.
                    if (git.snapshot?.onGitHub == null) {
                        Button(Language.spoken.gitStashAndSwitch(), { switch(DirtySwitchChoice.STASH_AND_SWITCH) })
                    }
                },
            ) { Asked(Language.spoken.gitDirtySwitchDetail(), Language.spoken.gitDirtySwitchQuestion(dialog.branch)) }
        }
        is GitDialogState.NewBranch -> NewBranchDialog(git, dialog, close, tagged)
        is GitDialogState.RenameBranch -> RenameBranchDialog(git, dialog, close, tagged)
        is GitDialogState.NewTag -> NewTagDialog(git, dialog, close, tagged)
        is GitDialogState.SignIn -> GitHubSignInDialog(checkNotNull(workspace.gitHub), dialog, close, tagged)
        is GitDialogState.Disconnect -> GitHubDisconnectDialog(workspace, dialog, close, tagged)
        is GitDialogState.AddRemote -> RemoteDialog(git, dialog, close, tagged)
        is GitDialogState.DeleteBranch -> AnswerDialog(
            Language.spoken.gitDeleteBranchQuestion(dialog.name),
            close,
            Language.spoken.gitDelete(),
            { git.performOp(GitOp.DeleteBranch(dialog.name)) },
            tagged,
            kind = ButtonKind.Danger,
        ) {
            val onGitHub = git.snapshot?.onGitHub != null
            Asked(if (onGitHub) Language.spoken.githubDeleteBranchDetail() else Language.spoken.gitDeleteBranchDetail())
        }
        is GitDialogState.DeleteTag -> AnswerDialog(
            Language.spoken.gitDeleteTagQuestion(dialog.name),
            close,
            Language.spoken.gitDelete(),
            { git.performOp(GitOp.DeleteTag(dialog.name)) },
            tagged,
            kind = ButtonKind.Danger,
        ) {
            val onGitHub = git.snapshot?.onGitHub != null
            Asked(if (onGitHub) Language.spoken.githubDeleteTagDetail() else Language.spoken.gitDeleteTagDetail())
        }
        is GitDialogState.DiscardConfirm -> AnswerDialog(
            Language.spoken.gitDiscardTitle(),
            close,
            Language.spoken.gitDiscard(),
            { git.performOp(discardOp(dialog.change), reloadAfter = true) },
            tagged,
            kind = ButtonKind.Danger,
        ) { Asked(Language.spoken.gitDiscardDetail(), Language.spoken.gitDiscardQuestion(dialog.item.displayName)) }
        is GitDialogState.RevertConfirm -> AnswerDialog(
            Language.spoken.gitRevertTitle(),
            close,
            Language.spoken.gitRevert(),
            { git.performOp(GitOp.RevertCommit(dialog.commit.hash), reloadAfter = true) },
            tagged,
        ) { Asked(Language.spoken.gitRevertDetail(), Language.spoken.gitRevertQuestion(dialog.commit.shortHash, dialog.commit.subject)) }
    }
}

@Composable
private fun NewBranchDialog(git: GitController, dialog: GitDialogState.NewBranch, close: () -> Unit, modifier: Modifier) {
    var name by remember(dialog) { mutableStateOf("") }
    val valid = GitController.isValidRefName(name.trim())
    AnswerDialog(
        Language.spoken.gitNewBranchTitle(),
        close,
        Language.spoken.gitCreate(),
        { git.performOp(GitOp.CreateBranch(name.trim(), dialog.startPoint, checkout = true), reloadAfter = true) },
        modifier,
        enabled = valid,
    ) {
        AskedName(
            Language.spoken.gitBranchNameLabel(),
            name,
            { name = it },
            Language.spoken.gitBranchNamePlaceholder(),
            Language.spoken.gitBranchNameInvalid().takeIf { name.isNotEmpty() && !valid },
        )
        val start = dialog.startPoint ?: git.snapshot?.let { it.branch ?: it.detachedHash }
        if (start != null) {
            PropertyRow(Language.spoken.gitBasedOn()) {
                Icon(Icons.AutoMirrored.Outlined.CallSplit, null, size = 14.dp, tint = Ditto.colors.onSurfaceVariant)
                Text(start, style = Ditto.type.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun RenameBranchDialog(git: GitController, dialog: GitDialogState.RenameBranch, close: () -> Unit, modifier: Modifier) {
    var name by remember(dialog) { mutableStateOf(dialog.oldName) }
    val valid = GitController.isValidRefName(name.trim())
    AnswerDialog(
        Language.spoken.gitRenameBranchTitle(),
        close,
        Language.spoken.gitRename(),
        { git.performOp(GitOp.RenameBranch(dialog.oldName, name.trim())) },
        modifier,
        enabled = valid && name.trim() != dialog.oldName,
    ) {
        AskedName(
            Language.spoken.gitBranchNameLabel(),
            name,
            { name = it },
            Language.spoken.gitBranchNamePlaceholder(),
            Language.spoken.gitBranchNameInvalid().takeIf { name.isNotEmpty() && !valid },
        )
    }
}

@Composable
private fun NewTagDialog(git: GitController, dialog: GitDialogState.NewTag, close: () -> Unit, modifier: Modifier) {
    var name by remember(dialog) { mutableStateOf("") }
    val valid = GitController.isValidRefName(name.trim())
    AnswerDialog(
        Language.spoken.gitNewTagTitle(),
        close,
        Language.spoken.gitCreate(),
        { git.performOp(GitOp.CreateTag(name.trim(), dialog.target)) },
        modifier,
        enabled = valid,
    ) {
        dialog.target?.let { Asked(Language.spoken.gitNewTagAt(it.take(TAG_HASH_LEN))) }
        AskedName(
            Language.spoken.gitTagNameLabel(),
            name,
            { name = it },
            Language.spoken.gitTagNamePlaceholder(),
            Language.spoken.gitTagNameInvalid().takeIf { name.isNotEmpty() && !valid },
        )
    }
}

@Composable
private fun RemoteDialog(git: GitController, dialog: GitDialogState.AddRemote, close: () -> Unit, modifier: Modifier) {
    var url by remember(dialog) { mutableStateOf(dialog.currentUrl.orEmpty()) }
    val parsed = ProjectGit.parseRemote(url)
    AnswerDialog(
        Language.spoken.gitRemoteTitle(),
        close,
        Language.spoken.gitRemoteSave(),
        { git.saveRemote(url) },
        modifier,
        enabled = parsed is RemoteInput.Valid,
    ) {
        AskedName(
            Language.spoken.gitRemoteUrlLabel(),
            url,
            { url = it },
            Language.spoken.gitRemotePlaceholder(),
            Language.spoken.gitRemoteInvalid().takeIf { parsed == RemoteInput.Invalid },
        )
    }
}

private const val TAG_HASH_LEN = 7
