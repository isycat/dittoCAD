package dittocad.ui

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.KnownFolders
import com.sun.jna.platform.win32.Shell32Util
import com.sun.jna.platform.win32.WinBase
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/** What a place in the picker's side is: one of home's usual folders, a drive, a network share or a mounted volume. */
enum class PlaceKind { HOME, DESKTOP, DOCUMENTS, DOWNLOADS, DRIVE, REMOVABLE, NETWORK, VOLUME }

/** A place the file picker lists down its side, under its group's heading. */
data class FilePlace(val name: String, val path: Path, val kind: PlaceKind)

/** A heading of the picker's side and the places under it. */
data class PlaceGroup(val title: String, val places: List<FilePlace>)

/** How a drive is attached, as Windows tells it. */
enum class DriveKind { LOCAL, REMOVABLE, NETWORK }

/** A mounted file system: where it is mounted and its type (`ext4`, `cifs`, `smbfs`, `apfs`). */
data class Mount(val path: Path, val type: String)

/**
 * What the system tells of its places, asked once as a picker opens and off the interface's thread: home, where home's
 * usual folders are (Windows may keep them elsewhere, as in OneDrive), the drives, and what is mounted.
 */
interface SystemPlaces {
    val home: Path

    /** Where the system keeps [kind] (desktop, documents or downloads); null where it does not say. */
    fun knownFolder(kind: PlaceKind): Path?

    fun roots(): List<Path>

    fun driveKind(root: Path): DriveKind

    /** A drive's own name, as `Data`; null where it has none. */
    fun driveLabel(root: Path): String?

    /** What is mounted that a person would look for: Linux's /proc/mounts, macOS's /Volumes, gvfs's shares. */
    fun mounts(): List<Mount>

    fun isFolder(path: Path): Boolean
}

/** What a usual directory is called in the language spoken now; [name] is its name on disk. */
private fun usualName(kind: PlaceKind, name: String): String = when (kind) {
    PlaceKind.DESKTOP -> Language.spoken.pickerDesktop()
    PlaceKind.DOCUMENTS -> Language.spoken.pickerDocuments()
    PlaceKind.DOWNLOADS -> Language.spoken.pickerDownloads()
    else -> name
}

private val USUAL = listOf(PlaceKind.DESKTOP to "Desktop", PlaceKind.DOCUMENTS to "Documents", PlaceKind.DOWNLOADS to "Downloads")

/** The types of file system that are shares on another computer. */
private val NETWORK_TYPES =
    setOf("nfs", "nfs4", "cifs", "smb3", "smbfs", "afpfs", "webdav", "davfs", "fuse.sshfs", "sshfs", "fuse.gvfsd-fuse", "gvfs")

/**
 * The places the picker lists on [os]: home and its usual folders where they are there; then, on Windows, each drive
 * letter (network drives apart, under Network); on macOS, the computer and each volume in /Volumes; on Linux, the file
 * system and each drive mounted under /media, /run/media or /mnt, shares under Network.
 */
fun placesOf(os: HostOs, system: SystemPlaces): List<PlaceGroup> {
    val usual = listOf(FilePlace(Language.spoken.pickerHome(), system.home, PlaceKind.HOME)) + USUAL.mapNotNull { (kind, name) ->
        (system.knownFolder(kind) ?: system.home.resolve(name)).takeIf(system::isFolder)?.let { FilePlace(usualName(kind, name), it, kind) }
    }
    val (shares, local) = when (os) {
        HostOs.WINDOWS -> system.roots().map { root ->
            val letter = root.toString().removeSuffix("\\")
            val kind = system.driveKind(root)
            val name = system.driveLabel(root)?.takeIf { it.isNotBlank() }?.let { "$it ($letter)" } ?: letter
            FilePlace(
                name,
                root,
                if (kind ==
                    DriveKind.NETWORK
                ) {
                    PlaceKind.NETWORK
                } else if (kind == DriveKind.REMOVABLE) {
                    PlaceKind.REMOVABLE
                } else {
                    PlaceKind.DRIVE
                },
            )
        }
        HostOs.MAC -> listOf(FilePlace(Language.spoken.pickerComputer(), system.roots().firstOrNull() ?: Path.of("/"), PlaceKind.DRIVE)) +
            system.mounts().map { FilePlace(it.path.name, it.path, if (it.type in NETWORK_TYPES) PlaceKind.NETWORK else PlaceKind.VOLUME) }
        HostOs.LINUX -> listOf(FilePlace(Language.spoken.pickerFileSystem(), Path.of("/"), PlaceKind.DRIVE)) + system.mounts()
            .filter(::personal)
            .map { FilePlace(it.path.name, it.path, if (it.type in NETWORK_TYPES) PlaceKind.NETWORK else PlaceKind.VOLUME) }
    }.partition { it.kind == PlaceKind.NETWORK }
    return listOfNotNull(
        PlaceGroup(Language.spoken.pickerPlaces(), usual),
        PlaceGroup(
            if (os ==
                HostOs.MAC
            ) {
                Language.spoken.pickerLocations()
            } else {
                Language.spoken.pickerDrives()
            },
            local,
        ).takeIf { local.isNotEmpty() },
        PlaceGroup(Language.spoken.pickerNetwork(), shares).takeIf { shares.isNotEmpty() },
    )
}

/** Whether a Linux mount is one a person looks for: a drive or share mounted for them, never the system's own. */
private fun personal(mount: Mount): Boolean {
    val at = mount.path.toString().replace('\\', '/')
    return at.startsWith("/media/") || at.startsWith("/run/media/") || at.startsWith("/mnt/") ||
        "/gvfs/" in at || (mount.type in NETWORK_TYPES && at != "/")
}

/** The places of the system this runs on, read from it. */
class RunningPlaces(private val os: HostOs = HOST_OS) : SystemPlaces {
    override val home: Path = Path.of(System.getProperty("user.home"))

    override fun knownFolder(kind: PlaceKind): Path? = if (os != HostOs.WINDOWS) {
        null
    } else {
        val id = when (kind) {
            PlaceKind.DESKTOP -> KnownFolders.FOLDERID_Desktop
            PlaceKind.DOCUMENTS -> KnownFolders.FOLDERID_Documents
            PlaceKind.DOWNLOADS -> KnownFolders.FOLDERID_Downloads
            else -> return null
        }
        runCatching { Path.of(Shell32Util.getKnownFolderPath(id)) }.getOrNull()
    }

    override fun roots(): List<Path> = File.listRoots().map { it.toPath() }

    override fun driveKind(root: Path): DriveKind = if (os != HostOs.WINDOWS) {
        DriveKind.LOCAL
    } else {
        when (runCatching { Kernel32.INSTANCE.GetDriveType(root.toString()) }.getOrDefault(WinBase.DRIVE_FIXED)) {
            WinBase.DRIVE_REMOTE -> DriveKind.NETWORK
            WinBase.DRIVE_REMOVABLE, WinBase.DRIVE_CDROM -> DriveKind.REMOVABLE
            else -> DriveKind.LOCAL
        }
    }

    // A network drive away from its network can take seconds to answer: only local drives are asked their names.
    override fun driveLabel(root: Path): String? = if (driveKind(root) != DriveKind.LOCAL) {
        null
    } else {
        runCatching { Files.getFileStore(root).name() }.getOrNull()
    }

    override fun mounts(): List<Mount> = when (os) {
        HostOs.WINDOWS -> emptyList()
        HostOs.MAC -> runCatching { Path.of("/Volumes").listDirectoryEntries() }.getOrDefault(emptyList())
            .map { Mount(it, runCatching { Files.getFileStore(it).type() }.getOrDefault("")) }
        HostOs.LINUX -> procMounts() + gvfsShares()
    }

    override fun isFolder(path: Path): Boolean = runCatching { path.isDirectory() }.getOrDefault(false)

    private fun procMounts(): List<Mount> = runCatching { File("/proc/mounts").readLines() }.getOrDefault(emptyList()).mapNotNull { line ->
        val fields = line.split(' ')
        // /proc/mounts writes a space in a mount point as \040.
        if (fields.size < MOUNT_FIELDS) null else Mount(Path.of(fields[1].replace("\\040", " ")), fields[2])
    }

    private fun gvfsShares(): List<Mount> {
        val uid = runCatching { Files.getAttribute(home, "unix:uid") }.getOrNull() ?: return emptyList()
        return runCatching { Path.of("/run/user/$uid/gvfs").listDirectoryEntries() }.getOrDefault(emptyList()).map { Mount(it, "gvfs") }
    }
}

/** The fields of a line of /proc/mounts read: the device, where it is mounted, and its type. */
private const val MOUNT_FIELDS = 3
