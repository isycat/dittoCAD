package dittocad.desktop

import dittocad.art.DOC_ICON_ICO
import toolkit.files.Product
import toolkit.shell.Registry
import toolkit.shell.RegistryValue
import toolkit.shell.WindowsAssociations
import toolkit.shell.WindowsRegistry
import java.io.File
import java.nio.file.Path

/**
 * The document icon and the thumbnailer as the user's classes in the registry name them, kept naming files that stand in
 * the app's own folder: an earlier dittoCAD had them elsewhere ([AppDataLeftovers]), and a check's run with a home of its
 * own could leave them naming that home. Only what names dittoCAD's own files, and is gone or there, changes: which
 * app opens a file, or another app's icon, never does.
 */
internal class ShellFiles(
    private val registry: Registry,
    /** Puts the file of a name in the app's own folder, and says where; null where it could not. */
    private val install: (String) -> File?,
    private val stands: (String) -> Boolean = { File(it).isFile },
    private val changed: () -> Unit = {},
) {
    /**
     * Has every entry name a file that stands, and says whether they are seen to now, so an earlier one may go: false too
     * where none is found, since a registry that could not be read looks the same.
     */
    fun putRight(): Boolean {
        val values = stale().mapNotNull { (entry, _) ->
            val file = install(entry.file) ?: return@mapNotNull null
            RegistryValue(entry.key, null, if (entry.file == DOC_ICON_ICO) "\"${file.absolutePath}\",0" else file.absolutePath)
        }
        if (values.isNotEmpty()) {
            registry.write(values)
            changed()
        }
        // Read back, not taken from what was written: a file still named must never be removed.
        return named().isNotEmpty() && stale().isEmpty()
    }

    private fun stale() = named().filter { (_, path) -> AppDataLeftovers.holds(path) || !stands(path) }

    private class Entry(val key: String, val file: String)

    /** The entries that name dittoCAD's own files, each with the path it names. */
    private fun named(): List<Pair<Entry, String>> = ENTRIES.mapNotNull { entry ->
        val path = registry.read(entry.key)?.let(::pathOf) ?: return@mapNotNull null
        if (path.replace('/', '\\').substringAfterLast('\\').equals(entry.file, ignoreCase = true)) entry to path else null
    }

    companion object {
        /** The classes earlier dittoCADs named their files' types by, still in the registry beside today's. */
        private val EARLIER = listOf("dittocad", "step", "stp", "stepx").map { "dittoCAD.$it" }

        private val ENTRIES = (CAD_FILE_TYPES.map { it.progId }.distinct() + EARLIER).map { Entry("$it\\DefaultIcon", DOC_ICON_ICO) } +
            Entry("CLSID\\${WindowsFileOpeners.THUMBNAIL_CLSID}\\InprocServer32", WindowsFileOpeners.THUMBNAILER)

        /** The path in an icon's or library's entry: `"C:\a b\x.ico",0` as `C:\a b\x.ico`. */
        private fun pathOf(value: String): String {
            val text = value.trim()
            return if (text.startsWith("\"")) text.drop(1).substringBefore('"') else text.replace(Regex(""",-?\d+$"""), "")
        }

        /** This machine's, put right for the user whose run this is; false, with nothing touched, in a run with a home of its own. */
        fun putRight(): Boolean = isPersons() &&
            ShellFiles(WindowsRegistry(), WindowsFileOpeners::install, changed = WindowsAssociations::shellAssociationsChanged).putRight()

        /**
         * Whether the home this run keeps its files in is the user's own. A check is given one that goes after it, while the
         * registry and what earlier versions left are still the user's, so such a run leaves both alone.
         */
        fun isPersons(
            userHome: String = System.getProperty("user.home"),
            profile: String? = System.getenv("USERPROFILE"),
            given: Path? = Product.givenHome(),
        ): Boolean = given == null && profile != null && plain(profile) == plain(userHome)

        private fun plain(path: String) = path.replace('/', '\\').trimEnd('\\').lowercase()
    }
}
