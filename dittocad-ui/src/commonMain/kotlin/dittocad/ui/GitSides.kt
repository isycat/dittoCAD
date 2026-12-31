package dittocad.ui

/** What [change] changes from the last commit; of a file with a side to choose, from the other side to this one. */
internal suspend fun GitController.changedIn(repo: ActiveGitProject, change: GitChange): List<CadPropertyChange> {
    suspend fun read(path: String, revision: String?) = backend?.readFile(repo.repoRoot, path, revision)
    val onGitHub = isOnGitHub(repo.repoRoot)
    val reverting = snapshot?.reverting == true
    if (change.kind == ChangeKind.CONFLICTED && (onGitHub || snapshot?.unfinished == true)) {
        val theirs = read(change.path, if (reverting) THEIRS_REVERTED else THEIRS_MERGED)
        // Git on this computer writes both sides into the file, so this side is read from its commit.
        return CadGitMapper.diffCadYaml(theirs, read(change.path, if (onGitHub) null else "HEAD"))
    }
    val before = if (change.kind == ChangeKind.UNTRACKED) null else read(change.oldPath ?: change.path, "HEAD")
    return CadGitMapper.diffCadYaml(before, if (change.kind == ChangeKind.DELETED) null else read(change.path, null))
}

/** Git's name for the commit merged in while a merge is not finished. */
internal const val THEIRS_MERGED = "MERGE_HEAD"

/** The same while a revert is not finished: the files as they were before the commit taken back. */
internal const val THEIRS_REVERTED = "REVERT_HEAD^"
