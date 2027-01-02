package dittocad.ui

import androidx.compose.runtime.Composable
import com.isycat.compose.ditto.FileWork
import com.isycat.editormodule.host.HostDialogs
import dittocad.exchange.fileText
import dittocad.model.document.ProjectFiles
import dittocad.model.document.ProjectPieces
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardWatchEventKinds
import kotlin.time.Duration.Companion.milliseconds

/** [form] as a type of file the dialog offers. */
internal fun typeOf(form: FileForm) = FileType(form.kind, listOf(form.extension))

/**
 * [form] as Save as offers it: STEP with STEP's shorter spelling, and STEP with the document as a .stepx or a .step or
 * .stp, the type chosen saying it carries the document; the name typed keeping whichever of them it ends in.
 */
internal fun savedAs(form: FileForm): FileType = when (form) {
    FileForm.STEP -> FileType(form.kind, listOf(form.extension, STP))
    FileForm.STEPX -> FileType(form.kind, listOf(form.extension, FileForm.STEP.extension, STP))
    else -> typeOf(form)
}

private const val STP = "stp"

/**
 * Parts' files on the desktop: opened and saved through the file dialog drawn in the window ([dialog]),
 * each file's place its path, and every write made whole beside the file before it replaces it. A project's save leaves every file as it was or as
 * saved ([ProjectSave]); [turns] is the file that keeps other windows out of it meanwhile ([ProjectTurn]).
 */
class DesktopFiles(val dialog: FileQuestions = FileQuestions(), turns: Path? = null) : PlacedFiles {
    private val turn = ProjectTurn(turns)

    /** The files watched and what the system has said of them ([changes]). */
    val watch = FileWatch()

    override val picking: Boolean get() = dialog.showing

    override val dialogs: HostDialogs get() = dialog

    @Composable
    override fun Picker() = dialog.Shown()

    override suspend fun pick(): OpenedFile? =
        dialog.ask(FileQuestion(Language.spoken.pickerOpen(), FileWork.Open, listOf(OPENED)))?.let { read(it.path.toString()) }

    override suspend fun pickImport(): OpenedFile? {
        val types = listOf(OPENED, typeOf(FileForm.TRACE))
        return dialog.ask(FileQuestion(IMPORT_FROM_FILE, FileWork.Open, types))?.let { read(it.path.toString()) }
    }

    override suspend fun pickBoardProject(): OpenedFile? {
        val types = listOf(typeOf(FileForm.TRACE))
        return dialog.ask(FileQuestion(Language.spoken.importBoard(), FileWork.Open, types))?.let { read(it.path.toString()) }
    }

    override suspend fun pickFile(title: String, kind: String, extensions: List<String>): PickedFile? {
        val file = dialog.ask(FileQuestion(title, FileWork.Open, listOf(FileType(kind, extensions))))?.path?.toFile() ?: return null
        return withContext(offWindowFiles) {
            try {
                PickedFile(file.name, file.readBytes())
            } catch (failed: IOException) {
                throw FileFailure(Language.spoken.pickerCouldNotBeRead(file.path, failed.message.orEmpty()), failed)
            }
        }
    }

    override suspend fun read(place: String): OpenedFile = withContext(offWindowFiles) {
        val file = File(place)
        if (!file.isFile) throw FileFailure(Language.spoken.pickerNotThereAnyMore(file.path), missing = true)
        try {
            OpenedFile.of(file.name, file.readBytes(), file.path)
        } catch (failed: IOException) {
            throw FileFailure(Language.spoken.pickerCouldNotBeRead(file.path, failed.message.orEmpty()), failed)
        }
    }

    override suspend fun isThere(place: String): Boolean = withContext(offWindowFiles) { File(place).isFile }

    override suspend fun choose(name: String, forms: List<FileForm>, onGitHub: Boolean): SaveChoice? {
        val files = forms.map(::savedAs)
        // One file or a project, after the document's own type (the first where it is saved as one).
        val own = if (forms.firstOrNull() == FileForm.PART) 1 else files.size
        val types = files.take(own) + PROJECT_DIRECTORY + listOfNotNull(PROJECT_ON_GITHUB.takeIf { onGitHub }) + files.drop(own)
        val answer = dialog.ask(FileQuestion(Language.spoken.pickerSaveAs(), FileWork.Save, types, fileNameOf(name))) ?: return null
        val chosen = answer.path.toString()
        return when {
            answer.type?.elsewhere == true -> SaveChoice("", onGitHub = true)
            answer.type?.project == true -> SaveChoice(chosen, project = projectAt(answer))
            // A .step saved with STEP with the dittoCAD document chosen carries it, as a .stepx does.
            else -> SaveChoice(chosen, withDocument = answer.type == savedAs(FileForm.STEPX) && FileForm.of(chosen) == FileForm.STEP)
        }
    }

    override suspend fun chooseFolder(title: String): String? = dialog.ask(FileQuestion(title, FileWork.Directory))?.path?.toString()

    override fun placeIn(folder: String, name: String, form: FileForm): String = File(folder, "$name.${form.extension}").path

    override suspend fun chooseProject(title: String, name: String): ProjectChoice? =
        dialog.ask(FileQuestion(title, FileWork.Save, listOf(PROJECT_DIRECTORY, PROJECT), fileNameOf(name)))?.let { projectAt(it) }

    /** The project [chosen]: its directory, its own file in it as every project's is named, or a file there, its own. */
    private suspend fun projectAt(chosen: ChosenFile): ProjectChoice {
        val named = chosen.type?.extensions?.isNotEmpty() == true || withContext(offWindowFiles) { Files.isRegularFile(chosen.path) }
        return ProjectChoice((if (named) chosen.path else chosen.path.resolve(ProjectFiles.ROOT)).toString(), chosen.git)
    }

    override suspend fun readProject(place: String): Map<String, String> = withContext(offWindowFiles) {
        val root = File(place).absoluteFile
        val folder = root.parentFile
        try {
            settled(root) { ProjectFiles.own(filesIn(folder), root.name).associateWith { fileText(File(folder, it).readBytes()) } }
        } catch (failed: IOException) {
            throw FileFailure(Language.spoken.pickerCouldNotBeRead(folder.path, failed.message.orEmpty()), failed)
        }
    }

    override suspend fun writeProject(place: String, files: Map<String, String>, gone: Set<String>?, git: ProjectGitSetup?) {
        withContext(offWindowFiles) {
            val root = File(place).absoluteFile
            val folder = root.parentFile
            try {
                settled(root) { it.write(files, gone ?: ProjectFiles.stale(filesIn(folder).toSet(), files.keys)) }
            } catch (failed: IOException) {
                throw FileFailure(Language.spoken.pickerCouldNotBeWritten(folder.path, failed.message.orEmpty()), failed)
            }
        }
        if (git != null) ProjectGitRunner.setup(File(place).toPath(), git)
    }

    override suspend fun openPiece(place: String, piece: String): ProjectPieces.Opened = withContext(offWindowFiles) {
        val root = File(place).absoluteFile
        val folder = root.parentFile
        try {
            settled(root) {
                ProjectPieces.open(FolderSource(folder), root.name, File(piece).absoluteFile.relativeTo(folder).invariantSeparatorsPath)
            }
        } catch (failed: IOException) {
            throw FileFailure(Language.spoken.pickerCouldNotBeRead(folder.path, failed.message.orEmpty()), failed)
        }
    }

    /** [work] on the project whose own file is [root], no window saving it meanwhile, once a save of it cut off is settled. */
    private fun <T> settled(root: File, work: (ProjectSave) -> T): T = turn.taken {
        val save = ProjectSave(root.toPath())
        save.settle()
        work(save)
    }

    override suspend fun projectOf(place: String): String? {
        val directories = withContext(offWindowFiles) { generateSequence(File(place).absoluteFile.parentFile) { it.parentFile }.toList() }
        for (directory in directories) {
            val names = withContext(offWindowFiles) { directory.list()?.filter { it.endsWith(".${ProjectFiles.EXTENSION}") }.orEmpty() }
            val found = withContext(offWindowFiles) {
                ProjectFiles.rootOf(names) { name ->
                    runCatching { ProjectFiles.saysProject(headOf(File(directory, name))) }.getOrDefault(false)
                }
            }
            when (found) {
                is ProjectFiles.Root.At -> return File(directory, found.name).path
                // Which of several is meant is asked, never guessed (FEAT-22).
                is ProjectFiles.Root.Choose -> return dialog.ask(
                    FileQuestion(Language.spoken.pickerOpenWhichProject(), FileWork.Open, listOf(PROJECT), start = directory.toPath()),
                )?.path?.toString()
                ProjectFiles.Root.None -> Unit
            }
        }
        return null
    }

    override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? {
        val file = place?.let(::File)
            ?: dialog.ask(
                FileQuestion(
                    Language.spoken.pickerExportAs(form.extension.uppercase()),
                    FileWork.Save,
                    listOf(typeOf(form)),
                    fileNameOf(name),
                ),
            )?.path?.toFile()
            ?: return null
        withContext(offWindowFiles) {
            try {
                writeWhole(file.toPath(), bytes)
            } catch (failed: IOException) {
                throw FileFailure(Language.spoken.pickerCouldNotBeWritten(file.path, failed.message.orEmpty()), failed)
            }
        }
        return SavedFile(file.nameWithoutExtension, file.path)
    }

    /**
     * Each file at [places] as it is written: the folders holding them watched by the system, a file's place said once
     * its writes have paused for [SETTLED], so a file written in pieces, or beside itself and then moved over itself, is
     * read whole.
     */
    override fun changes(places: Set<String>): Flow<String> = changesTo(places.groupBy { File(it).absoluteFile.toPath() })

    /** Several files may belong to one linked project. Settle writes together by source. */
    fun changesTo(wanted: Map<Path, List<String>>, changedSinceRead: () -> Set<String> = { emptySet() }): Flow<String> {
        if (wanted.isEmpty()) return emptyFlow()
        return callbackFlow {
            val service = FileSystems.getDefault().newWatchService()
            val folders = wanted.keys.mapNotNullTo(linkedSetOf()) { it.parent }.filterTo(hashSetOf()) { Files.isDirectory(it) }
            folders.forEach { folder ->
                folder.register(
                    service,
                    StandardWatchEventKinds.ENTRY_CREATE,
                    StandardWatchEventKinds.ENTRY_MODIFY,
                    StandardWatchEventKinds.ENTRY_DELETE,
                )
            }
            val watched = wanted.keys.filter { it.parent in folders }
            watch.watching(watched)
            // Waits on the system for as long as the files are watched: never counted as work off the window's thread.
            val watching = launch(Dispatchers.IO) {
                changedSinceRead().forEach { send(it) }
                while (isActive) {
                    val key = try {
                        service.take()
                    } catch (_: ClosedWatchServiceException) {
                        break
                    }
                    val folder = key.watchable() as Path
                    key.pollEvents().mapNotNull { (it.context() as? Path)?.let(folder::resolve) }.forEach { written ->
                        wanted[written]?.let {
                            it.forEach { place -> send(place) }
                            watch.heard(written)
                        }
                    }
                    key.reset()
                }
            }
            awaitClose {
                watch.unwatched(watched)
                service.close()
                watching.cancel()
            }
        }.groupedSettling()
    }

    internal companion object {
        /** A project by its own file, in the directory shown whatever else that holds. */
        val PROJECT: FileType
            get() = FileType(
                Language.spoken.pickerDittocadProjects(),
                listOf(ProjectFiles.EXTENSION),
                Language.spoken.pickerDittocadProjectsAbout(),
                project = true,
            )

        /** A project by its directory, called as what is typed. */
        val PROJECT_DIRECTORY: FileType
            get() = FileType(
                Language.spoken.pickerProjectDirectory(),
                emptyList(),
                Language.spoken.pickerProjectDirectoryAbout(),
                project = true,
            )

        /** A project in a repository, which the steps after this ask for. */
        val PROJECT_ON_GITHUB: FileType get() = FileType(Language.spoken.githubProjectOnGithub(), emptyList(), elsewhere = true)

        /** The first lines of [file], where a project's own file says so, read without reading it whole. */
        private fun headOf(file: File): String = file.bufferedReader().use { reader ->
            generateSequence { reader.readLine() }.takeWhile(ProjectFiles::isHeadLine).joinToString("\n")
        }

        /** The project's files under [folder] as a piece reads them, one by one; hidden folders such as `.git` passed over. */
        private class FolderSource(private val folder: File) : ProjectPieces.Source {
            override fun read(place: String): String = fileText(File(folder, place).readBytes())

            override fun list(folder: String): List<String> = File(this.folder, folder).listFiles().orEmpty()
                .filter { !it.name.startsWith(".") }.map { if (it.isDirectory) it.name + "/" else it.name }.sorted()
        }

        /** The places of the files in [folder] and the folders in it, parted by `/`, hidden folders such as `.git` passed over. */
        private fun filesIn(folder: File): List<String> =
            folder.walkTopDown().onEnter { it == folder || !it.name.startsWith(".") }.filter { it.isFile }
                .map { it.relativeTo(folder).invariantSeparatorsPath }.toList()

        private val SETTLED = 300.milliseconds

        /** Each place said once its burst of writes has paused for [SETTLED], however many places are written together. */
        private fun Flow<String>.groupedSettling(): Flow<String> = channelFlow {
            val pending = HashMap<String, Job>()
            collect { place ->
                pending.remove(place)?.cancel()
                pending[place] = launch {
                    delay(SETTLED)
                    send(place)
                }
            }
        }

        private val OPENED: FileType get() = FileType(Language.spoken.pickerDittocadDocuments(), FileForm.OPENED)
    }
}
