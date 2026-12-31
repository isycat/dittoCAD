package dittocad.github

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Where a working copy and the files read into it are kept between sessions, on the computer or in the browser. */
interface KeptCopy {
    suspend fun copy(): WorkingCopy?

    suspend fun keep(copy: WorkingCopy)

    /** The text of the file [blob] names by its content, where it was read before. */
    suspend fun text(blob: String): String?

    suspend fun keep(blob: String, text: String)

    /** Lets go of the copy and of every text read into it. */
    suspend fun forget()
}

/** The working copy of the repository at [link], read from GitHub by [api] and kept in [kept] at each change. */
class Repository(link: Link, private val api: GitHubApi, private val kept: KeptCopy) {
    private val changing = Mutex()

    /** The working copy as it stands now. */
    var copy: WorkingCopy = WorkingCopy(link)
        private set

    /** Takes up the copy kept, or where there is none reads the branch from GitHub: only the first needs no network. */
    suspend fun open() = changing.withLock {
        val had = kept.copy()?.takeIf { it.link.number == copy.link.number }
        if (had != null) {
            copy = had.copy(link = had.link.copy(name = copy.link.name))
        } else {
            val head = api.head(copy.link.branch)
            keep(copy.copy(base = head, files = head?.let { api.files(api.commit(it).tree) }.orEmpty()))
        }
    }

    private suspend fun keep(changed: WorkingCopy) {
        kept.keep(changed)
        copy = changed
    }

    /** Changes the copy as [change] says, and keeps it before anything reads it. */
    suspend fun change(change: (WorkingCopy) -> WorkingCopy) = changing.withLock {
        catchUp()
        keep(change(copy))
    }

    /** Takes up what another window of dittoCAD kept of the same copy meanwhile, so that neither undoes the other's edits. */
    private suspend fun catchUp() {
        kept.copy()?.takeIf { it.link.number == copy.link.number }?.let { copy = it.copy(link = it.link.copy(name = copy.link.name)) }
    }

    /** What [path] holds now, or as staged, or as committed; null where there is no such file. */
    suspend fun read(path: String): String? = with(copy) { (edited[path] ?: staged[path])?.let { return it.text } }.let { committed(path) }

    suspend fun committed(path: String): String? = copy.files[path]?.let { text(it) }

    /** What each of [paths] holds now, those that are there: what was not read before is asked of GitHub side by side. */
    suspend fun read(paths: Collection<String>): Map<String, String> = coroutineScope {
        paths.chunked(AT_ONCE).flatMap { some -> some.map { path -> async { read(path)?.let { path to it } } }.awaitAll() }.filterNotNull().toMap()
    }

    /** Writes each of [files]: its text, or null where it goes. One that holds what is committed is no edit. */
    suspend fun write(files: Map<String, String?>) {
        val committed = files.keys.associateWith { path -> if (path in copy.staged) null else committed(path) }
        change { copy ->
            files.entries.fold(copy) { now, (path, text) ->
                val as_was = path !in now.staged && text != null && committed[path] == text
                if (as_was) now.copy(edited = now.edited - path) else now.write(path, text)
            }
        }
    }

    /** Commits what is staged on the branch; [GitHubFailure.Moved] where it has commits this copy does not have. */
    suspend fun commit(message: String) = changing.withLock {
        catchUp()
        val going = copy.staged
        check(going.isNotEmpty() && copy.conflicts.isEmpty()) { "nothing is ready to commit" }
        val texts = going.mapValues { it.value.text }
        val on = copy.base
        val made = if (on != null) {
            api.commit(copy.link.branch, on, texts, message)
        } else {
            val (path, text) = texts.entries.first { it.value != null }
            val first = api.start(copy.link.branch, path, checkNotNull(text), message)
            (texts - path).filterValues { it != null }.ifEmpty { null }?.let { api.commit(copy.link.branch, first.sha, it, message) } ?: first
        }
        val files = api.files(made.tree)
        texts.forEach { (path, text) -> if (text != null) files[path]?.let { kept.keep(it, text) } }
        keep(copy.copy(base = made.sha, files = files, staged = emptyMap()))
    }

    /** How many commits the branch on GitHub has that this copy does not have. */
    suspend fun behind(): Int {
        val head = api.head(copy.link.branch) ?: return 0
        val base = copy.base
        return if (head == base) 0 else base?.let { api.newer(it, head) } ?: 1
    }

    /**
     * Brings the branch's newer commits into the copy. A file changed on one side alone is as that side has it; one
     * changed on both, and not to the same, waits in [WorkingCopy.conflicts] for a side to be chosen, this one's edit
     * standing until then.
     */
    suspend fun update() = changing.withLock {
        catchUp()
        val head = api.head(copy.link.branch) ?: return@withLock
        if (head == copy.base) return@withLock
        val files = api.files(api.commit(head).tree)
        val changedThere = (files.keys + copy.files.keys).filterTo(mutableSetOf()) { files[it] != copy.files[it] }
        val here = copy.staged + copy.edited
        val there = here.keys.filter { it in changedThere }.associateWith { Edit(files[it]?.let { blob -> text(blob) }) }
        val same = there.filter { (path, edit) -> here.getValue(path) == edit }.keys
        keep(
            copy.copy(
                base = head,
                files = files,
                staged = copy.staged - there.keys,
                edited = copy.edited + there.keys.associateWith(here::getValue) - same,
                conflicts = copy.conflicts - changedThere + (there - same),
            ),
        )
    }

    /** At least the [count] newest commits of the branch as far as this copy has it, and whether there are more; asked of GitHub. */
    suspend fun history(count: Int): Pair<List<Commit>, Boolean> {
        val base = copy.base ?: return emptyList<Commit>() to false
        val commits = mutableListOf<Commit>()
        var page = 1
        do {
            commits += api.commits(base, HISTORY_PAGE, page++)
        } while (commits.size < count && commits.last().parents.isNotEmpty())
        // The first commit of all has none before it.
        return commits to commits.last().parents.isNotEmpty()
    }

    /** The files the commit [sha] changed. */
    suspend fun changed(sha: String): List<Changed> = api.changed(sha)

    /** What [path] held in the commit [sha]; null where it was not there. */
    suspend fun read(path: String, sha: String): String? = api.text(path, sha)

    /** Lets go of the copy, on this computer or in this browser; GitHub's files stay. */
    suspend fun forget() = changing.withLock { kept.forget() }

    private suspend fun text(blob: String): String = kept.text(blob) ?: api.text(blob).also { kept.keep(blob, it) }

    private companion object {
        /** The requests a browser sends one server side by side; more would only wait. */
        const val AT_ONCE = 6
        const val HISTORY_PAGE = 50
    }
}
