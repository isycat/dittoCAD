package dittocad.ui

import dittocad.model.document.AssemblyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId
import dittocad.model.document.PartId

/** The three tabs inside the bottom-left docked CAD Git panel. */
enum class GitTab {
    CHANGES,
    BRANCHES,
    HISTORY,
}

/** How a file in the working tree, index, or a commit changed. */
enum class ChangeKind {
    MODIFIED,
    ADDED,
    DELETED,
    RENAMED,
    UNTRACKED,
    CONFLICTED,
}

/** What kind of CAD entity a project-relative file path stands for. */
enum class CadItemKind {
    PROJECT,
    ASSEMBLY,
    PART,
    ELEMENT,
    OTHER,
}

/** One entry reported by `git status`, staged or unstaged. */
data class GitChange(val path: String, val kind: ChangeKind, val staged: Boolean, val oldPath: String? = null)

/** A repository path translated into CAD-semantic terms against the open document, with slug fallback. */
data class CadGitItem(
    val path: String,
    val kind: CadItemKind,
    val displayName: String,
    val parentPath: String? = null,
    val partId: PartId? = null,
    val assemblyId: AssemblyId? = null,
    val elementId: ElementId? = null,
    val featureId: FeatureId? = null,
)

/** Whether a CAD YAML attribute was added, removed, or modified. */
enum class PropertyChangeKind {
    ADDED,
    REMOVED,
    MODIFIED,
}

/** One attribute-level difference between two versions of a `.dittocad` YAML file. */
data class CadPropertyChange(val key: String, val before: String?, val after: String?, val kind: PropertyChangeKind)

/** A local or remote Git branch. */
data class GitBranch(
    val name: String,
    val isCurrent: Boolean,
    val isRemote: Boolean,
    val upstream: String? = null,
    val ahead: Int = 0,
    val behind: Int = 0,
    val tipHash: String = "",
)

/** A Git tag pointing to a revision. */
data class GitTag(val name: String, val hash: String, val dateIso: String = "")

/** What kind of ref decorates a commit in the log. */
enum class GitRefKind {
    HEAD,
    LOCAL_BRANCH,
    REMOTE_BRANCH,
    TAG,
}

/** One ref badge decorating a commit. */
data class GitRef(val name: String, val kind: GitRefKind)

/** One commit entry in the paged log. */
data class GitCommit(
    val hash: String,
    val shortHash: String,
    val parents: List<String>,
    val author: String,
    val dateIso: String,
    val subject: String,
    val refs: List<GitRef> = emptyList(),
)

/** One changed file inside a historical commit. */
data class GitCommitFile(val path: String, val kind: ChangeKind, val oldPath: String? = null)

/** Immutable snapshot of the open project's Git repository state. */
data class GitRepoSnapshot(
    val repoRoot: String,
    val projectSubdir: String,
    val branch: String?,
    val detachedHash: String?,
    val upstream: String?,
    val remoteUrl: String?,
    val ahead: Int,
    val behind: Int,
    val merging: Boolean,
    val changes: List<GitChange>,
    val branches: List<GitBranch>,
    val tags: List<GitTag>,
    val commits: List<GitCommit>,
    val hasMoreCommits: Boolean,
    /** The repository's name where the project is in one on GitHub itself, worked on without git: a commit is there at once. */
    val onGitHub: String? = null,
    /** Whether [commits] were read; on GitHub that needs access. */
    val historyRead: Boolean = true,
    /** Whether [branches] and [tags] were read, as [historyRead] says of the commits. */
    val branchesRead: Boolean = true,
    /** Whether a revert waits for a side to be chosen, or for its commit, as [merging] says of a merge. */
    val reverting: Boolean = false,
    /** The branch that is neither renamed nor deleted, which GitHub allows its owners alone; null where every one is. */
    val mainBranch: String? = null,
) {
    /** Whether a merge or a revert waits for the commit that finishes it. */
    val unfinished: Boolean get() = merging || reverting
}

/** Outcome of a mutating Git operation. */
sealed interface GitActionResult {
    data class Ok(val message: String? = null) : GitActionResult

    data class Failed(val reason: String, val signedOut: Boolean = false) : GitActionResult
}

/** Which side to keep when resolving a conflict on a project file. */
enum class ConflictResolution {
    OURS,
    THEIRS,
}

/** What to do with unsaved or uncommitted changes before switching branches. */
enum class DirtySwitchChoice {
    SAVE_AND_SWITCH,
    STASH_AND_SWITCH,
    DISCARD_AND_SWITCH,
}

/** One directed curve segment between lanes in the commit graph. */
data class GraphEdge(val fromLane: Int, val toLane: Int, val colorIndex: Int)

/** Topological lane layout for one commit row in the History Canvas graph. */
data class GraphRow(
    val commit: GitCommit,
    val lane: Int,
    val colorIndex: Int,
    val activeLanes: List<Int>,
    val incomingEdges: List<GraphEdge>,
    val outgoingEdges: List<GraphEdge>,
    val laneCount: Int,
)

/** An open dittoCAD project directory confirmed to reside inside a Git repository. */
data class ActiveGitProject(val rootFile: String, val projectDir: String, val rootFileName: String, val repoRoot: String)
