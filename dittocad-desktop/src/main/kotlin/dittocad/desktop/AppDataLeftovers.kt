package dittocad.desktop

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.io.path.deleteRecursively
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name

/**
 * What earlier dittoCADs left in Windows' AppData, where dittoCAD writes nothing: the only file of the app that names it
 * (AppDataRuleTest), and only to clear it. The first packed exes unpacked themselves in `dittoCAD\builds`, some 600 MB a
 * build; document icons were kept in `ditto\icons`. `ditto\shell` and `ditto\thumbnails` belong to every ditto app, so
 * they stay.
 */
internal object AppDataLeftovers {
    /** The user's local AppData on Windows, or null elsewhere. */
    fun folder(
        os: String = System.getProperty("os.name").orEmpty(),
        env: (String) -> String? = System::getenv,
        userHome: String = System.getProperty("user.home"),
    ): Path? = if (os.startsWith("Windows")) {
        env("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(Path::of) ?: Path.of(userHome, "AppData", "Local")
    } else {
        null
    }

    /** Whether [path], as the registry holds it, is a file ditto apps kept in AppData. */
    fun holds(path: String): Boolean = OWN in path.replace('/', '\\').lowercase()

    /**
     * Removes from [local] the builds earlier exes unpacked and the document icon, with the folders this empties.
     * Only a folder that holds an unpacked build goes, and only while nothing runs from it: Windows renames no folder
     * in use. Anything else found there stays.
     */
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun clear(local: Path) {
        val builds = local.resolve("dittoCAD").resolve("builds")
        for (build in runCatching { builds.listDirectoryEntries() }.getOrDefault(emptyList())) {
            if (!Files.isDirectory(build, LinkOption.NOFOLLOW_LINKS) || !Files.isRegularFile(build.resolve(LAUNCH))) continue
            runCatching {
                val gone = if (build.name.startsWith(GONE)) build else Files.move(build, builds.resolve(GONE + build.name))
                // What marks it as a build goes last, so one removed halfway is known again at the next start.
                gone.listDirectoryEntries().filter { it.name != LAUNCH }.forEach { it.deleteRecursively() }
                gone.deleteRecursively()
            }
        }
        val icons = local.resolve("ditto").resolve("icons")
        runCatching { icons.resolve(DOC_ICON_ICO).deleteIfExists() }
        // A folder with anything left in it is not deleted.
        listOf(builds, builds.parent, icons).forEach { runCatching { it.deleteIfExists() } }
    }

    /**
     * Clears [local] only once [putRight] has read the registry back and found nothing in it that names what goes: never
     * where it says no, as in a run with a home of its own, nor where it failed.
     */
    fun clearOnceRight(local: Path, putRight: () -> Boolean) {
        if (runCatching(putRight).getOrDefault(false)) clear(local)
    }

    /** Clears them away from the app's start, on a thread of its own; the file types let go of them first. */
    fun clearAside() {
        val local = folder() ?: return
        Thread({
            clearOnceRight(local, ShellFiles::putRight)
        }, "dittocad-appdata-leftovers").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }.start()
    }

    private const val OWN = "\\appdata\\local\\ditto\\"
    private const val LAUNCH = "dittoCAD.launch"
    private const val GONE = "gone-"
}
