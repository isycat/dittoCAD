package dittocad.desktop

import dittocad.ui.Slicer
import java.io.File

/**
 * The slicers installed on Linux, in the order trusted: the applications menu's `.desktop` entries (the user's, the
 * system's, Flatpak's and Snap's, as [environment]'s XDG folders name them, which also say which program opens a slicer's
 * addresses and mesh files), then commands on the search path, then AppImages in the folders they are kept in. An entry
 * is told for which slicer it is by its Name or its id (a Flatpak id's last part, as `com.bambulab.BambuStudio`), a
 * command by its name, an AppImage by how its name starts; the newest kept where there are several. Each is started as
 * its entry's Exec says, the file where Exec takes one, or by its program and the file.
 */
class LinuxSlicers(private val environment: Map<String, String> = System.getenv()) : SlicerFinder {
    private val home = File(environment["HOME"] ?: System.getProperty("user.home"))
    private val path = environment["PATH"].orEmpty().split(File.pathSeparatorChar).filter { it.isNotBlank() }.map(::File)

    override fun found(): List<Slicer> {
        val entries = entries()
        val commands = path.flatMap { it.listFiles().orEmpty().filter(File::isFile) }
        val appImages = appImageFolders().flatMap { folder ->
            folder.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".AppImage", ignoreCase = true) }
        }
        return KNOWN_SLICERS.mapNotNull { known ->
            val launches = sequenceOf(
                { entries.filter { (id, entry) -> entry.isFor(known, id) }.map { it.second.launch }.filter(::runnable) },
                { commands.filter { known.named(it.name) }.map { launch(it.absolutePath) } },
                { appImages.filter { known.startsAs(it.name.removeSuffix(".AppImage")) }.map { launch(it.absolutePath) } },
            ).map { it() }.firstOrNull { it.isNotEmpty() }
            launches?.maxWithOrNull(NEWEST)?.let { Slicer(known.name, it) }
        }
    }

    /** Each application entry by its id, the user's first, so an entry the user made hides the system's of the same id. */
    private fun entries(): List<Pair<String, Entry>> {
        val dataHome = environment["XDG_DATA_HOME"]?.takeIf { it.isNotBlank() } ?: "${home.path}/.local/share"
        val dataDirs = environment["XDG_DATA_DIRS"]?.takeIf { it.isNotBlank() } ?: "/usr/local/share:/usr/share"
        val folders = (
            listOf(dataHome) + dataDirs.split(File.pathSeparatorChar) +
                listOf("${home.path}/.local/share/flatpak/exports/share", "/var/lib/flatpak/exports/share")
            ).filter { it.isNotBlank() }.map { File(it, "applications") } + File("/var/lib/snapd/desktop/applications")
        return folders.distinctBy { it.absolutePath }.flatMap { folder ->
            folder.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".desktop") }
                .mapNotNull { file -> Entry.read(file.readText())?.let { file.name.removeSuffix(".desktop") to it } }
        }.distinctBy { it.first }
    }

    private fun appImageFolders(): List<File> {
        val folders = listOf("Applications", "AppImages", ".local/bin", "Downloads").map { File(home, it) } + File("/opt")
        return folders + folders.flatMap { folder -> folder.listFiles().orEmpty().filter(File::isDirectory) }
    }

    /** Whether the program [launch] runs is there: its path, or a command on the search path. */
    private fun runnable(launch: String): Boolean {
        val program = WORD.find(launch)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } } ?: return false
        return if ('/' in program || File(program).isAbsolute) File(program).isFile else path.any { File(it, program).isFile }
    }

    /** An application entry: its [name] and how it is started for the file, [launch], from its Exec. */
    private class Entry(val name: String, val launch: String) {
        fun isFor(known: KnownSlicer, id: String) = known.listed.containsMatchIn(name) ||
            listOf(id, id.substringAfterLast('.'), id.substringAfterLast('_')).any(known::named)

        companion object {
            /** The entry [text] holds, or null where it is no application anyone sees or starts. */
            fun read(text: String): Entry? {
                val fields = text.lineSequence().dropWhile { it.trim() != "[Desktop Entry]" }.drop(1)
                    .takeWhile { !it.trim().startsWith("[") }
                    .mapNotNull { line -> line.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }
                    .toMap()
                val name = fields["Name"]
                val exec = fields["Exec"]
                val shown = fields["Type"] == "Application" && fields["Hidden"] != "true"
                return if (shown && name != null && exec != null) Entry(name, launchOf(exec)) else null
            }

            /** A launch template from an Exec line: its file code becomes `$file`, its other codes go. */
            private fun launchOf(exec: String): String {
                var placed = false
                val words = WORD.findAll(exec).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.mapNotNull { word ->
                    when {
                        word in FILE_CODES -> if (placed) null else "\$file".also { placed = true }
                        CODE.matches(word) -> null
                        else -> word.replace("%%", "%")
                    }
                }.toList()
                return (words + if (placed) emptyList() else listOf("\$file")).joinToString(" ") { quoted(it) }
            }

            private val FILE_CODES = setOf("%f", "%F", "%u", "%U")
            private val CODE = Regex("%[a-zA-Z]")
        }
    }

    private companion object {
        // A quoted run, or a run of anything but spaces.
        val WORD = Regex(""""([^"]*)"|(\S+)""")

        fun launch(program: String) = "\"$program\" \"\$file\""

        fun quoted(word: String) = if (word.any { it.isWhitespace() } || word == "\$file") "\"$word\"" else word
    }
}
