package dittocad.ui

import com.isycat.compose.ui.FileTypeFilter
import com.isycat.compose.ui.NativeFileDialogs
import dittocad.exchange.fileText
import dittocad.model.document.ProjectFolder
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
import java.awt.Window
import java.io.File
import java.io.IOException
import java.nio.file.ClosedWatchServiceException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardWatchEventKinds
import kotlin.time.Duration.Companion.milliseconds

/**
 * Parts' files on the desktop: opened and saved through the platform's own dialogs, modal to the window [owner] gives,
 * each file's place its path, and every write made whole beside the file before it replaces it.
 */
class DesktopFiles(private val owner: () -> Window?) : PlacedFiles {
    override suspend fun pick(): OpenedFile? =
        NativeFileDialogs.openFiles(owner(), "Open part", filters = listOf(OPENED)).firstOrNull()?.let { read(it.path) }

    override suspend fun pickText(title: String, kind: String, extensions: List<String>): PickedText? {
        val file =
            NativeFileDialogs.openFiles(owner(), title, filters = listOf(FileTypeFilter(kind, extensions))).firstOrNull() ?: return null
        return withContext(Dispatchers.IO) {
            try {
                PickedText(file.name, fileText(file.readBytes()))
            } catch (failed: IOException) {
                throw FileFailure("${file.path} could not be read: ${failed.message}", failed)
            }
        }
    }

    override suspend fun read(place: String): OpenedFile = withContext(Dispatchers.IO) {
        val file = File(place)
        if (!file.isFile) throw FileFailure("${file.path} is not there any more")
        try {
            OpenedFile.of(file.name, file.readBytes(), file.path)
        } catch (failed: IOException) {
            throw FileFailure("${file.path} could not be read: ${failed.message}", failed)
        }
    }

    override suspend fun choose(name: String, forms: List<FileForm>): String? {
        val (first, others) = forms.first() to forms.drop(1)
        return NativeFileDialogs.saveFile(
            owner(),
            "Save as",
            fileName = "$name.${first.extension}",
            filter = FileTypeFilter(first.kind, first.extension),
            alsoAs = others.map { FileTypeFilter(it.kind, it.extension) },
        )?.path
    }

    override suspend fun chooseFolder(title: String): String? = NativeFileDialogs.pickFolder(owner(), title)?.path

    override fun placeIn(folder: String, name: String, form: FileForm): String = File(folder, "$name.${form.extension}").path

    override suspend fun readFolder(place: String): Map<String, String> = withContext(Dispatchers.IO) {
        val folder = File(place).absoluteFile.parentFile
        try {
            filesIn(folder).filter {
                it.endsWith(JSON) || it == ProjectFolder.ROOT
            }.associateWith { fileText(File(folder, it).readBytes()) }
        } catch (failed: IOException) {
            throw FileFailure("${folder.path} could not be read: ${failed.message}", failed)
        }
    }

    override suspend fun writeFolder(place: String, files: Map<String, String>) = withContext(Dispatchers.IO) {
        val folder = File(place).absoluteFile.parentFile
        try {
            files.forEach { (at, text) -> replace(File(folder, at).also { it.parentFile.mkdirs() }, text.encodeToByteArray()) }
            ProjectFolder.stale(filesIn(folder).toSet(), files.keys).forEach { File(folder, it).delete() }
            // A folder a part or an assembly no longer has goes, where nothing else is left in it.
            folder.walkBottomUp().filter { it != folder && it.isDirectory && it.list()?.isEmpty() == true }.forEach(File::delete)
        } catch (failed: IOException) {
            throw FileFailure("${folder.path} could not be written: ${failed.message}", failed)
        }
    }

    override suspend fun write(bytes: ByteArray, name: String, place: String?, form: FileForm): SavedFile? {
        val file = place?.let(::File)
            ?: NativeFileDialogs.saveFile(
                owner(),
                "Save as ${form.kind}",
                fileName = "$name.${form.extension}",
                filter = FileTypeFilter(form.kind, form.extension),
            )
            ?: return null
        withContext(Dispatchers.IO) {
            try {
                replace(file, bytes)
            } catch (failed: IOException) {
                throw FileFailure("${file.path} could not be written: ${failed.message}", failed)
            }
        }
        return SavedFile(file.nameWithoutExtension, file.path)
    }

    /**
     * Each file at [places] as it is written: the folders holding them watched by the system, a file's place said once
     * its writes have paused for [SETTLED], so a file written in pieces, or beside itself and then moved over itself, is
     * read whole.
     */
    override fun changes(places: Set<String>): Flow<String> {
        if (places.isEmpty()) return emptyFlow()
        val wanted = places.associateBy { File(it).absoluteFile.toPath() }
        return callbackFlow {
            val service = FileSystems.getDefault().newWatchService()
            wanted.keys.mapNotNull { it.parent }.distinct().filter { Files.isDirectory(it) }.forEach { folder ->
                folder.register(service, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY)
            }
            val watching = launch(Dispatchers.IO) {
                while (isActive) {
                    val key = try {
                        service.take()
                    } catch (_: ClosedWatchServiceException) {
                        break
                    }
                    val folder = key.watchable() as Path
                    key.pollEvents().mapNotNull { (it.context() as? Path)?.let(folder::resolve) }.forEach { written ->
                        wanted[written]?.let(::trySend)
                    }
                    key.reset()
                }
            }
            awaitClose {
                service.close()
                watching.cancel()
            }
        }.groupedSettling()
    }

    private companion object {
        const val JSON = ".json"

        /** [file] made [bytes], written whole beside it first, so a reader never sees it half written. */
        fun replace(file: File, bytes: ByteArray) {
            val writing = File(file.path + ".writing")
            writing.writeBytes(bytes)
            Files.move(writing.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }

        /** The places of the files in [folder] and the folders in it, parted by `/`, hidden folders such as `.git` passed over. */
        fun filesIn(folder: File): List<String> =
            folder.walkTopDown().onEnter { it == folder || !it.name.startsWith(".") }.filter { it.isFile }
                .map { it.relativeTo(folder).invariantSeparatorsPath }.toList()

        val SETTLED = 300.milliseconds

        /** Each place said once its burst of writes has paused for [SETTLED], however many places are written together. */
        fun Flow<String>.groupedSettling(): Flow<String> = channelFlow {
            val pending = HashMap<String, Job>()
            collect { place ->
                pending.remove(place)?.cancel()
                pending[place] = launch {
                    delay(SETTLED)
                    send(place)
                }
            }
        }

        val OPENED = FileTypeFilter("dittoCAD parts, STEP and DXF files", FileForm.OPENED)
    }
}
