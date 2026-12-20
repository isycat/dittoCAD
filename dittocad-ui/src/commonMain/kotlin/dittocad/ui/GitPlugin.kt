package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountTree
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.EditorModuleApi
import com.isycat.editormodule.extension.ExtensionCommand
import toolkit.appshell.keys.ShownKeyScope

/** Identifiers for the internal CAD Git extension and its key scope. */
object GitPlugin {
    const val MODULE_ID = "dittocad.git"
    const val KEY_SCOPE = "dittocad.git"
}

/**
 * Internal CAD Git plugin ([EditorExtension]) installed alongside [DittoCadModule]. Registers Git commands and the
 * `dittocad.git` key scope, active whenever a dittoCAD project directory inside a Git repository is open.
 */
class CadGitModule(private val workspace: Workspace) : EditorExtension {
    override val id = GitPlugin.MODULE_ID
    override val name = "dittoCAD Git"
    override val apiVersion = EditorModuleApi.VERSION

    override fun install(host: EditorExtensionHost) {
        val git = workspace.git
        host.keyScope(
            ShownKeyScope(
                GitPlugin.KEY_SCOPE,
                Language.spoken.gitScopeTitle(),
                Language.spoken.gitScopeWhen(),
                Icons.Outlined.AccountTree,
            ),
        ) { git.activeForFront() != null }

        host.gitCommand(Language.spoken.gitCmdCommit(), Language.spoken.gitCmdCommitDesc()) {
            git.selectedTab = GitTab.CHANGES
            workspace.panels.unfold(Panel.GIT)
        }
        host.gitCommand(Language.spoken.gitCmdSwitchBranch(), Language.spoken.gitCmdSwitchBranchDesc()) {
            git.selectedTab = GitTab.BRANCHES
            workspace.panels.unfold(Panel.GIT)
        }
        host.gitCommand(Language.spoken.gitCmdNewBranch(), Language.spoken.gitCmdNewBranchDesc()) {
            git.selectedTab = GitTab.BRANCHES
            workspace.panels.unfold(Panel.GIT)
            git.pendingDialog = GitDialogState.NewBranch(startPoint = null)
        }
        host.gitCommand(Language.spoken.gitCmdFetch(), Language.spoken.gitCmdFetchDesc()) {
            git.performOp(GitOp.Fetch)
        }
        host.gitCommand(Language.spoken.gitCmdPull(), Language.spoken.gitCmdPullDesc()) {
            git.performOp(GitOp.Pull, reloadAfter = true)
        }
        host.gitCommand(Language.spoken.gitCmdPush(), Language.spoken.gitCmdPushDesc()) {
            git.performOp(GitOp.Push)
        }
        host.gitCommand(Language.spoken.gitCmdRefresh(), Language.spoken.gitCmdRefreshDesc()) {
            git.requestRefresh()
        }
        host.gitCommand(Language.spoken.gitCmdTogglePanel(), Language.spoken.gitCmdTogglePanelDesc()) {
            workspace.panels[Panel.GIT] = workspace.panels[Panel.GIT].let { it.copy(collapsed = !it.collapsed) }
        }
    }

    private fun EditorExtensionHost.gitCommand(title: String, description: String, run: () -> Unit) {
        command(ExtensionCommand(title, description) { if (workspace.git.activeForFront() != null) run() })
    }
}
