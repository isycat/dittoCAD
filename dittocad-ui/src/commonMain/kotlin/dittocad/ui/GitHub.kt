package dittocad.ui

import dittocad.github.Connection
import dittocad.github.GitHubApi
import dittocad.github.GitHubFailure
import dittocad.github.Given
import dittocad.github.Http
import dittocad.github.KeptCopy
import dittocad.github.Link
import dittocad.github.NotConnected
import dittocad.github.Repository
import dittocad.github.read
import dittocad.github.write
import dittocad.model.document.ProjectFiles
import dittocad.model.document.ProjectPieces

/** Where a file is in a repository on GitHub: the repository's [name], `owner/name`, and its [path] there. */
internal data class GitHubPlace(val name: String, val path: String) {
    /** The directory the file is in, `""` for the top, else ending in `/`. */
    val directory: String get() = path.substring(0, path.lastIndexOf('/') + 1)

    override fun toString() = "$ON_GITHUB$name" + if (path.isEmpty()) "" else "/$path"

    companion object {
        /** The place [text] names, however many slashes, and whichever way they lean, a system's own paths left it with. */
        fun of(text: String): GitHubPlace? {
            val steps = text.replace('\\', '/').takeIf {
                it.startsWith(SCHEME)
            }?.removePrefix(SCHEME)?.split('/')?.filter(String::isNotEmpty)
            return steps?.takeIf { it.size >= 2 }?.let { GitHubPlace("${it[0]}/${it[1]}", it.drop(2).joinToString("/")) }
        }

        private const val SCHEME = "github:"
        private const val ON_GITHUB = "github://"
    }
}

/** Whether [place] is in a repository on GitHub, not on this computer. */
internal fun isOnGitHub(place: String): Boolean = GitHubPlace.of(place) != null

/**
 * The repositories on GitHub worked in here: each one's working copy, kept in [copies] by its name, read and committed
 * through [http] with the access [connection] gets. No git is needed.
 */
class GitHub(private val http: Http, val connection: Connection, private val copies: (name: String) -> KeptCopy) {
    private val opened = mutableMapOf<String, Repository>()

    /** The working copy of the repository [name]; null where it was never connected here. */
    internal suspend fun repository(name: String): Repository? {
        val key = name.lowercase()
        return opened[key] ?: copies(key).copy()?.link?.let { open(it) }
    }

    /** The working copy of [given], this session given access to it, with GitHub's newer commits where nothing waits here. */
    internal suspend fun connect(given: Given): Repository {
        connection.connect(given.id)
        val repository = opened[given.name.lowercase()]?.takeIf { it.copy.link.number == given.id }
            ?: open(Link(given.id, given.name, given.branch.ifEmpty { "main" }))
        if (repository.copy.clean) repository.update()
        return repository
    }

    /** Lets go of the repository [name] here, and of the access to it; what is on GitHub stays. Whether GitHub was told. */
    internal suspend fun disconnect(name: String): Boolean {
        val repository = repository(name) ?: return true
        repository.forget()
        opened -= name.lowercase()
        return connection.disconnect(repository.copy.link.number)
    }

    private suspend fun open(link: Link): Repository {
        val api = GitHubApi(http, link.name) { refused -> connection.access(link.number, refused) }
        return Repository(link, api, copies(link.name.lowercase())).also {
            it.open()
            opened[link.name.lowercase()] = it
        }
    }
}

/** The places of the projects' own files in [this] repository, the nearest its top first; none inside another. */
internal suspend fun Repository.projects(): List<String> {
    val byDirectory = copy.paths.filter { it.endsWith(".${ProjectFiles.EXTENSION}") }.groupBy { it.substring(0, it.lastIndexOf('/') + 1) }
    val found = mutableMapOf<String, String>()
    byDirectory.keys.sortedWith(compareBy({ directory -> directory.count { it == '/' } }, { it })).forEach { directory ->
        if (found.keys.none { directory.startsWith(it) }) rootIn(directory)?.let { found[directory] = it }
    }
    return found.values.toList()
}

/** The path of the own file of the project that [directory] of [this] repository heads; null where it heads none. */
internal suspend fun Repository.rootIn(directory: String): String? {
    val names = copy.paths.filter { it.startsWith(directory) && it.endsWith(".${ProjectFiles.EXTENSION}") }
        .map { it.removePrefix(directory) }.filter { '/' !in it }
    // A project's own file nearly always has its usual name, and then no other is read.
    val asked = if (ProjectFiles.ROOT in names) listOf(ProjectFiles.ROOT) else names
    val texts = read(asked.map { directory + it })
    return when (val root = ProjectFiles.rootOf(asked) { ProjectFiles.saysProject(texts[directory + it].orEmpty()) }) {
        is ProjectFiles.Root.At -> directory + root.name
        is ProjectFiles.Root.Choose -> directory + root.names.first()
        ProjectFiles.Root.None -> null
    }
}

/** The projects in repositories on [gitHub], read from and written to their working copies: a save is no commit. */
class GitHubProjects(private val gitHub: GitHub) : ProjectStore {
    override suspend fun isThere(place: String): Boolean =
        GitHubPlace.of(place)?.let { gitHub.repository(it.name)?.copy?.paths?.contains(it.path) } == true

    override suspend fun read(place: String): OpenedFile = at(place) { at ->
        val text = read(at.path) ?: throw FileFailure(Language.spoken.githubNoSuchFile(at.path, at.name))
        OpenedFile.of(at.path.substringAfterLast('/'), text.encodeToByteArray(), at.toString())
    }

    override suspend fun readProject(place: String): Map<String, String> = at(place) { at ->
        val own = ProjectFiles.own(under(at.directory), at.path.removePrefix(at.directory))
        read(own.map { at.directory + it }).mapKeys { (path, _) -> path.removePrefix(at.directory) }
    }

    override suspend fun writeProject(place: String, files: Map<String, String>, gone: Set<String>?, git: ProjectGitSetup?) =
        at(place) { at ->
            val left = gone ?: ProjectFiles.stale(under(at.directory), files.keys)
            write((left.associateWith { null } + files).mapKeys { (path, _) -> at.directory + path })
        }

    override suspend fun openPiece(place: String, piece: String): ProjectPieces.Opened {
        val root = checkNotNull(GitHubPlace.of(place))
        val texts = readProject(place)
        return ProjectPieces.open(
            object : ProjectPieces.Source {
                override fun read(place: String): String =
                    texts[place] ?: throw FileFailure(Language.spoken.githubNoSuchFile(place, root.name))

                override fun list(folder: String): List<String> = texts.keys.filter { it.startsWith(folder) }
                    .map { path -> path.removePrefix(folder).let { if ('/' in it) it.substringBefore('/') + "/" else it } }.distinct()
            },
            root.path.removePrefix(root.directory),
            checkNotNull(GitHubPlace.of(piece)).path.removePrefix(root.directory),
        )
    }

    override suspend fun projectOf(place: String): String? = at(place) { at ->
        generateSequence(at.directory) { directory ->
            directory.trimEnd('/').takeIf(String::isNotEmpty)?.let {
                it.substring(
                    0,
                    it.lastIndexOf('/') + 1,
                )
            }
        }
            .toList().firstNotNullOfOrNull { rootIn(it) }?.let { GitHubPlace(at.name, it).toString() }
    }

    private fun Repository.under(directory: String): Set<String> =
        copy.paths.filter { it.startsWith(directory) }.mapTo(mutableSetOf()) { it.removePrefix(directory) }

    private suspend fun <T> at(place: String, work: suspend Repository.(GitHubPlace) -> T): T {
        val at = checkNotNull(GitHubPlace.of(place)) { "$place is not on GitHub" }
        return try {
            work(gitHub.repository(at.name) ?: throw FileFailure(Language.spoken.githubNotConnectedHere(at.name)), at)
        } catch (failed: GitHubFailure) {
            throw FileFailure(whyOnGitHub(failed), failed)
        }
    }
}

/** Does [work], and says what kept it from being done on GitHub; null where nothing did. */
internal suspend fun whyNotOnGitHub(work: suspend () -> Unit): String? = try {
    work()
    null
} catch (failed: GitHubFailure) {
    whyOnGitHub(failed)
} catch (none: NotConnected) {
    whyNotConnected(none)
}

private fun whyNotConnected(none: NotConnected): String = when (none) {
    is NotConnected.Declined -> Language.spoken.githubDeclined()
    is NotConnected.Stale -> Language.spoken.githubStale()
    is NotConnected.NoAccess -> Language.spoken.githubNoAccess(APP_NAME)
    is NotConnected.SignedOut -> Language.spoken.githubSignedOut()
    is NotConnected.Blocked -> Language.spoken.githubBlocked()
    is NotConnected.Unavailable -> Language.spoken.githubUnavailable()
}

internal fun whyOnGitHub(failure: GitHubFailure): String = when (failure) {
    is GitHubFailure.Offline -> Language.spoken.githubOffline()
    is GitHubFailure.SignedOut -> Language.spoken.githubSignedOut()
    is GitHubFailure.NotAllowed -> Language.spoken.githubNoAccess(APP_NAME)
    is GitHubFailure.TooMany -> Language.spoken.githubTooMany()
    is GitHubFailure.Moved -> Language.spoken.githubMoved()
    is GitHubFailure.NotCommitted -> Language.spoken.githubNotCommitted()
    is GitHubFailure.NotMerged -> Language.spoken.githubNotMerged()
    is GitHubFailure.Workflows -> Language.spoken.githubWorkflows(APP_NAME)
    is GitHubFailure.NameTaken -> Language.spoken.githubNameTaken()
    is GitHubFailure.Unexpected -> Language.spoken.githubUnexpected(failure.status)
}
