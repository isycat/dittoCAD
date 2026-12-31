package dittocad.ui

import dittocad.github.GitHubFailure
import dittocad.github.Repository
import dittocad.github.WorkingCopy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * The git panel's work on a project in a repository on [gitHub]: what is saved and staged is its working copy's, and a
 * commit goes to the branch on GitHub at once, so there is nothing to push.
 */
class GitHubBackend(private val gitHub: GitHub) : GitBackend {
    // How many commits GitHub had more when last asked, by repository.
    private val behind = mutableMapOf<String, Int>()

    override suspend fun findRepoRoot(directory: String): String? =
        GitHubPlace.of(directory)?.takeIf { gitHub.repository(it.name) != null }?.copy(path = "")?.toString()

    override suspend fun snapshot(repoRoot: String, projectDir: String, commitLimit: Int): GitRepoSnapshot {
        val copy = repository(repoRoot).copy
        return GitRepoSnapshot(
            repoRoot = repoRoot,
            projectSubdir = checkNotNull(GitHubPlace.of(projectDir)).path,
            branch = copy.link.branch,
            detachedHash = null,
            upstream = null,
            remoteUrl = repoRoot,
            ahead = 0,
            behind = behind[repoRoot] ?: 0,
            merging = false,
            changes = changesIn(copy),
            branches = emptyList(),
            tags = emptyList(),
            commits = emptyList(),
            hasMoreCommits = false,
            onGitHub = copy.link.name,
        )
    }

    override suspend fun readFile(repoRoot: String, repoRelativePath: String, revision: String?): String? = try {
        repository(repoRoot).run { if (revision == null) read(repoRelativePath) else committed(repoRelativePath) }
    } catch (_: GitHubFailure) {
        null
    }

    override suspend fun commitFiles(repoRoot: String, hash: String): List<GitCommitFile> = emptyList()

    override suspend fun run(repoRoot: String, op: GitOp): GitActionResult {
        val repository = repository(repoRoot)
        if (op is GitOp.Commit) {
            if (repository.copy.conflicts.isNotEmpty()) return GitActionResult.Failed(Language.spoken.githubConflictsFirst())
            if (repository.copy.staged.isEmpty()) return GitActionResult.Failed(Language.spoken.gitCommitNeedsStaged())
        }
        return try {
            repository.does(repoRoot, op)
            GitActionResult.Ok()
        } catch (failed: GitHubFailure) {
            if (failed is GitHubFailure.SignedOut) gitHub.connection.ended(repository.copy.link.number)
            if (failed is GitHubFailure.Moved) behind[repoRoot] = maxOf(1, behind[repoRoot] ?: 0)
            GitActionResult.Failed(checkNotNull(whyNotOnGitHub(failed)), signedOut = failed is GitHubFailure.SignedOut)
        }
    }

    private suspend fun Repository.does(repoRoot: String, op: GitOp) {
        when (op) {
            is GitOp.Stage -> change { it.stage(op.paths) }
            is GitOp.Unstage -> change { it.unstage(op.paths) }
            is GitOp.Discard -> change { it.discard(op.paths + op.untracked) }
            is GitOp.ResolveConflict -> change { it.resolve(op.path, ours = op.resolution == ConflictResolution.OURS).stage(listOf(op.path)) }
            is GitOp.Commit -> commit(op.message)
            GitOp.Fetch -> behind[repoRoot] = behind()
            GitOp.Pull -> {
                update()
                behind -= repoRoot
            }
            // A commit is on GitHub as soon as it is made.
            GitOp.Push -> Unit
            is GitOp.SwitchBranch, is GitOp.CheckoutRemoteBranch, is GitOp.CreateBranch, is GitOp.DeleteBranch, is GitOp.RenameBranch,
            is GitOp.MergeBranch, GitOp.AbortMerge, is GitOp.Stash, is GitOp.CreateTag, is GitOp.DeleteTag, is GitOp.RevertCommit,
            is GitOp.SetRemote,
            -> error("the git panel offers no $op on GitHub")
        }
    }

    override fun watchRepo(repoRoot: String): Flow<Unit> = emptyFlow()

    private suspend fun repository(root: String): Repository =
        checkNotNull(GitHubPlace.of(root)?.let { gitHub.repository(it.name) }) { "$root is not connected here" }
}

private fun changesIn(copy: WorkingCopy): List<GitChange> {
    fun kindOf(path: String, gone: Boolean, new: ChangeKind) = when {
        gone -> ChangeKind.DELETED
        path in copy.files -> ChangeKind.MODIFIED
        else -> new
    }
    val staged = copy.staged.map { (path, edit) -> GitChange(path, kindOf(path, edit.text == null, ChangeKind.ADDED), staged = true) }
    val edited = copy.edited.map { (path, edit) ->
        val kind = if (path in copy.conflicts) ChangeKind.CONFLICTED else kindOf(path, edit.text == null, ChangeKind.UNTRACKED)
        GitChange(path, kind, staged = false)
    }
    return (staged + edited).sortedBy(GitChange::path)
}

/** Git for a project where it is: GitHub's for one in a repository there ([gitHub]), git on this computer for any other ([local]). */
internal class GitWhereItIs(private val local: GitBackend?, private val gitHub: GitBackend) : GitBackend {
    private fun of(place: String): GitBackend? = if (isOnGitHub(place)) gitHub else local

    private fun its(root: String): GitBackend = checkNotNull(of(root)) { "no git for $root" }

    override suspend fun findRepoRoot(directory: String): String? = of(directory)?.findRepoRoot(directory)

    override suspend fun snapshot(repoRoot: String, projectDir: String, commitLimit: Int): GitRepoSnapshot =
        its(repoRoot).snapshot(repoRoot, projectDir, commitLimit)

    override suspend fun readFile(repoRoot: String, repoRelativePath: String, revision: String?): String? =
        its(repoRoot).readFile(repoRoot, repoRelativePath, revision)

    override suspend fun commitFiles(repoRoot: String, hash: String): List<GitCommitFile> = its(repoRoot).commitFiles(repoRoot, hash)

    override suspend fun run(repoRoot: String, op: GitOp): GitActionResult = its(repoRoot).run(repoRoot, op)

    override fun watchRepo(repoRoot: String): Flow<Unit> = its(repoRoot).watchRepo(repoRoot)
}
