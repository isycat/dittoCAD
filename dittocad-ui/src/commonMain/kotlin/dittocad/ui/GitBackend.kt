package dittocad.ui

import kotlinx.coroutines.flow.Flow

/** Mutating Git operations executed by [GitBackend.run] off the UI thread. */
sealed interface GitOp {
    data class Stage(val paths: List<String>) : GitOp

    data class Unstage(val paths: List<String>) : GitOp

    data class Discard(val paths: List<String>, val untracked: List<String>) : GitOp

    data class Commit(val message: String) : GitOp

    data class SwitchBranch(val branch: String) : GitOp

    data class CheckoutRemoteBranch(val remoteBranch: String) : GitOp

    data class CreateBranch(val name: String, val startPoint: String? = null, val checkout: Boolean = true) : GitOp

    data class DeleteBranch(val name: String, val force: Boolean = false) : GitOp

    data class RenameBranch(val oldName: String, val newName: String) : GitOp

    data class MergeBranch(val branch: String) : GitOp

    data object AbortMerge : GitOp

    data object AbortRevert : GitOp

    data class ResolveConflict(val path: String, val resolution: ConflictResolution) : GitOp

    data class Stash(val message: String? = null) : GitOp

    data class CreateTag(val name: String, val target: String? = null) : GitOp

    data class DeleteTag(val name: String) : GitOp

    data class RevertCommit(val hash: String) : GitOp

    data object Fetch : GitOp

    data object Pull : GitOp

    data object Push : GitOp

    data class SetRemote(val url: String) : GitOp
}

/**
 * Platform-neutral Git backend for CAD projects. Desktop implements this over the `git` CLI off the UI thread;
 * the browser passes `null` so the Git plugin stays inactive there.
 */
interface GitBackend {
    /** Canonical Git repository root containing [directory], or `null` if [directory] is not inside a Git repository. */
    suspend fun findRepoRoot(directory: String): String?

    /** Reads the current status, branches, tags, and up to [commitLimit] commits for [repoRoot]. */
    suspend fun snapshot(repoRoot: String, projectDir: String, commitLimit: Int): GitRepoSnapshot

    /** Reads [repoRelativePath] at Git [revision] (for example `HEAD` or a commit SHA), or from the working tree when `null`. */
    suspend fun readFile(repoRoot: String, repoRelativePath: String, revision: String? = null): String?

    /** Files changed by commit [hash]. */
    suspend fun commitFiles(repoRoot: String, hash: String): List<GitCommitFile>

    /** Executes mutating operation [op] against [repoRoot]. */
    suspend fun run(repoRoot: String, op: GitOp): GitActionResult

    /** Emits settled refresh signals whenever `.git` state (`HEAD`, `index`, `MERGE_HEAD`, refs) changes. */
    fun watchRepo(repoRoot: String): Flow<Unit>
}
