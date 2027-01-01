package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.isycat.compose.ditto.Disk
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.FileBrowser
import com.isycat.compose.ditto.FileKind
import com.isycat.compose.ditto.FilePicker
import com.isycat.compose.ditto.FileWork
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.SwitchRow
import com.isycat.editormodule.extension.SaveType
import com.isycat.editormodule.host.HostDialogs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.files.path
import toolkit.text.loc
import toolkit.ui.dittoWords
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext
import com.isycat.compose.ditto.Field as SharedField
import com.isycat.editormodule.host.SaveChoice as HostSaveChoice

/**
 * A type of file the file dialog offers, by its [name] and the [extensions] (no dot) its files end in; with none it is a
 * project's directory, a new one or one there that is empty or as git just cloned it. [about] says what it is for, and
 * one that saves a [project] can be set up for git. One that goes [elsewhere] than this computer is the answer as soon as
 * it is chosen: no place here is asked for.
 */
data class FileType(
    val name: String,
    val extensions: List<String>,
    val about: String = "",
    val project: Boolean = false,
    val elsewhere: Boolean = false,
) {
    internal val kind get() = FileKind(name, extensions.map { ".$it" }, about, intoEmpty = extensions.isEmpty())
}

/**
 * What the file dialog is asked: under [title], to do [work] with files of [types] (the first chosen at first; none for
 * any file), [name] suggested where it saves, starting at [start] (a directory, or a file whose directory it opens at).
 */
class FileQuestion(
    val title: String,
    val work: FileWork,
    val types: List<FileType> = emptyList(),
    val name: String = "",
    val start: Path? = null,
) {
    /** Whether a project can be saved, which can be set up for git. */
    internal val savesProjects get() = work == FileWork.Save && types.any { it.project }
}

/** What the file dialog answers: the [path] chosen, the [type] chosen with it, and the [git] setup asked for with a project. */
class ChosenFile(val path: Path, val type: FileType?, val git: ProjectGitSetup?)

/** The dialog doing [work] in [directory], null while that is being read, with the names of its [rows]. */
class FileDialogState(val work: FileWork, val directory: Path?, val rows: List<String>)

/**
 * Asks for every file and directory dittoCAD opens, saves or works in, the host's own Open and Save as too: the shared
 * file dialog drawn in the window over everything else, never the system's. One question at a time; a second waits for
 * the first to be answered.
 */
class FileQuestions(
    private val disk: Disk = FileDisk(),
    private val io: CoroutineContext = offWindowFiles,
    private val gitBackend: GitBackend = DesktopGitBackend(),
) : HostDialogs {
    /** What is being asked now, shown while it waits for an answer. */
    private class Asking(val request: FileQuestion, val browser: FileBrowser, alreadyInGit: Boolean = false) {
        val answer = CompletableDeferred<Path?>()
        private val kinds = request.types.zip(browser.kinds)

        /** The type of file chosen now. */
        val type: FileType? get() = kinds.firstOrNull { (_, kind) -> kind === browser.kind }?.first

        /** Whether the directory currently shown is already inside a Git repository, so `git init` is off. */
        var alreadyInGit by mutableStateOf(alreadyInGit)

        /** Whether a project saved is set up for git, and the address of its repository elsewhere, if any. */
        var setUpGit by mutableStateOf(false)
        var gitRemote by mutableStateOf("")
        val gitFits get() = type?.project != true || alreadyInGit || !setUpGit || ProjectGit.parseRemote(gitRemote) !is RemoteInput.Invalid
    }

    private var asking by mutableStateOf<Asking?>(null)

    val showing: Boolean get() = asking != null

    /** Where it stands, for the window's checks; null while nothing is asked. */
    val state: FileDialogState?
        get() = asking?.let { now ->
            FileDialogState(
                now.request.work,
                now.browser.directory?.let(Path::of).takeIf {
                    !now.browser.reading
                },
                now.browser.shown.map { it.name },
            )
        }

    private val one = Mutex()

    /** The directory the last answer was in, where a question given nowhere to start opens next. */
    private var last: Path? = null

    /** Asks [request] in the window, and waits: what is chosen, or null where it is cancelled. */
    suspend fun ask(request: FileQuestion): ChosenFile? = one.withLock {
        val at = withContext(io) { FileDisk.startDirectory(request.start, last) }
        val inGit = request.savesProjects && inGitRepo(at)
        val now = Asking(request, FileBrowser(disk, at?.toString(), request.types.map { it.kind }, words = dittoWords), inGit)
        asking = now
        try {
            now.answer.await()?.let { chosen ->
                if (now.type?.elsewhere == true) return@let ChosenFile(chosen, now.type, null)
                last = if (request.work == FileWork.Directory) chosen else chosen.parent
                val type = now.type
                val directory = if (type?.extensions?.isEmpty() == true) chosen else chosen.parent
                val startsGit = request.savesProjects && type?.project == true && now.setUpGit
                val setup = if (startsGit && !inGitRepo(directory)) ProjectGitSetup(ProjectGit.remoteUrlOf(now.gitRemote)) else null
                ChosenFile(chosen, type, setup)
            }
        } finally {
            asking = null
        }
    }

    /** Whether [directory], or its nearest existing ancestor, is already inside a Git repository. */
    private suspend fun inGitRepo(directory: Path?): Boolean {
        val existing = withContext(io) {
            val start = directory?.toAbsolutePath()?.normalize() ?: return@withContext null
            generateSequence(start) { it.parent }.firstOrNull { Files.isDirectory(it) }
        } ?: return false
        return gitBackend.findRepoRoot(existing.toString()) != null
    }

    /** Answers what is being asked as cancelled, as the window closes. */
    fun cancel() {
        asking?.answer?.complete(null)
    }

    override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? =
        ask(FileQuestion(title, FileWork.Open, typesOf(patterns, description), start = directory?.path))?.path?.filePath

    override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? =
        ask(FileQuestion(title, FileWork.Save, typesOf(patterns, description), suggested.name, suggested.parent?.path))?.path?.filePath

    override suspend fun saveAs(title: String, suggested: FilePath, types: List<SaveType>, type: SaveType): HostSaveChoice? {
        val options = types.sortedBy { it != type }.associateBy { FileType(it.name.loc, it.extensions, it.about.loc) }
        val request = FileQuestion(title, FileWork.Save, options.keys.toList(), suggested.name, suggested.parent?.path)
        val answer = ask(request) ?: return null
        return HostSaveChoice(answer.path.filePath, options.getValue(checkNotNull(answer.type)))
    }

    override suspend fun chooseDirectory(title: String, directory: FilePath?): FilePath? =
        ask(FileQuestion(title, FileWork.Directory, start = directory?.path))?.path?.filePath

    /** The host's patterns (`*.dittocad`) as one type of file; none for any file (`*`). */
    private fun typesOf(patterns: List<String>, description: String): List<FileType> =
        patterns.mapNotNull { pattern -> pattern.removePrefix("*.").takeIf { it != "*" && it.isNotEmpty() } }
            .takeIf { it.isNotEmpty() }?.let { listOf(FileType(description, it)) }.orEmpty()

    /** The dialog over the window while it asks; nothing otherwise. */
    @Composable
    fun Shown() {
        val now = asking ?: return
        val request = now.request
        LaunchedEffect(now, now.type) { if (now.type?.elsewhere == true) now.answer.complete(Path.of("")) }
        WindowDialog(::cancel) {
            FilePicker(
                request.title,
                request.work,
                disk,
                now.browser,
                { chosen -> if (now.gitFits) now.answer.complete(chosen.firstOrNull()?.let(Path::of)) },
                ::cancel,
                Modifier.testTag(FILE_DIALOG),
                request.name,
                options = if (request.savesProjects) ({ if (now.type?.project == true) GitSetup(now) }) else null,
            )
        }
    }

    /** Whether the project is put under git as it is saved, and where its repository is. */
    @Composable
    private fun GitSetup(now: Asking) {
        val currentDirectory = now.browser.directory
        LaunchedEffect(now, currentDirectory) {
            val inRepo = !currentDirectory.isNullOrBlank() && inGitRepo(Path.of(currentDirectory))
            now.alreadyInGit = inRepo
            if (inRepo) now.setUpGit = false
        }
        SwitchRow(
            Language.spoken.pickerSetUpGit(),
            now.setUpGit && !now.alreadyInGit,
            { if (!now.alreadyInGit) now.setUpGit = it },
            Modifier.testTag(FILE_DIALOG_GIT),
            !now.alreadyInGit,
        )
        if (now.alreadyInGit) {
            Text(Language.spoken.pickerGitAlreadyInRepo(), style = Ditto.type.caption, color = Ditto.colors.onSurfaceVariant)
            return
        }
        if (!now.setUpGit) return
        val remote = ProjectGit.parseRemote(now.gitRemote)
        PropertyRow(Language.spoken.pickerGitRemoteUrl()) {
            SharedField(
                now.gitRemote,
                { now.gitRemote = it },
                Language.spoken.pickerGitRemoteUrl(),
                Modifier.weight(1f).testTag(FILE_DIALOG_GIT_URL),
                placeholder = Language.spoken.pickerGitRemotePlaceholder(),
                error = if (remote is RemoteInput.Invalid) Language.spoken.pickerGitRemoteInvalid() else null,
                code = true,
                live = true,
            )
        }
        if (remote is RemoteInput.Valid && !remote.url.equals(now.gitRemote.trim(), ignoreCase = true)) {
            Text(Language.spoken.pickerGitRemoteOrigin(remote.url), style = Ditto.type.caption, color = Ditto.colors.onSurfaceVariant)
        }
    }
}

/** Mark the file dialog, whether a project saved is set up for git, and its repository's address. */
const val FILE_DIALOG = "file-dialog"
const val FILE_DIALOG_GIT = "file-dialog-git"
const val FILE_DIALOG_GIT_URL = "file-dialog-git-url"
