package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Modal dialogs opened by the Git panel, rendered in [DittoLayers]. */
sealed interface GitDialogState {
    data class DirtySwitch(val branch: String, val isRemote: Boolean) : GitDialogState

    data class NewBranch(val startPoint: String?) : GitDialogState

    data class RenameBranch(val oldName: String) : GitDialogState

    data class DeleteBranch(val name: String) : GitDialogState

    data class NewTag(val target: String?) : GitDialogState

    data class DeleteTag(val name: String) : GitDialogState

    data class DiscardConfirm(val item: CadGitItem, val change: GitChange) : GitDialogState

    data class RevertConfirm(val commit: GitCommit) : GitDialogState

    /** Access to the repository at [repoRoot] is asked of GitHub again, and then [again] does what needed it. */
    data class SignIn(val repoRoot: String, val again: () -> Unit) : GitDialogState

    /** Whether to let go of the [repository] on GitHub, with [uncommitted] changes in its copy here. */
    data class Disconnect(val repository: String, val uncommitted: Int) : GitDialogState

    data class AddRemote(val currentUrl: String?) : GitDialogState
}

/**
 * Coordinates in-app Git state, bounded per-SHA diff and commit-file caches, conflated refreshes, and safe reload of
 * open project sessions for [workspace]. Active only for dittoCAD project directories inside a Git repository
 * (Decision 16), never for standalone `.dittocad` files or non-Git projects.
 */
class GitController(internal val workspace: Workspace, internal val backend: GitBackend?) {
    /** Currently active tab inside the bottom-left Git panel. */
    var selectedTab: GitTab by mutableStateOf(GitTab.CHANGES)

    /** Latest immutable snapshot of the active Git project, or null when inactive or still loading. */
    var snapshot: GitRepoSnapshot? by mutableStateOf(null)
        internal set

    /** Whether a Git mutation or refresh is currently running off the UI thread. */
    var busy: Boolean by mutableStateOf(false)
        internal set

    /** Latest problem message shown in the panel's status banner until dismissed or cleared by a successful op. */
    var problem: String? by mutableStateOf(null)

    /** Draft commit message held in the Changes tab. */
    var commitDraft: String by mutableStateOf("")

    /** Number of commits currently loaded in the History tab; grows in pages on "Load more". */
    var commitPage: Int by mutableIntStateOf(COMMIT_PAGE)
        internal set

    /** Commit hash currently expanded in the History tab, or null. */
    var selectedCommitHash: String? by mutableStateOf(null)
        internal set

    /** Repository-relative path whose inline CAD YAML diff is currently expanded in the Changes tab, or null. */
    var expandedDiffPath: String? by mutableStateOf(null)
        internal set

    /** `(hash, path)` currently expanded for inline CAD YAML diff inside the History tab, or null. */
    var expandedCommitFile: Pair<String, String>? by mutableStateOf(null)
        internal set

    /** Active modal confirmation or input dialog opened from the Git panel, or null. */
    var pendingDialog: GitDialogState? by mutableStateOf(null)

    /** Per-SHA cache of changed files inside historical commits (bounded). */
    val commitFilesBySha = mutableStateMapOf<String, List<GitCommitFile>>()

    /** Per-key cache of parsed CAD YAML property diffs (bounded). */
    val diffsByKey = mutableStateMapOf<String, List<CadPropertyChange>>()

    /** Keys whose diff or commit-file lookup is currently in flight. */
    val loadingKeys = mutableStateMapOf<String, Boolean>()

    /** Count of snapshots loaded, for counted work tests. */
    internal var snapshotsLoaded: Int = 0
        private set

    private sealed interface RepoLookup {
        data class Found(val repoRoot: String) : RepoLookup

        data object None : RepoLookup
    }

    private val repoByRootFile = mutableStateMapOf<String, RepoLookup>()
    private val commitFileOrder = ArrayDeque<String>()
    private val diffKeyOrder = ArrayDeque<String>()
    private val refreshes = Channel<Unit>(Channel.CONFLATED)
    private val actions = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    internal var activeProject: ActiveGitProject? = null

    /**
     * Returns the confirmed [ActiveGitProject] for [session] if [session] is a dittoCAD project (or piece of one)
     * inside a Git repository; returns `null` for standalone files, non-Git projects, or web builds.
     */
    fun activeFor(session: Session?): ActiveGitProject? {
        if (backend == null || session == null) return null
        val rootFile = workspace.files?.projectRootOf(session.place) ?: return null
        val found = repoByRootFile[rootFile] as? RepoLookup.Found ?: return null
        return ActiveGitProject(rootFile, directoryOf(rootFile), fileNameOfPath(rootFile), found.repoRoot)
    }

    /** Active Git project for the document currently in front (part or drawing tab), or `null`. */
    fun activeForFront(): ActiveGitProject? = activeFor(workspace.document)

    /** Notifies Git that project [rootFile] was saved on disk, refreshing status immediately. */
    fun onProjectSaved(rootFile: String) {
        if (backend == null) return
        if (repoByRootFile[rootFile] == RepoLookup.None) repoByRootFile.remove(rootFile)
        val active = activeProject
        if (active != null && samePath(active.rootFile, rootFile)) {
            requestRefresh()
        } else {
            enqueue { activateSavedRoot(rootFile) }
        }
    }

    /** Schedules a coalesced latest-wins refresh of the active repository snapshot. */
    fun requestRefresh() {
        if (backend != null) refreshes.trySend(Unit)
    }

    /** Runs the reactive project detector, `.git` watcher, refresh loop, and action worker while the window is open. */
    suspend fun serve() {
        if (backend == null) return
        coroutineScope {
            launch { for (action in actions) action() }
            launch {
                while (isActive) {
                    refreshes.receive()
                    runRefresh()
                }
            }
            snapshotFlow {
                workspace.document?.place?.let { workspace.files?.projectRootOf(it) }
            }.distinctUntilChanged().collectLatest { rootFile -> observeRoot(rootFile) }
        }
    }

    /** Resolves and refreshes the repository state directly for [session], useful in headless tests. */
    internal suspend fun syncNow(session: Session? = workspace.document) {
        if (backend == null || session == null) return
        val rootFile = workspace.files?.projectRootOf(session.place)
        val repoRoot = rootFile?.let { resolveRoot(it) }
        if (rootFile == null || repoRoot == null) {
            activeProject = null
            snapshot = null
            return
        }
        activeProject = ActiveGitProject(rootFile, directoryOf(rootFile), fileNameOfPath(rootFile), repoRoot)
        runRefresh()
    }

    internal suspend fun runRefresh() {
        val activeBackend = backend ?: return
        val repo = activeProject ?: activeForFront() ?: return
        snapshot = activeBackend.snapshot(repo.repoRoot, repo.projectDir, commitPage)
        snapshotsLoaded++
        invalidateWorktreeDiffs()
        refreshExpandedDiff(repo)
    }

    internal fun enqueue(block: suspend () -> Unit) {
        actions.trySend(block)
    }

    internal fun cacheCommitFiles(sha: String, files: List<GitCommitFile>) {
        if (sha !in commitFilesBySha) {
            commitFileOrder.addLast(sha)
            while (commitFileOrder.size > commitPage) commitFilesBySha.remove(commitFileOrder.removeFirst())
        }
        commitFilesBySha[sha] = files
    }

    internal fun cacheDiff(key: String, changes: List<CadPropertyChange>) {
        if (key !in diffsByKey) {
            diffKeyOrder.addLast(key)
            while (diffKeyOrder.size > commitPage) diffsByKey.remove(diffKeyOrder.removeFirst())
        }
        diffsByKey[key] = changes
    }

    private suspend fun observeRoot(rootFile: String?) {
        val repoRoot = rootFile?.let { resolveRoot(it) }
        if (rootFile == null || repoRoot == null) {
            activeProject = null
            snapshot = null
            if (rootFile == null) problem = null
            return
        }
        activeProject = ActiveGitProject(rootFile, directoryOf(rootFile), fileNameOfPath(rootFile), repoRoot)
        commitPage = COMMIT_PAGE
        selectedCommitHash = null
        expandedDiffPath = null
        expandedCommitFile = null
        commitFilesBySha.clear()
        commitFileOrder.clear()
        diffsByKey.clear()
        diffKeyOrder.clear()
        problem = null
        runRefresh()
        backend?.watchRepo(repoRoot)?.collect { requestRefresh() }
    }

    private suspend fun activateSavedRoot(rootFile: String) {
        val resolved = resolveRoot(rootFile) ?: return
        if (activeProject?.rootFile?.let { samePath(it, rootFile) } == true) return
        val frontRoot = workspace.document?.place?.let { workspace.files?.projectRootOf(it) } ?: return
        if (samePath(frontRoot, rootFile)) {
            activeProject = ActiveGitProject(rootFile, directoryOf(rootFile), fileNameOfPath(rootFile), resolved)
            runRefresh()
        }
    }

    private suspend fun resolveRoot(rootFile: String): String? {
        when (val cached = repoByRootFile[rootFile]) {
            is RepoLookup.Found -> return cached.repoRoot
            RepoLookup.None -> return null
            null -> Unit
        }
        val found = backend?.findRepoRoot(directoryOf(rootFile))
        repoByRootFile[rootFile] = found?.let(RepoLookup::Found) ?: RepoLookup.None
        return found
    }

    private fun invalidateWorktreeDiffs() {
        val stale = diffsByKey.keys.filter { it.startsWith(WORKTREE_DIFF_PREFIX) }
        stale.forEach {
            diffsByKey.remove(it)
            diffKeyOrder.remove(it)
        }
    }

    private suspend fun refreshExpandedDiff(repo: ActiveGitProject) {
        val openPath = expandedDiffPath ?: return
        val change = snapshot?.changes?.firstOrNull { it.path == openPath } ?: run {
            expandedDiffPath = null
            return
        }
        val headPath = change.oldPath ?: change.path
        val before = if (change.kind == ChangeKind.UNTRACKED) null else backend?.readFile(repo.repoRoot, headPath, "HEAD")
        val after = if (change.kind == ChangeKind.DELETED) null else backend?.readFile(repo.repoRoot, change.path, null)
        cacheDiff(worktreeDiffKey(openPath), CadGitMapper.diffCadYaml(before, after))
    }

    companion object {
        internal const val COMMIT_PAGE = 50
        private const val WORKTREE_DIFF_PREFIX = "wt:"
        internal const val AUTO_STASH_MESSAGE = "dittocad-auto-stash"

        internal fun worktreeDiffKey(path: String): String = "$WORKTREE_DIFF_PREFIX$path"

        internal fun commitDiffKey(hash: String, path: String): String = "$hash:$path"

        internal fun isValidRefName(name: String): Boolean {
            if (name.isEmpty() || name.any(Char::isWhitespace)) return false
            val badEdge = name.startsWith("-") || name.startsWith(".") || name.endsWith(".") || name.endsWith("/")
            return !badEdge && ".." !in name && "@{" !in name && name.none { it in INVALID_REF_CHARS }
        }

        private val INVALID_REF_CHARS = setOf('~', '^', ':', '?', '*', '[', '\\')
    }
}

private fun directoryOf(filePath: String): String {
    val norm = filePath.replace('\\', '/')
    val slash = norm.lastIndexOf('/')
    return if (slash <= 0) norm else filePath.substring(0, slash)
}

private fun fileNameOfPath(filePath: String): String = filePath.replace('\\', '/').substringAfterLast('/')

internal fun samePath(a: String, b: String): Boolean = a.replace('\\', '/').equals(b.replace('\\', '/'), ignoreCase = true)
