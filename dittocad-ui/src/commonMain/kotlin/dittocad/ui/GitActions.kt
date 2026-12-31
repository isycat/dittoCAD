package dittocad.ui

/** Runs a mutating [GitOp] off the UI thread, refreshes state, and optionally reloads open project sessions. */
fun GitController.performOp(op: GitOp, reloadAfter: Boolean = false, onSuccess: () -> Unit = {}) {
    pendingDialog = null
    enqueue {
        val repo = currentProject() ?: return@enqueue
        busy = true
        problem = null
        try {
            // What is open and unsaved is a side of its own when GitHub's changes come in: it is saved first, never lost.
            if (op == GitOp.Pull && isOnGitHub(repo.repoRoot) && !saveAll(workspace.files, dirtySessionsIn(repo.repoRoot))) return@enqueue
            when (val result = backend?.run(repo.repoRoot, op)) {
                is GitActionResult.Ok -> onSuccess()
                is GitActionResult.Failed -> failed(repo, result) { performOp(op, reloadAfter, onSuccess) }
                null -> Unit
            }
            runRefresh()
            if (reloadAfter) reloadOpen(repo.repoRoot)
        } finally {
            busy = false
        }
    }
}

/** Says why [result] was not done; where GitHub asks who is there first, it is asked, and then [again] does it. */
private fun GitController.failed(repo: ActiveGitProject, result: GitActionResult.Failed, again: () -> Unit) {
    if (result.signedOut) {
        pendingDialog = GitDialogState.SignIn(repo.repoRoot, again)
    } else {
        problem = if (isOnGitHub(repo.repoRoot)) result.reason else Language.spoken.gitActionFailed(result.reason)
    }
}

/** Stages or unstages all eligible changes in the active snapshot. */
fun GitController.stageAllChanges(stage: Boolean) {
    val paths = snapshot?.changes.orEmpty()
        .filter { if (stage) !it.staged && it.kind != ChangeKind.CONFLICTED else it.staged }
        .map { it.path }
        .distinct()
    if (paths.isNotEmpty()) performOp(if (stage) GitOp.Stage(paths) else GitOp.Unstage(paths))
}

/** Validates and commits staged changes with [message]. */
fun GitController.commitStaged(message: String = commitDraft) {
    val trimmed = message.trim()
    if (trimmed.isEmpty()) {
        problem = Language.spoken.gitCommitNeedsMessage()
        return
    }
    if (snapshot?.changes.orEmpty().none { it.staged }) {
        problem = Language.spoken.gitCommitNeedsStaged()
        return
    }
    performOp(GitOp.Commit(trimmed)) { commitDraft = "" }
}

/** Saves [session] to disk, stages changes if none are staged yet, and commits when a message is entered. */
fun GitController.saveAndCommit(session: Session) {
    val trimmed = commitDraft.trim()
    enqueue {
        val repo = currentProject() ?: return@enqueue
        busy = true
        problem = null
        try {
            if (!saveAll(workspace.files, listOf(session))) return@enqueue
            runRefresh()
            if (trimmed.isEmpty()) {
                problem = Language.spoken.gitCommitNeedsMessage()
                return@enqueue
            }
            if (!stageIfEmpty(repo)) return@enqueue
            when (val committed = backend?.run(repo.repoRoot, GitOp.Commit(trimmed))) {
                is GitActionResult.Ok -> commitDraft = ""
                is GitActionResult.Failed -> failed(repo, committed) { commitStaged(trimmed) }
                null -> Unit
            }
            runRefresh()
        } finally {
            busy = false
        }
    }
}

/** Switches to [branch] when clean, or opens [GitDialogState.DirtySwitch] when unsaved or uncommitted edits exist. */
fun GitController.requestSwitchBranch(branch: String, isRemote: Boolean = false) {
    val repo = currentProject() ?: return
    val hasDirty = dirtySessionsIn(repo.repoRoot).isNotEmpty() || snapshot?.changes.orEmpty().isNotEmpty()
    if (hasDirty) {
        pendingDialog = GitDialogState.DirtySwitch(branch, isRemote)
    } else {
        val op = if (isRemote) GitOp.CheckoutRemoteBranch(branch) else GitOp.SwitchBranch(branch)
        performOp(op, reloadAfter = true)
    }
}

/** Resolves dirty state according to [choice], switches to [branch], and reloads open project sessions. */
fun GitController.confirmDirtySwitch(branch: String, isRemote: Boolean, choice: DirtySwitchChoice) {
    pendingDialog = null
    enqueue {
        val repo = currentProject() ?: return@enqueue
        val activeBackend = backend ?: return@enqueue
        busy = true
        problem = null
        try {
            if (!prepareForSwitch(repo, activeBackend, choice)) return@enqueue
            val switchOp = if (isRemote) GitOp.CheckoutRemoteBranch(branch) else GitOp.SwitchBranch(branch)
            when (val switched = activeBackend.run(repo.repoRoot, switchOp)) {
                is GitActionResult.Failed -> problem = Language.spoken.gitActionFailed(switched.reason)
                is GitActionResult.Ok -> Unit
            }
            runRefresh()
            reloadOpen(repo.repoRoot)
        } finally {
            busy = false
        }
    }
}

/** Validates [rawUrl] via [ProjectGit.parseRemote] and configures the `origin` remote. */
fun GitController.saveRemote(rawUrl: String) {
    val parsed = ProjectGit.parseRemote(rawUrl) as? RemoteInput.Valid ?: run {
        problem = Language.spoken.gitRemoteInvalid()
        return
    }
    performOp(GitOp.SetRemote(parsed.url))
}

/** Toggles expansion of the inline CAD YAML property diff for working-tree [change]. */
fun GitController.toggleChangeDiff(change: GitChange) {
    if (expandedDiffPath == change.path) {
        expandedDiffPath = null
        return
    }
    expandedDiffPath = change.path
    val key = GitController.worktreeDiffKey(change.path)
    if (key in diffsByKey || loadingKeys[key] == true) return
    val repo = currentProject() ?: return
    loadingKeys[key] = true
    enqueue {
        try {
            val headPath = change.oldPath ?: change.path
            val before = if (change.kind == ChangeKind.UNTRACKED) null else backend?.readFile(repo.repoRoot, headPath, "HEAD")
            val after = if (change.kind == ChangeKind.DELETED) null else backend?.readFile(repo.repoRoot, change.path, null)
            cacheDiff(key, CadGitMapper.diffCadYaml(before, after))
        } finally {
            loadingKeys.remove(key)
        }
    }
}

/** Toggles selection of commit [hash] in History and lazily loads its changed files (cached per SHA). */
fun GitController.toggleCommit(hash: String) {
    if (selectedCommitHash == hash) {
        selectedCommitHash = null
        expandedCommitFile = null
        return
    }
    selectedCommitHash = hash
    expandedCommitFile = null
    if (hash in commitFilesBySha || loadingKeys[hash] == true) return
    val repo = currentProject() ?: return
    loadingKeys[hash] = true
    enqueue {
        try {
            cacheCommitFiles(hash, backend?.commitFiles(repo.repoRoot, hash).orEmpty())
        } finally {
            loadingKeys.remove(hash)
        }
    }
}

/** Toggles inline CAD YAML diff for [file] inside historical [commit], or selects [item] in [session]'s viewport. */
fun GitController.toggleCommitFileDiff(commit: GitCommit, file: GitCommitFile) {
    val pair = commit.hash to file.path
    if (expandedCommitFile == pair) {
        expandedCommitFile = null
        return
    }
    expandedCommitFile = pair
    val key = GitController.commitDiffKey(commit.hash, file.path)
    if (key in diffsByKey || loadingKeys[key] == true) return
    val repo = currentProject() ?: return
    loadingKeys[key] = true
    enqueue {
        try {
            val parent = commit.parents.firstOrNull()
            val before = if (parent != null && file.kind != ChangeKind.ADDED) {
                backend?.readFile(repo.repoRoot, file.oldPath ?: file.path, parent)
            } else {
                null
            }
            val after = if (file.kind != ChangeKind.DELETED) backend?.readFile(repo.repoRoot, file.path, commit.hash) else null
            cacheDiff(key, CadGitMapper.diffCadYaml(before, after))
        } finally {
            loadingKeys.remove(key)
        }
    }
}

private suspend fun GitController.stageIfEmpty(repo: ActiveGitProject): Boolean {
    val current = snapshot?.changes.orEmpty()
    if (current.any { it.staged }) return true
    val toStage = current.filter { !it.staged && it.kind != ChangeKind.CONFLICTED }.map { it.path }.distinct()
    if (toStage.isEmpty()) return true
    return runStep { backend?.run(repo.repoRoot, GitOp.Stage(toStage)) ?: GitActionResult.Ok() }
}

private suspend fun GitController.prepareForSwitch(repo: ActiveGitProject, activeBackend: GitBackend, choice: DirtySwitchChoice): Boolean {
    val files = workspace.files
    val dirty = dirtySessionsIn(repo.repoRoot)
    return when (choice) {
        DirtySwitchChoice.SAVE_AND_SWITCH -> saveAll(files, dirty)
        DirtySwitchChoice.STASH_AND_SWITCH -> saveAll(files, dirty) && runStep {
            activeBackend.run(repo.repoRoot, GitOp.Stash(GitController.AUTO_STASH_MESSAGE))
        }
        DirtySwitchChoice.DISCARD_AND_SWITCH -> runStep {
            val changes = snapshot?.changes.orEmpty()
            val tracked = changes.filter { it.kind != ChangeKind.UNTRACKED }.map { it.path }.distinct()
            val untracked = changes.filter { it.kind == ChangeKind.UNTRACKED }.map { it.path }.distinct()
            activeBackend.run(repo.repoRoot, GitOp.Discard(tracked, untracked))
        }
    }
}

private suspend fun GitController.runStep(block: suspend () -> GitActionResult): Boolean = when (val result = block()) {
    is GitActionResult.Ok -> true
    is GitActionResult.Failed -> {
        problem = Language.spoken.gitActionFailed(result.reason)
        false
    }
}

private suspend fun GitController.saveAll(files: PartFiles?, sessions: List<Session>): Boolean {
    if (files == null) return true
    for (session in sessions) {
        try {
            files.saveNow(session)
        } catch (failed: FileFailure) {
            problem = failed.message.orEmpty()
            return false
        }
    }
    return true
}

private suspend fun GitController.reloadOpen(repoRoot: String) {
    val failure = workspace.files?.reloadOpenProjects(repoRoot)
    if (failure != null) problem = Language.spoken.gitReloadFailed(failure)
}

private fun GitController.currentProject(): ActiveGitProject? = activeProject ?: activeForFront()

private fun GitController.dirtySessionsIn(repoRoot: String): List<Session> {
    val prefix = repoRoot.replace('\\', '/').trimEnd('/').lowercase() + "/"
    return workspace.documents.filter { session ->
        if (!session.dirty) return@filter false
        if (activeFor(session)?.repoRoot?.let { samePath(it, repoRoot) } == true) return@filter true
        val rootFile = workspace.files?.projectRootOf(session.place) ?: return@filter false
        rootFile.replace('\\', '/').lowercase().startsWith(prefix)
    }
}
