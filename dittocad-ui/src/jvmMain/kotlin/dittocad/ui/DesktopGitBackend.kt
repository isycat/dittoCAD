package dittocad.ui

import dittocad.exchange.fileText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import java.nio.file.WatchKey
import java.nio.file.WatchService
import kotlin.time.Duration.Companion.milliseconds

/**
 * Desktop Git backend built over the `git` CLI via [ProcessBuilder], running strictly off the UI thread
 * ([offWindowFiles]) with non-interactive prompting disabled (`GIT_TERMINAL_PROMPT=0`) and raw UTF-8 paths
 * (`-c core.quotepath=false`).
 */
class DesktopGitBackend(private val git: String = "git") : GitBackend {
    override suspend fun findRepoRoot(directory: String): String? = withContext(offWindowFiles) {
        val dir = File(directory)
        if (!dir.isDirectory) return@withContext null
        val canonicalDir = runCatching { dir.canonicalFile }.getOrDefault(dir.absoluteFile)
        val result = exec(canonicalDir, listOf("rev-parse", "--show-toplevel"))
        if (result.code != 0) return@withContext null
        val raw = result.stdout.trim().takeIf { it.isNotEmpty() } ?: return@withContext null
        val repoRoot = runCatching { File(raw).canonicalFile }.getOrDefault(File(raw).absoluteFile)
        val subdir = computeSubdir(repoRoot, canonicalDir)
        if (subdir.isNotEmpty() && exec(repoRoot, listOf("check-ignore", "-q", "--", subdir)).code == 0) {
            return@withContext null
        }
        repoRoot.path
    }

    override suspend fun snapshot(repoRoot: String, projectDir: String, commitLimit: Int): GitRepoSnapshot = withContext(offWindowFiles) {
        val rootFile = File(repoRoot).canonicalFile
        val projectSubdir = computeSubdir(rootFile, File(projectDir).canonicalFile)
        val statusResult = exec(rootFile, listOf("status", "--porcelain=v2", "--branch", "--untracked-files=all", "-z"))
        val parsedStatus = parseStatusV2(if (statusResult.code == 0) statusResult.stdout else "")
        suspend fun stands(head: String) = exec(rootFile, listOf("rev-parse", "-q", "--verify", head)).code == 0
        val remoteUrl = exec(rootFile, listOf("remote", "get-url", ORIGIN))
            .takeIf { it.code == 0 }?.stdout?.trim()?.ifEmpty { null }
        val branches = readBranches(rootFile)
        val remoteNames = branches.filter { it.isRemote }.mapTo(LinkedHashSet()) { it.name }
        val tags = readTags(rootFile)
        val (commits, hasMore) = readCommits(rootFile, commitLimit.coerceAtLeast(1), remoteNames)
        GitRepoSnapshot(
            repoRoot = rootFile.path,
            projectSubdir = projectSubdir,
            branch = parsedStatus.branch,
            detachedHash = parsedStatus.detachedHash,
            upstream = parsedStatus.upstream,
            remoteUrl = remoteUrl,
            ahead = parsedStatus.ahead,
            behind = parsedStatus.behind,
            merging = stands("MERGE_HEAD"),
            reverting = stands("REVERT_HEAD"),
            changes = parsedStatus.changes,
            branches = branches,
            tags = tags,
            commits = commits,
            hasMoreCommits = hasMore,
        )
    }

    override suspend fun readFile(repoRoot: String, repoRelativePath: String, revision: String?): String? = withContext(offWindowFiles) {
        if (revision == null) {
            val file = resolveInside(File(repoRoot), repoRelativePath) ?: return@withContext null
            if (!file.isFile) return@withContext null
            runCatching { fileText(file.readBytes()) }.getOrNull()
        } else {
            val normalized = repoRelativePath.replace('\\', '/')
            val result = exec(File(repoRoot), listOf("show", "$revision:$normalized"))
            if (result.code == 0) result.stdout else null
        }
    }

    override suspend fun commitFiles(repoRoot: String, hash: String): List<GitCommitFile> = withContext(offWindowFiles) {
        val result = exec(File(repoRoot), listOf("diff-tree", "--no-commit-id", "--name-status", "-r", "-M", "--root", "-z", hash))
        if (result.code != 0) return@withContext emptyList()
        parseCommitFiles(result.stdout)
    }

    override suspend fun run(repoRoot: String, op: GitOp): GitActionResult = withContext(offWindowFiles) {
        val root = File(repoRoot)
        when (op) {
            is GitOp.Stage -> if (op.paths.isEmpty()) GitActionResult.Ok() else runAction(root, listOf("add", "--") + op.paths)
            is GitOp.Unstage -> unstage(root, op.paths)
            is GitOp.Discard -> discard(root, op.paths, op.untracked)
            is GitOp.Commit -> runAction(root, listOf("commit", "-m", op.message))
            is GitOp.SwitchBranch -> runAction(root, listOf("checkout", op.branch))
            is GitOp.CheckoutRemoteBranch -> checkoutRemote(root, op.remoteBranch)
            is GitOp.CreateBranch -> {
                val args = if (op.checkout) listOf("checkout", "-b", op.name) else listOf("branch", op.name)
                runAction(root, args + listOfNotNull(op.startPoint))
            }
            is GitOp.DeleteBranch -> runAction(root, listOf("branch", if (op.force) "-D" else "-d", op.name))
            is GitOp.RenameBranch -> runAction(root, listOf("branch", "-m", op.oldName, op.newName))
            is GitOp.MergeBranch -> runAction(root, listOf("merge", "--no-edit", op.branch))
            GitOp.AbortMerge -> runAction(root, listOf("merge", "--abort"))
            GitOp.AbortRevert -> runAction(root, listOf("revert", "--abort"))
            is GitOp.ResolveConflict -> resolveConflict(root, op.path, op.resolution)
            is GitOp.Stash -> runAction(
                root,
                listOf("stash", "push", "--include-untracked") +
                    op.message?.takeIf(String::isNotBlank)?.let { listOf("-m", it) }.orEmpty(),
            )
            is GitOp.CreateTag -> runAction(root, listOf("tag", op.name) + listOfNotNull(op.target))
            is GitOp.DeleteTag -> runAction(root, listOf("tag", "-d", op.name))
            is GitOp.RevertCommit -> runAction(root, listOf("revert", "--no-edit", op.hash))
            GitOp.Fetch -> runAction(root, listOf("fetch", "--prune", "--tags"))
            GitOp.Pull -> runAction(root, listOf("pull", "--no-edit"))
            GitOp.Push -> push(root)
            is GitOp.SetRemote -> setRemote(root, op.url)
        }
    }

    override fun watchRepo(repoRoot: String): Flow<Unit> = watchRepo(repoRoot) {}

    internal fun watchRepo(repoRoot: String, onReady: () -> Unit): Flow<Unit> = callbackFlow {
        val gitDir = resolveGitDir(File(repoRoot)) ?: run {
            close()
            return@callbackFlow
        }
        val service = FileSystems.getDefault().newWatchService()
        val registered = LinkedHashSet<Path>()
        registerGitTree(gitDir, service, registered)
        onReady()
        // Standing background watcher: runs on Dispatchers.IO rather than offWindowFiles so OffWindow.awaitQuiet does not wait on it.
        val watching = launch(Dispatchers.IO) {
            var key = takeWatchKey(service)
            while (isActive && key != null) {
                if (handleWatchKey(key, gitDir, service, registered)) trySend(Unit)
                key = if (key.reset()) takeWatchKey(service) else null
            }
        }
        awaitClose {
            service.close()
            watching.cancel()
        }
    }.debounced()

    private suspend fun unstage(root: File, paths: List<String>): GitActionResult {
        if (paths.isEmpty()) return GitActionResult.Ok()
        val hasHead = exec(root, listOf("rev-parse", "--verify", "HEAD")).code == 0
        return if (hasHead) {
            runAction(root, listOf("reset", "HEAD", "--") + paths)
        } else {
            runAction(root, listOf("rm", "--cached", "-r", "--") + paths)
        }
    }

    private suspend fun discard(root: File, paths: List<String>, untracked: List<String>): GitActionResult {
        if (paths.isNotEmpty()) {
            val res = runAction(root, listOf("checkout", "--") + paths)
            if (res is GitActionResult.Failed) return res
        }
        for (rel in untracked) {
            val target = resolveInside(root, rel) ?: continue
            if (target.exists() && !target.deleteRecursively()) {
                return GitActionResult.Failed("Could not remove $rel")
            }
        }
        return GitActionResult.Ok()
    }

    private suspend fun checkoutRemote(root: File, remoteBranch: String): GitActionResult {
        val local = remoteBranch.substringAfter('/')
        val existsLocally = exec(root, listOf("show-ref", "--verify", "--quiet", "refs/heads/$local")).code == 0
        return if (existsLocally) {
            runAction(root, listOf("checkout", local))
        } else {
            runAction(root, listOf("checkout", "-b", local, "--track", remoteBranch))
        }
    }

    private suspend fun resolveConflict(root: File, path: String, resolution: ConflictResolution): GitActionResult {
        val flag = if (resolution == ConflictResolution.OURS) "--ours" else "--theirs"
        val picked = runAction(root, listOf("checkout", flag, "--", path))
        return if (picked is GitActionResult.Failed) picked else runAction(root, listOf("add", "--", path))
    }

    private suspend fun push(root: File): GitActionResult {
        val hasUpstream = exec(root, listOf("rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{u}")).code == 0
        val branch = if (hasUpstream) {
            null
        } else {
            exec(root, listOf("symbolic-ref", "--short", "HEAD")).takeIf { it.code == 0 }?.stdout?.trim()?.ifEmpty { null }
        }
        return if (branch != null) runAction(root, listOf("push", "-u", ORIGIN, branch)) else runAction(root, listOf("push"))
    }

    private suspend fun setRemote(root: File, url: String): GitActionResult {
        val existing = exec(root, listOf("remote", "get-url", ORIGIN))
        val verb = if (existing.code == 0) "set-url" else "add"
        return runAction(root, listOf("remote", verb, ORIGIN, url))
    }

    private fun registerGitTree(gitDir: Path, service: WatchService, registered: MutableSet<Path>) {
        registerDir(gitDir, service, registered)
        listOf("refs/heads", "refs/tags", "refs/remotes").forEach { sub ->
            val subPath = gitDir.resolve(sub)
            if (Files.isDirectory(subPath)) {
                runCatching {
                    Files.walk(subPath).use { stream ->
                        stream.filter { Files.isDirectory(it) }.forEach { registerDir(it, service, registered) }
                    }
                }
            }
        }
    }

    private fun registerDir(dir: Path, service: WatchService, registered: MutableSet<Path>) {
        if (!Files.isDirectory(dir) || !registered.add(dir)) return
        runCatching {
            dir.register(
                service,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_MODIFY,
                StandardWatchEventKinds.ENTRY_DELETE,
            )
        }
    }

    private fun takeWatchKey(service: WatchService): WatchKey? = try {
        service.take()
    } catch (_: ClosedWatchServiceException) {
        null
    } catch (_: InterruptedException) {
        null
    }

    private fun handleWatchKey(key: WatchKey, gitDir: Path, service: WatchService, registered: MutableSet<Path>): Boolean {
        val folder = key.watchable() as Path
        var relevant = false
        for (event in key.pollEvents()) {
            val name = (event.context() as? Path)?.toString() ?: continue
            if (name.endsWith(".lock")) continue
            val full = folder.resolve(name)
            if (Files.isDirectory(full) && full.startsWith(gitDir.resolve("refs"))) {
                registerDir(full, service, registered)
            }
            if (folder != gitDir || name in WATCHED_GIT_ROOT_FILES) relevant = true
        }
        return relevant
    }

    private fun Flow<Unit>.debounced(): Flow<Unit> = channelFlow {
        var pending: Job? = null
        collect {
            pending?.cancel()
            pending = launch {
                delay(WATCH_SETTLE)
                send(Unit)
            }
        }
    }

    private suspend fun resolveGitDir(root: File): Path? = withContext(Dispatchers.IO) {
        val result = exec(root, listOf("rev-parse", "--git-dir"))
        if (result.code != 0) return@withContext null
        val raw = result.stdout.trim().takeIf { it.isNotEmpty() } ?: return@withContext null
        val path = Path.of(raw)
        (if (path.isAbsolute) path else root.toPath().resolve(path)).normalize()
    }

    private suspend fun readBranches(root: File): List<GitBranch> {
        val format = "%(HEAD)%00%(refname:short)%00%(refname)%00%(upstream:short)%00%(upstream:track)%00%(objectname:short)%00%(symref)"
        val result = exec(root, listOf("for-each-ref", "--format=$format", "refs/heads", "refs/remotes"))
        return if (result.code == 0) parseBranches(result.stdout) else emptyList()
    }

    private suspend fun readTags(root: File): List<GitTag> {
        val format = "%(refname:short)%00%(objectname:short)%00%(creatordate:iso-strict)"
        val result = exec(root, listOf("for-each-ref", "--sort=-creatordate", "--format=$format", "refs/tags"))
        return if (result.code == 0) parseTags(result.stdout) else emptyList()
    }

    private suspend fun readCommits(root: File, commitLimit: Int, remoteNames: Set<String>): Pair<List<GitCommit>, Boolean> {
        val result = exec(
            root,
            listOf(
                "log",
                "--all",
                "--topo-order",
                "-n",
                (commitLimit + 1).toString(),
                "--format=%H%x00%h%x00%P%x00%an%x00%aI%x00%s%x00%D%x1e",
            ),
        )
        if (result.code != 0) return emptyList<GitCommit>() to false
        val all = parseCommits(result.stdout, remoteNames)
        return all.take(commitLimit) to (all.size > commitLimit)
    }

    private suspend fun runAction(root: File, args: List<String>): GitActionResult {
        val result = exec(root, args)
        return if (result.code == 0) {
            GitActionResult.Ok(result.stdout.trim().ifEmpty { null })
        } else {
            val detail = listOf(result.stderr.trim(), result.stdout.trim())
                .filter { it.isNotEmpty() }
                .joinToString("\n")
                .ifEmpty { "exit ${result.code}" }
            GitActionResult.Failed(detail)
        }
    }

    private suspend fun exec(directory: File, args: List<String>): ExecResult = coroutineScope {
        try {
            val command = listOf(git, "-c", "core.quotepath=false", "-c", "i18n.logOutputEncoding=UTF-8") + args
            val builder = ProcessBuilder(command).directory(directory)
            builder.environment()["GIT_TERMINAL_PROMPT"] = "0"
            val process = builder.start()
            val errDeferred = async(offWindowFiles) {
                process.errorStream.readBytes().toString(StandardCharsets.UTF_8)
            }
            val stdout = process.inputStream.readBytes().toString(StandardCharsets.UTF_8)
            val stderr = errDeferred.await()
            ExecResult(process.waitFor(), stdout, stderr)
        } catch (failed: IOException) {
            ExecResult(code = -1, stdout = "", stderr = failed.message ?: git)
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            ExecResult(code = -1, stdout = "", stderr = interrupted.message.orEmpty())
        }
    }

    private fun resolveInside(root: File, relative: String): File? {
        val canonicalRoot = root.canonicalFile.toPath()
        val candidate = canonicalRoot.resolve(relative).normalize()
        return candidate.takeIf { it.startsWith(canonicalRoot) }?.toFile()
    }

    private fun computeSubdir(repoRoot: File, projectDir: File): String {
        val rootPath = repoRoot.toPath().normalize()
        val projPath = projectDir.toPath().normalize()
        if (rootPath == projPath || !projPath.startsWith(rootPath)) return ""
        val rel = rootPath.relativize(projPath).toString().replace('\\', '/').trim('/')
        return if (rel.isEmpty()) "" else "$rel/"
    }

    private class ExecResult(val code: Int, val stdout: String, val stderr: String)

    internal data class ParsedStatus(
        val branch: String?,
        val detachedHash: String?,
        val upstream: String?,
        val ahead: Int,
        val behind: Int,
        val changes: List<GitChange>,
    )

    private class StatusAcc {
        var oid: String? = null
        var branch: String? = null
        var detached: Boolean = false
        var upstream: String? = null
        var ahead: Int = 0
        var behind: Int = 0
        val changes = mutableListOf<GitChange>()

        fun applyHeader(entry: String) {
            when {
                entry.startsWith("# branch.oid ") -> oid = entry.removePrefix("# branch.oid ").trim()
                entry.startsWith("# branch.head ") -> {
                    val head = entry.removePrefix("# branch.head ").trim()
                    detached = head == "(detached)"
                    branch = if (detached) null else head
                }
                entry.startsWith("# branch.upstream ") -> upstream = entry.removePrefix("# branch.upstream ").trim()
                entry.startsWith("# branch.ab ") -> {
                    val parts = entry.removePrefix("# branch.ab ").trim().split(' ')
                    ahead = parts.getOrNull(0)?.removePrefix("+")?.toIntOrNull() ?: 0
                    behind = parts.getOrNull(1)?.removePrefix("-")?.toIntOrNull() ?: 0
                }
            }
        }

        fun applyEntry(entry: String, nextToken: String?): Int = when {
            entry.startsWith("1 ") -> {
                val parts = entry.split(' ', limit = STATUS_ORDINARY_FIELDS)
                if (parts.size == STATUS_ORDINARY_FIELDS) addXYChanges(parts[1], parts[STATUS_ORDINARY_FIELDS - 1], null, changes)
                1
            }
            entry.startsWith("2 ") -> {
                val parts = entry.split(' ', limit = STATUS_RENAME_FIELDS)
                if (parts.size == STATUS_RENAME_FIELDS) addXYChanges(parts[1], parts[STATUS_RENAME_FIELDS - 1], nextToken, changes)
                2
            }
            entry.startsWith("u ") -> {
                val parts = entry.split(' ', limit = STATUS_UNMERGED_FIELDS)
                if (parts.size == STATUS_UNMERGED_FIELDS) {
                    changes += GitChange(parts[STATUS_UNMERGED_FIELDS - 1], ChangeKind.CONFLICTED, staged = false)
                }
                1
            }
            entry.startsWith("? ") -> {
                changes += GitChange(entry.substring(2), ChangeKind.UNTRACKED, staged = false)
                1
            }
            else -> 1
        }

        fun build(): ParsedStatus =
            ParsedStatus(branch, if (detached) oid?.take(SHORT_HASH_LEN) else null, upstream, ahead, behind, changes)
    }

    internal companion object {
        private const val ORIGIN = "origin"
        private const val RECORD_SEP = '\u001e'
        private const val FIELD_SEP = '\u0000'
        private const val STATUS_ORDINARY_FIELDS = 9
        private const val STATUS_RENAME_FIELDS = 10
        private const val STATUS_UNMERGED_FIELDS = 11
        private const val SHORT_HASH_LEN = 7
        private const val BRANCH_FIELDS = 7
        private const val BRANCH_UPSTREAM_INDEX = 3
        private const val BRANCH_TRACK_INDEX = 4
        private const val BRANCH_TIP_INDEX = 5
        private const val BRANCH_SYMREF_INDEX = 6
        private const val COMMIT_FIELDS = 6
        private const val COMMIT_AUTHOR_INDEX = 3
        private const val COMMIT_DATE_INDEX = 4
        private const val COMMIT_SUBJECT_INDEX = 5
        private const val COMMIT_REFS_INDEX = 6
        private const val RENAME_TOKENS = 3
        private val WATCH_SETTLE = 300.milliseconds
        private val WATCHED_GIT_ROOT_FILES = setOf("HEAD", "index", "MERGE_HEAD", "REVERT_HEAD", "packed-refs", "ORIG_HEAD")
        private val TRACK_AHEAD = Regex("""ahead (\d+)""")
        private val TRACK_BEHIND = Regex("""behind (\d+)""")

        /** Parses `git status --porcelain=v2 --branch -z` output. */
        internal fun parseStatusV2(raw: String): ParsedStatus {
            val tokens = raw.split(FIELD_SEP).dropLastWhile { it.isEmpty() }
            val acc = StatusAcc()
            var i = 0
            while (i < tokens.size) {
                val entry = tokens[i]
                i += if (entry.startsWith("# ")) {
                    acc.applyHeader(entry)
                    1
                } else {
                    acc.applyEntry(entry, tokens.getOrNull(i + 1))
                }
            }
            return acc.build()
        }

        private fun addXYChanges(xy: String, path: String, oldPath: String?, out: MutableList<GitChange>) {
            if (xy.length < 2) return
            statusCharToKind(xy[0])?.let { kind ->
                out += GitChange(path, kind, staged = true, oldPath = oldPath)
            }
            statusCharToKind(xy[1])?.let { kind ->
                out += GitChange(path, kind, staged = false, oldPath = oldPath)
            }
        }

        private fun statusCharToKind(code: Char): ChangeKind? = when (code) {
            'M', 'T' -> ChangeKind.MODIFIED
            'A' -> ChangeKind.ADDED
            'D' -> ChangeKind.DELETED
            'R', 'C' -> ChangeKind.RENAMED
            'U' -> ChangeKind.CONFLICTED
            else -> null
        }

        /** Parses NUL-delimited `git for-each-ref` branch output. */
        internal fun parseBranches(raw: String): List<GitBranch> = raw.lineSequence()
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val fields = line.split(FIELD_SEP)
                if (fields.size < BRANCH_FIELDS) return@mapNotNull null
                val symref = fields[BRANCH_SYMREF_INDEX]
                if (symref.isNotEmpty()) return@mapNotNull null
                val isCurrent = fields[0] == "*"
                val name = fields[1]
                val fullRef = fields[2]
                val isRemote = fullRef.startsWith("refs/remotes/")
                val upstream = fields[BRANCH_UPSTREAM_INDEX].ifEmpty { null }
                val track = fields[BRANCH_TRACK_INDEX]
                val ahead = TRACK_AHEAD.find(track)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val behind = TRACK_BEHIND.find(track)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val tipHash = fields[BRANCH_TIP_INDEX]
                GitBranch(name, isCurrent, isRemote, upstream, ahead, behind, tipHash)
            }.toList()

        /** Parses NUL-delimited `git for-each-ref` tag output. */
        internal fun parseTags(raw: String): List<GitTag> = raw.lineSequence()
            .filter { it.isNotEmpty() }
            .mapNotNull { line ->
                val fields = line.split(FIELD_SEP)
                if (fields.size < 2) return@mapNotNull null
                GitTag(fields[0], fields[1], fields.getOrElse(2) { "" })
            }.toList()

        /** Parses RS/NUL-delimited `git log` output. */
        internal fun parseCommits(raw: String, remoteNames: Set<String>): List<GitCommit> = raw.split(RECORD_SEP)
            .map { it.trimStart('\r', '\n') }
            .filter { it.isNotEmpty() }
            .mapNotNull { record ->
                val fields = record.split(FIELD_SEP)
                if (fields.size < COMMIT_FIELDS) return@mapNotNull null
                val hash = fields[0]
                val shortHash = fields[1]
                val parents = fields[2].trim().takeIf { it.isNotEmpty() }?.split(' ').orEmpty()
                val author = fields[COMMIT_AUTHOR_INDEX]
                val dateIso = fields[COMMIT_DATE_INDEX]
                val subject = fields[COMMIT_SUBJECT_INDEX]
                val refs = parseDecorations(fields.getOrElse(COMMIT_REFS_INDEX) { "" }, remoteNames)
                GitCommit(hash, shortHash, parents, author, dateIso, subject, refs)
            }

        private fun parseDecorations(raw: String, remoteNames: Set<String>): List<GitRef> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            return trimmed.split(", ").mapNotNull { token ->
                when {
                    token.startsWith("HEAD -> ") -> GitRef(token.removePrefix("HEAD -> "), GitRefKind.HEAD)
                    token == "HEAD" -> GitRef("HEAD", GitRefKind.HEAD)
                    token.startsWith("tag: ") -> GitRef(token.removePrefix("tag: "), GitRefKind.TAG)
                    token.endsWith("/HEAD") -> null
                    token in remoteNames -> GitRef(token, GitRefKind.REMOTE_BRANCH)
                    else -> GitRef(token, GitRefKind.LOCAL_BRANCH)
                }
            }
        }

        /** Parses NUL-delimited `git diff-tree --name-status -r -M --root -z` output. */
        internal fun parseCommitFiles(raw: String): List<GitCommitFile> {
            val tokens = raw.split(FIELD_SEP).dropLastWhile { it.isEmpty() }
            val result = mutableListOf<GitCommitFile>()
            var i = 0
            while (i + 1 < tokens.size) {
                val code = tokens[i].firstOrNull()
                val rename = (code == 'R' || code == 'C') && i + 2 < tokens.size
                if (rename) {
                    result += GitCommitFile(tokens[i + 2], ChangeKind.RENAMED, oldPath = tokens[i + 1])
                    i += RENAME_TOKENS
                } else {
                    val kind = code?.let(::statusCharToKind) ?: ChangeKind.MODIFIED
                    result += GitCommitFile(tokens[i + 1], kind)
                    i += 2
                }
            }
            return result
        }
    }
}
