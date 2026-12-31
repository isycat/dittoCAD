package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.LocalOffer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.IconButton
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.ListItem
import com.isycat.compose.ditto.MenuEntry
import com.isycat.compose.ditto.MenuItem
import com.isycat.compose.ditto.MenuLine
import com.isycat.compose.ditto.ScrollColumn
import com.isycat.compose.ditto.SearchField

/** The repository's branches, here and on its remote, and its tags. A press on a branch switches to it. */
@Composable
internal fun ColumnScope.GitBranchesTab(git: GitController, snapshot: GitRepoSnapshot) {
    if (!snapshot.branchesRead) {
        ReadFromGitHub(git, snapshot, Language.spoken.githubBranchesDetail())
        return
    }
    var filter by remember { mutableStateOf("") }
    val (remote, local) = snapshot.branches.filter { it.name.contains(filter.trim(), ignoreCase = true) }.partition { it.isRemote }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        SearchField(filter, { filter = it }, Language.spoken.gitFilterBranches(), Modifier.weight(1f).typingField { it.hasFocus })
        IconButton(Icons.Outlined.Add, Language.spoken.gitNewBranch(), {
            git.pendingDialog = GitDialogState.NewBranch(startPoint = null)
        }, enabled = !git.busy)
    }
    ScrollColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
        // On GitHub a branch is there and nowhere else.
        GitHeading(
            if (snapshot.onGitHub == null) Language.spoken.gitLocalBranches(local.size) else Language.spoken.githubBranches(local.size),
        )
        ItemList(
            local.map { branch ->
                ListItem(
                    branch.name,
                    branch.name,
                    aheadBehind(branch.ahead, branch.behind),
                    if (branch.isCurrent) Icons.Outlined.Check else Icons.Outlined.AccountTree,
                )
            },
            local.firstOrNull { it.isCurrent }?.name,
            { name -> if (name != null && !git.busy) git.requestSwitchBranch(name, isRemote = false) },
            Modifier.testTag(GIT_BRANCH_LIST),
            menu = { name -> if (git.busy) emptyList() else localMenu(git, name, snapshot) },
        )
        if (remote.isNotEmpty()) {
            GitHeading(Language.spoken.gitRemoteBranches(remote.size))
            ItemList(
                remote.map { ListItem(it.name, it.name, icon = Icons.Outlined.Cloud) },
                null,
                { name -> if (name != null && !git.busy) git.requestSwitchBranch(name, isRemote = true) },
                menu = { name -> if (git.busy) emptyList() else remoteMenu(git, name, snapshot.branch) },
            )
        }
        GitHeading(Language.spoken.gitTagsHeading(snapshot.tags.size), Language.spoken.gitNewTag(), !git.busy) {
            git.pendingDialog = GitDialogState.NewTag(target = null)
        }
        if (snapshot.tags.isEmpty()) {
            Caption(Language.spoken.gitNoTags())
        } else {
            ItemList(
                snapshot.tags.map { ListItem(it.name, it.name, icon = Icons.Outlined.LocalOffer) },
                null,
                {},
                menu = { name -> if (git.busy) emptyList() else tagMenu(git, name) },
            )
        }
    }
}

private fun localMenu(git: GitController, branch: String, snapshot: GitRepoSnapshot): List<MenuEntry> = listOfNotNull(
    MenuItem(Language.spoken.gitSwitch()) { git.requestSwitchBranch(branch, isRemote = false) }.takeIf { branch != snapshot.branch },
    mergeItem(git, branch, snapshot.branch),
    branchHereItem(git, branch, Language.spoken.gitNewBranchHere()),
    MenuLine.takeIf { branch != snapshot.mainBranch },
    MenuItem(Language.spoken.gitRename()) { git.pendingDialog = GitDialogState.RenameBranch(branch) }
        .takeIf { branch != snapshot.mainBranch },
    MenuItem(Language.spoken.gitDelete(), deletes = true) { git.pendingDialog = GitDialogState.DeleteBranch(branch) }
        .takeIf { branch != snapshot.branch && branch != snapshot.mainBranch },
)

private fun remoteMenu(git: GitController, branch: String, current: String?): List<MenuEntry> = listOfNotNull(
    MenuItem(Language.spoken.gitCheckoutLocally()) { git.requestSwitchBranch(branch, isRemote = true) },
    mergeItem(git, branch, current),
    branchHereItem(git, branch, Language.spoken.gitNewBranchHere()),
)

private fun tagMenu(git: GitController, tag: String): List<MenuEntry> = listOf(
    branchHereItem(git, tag, Language.spoken.gitBranchFromTag()),
    MenuItem(Language.spoken.gitDelete(), deletes = true) { git.pendingDialog = GitDialogState.DeleteTag(tag) },
)

private fun mergeItem(git: GitController, branch: String, current: String?): MenuItem? = current?.takeIf { it != branch }?.let { into ->
    MenuItem(Language.spoken.gitMergeInto(into)) { git.performOp(GitOp.MergeBranch(branch), reloadAfter = true) }
}

private fun branchHereItem(git: GitController, at: String, text: String): MenuItem =
    MenuItem(text) { git.pendingDialog = GitDialogState.NewBranch(startPoint = at) }

private fun aheadBehind(ahead: Int, behind: Int): String = when {
    behind > 0 -> Language.spoken.gitAheadBehind(ahead, behind)
    ahead > 0 -> Language.spoken.gitAheadOnly(ahead)
    else -> ""
}
