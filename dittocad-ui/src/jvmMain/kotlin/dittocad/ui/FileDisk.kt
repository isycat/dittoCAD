package dittocad.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ViewInAr
import com.isycat.compose.ditto.Disk
import com.isycat.compose.ditto.DittoIcons
import com.isycat.compose.ditto.FileEntry
import com.isycat.compose.ditto.FilePlace
import com.isycat.compose.ditto.Usual
import kotlinx.coroutines.withContext
import toolkit.files.path
import toolkit.shell.SystemPlace
import toolkit.shell.SystemPlaces
import toolkit.ui.SystemClipboard
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.file.AccessDeniedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.coroutines.CoroutineContext
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.name

/**
 * The computer's files as the shared file dialog reads them, always on [io], never the interface's thread: a directory of
 * thousands of files, or one on a sleeping drive, never holds a frame. Down its side stand [system]'s places.
 */
class FileDisk(
    private val system: SystemPlaces = SystemPlaces.current,
    private val os: HostOs = HOST_OS,
    private val io: CoroutineContext = offWindowFiles,
    /** The path a paste opens: a file copied in the file manager, or text naming one whole. */
    private val pasted: () -> String? = ::copiedPath,
) : Disk {
    /** [work] off the interface's thread; what stops it is said in words for the user, put in a sentence by [saying]. */
    private suspend fun <T> reading(saying: (why: String) -> String = { it }, work: () -> T): T = withContext(io) {
        try {
            work()
        } catch (failed: IOException) {
            throw IOException(saying(why(failed)), failed)
        }
    }

    override suspend fun list(directory: String?): List<FileEntry> = reading {
        if (directory == null) {
            FileSystems.getDefault().rootDirectories.map { FileEntry(it.toString(), driveName(it), directory = true) }
        } else {
            Files.newDirectoryStream(Path.of(directory)).use { stream -> stream.map(::entryOf) }
        }
    }

    /** What [path] is; one whose attributes can't be read still shows, its size and date unknown. */
    private fun entryOf(path: Path): FileEntry {
        val read = runCatching { Files.readAttributes(path, BasicFileAttributes::class.java) }.getOrNull()
            ?: runCatching { Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull()
        val isDirectory = read?.isDirectory == true
        return FileEntry(
            path.toString(),
            path.name,
            isDirectory,
            read?.size()?.takeIf { !isDirectory },
            read?.lastModifiedTime()?.toMillis(),
            path.name.startsWith(".") || runCatching { Files.isHidden(path) }.getOrDefault(false),
            DOCUMENT_ICON.takeIf { !isDirectory && path.extension.lowercase() in FileForm.OPENED },
        )
    }

    override suspend fun entry(path: String): FileEntry? = reading { Path.of(path).takeIf { Files.exists(it) }?.let(::entryOf) }

    override suspend fun places(): List<FilePlace> = reading { system.usual().map(::placeOf) + system.volumes().map(::placeOf) }

    private fun placeOf(place: SystemPlace): FilePlace {
        val (icon, group, usual) = when (place.kind) {
            SystemPlace.Kind.HOME -> Triple(DittoIcons.Home, Language.spoken.pickerPlaces(), Usual.Home)
            SystemPlace.Kind.DESKTOP -> Triple(DittoIcons.DesktopWindows, Language.spoken.pickerPlaces(), Usual.Desktop)
            SystemPlace.Kind.DOCUMENTS -> Triple(DittoIcons.Description, Language.spoken.pickerPlaces(), Usual.Documents)
            SystemPlace.Kind.DOWNLOADS -> Triple(DittoIcons.Download, Language.spoken.pickerPlaces(), Usual.Downloads)
            SystemPlace.Kind.DRIVE, SystemPlace.Kind.REMOVABLE -> Triple(DittoIcons.HardDrive, Language.spoken.pickerDrives(), null)
            SystemPlace.Kind.NETWORK -> Triple(DittoIcons.HardDrive, Language.spoken.pickerNetwork(), null)
            else -> Triple(DittoIcons.Folder, Language.spoken.pickerPlaces(), null)
        }
        val name = when (usual) {
            Usual.Home -> Language.spoken.pickerHome()
            Usual.Desktop -> Language.spoken.pickerDesktop()
            Usual.Documents -> Language.spoken.pickerDocuments()
            Usual.Downloads -> Language.spoken.pickerDownloads()
            null -> place.name
        }
        return FilePlace(name, place.directory.path.toString(), icon, group, usual)
    }

    override suspend fun make(directory: String, name: String): String =
        reading({ Language.spoken.pickerCantMakeDirectory(directory, it) }) { Files.createDirectory(Path.of(directory, name)).toString() }

    override suspend fun rename(path: String, name: String): String {
        val from = Path.of(path)
        return reading({ Language.spoken.pickerCantRename(from.name, it) }) { Files.move(from, from.resolveSibling(name)).toString() }
    }

    override fun parent(path: String): String? = Path.of(path).parent?.toString()

    override fun name(path: String): String = Path.of(path).let { if (it.parent == null) driveName(it) else it.name }

    override fun resolve(directory: String?, typed: String): String? =
        pathOf(typed.trim())?.let { locationOf(directory?.let(Path::of), it) }?.toString()

    override fun refuses(name: String): String? = when {
        name.isBlank() -> Language.spoken.pickerNameNeeded()
        name.any { it in "\\/:*?\"<>|" || it < ' ' } -> Language.spoken.pickerNameCannotHold()
        name.trimEnd() != name || name.endsWith('.') -> Language.spoken.pickerNameCannotEnd()
        else -> null
    }

    override suspend fun copied(): String? = pasted()

    override fun written(modified: Long): String {
        val at = Instant.ofEpochMilli(modified).atZone(ZoneId.systemDefault())
        val locale = Locale.forLanguageTag(Language.current.tag)
        return if (at.toLocalDate() == LocalDate.now()) {
            Language.spoken.pickerToday(DateTimeFormatter.ofPattern("HH:mm", locale).format(at))
        } else {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale).format(at)
        }
    }

    /** Why [failure] stopped a read or write; on macOS, where a refusal is put right. */
    private fun why(failure: IOException): String = when (failure) {
        is AccessDeniedException -> if (os == HostOs.MAC) Language.spoken.pickerAccessDeniedMac() else Language.spoken.pickerAccessDenied()
        is NoSuchFileException -> Language.spoken.pickerNoLongerThere()
        is FileAlreadyExistsException -> Language.spoken.pickerIsAlreadyThere(failure.file?.let { Path.of(it).name }.orEmpty())
        is FileSystemException -> failure.reason ?: failure::class.simpleName.orEmpty()
        else -> failure.message ?: failure::class.simpleName.orEmpty()
    }

    companion object {
        private val DOCUMENT_ICON = Icons.Outlined.ViewInAr

        /** A drive's root as its row names it: `C:`, or `/`. */
        private fun driveName(root: Path): String = root.toString().removeSuffix("\\").removeSuffix("/").ifEmpty { "/" }

        /** Where a dialog asked to start at [start] opens: there if a directory, its directory if a file, else [last], or home. */
        fun startDirectory(start: Path?, last: Path?): Path? =
            sequenceOf(start, start?.parent, last, Path.of(System.getProperty("user.home")))
                .filterNotNull().map { it.toAbsolutePath().normalize() }
                .firstOrNull { runCatching { it.isDirectory() }.getOrDefault(false) }
    }
}

/** [text] as a location, from [base] where it is not whole; `~` is home. Null where it is none. */
internal fun locationOf(base: Path?, text: String): Path? {
    if (text.isEmpty()) return null
    val home = System.getProperty("user.home")
    val expanded = if (text == "~" || text.startsWith("~/") || text.startsWith("~\\")) home + text.drop(1) else text
    return try {
        val path = Path.of(expanded)
        (if (path.isAbsolute || base == null) path else base.resolve(path)).toAbsolutePath().normalize()
    } catch (_: InvalidPathException) {
        null
    }
}

/** The file copied in the system's file manager, or the copied text where it is a whole path; null where neither is. */
private fun copiedPath(): String? = SystemClipboard.files().firstOrNull()?.path?.toString()
    ?: SystemClipboard.text()?.trim()?.removeSurrounding("\"")?.takeIf { '\n' !in it }?.let { text ->
        pathOf(text)?.takeIf { text.startsWith("~") || runCatching { Path.of(it).isAbsolute }.getOrDefault(false) }
            ?.let { locationOf(null, it) }?.toString()
    }

/** The path a file's [uri] names: a file: URI as the system writes it, or a plain path. */
internal fun pathOf(uri: String): String? = runCatching { if (uri.startsWith("file:")) File(URI(uri)).path else uri }.getOrNull()
