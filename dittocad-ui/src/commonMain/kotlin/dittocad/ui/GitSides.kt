package dittocad.ui

/** What [change] changes from the last commit; of a file with a side to choose, from the other side to this one. */
internal suspend fun GitController.changedIn(repo: ActiveGitProject, change: GitChange): List<CadPropertyChange> {
    suspend fun read(path: String, revision: String?) = backend?.readFile(repo.repoRoot, path, revision)
    val theirs = if (change.kind == ChangeKind.CONFLICTED) read(change.path, THEIRS) else null
    if (theirs != null) {
        // Git on this computer writes both sides into the file, so this side is read from its commit.
        return CadGitMapper.diffCadYaml(theirs, read(change.path, if (isOnGitHub(repo.repoRoot)) null else "HEAD"))
    }
    val before = if (change.kind == ChangeKind.UNTRACKED) null else read(change.oldPath ?: change.path, "HEAD")
    return CadGitMapper.diffCadYaml(before, if (change.kind == ChangeKind.DELETED) null else read(change.path, null))
}

/** Git's name for the commit merged in while a merge is not finished. */
internal const val THEIRS = "MERGE_HEAD"
