package dittocad.ui

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

/** The places the picker's side lists, on each system, from what a faked system tells. */
class FilePlacesTest {
    private class Fake(
        override val home: Path,
        val folders: Set<Path>,
        val roots: List<Path> = emptyList(),
        val kinds: Map<Path, DriveKind> = emptyMap(),
        val labels: Map<Path, String> = emptyMap(),
        val mounted: List<Mount> = emptyList(),
        val known: Map<PlaceKind, Path> = emptyMap(),
    ) : SystemPlaces {
        override fun knownFolder(kind: PlaceKind) = known[kind]
        override fun roots() = roots
        override fun driveKind(root: Path) = kinds[root] ?: DriveKind.LOCAL
        override fun driveLabel(root: Path) = labels[root]
        override fun mounts() = mounted
        override fun isFolder(path: Path) = path in folders
    }

    private fun List<PlaceGroup>.named() = associate { group -> group.title to group.places.map { it.name } }

    @Test
    fun windowsListsKnownFoldersDrivesAndNetworkDrives() {
        val home = Path.of("C:\\Users\\ella")
        val desktop = Path.of("C:\\Users\\ella\\OneDrive\\Desktop")
        val c = Path.of("C:\\")
        val d = Path.of("D:\\")
        val e = Path.of("E:\\")
        val z = Path.of("Z:\\")
        val system = Fake(
            home,
            setOf(desktop, home.resolve("Documents"), home.resolve("Downloads")),
            roots = listOf(c, d, e, z),
            kinds = mapOf(e to DriveKind.REMOVABLE, z to DriveKind.NETWORK),
            labels = mapOf(c to "Windows", d to "Data"),
            known = mapOf(PlaceKind.DESKTOP to desktop),
        )
        val places = placesOf(HostOs.WINDOWS, system)
        assertEquals(
            mapOf(
                "Places" to listOf("Home", "Desktop", "Documents", "Downloads"),
                "Drives" to listOf("Windows (C:)", "Data (D:)", "E:"),
                "Network" to listOf("Z:"),
            ),
            places.named(),
        )
        assertEquals(desktop, places.first().places[1].path, "a desktop kept in OneDrive is where Windows says")
        assertEquals(PlaceKind.REMOVABLE, places[1].places[2].kind)
    }

    @Test
    fun usualFoldersThatAreNotThereAreLeftOut() {
        val home = Path.of("/home/ella")
        val places = placesOf(HostOs.LINUX, Fake(home, setOf(home.resolve("Documents"))))
        assertEquals(listOf("Home", "Documents"), places.first().places.map { it.name })
    }

    @Test
    fun macOsListsTheComputerAndItsVolumesSharesUnderNetwork() {
        val home = Path.of("/Users/ella")
        val system = Fake(
            home,
            setOf(home.resolve("Desktop"), home.resolve("Documents"), home.resolve("Downloads")),
            roots = listOf(Path.of("/")),
            mounted = listOf(
                Mount(Path.of("/Volumes/Macintosh HD"), "apfs"),
                Mount(Path.of("/Volumes/USB"), "msdos"),
                Mount(Path.of("/Volumes/share"), "smbfs"),
            ),
        )
        assertEquals(
            mapOf(
                "Places" to listOf("Home", "Desktop", "Documents", "Downloads"),
                "Locations" to listOf("Computer", "Macintosh HD", "USB"),
                "Network" to listOf("share"),
            ),
            placesOf(HostOs.MAC, system).named(),
        )
    }

    @Test
    fun linuxListsDrivesMountedForThePersonAndSharesNeverTheSystemsOwnMounts() {
        val home = Path.of("/home/ella")
        val system = Fake(
            home,
            emptySet(),
            mounted = listOf(
                Mount(Path.of("/"), "ext4"),
                Mount(Path.of("/proc"), "proc"),
                Mount(Path.of("/boot/efi"), "vfat"),
                Mount(Path.of("/media/ella/USB STICK"), "vfat"),
                Mount(Path.of("/run/media/ella/Backup"), "ext4"),
                Mount(Path.of("/mnt/nas"), "cifs"),
                Mount(Path.of("/srv/data"), "nfs4"),
                Mount(Path.of("/run/user/1000/gvfs/smb-share=cad"), "gvfs"),
            ),
        )
        assertEquals(
            mapOf(
                "Places" to listOf("Home"),
                "Drives" to listOf("File system", "USB STICK", "Backup"),
                "Network" to listOf("nas", "data", "smb-share=cad"),
            ),
            placesOf(HostOs.LINUX, system).named(),
        )
    }
}
