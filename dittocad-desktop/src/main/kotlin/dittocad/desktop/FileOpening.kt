package dittocad.desktop

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import com.sun.jna.win32.StdCallLibrary
import dittocad.ui.FileForm
import dittocad.ui.FileOpeners
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO

/** An exe or launcher dittoCAD's files can be tied to, and where it was learned from. */
data class RunningExe(val file: File, val source: String)

/**
 * The exe or launcher of the dittoCAD running now, as the user starts it: the launcher that started it, where that
 * says so ([LAUNCHER_ENVIRONMENT]); else this process's own executable; else the packed exe named by
 * [PORTABLE_PROPERTY], Launch4j, or jpackage. A bare java executable or anything inside a temp or unpacked-build
 * folder is skipped so files are never tied to a transient path.
 */
fun runningExe(
    property: (String) -> String? = System::getProperty,
    environment: (String) -> String? = System::getenv,
    process: () -> String? = { ProcessHandle.current().info().command().orElse(null) },
    isFile: (File) -> Boolean = File::isFile,
): RunningExe? {
    val passedOver = listOfNotNull(
        property("java.io.tmpdir"),
        environment("TEMP"),
        environment("TMP"),
        environment(CACHE_ENVIRONMENT),
    ).filter { it.isNotBlank() }.map { it.trimEnd('\\', '/').lowercase() + "\\" }
    fun usable(path: String): Boolean {
        val lower = path.replace('/', '\\').lowercase()
        return lower.substringAfterLast('\\') !in JAVA_EXES && passedOver.none { lower.startsWith(it) } && UNPACKED !in lower
    }
    return listOf(
        LAUNCHER_ENVIRONMENT to { environment(LAUNCHER_ENVIRONMENT) },
        "this process" to process,
        PORTABLE_PROPERTY to { property(PORTABLE_PROPERTY) },
        "launch4j.exefile" to { property("launch4j.exefile") },
        "jpackage.app-path" to { property("jpackage.app-path") },
    ).firstNotNullOfOrNull { (source, path) ->
        path()?.takeIf { it.isNotBlank() && usable(it) }?.let(::File)?.takeIf(isFile)?.let { RunningExe(it, source) }
    }
}

private val JAVA_EXES = setOf("java.exe", "javaw.exe", "java", "javaw")

/** The folder, beside it, the portable exe unpacks its builds in (tools/deploy/Portable.cs), as a path holds it. */
private const val UNPACKED = "\\dittocad builds\\"

/** What the portable exe unpacks its builds under instead of the folder beside it (tools/deploy/Portable.cs). */
private const val CACHE_ENVIRONMENT = "DITTOCAD_CACHE"

/** What the installed launcher (tools/deploy/Launcher.cs) names itself by to the app it starts. */
const val LAUNCHER_ENVIRONMENT = "DITTOCAD_EXE"

/** What the portable exe (tools/deploy/Portable.cs) names itself by to the app it starts. */
const val PORTABLE_PROPERTY = "dittocad.exe"

/** One dittoCAD file type associated with the OS shell. */
internal data class CadFileType(val extension: String, val progId: String, val description: String, val mimeType: String, val uti: String)

internal val CAD_FILE_TYPES = listOf(
    CadFileType(
        FileForm.PART.extension,
        "Isycat.dittoCAD.Document",
        "dittoCAD document",
        "application/x-dittocad",
        "com.isycat.dittocad.document",
    ),
    CadFileType(FileForm.STEP.extension, "Isycat.dittoCAD.Step", "STEP file", "model/step", "public.step"),
    CadFileType("stp", "Isycat.dittoCAD.Step", "STEP file", "model/step", "public.step"),
    CadFileType(
        FileForm.STEPX.extension,
        "Isycat.dittoCAD.Stepx",
        "STEP file with a dittoCAD document",
        "application/x-dittocad-stepx",
        "com.isycat.dittocad.stepx",
    ),
)

/** Cross-platform entry point selecting Windows, Linux, or macOS file association and thumbnailer registration. */
object DesktopFileOpeners {
    /** Returns the platform's [FileOpeners] for the running executable, or null when running directly from Gradle. */
    fun here(): FileOpeners? {
        val exe = runningExe() ?: return null
        val os = System.getProperty("os.name").orEmpty()
        println("file types: offered to ${exe.file} (from ${exe.source})")
        return when {
            os.startsWith("Windows") -> WindowsFileOpeners(exe.file)
            os.startsWith("Mac") -> MacFileOpeners(exe.file.toPath())
            else -> LinuxFileOpeners(exe.file.toPath())
        }
    }
}

/**
 * Windows per-user (`HKCU\Software\Classes`) file associations for dittoCAD:
 * - Points `DefaultIcon` to the light folded-page `dittoCAD-doc.ico` (extracted stably under `~/.dittocad/shell`).
 * - Installs `toolkit-thumbnailer.dll` under `~/.dittocad/shell` and registers its COM `IThumbnailProvider`
 *   and `<ProgId>\ThumbnailCommand` for `.dittocad`, `.step`, `.stp`, and `.stepx`.
 */
class WindowsFileOpeners(private val exe: File) : FileOpeners {
    override fun opensThem(): Boolean {
        runCatching { leaveAppData() }
        val docIcon = resolveDocumentIcon()
        val thumbDll = resolveThumbnailerDll()
        val entries = desiredEntries(exe, docIcon, thumbDll)
        val stand = entries.all { matchesRegistry(it) || anotherThumbnailer(it) }
        return stand && matchesThumbIsolation(thumbDll) && chosenOtherwise().isEmpty()
    }

    override fun takeThem() {
        val docIcon = installDocumentIcon() ?: resolveDocumentIcon()
        val thumbDll = installThumbnailerDll() ?: resolveThumbnailerDll()
        val root = WinReg.HKEY_CURRENT_USER
        val stale = desiredEntries(exe, docIcon, thumbDll).filterNot(::matchesRegistry)
        val isolationStale = !matchesThumbIsolation(thumbDll)
        if (stale.isNotEmpty() || isolationStale) {
            stale.forEach { (key, name, data) ->
                if (!Advapi32Util.registryKeyExists(root, key)) Advapi32Util.registryCreateKey(root, key)
                Advapi32Util.registrySetStringValue(root, key, name, data)
            }
            if (thumbDll != null && isolationStale) {
                val clsidKey = "$CLASSES\\CLSID\\$THUMBNAIL_CLSID"
                if (!Advapi32Util.registryKeyExists(root, clsidKey)) Advapi32Util.registryCreateKey(root, clsidKey)
                Advapi32Util.registrySetIntValue(root, clsidKey, "DisableProcessIsolation", 1)
            }
            Shell32Notify.INSTANCE.SHChangeNotify(SHCNE_ASSOCCHANGED, SHCNF_IDLIST, null, null)
        }
        val others = chosenOtherwise()
        if (others.isNotEmpty()) {
            val named = others.joinToString(", ") { ".$it" }
            throw IllegalStateException(
                "Windows keeps your own choice of app for $named. Right-click such a file, Open with, Choose another app, " +
                    "pick dittoCAD and tick Always",
            )
        }
    }

    private fun matchesThumbIsolation(thumbDll: File?): Boolean {
        if (thumbDll == null) return true
        val root = WinReg.HKEY_CURRENT_USER
        val clsidKey = "$CLASSES\\CLSID\\$THUMBNAIL_CLSID"
        return Advapi32Util.registryKeyExists(root, clsidKey) &&
            Advapi32Util.registryValueExists(root, clsidKey, "DisableProcessIsolation") &&
            runCatching { Advapi32Util.registryGetIntValue(root, clsidKey, "DisableProcessIsolation") }.getOrNull() == 1
    }

    private fun matchesRegistry(entry: Triple<String, String, String>): Boolean {
        val (key, name, data) = entry
        val root = WinReg.HKEY_CURRENT_USER
        return Advapi32Util.registryKeyExists(root, key) &&
            Advapi32Util.registryValueExists(root, key, name) &&
            runCatching { Advapi32Util.registryGetStringValue(root, key, name) }.getOrNull() == data
    }

    /** Whether [entry] is where the thumbnailer is, and the one another ditto app registered stands there: they share it. */
    private fun anotherThumbnailer(entry: Triple<String, String, String>): Boolean =
        entry.first == THUMBNAILER_KEY && entry.second.isEmpty() && File(registered(entry.first).orEmpty()).isFile

    private fun chosenOtherwise(): List<String> = CAD_FILE_TYPES.filter { type ->
        val key = "$EXPLORER_FILE_EXTS\\.${type.extension}\\UserChoice"
        val chosen = runCatching {
            val root = WinReg.HKEY_CURRENT_USER
            if (Advapi32Util.registryValueExists(root, key, "ProgId")) Advapi32Util.registryGetStringValue(root, key, "ProgId") else null
        }.getOrNull()
        chosen != null && chosen != type.progId
    }.map { it.extension }

    @Suppress("FunctionName")
    private interface Shell32Notify : StdCallLibrary {
        fun SHChangeNotify(eventId: Int, flags: Int, item1: Pointer?, item2: Pointer?)

        companion object {
            val INSTANCE: Shell32Notify = Native.load("shell32", Shell32Notify::class.java)
        }
    }

    companion object {
        private const val CLASSES = "Software\\Classes"
        private const val EXPLORER_FILE_EXTS = "Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\FileExts"
        private const val SHCNE_ASSOCCHANGED = 0x08000000
        private const val SHCNF_IDLIST = 0
        internal const val THUMBNAIL_CLSID = "{D1770A01-7468-4D62-9A50-697379636174}"
        internal const val THUMBNAIL_SHELLEX = "{e357fccd-a995-4576-b01f-234630154e96}"
        private const val DOC_ICON_RESOURCE = "/dittocad/dittoCAD-doc.ico"
        private const val THUMBNAILER_RESOURCE = "/toolkit/single/native/windows-x86_64/toolkit-thumbnailer.dll"
        private const val THUMBNAILER = "toolkit-thumbnailer.dll"
        private const val THUMBNAILER_KEY = "$CLASSES\\CLSID\\$THUMBNAIL_CLSID\\InprocServer32"

        /** Registry entries (`HKCU` key, value name, value data) for dittoCAD's document icons and thumbnails. */
        internal fun desiredEntries(exe: File, docIcon: File?, thumbDll: File?): List<Triple<String, String, String>> {
            val exePath = exe.absolutePath
            val iconValue = "\"${(docIcon ?: exe).absolutePath}\",0"
            val entries = ArrayList<Triple<String, String, String>>()
            if (thumbDll != null) {
                entries += Triple("$CLASSES\\CLSID\\$THUMBNAIL_CLSID", "", "ditto Thumbnail Provider")
                entries += Triple("$CLASSES\\CLSID\\$THUMBNAIL_CLSID\\InprocServer32", "", thumbDll.absolutePath)
                entries += Triple("$CLASSES\\CLSID\\$THUMBNAIL_CLSID\\InprocServer32", "ThreadingModel", "Apartment")
            }
            for (type in CAD_FILE_TYPES) {
                val ext = ".${type.extension}"
                val progKey = "$CLASSES\\${type.progId}"
                entries += Triple("$CLASSES\\$ext", "", type.progId)
                entries += Triple("$CLASSES\\$ext", "Content Type", type.mimeType)
                entries += Triple("$CLASSES\\$ext\\OpenWithProgids", type.progId, "")
                entries += Triple(progKey, "", type.description)
                entries += Triple("$progKey\\DefaultIcon", "", iconValue)
                entries += Triple("$progKey\\shell\\open\\command", "", "\"$exePath\" \"%1\"")
                if (thumbDll != null) {
                    entries += Triple("$progKey\\ThumbnailCommand", "", "\"$exePath\" --thumbnail \"%1\" \"%2\" %3")
                    entries += Triple("$CLASSES\\$ext\\ShellEx\\$THUMBNAIL_SHELLEX", "", THUMBNAIL_CLSID)
                }
            }
            return entries.distinctBy { it.first to it.second }
        }

        /** Where the files the shell itself loads stand: the app's own folder, whatever place the exe runs from. */
        internal fun shellFolder(userHome: String = System.getProperty("user.home")): Path = appHome(false, userHome).resolve("shell")

        private fun resolveDocumentIcon(): File? = shellFolder().resolve(DOC_ICON_ICO).toFile().takeIf { it.isFile }

        private fun installDocumentIcon(): File? = installed(DOC_ICON_RESOURCE, DOC_ICON_ICO)

        private fun resolveThumbnailerDll(): File? = shellFolder().resolve(THUMBNAILER).toFile().takeIf { it.isFile }

        private fun installThumbnailerDll(): File? = installed(THUMBNAILER_RESOURCE, THUMBNAILER)

        private fun installed(resource: String, name: String): File? =
            WindowsFileOpeners::class.java.getResourceAsStream(resource)?.use { it.readBytes() }
                ?.let { writeIfChanged(shellFolder().resolve(name), it) }

        /** The default value of [key], or null where it has none. */
        private fun registered(key: String): String? = WinReg.HKEY_CURRENT_USER.let { root ->
            if (!Advapi32Util.registryKeyExists(root, key) || !Advapi32Util.registryValueExists(root, key, "")) return null
            Advapi32Util.registryGetStringValue(root, key, "")
        }

        /**
         * Moves the document icons and the thumbnailer an earlier dittoCAD kept elsewhere ([AppDataLeftovers.holds]) into
         * the app's own folder, in the registry too; nothing else of the file types changes, and nothing at all where none are there.
         */
        @Synchronized
        internal fun leaveAppData() {
            val icons = CAD_FILE_TYPES.map { "$CLASSES\\${it.progId}\\DefaultIcon" }.distinct()
            val left = (icons + THUMBNAILER_KEY).filter { key -> registered(key)?.let(AppDataLeftovers::holds) == true }
            if (left.isEmpty()) return
            for (key in left) {
                val value = if (key == THUMBNAILER_KEY) {
                    checkNotNull(installThumbnailerDll()) { "no thumbnailer to install" }.absolutePath
                } else {
                    "\"${checkNotNull(installDocumentIcon()) { "no document icon to install" }.absolutePath}\",0"
                }
                Advapi32Util.registrySetStringValue(WinReg.HKEY_CURRENT_USER, key, "", value)
            }
            Shell32Notify.INSTANCE.SHChangeNotify(SHCNE_ASSOCCHANGED, SHCNF_IDLIST, null, null)
        }

        private fun writeIfChanged(target: Path, bytes: ByteArray): File? {
            val same = Files.isRegularFile(target) && runCatching { Files.readAllBytes(target).contentEquals(bytes) }.getOrDefault(false)
            if (!same) {
                Files.createDirectories(target.parent)
                runCatching { Files.write(target, bytes) }
            }
            return target.toFile().takeIf { it.isFile }
        }

        /** Backwards-compatible factory returning [WindowsFileOpeners] on Windows, or null elsewhere. */
        fun here(): FileOpeners? = runningExe()?.takeIf { System.getProperty("os.name").orEmpty().startsWith("Windows") }
            ?.also { println("file types: offered to ${it.file} (from ${it.source})") }
            ?.let { WindowsFileOpeners(it.file) }
    }
}

/**
 * Linux freedesktop per-user file associations, light folded-page hicolor MIME icons, and `.thumbnailer` registration
 * under `$XDG_DATA_HOME` (`~/.local/share`).
 */
class LinuxFileOpeners(private val launcher: Path, private val dataDir: Path = defaultDataDir()) : FileOpeners {
    private val mimeFile = dataDir.resolve("mime/packages/dittocad.xml")
    private val desktopFile = dataDir.resolve("applications/dittocad.desktop")
    private val thumbnailerFile = dataDir.resolve("thumbnailers/dittocad.thumbnailer")

    override fun opensThem(): Boolean {
        val helper = installedHelper()
        return textMatches(mimeFile, mimeXml()) &&
            textMatches(desktopFile, desktopEntry(launcher)) &&
            textMatches(thumbnailerFile, thumbnailerEntry(launcher, helper)) &&
            Files.isRegularFile(mimeIconPath(CHECK_ICON_SIZE))
    }

    override fun takeThem() {
        val iconsChanged = installMimeIcons()
        if (writeTextIfChanged(mimeFile, mimeXml())) {
            runQuiet(listOf("update-mime-database", dataDir.resolve("mime").toString()))
        }
        if (iconsChanged) {
            runQuiet(listOf("gtk-update-icon-cache", "-f", "-t", dataDir.resolve("icons/hicolor").toString()))
        }
        val helper = installLinuxHelper()
        writeTextIfChanged(thumbnailerFile, thumbnailerEntry(launcher, helper))
        if (writeTextIfChanged(desktopFile, desktopEntry(launcher))) {
            runQuiet(listOf("update-desktop-database", dataDir.resolve("applications").toString()))
        }
        CAD_FILE_TYPES.map { it.mimeType }.distinct().forEach { mime ->
            runQuiet(listOf("xdg-mime", "default", "dittocad.desktop", mime))
        }
    }

    private fun mimeIconPath(size: Int): Path = dataDir.resolve("icons/hicolor/${size}x$size/mimetypes/$DOC_ICON_NAME.png")

    private fun installMimeIcons(): Boolean {
        val src = LinuxFileOpeners::class.java.getResourceAsStream(DOC_PNG_RESOURCE)?.use { ImageIO.read(it) }
            ?: return false
        var changed = false
        for (size in LINUX_ICON_SIZES) {
            val scaled = DocumentIconArt.downscale(src, size)
            val bytes = ByteArrayOutputStream().also { ImageIO.write(scaled, "png", it) }.toByteArray()
            val target = mimeIconPath(size)
            val same = Files.isRegularFile(target) && runCatching { Files.readAllBytes(target).contentEquals(bytes) }.getOrDefault(false)
            if (!same) {
                Files.createDirectories(target.parent)
                Files.write(target, bytes)
                changed = true
            }
        }
        return changed
    }

    private fun installedHelper(): Path? = dataDir.resolve("ditto/toolkit-thumbnailer").takeIf { Files.isRegularFile(it) }

    private fun installLinuxHelper(): Path? {
        val arch = if (System.getProperty("os.arch").orEmpty().lowercase() in setOf("aarch64", "arm64")) "aarch64" else "x86_64"
        val res = "/toolkit/single/native/linux-$arch/toolkit-thumbnailer"
        val bytes = LinuxFileOpeners::class.java.getResourceAsStream(res)?.use { it.readBytes() } ?: return null
        val target = dataDir.resolve("ditto/toolkit-thumbnailer")
        val same = Files.isRegularFile(target) && runCatching { Files.readAllBytes(target).contentEquals(bytes) }.getOrDefault(false)
        if (!same) {
            Files.createDirectories(target.parent)
            Files.write(target, bytes)
            target.toFile().setExecutable(true)
        }
        return target
    }

    private fun textMatches(path: Path, expected: String): Boolean =
        Files.isRegularFile(path) && runCatching { Files.readString(path) == expected }.getOrDefault(false)

    private fun writeTextIfChanged(path: Path, text: String): Boolean {
        if (textMatches(path, text)) return false
        Files.createDirectories(path.parent)
        Files.writeString(path, text)
        return true
    }

    private fun runQuiet(command: List<String>) {
        runCatching { ProcessBuilder(command).redirectErrorStream(true).start().waitFor() }
    }

    companion object {
        private const val DOC_ICON_NAME = "dittocad-document"
        private const val DOC_PNG_RESOURCE = "/dittocad/dittoCAD-doc.png"
        private const val CHECK_ICON_SIZE = 64
        private val LINUX_ICON_SIZES = listOf(16, 24, 32, 48, 64, 128, 256)

        private fun defaultDataDir(): Path = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }?.let(Path::of)
            ?: Path.of(System.getProperty("user.home"), ".local", "share")

        internal fun mimeXml(): String = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            append("<mime-info xmlns=\"http://www.freedesktop.org/standards/shared-mime-info\">\n")
            for ((mime, group) in CAD_FILE_TYPES.groupBy { it.mimeType }) {
                append("  <mime-type type=\"").append(mime).append("\">\n")
                append("    <comment>").append(group.first().description).append("</comment>\n")
                append("    <icon name=\"").append(DOC_ICON_NAME).append("\"/>\n")
                for (type in group) append("    <glob pattern=\"*.").append(type.extension).append("\"/>\n")
                append("  </mime-type>\n")
            }
            append("</mime-info>\n")
        }

        internal fun desktopEntry(launcher: Path): String = buildString {
            val mimes = CAD_FILE_TYPES.map { it.mimeType }.distinct().joinToString(";", postfix = ";")
            append("[Desktop Entry]\nType=Application\nName=dittoCAD\n")
            append("Exec=\"").append(launcher.toAbsolutePath()).append("\" %f\n")
            append("Icon=dittocad\nMimeType=").append(mimes).append("\nTerminal=false\nCategories=Graphics;3DGraphics;Engineering;\n")
        }

        internal fun thumbnailerEntry(launcher: Path, helper: Path?): String = buildString {
            val mimes = CAD_FILE_TYPES.map { it.mimeType }.distinct().joinToString(";", postfix = ";")
            append("[Thumbnailer Entry]\n")
            if (helper != null) {
                append("TryExec=").append(helper.toAbsolutePath()).append('\n')
                append("Exec=\"").append(helper.toAbsolutePath()).append("\" \"").append(launcher.toAbsolutePath()).append("\" %i %o %s\n")
            } else {
                append("TryExec=").append(launcher.toAbsolutePath()).append('\n')
                append("Exec=\"").append(launcher.toAbsolutePath()).append("\" --thumbnail %i %o %s\n")
            }
            append("MimeType=").append(mimes).append('\n')
        }
    }
}

/**
 * macOS LaunchServices + Quick Look (`pluginkit`) registration for a packaged `dittoCAD.app` bundle carrying
 * `Contents/Info.plist`, `Contents/Resources/dittoCAD-doc.icns`, and `Contents/PlugIns/dittoCADThumbnailer.appex`.
 */
class MacFileOpeners(private val launcher: Path) : FileOpeners {
    private val bundle: Path? = generateSequence(launcher.parent) { it.parent }
        .firstOrNull { it.fileName?.toString()?.endsWith(".app") == true }
    private val stampFile: Path = Path.of(System.getProperty("user.home"), ".dittocad", "mac-associations-stamp")

    override fun opensThem(): Boolean {
        val app = bundle ?: return true
        val expected = stampOf(app) ?: return true
        return Files.isRegularFile(stampFile) && runCatching { Files.readString(stampFile) == expected }.getOrDefault(false)
    }

    override fun takeThem() {
        val app = bundle ?: return
        val expected = stampOf(app) ?: return
        runCatching { ProcessBuilder(LSREGISTER, "-f", app.toString()).redirectErrorStream(true).start().waitFor() }
        val pluginsDir = app.resolve("Contents/PlugIns")
        if (Files.isDirectory(pluginsDir)) {
            Files.list(pluginsDir).use { entries ->
                entries.filter { it.fileName.toString().endsWith(".appex") }.forEach { appex ->
                    runCatching { ProcessBuilder(PLUGINKIT, "-a", appex.toString()).redirectErrorStream(true).start().waitFor() }
                }
            }
        }
        Files.createDirectories(stampFile.parent)
        Files.writeString(stampFile, expected)
    }

    private fun stampOf(app: Path): String? {
        val plist = app.resolve("Contents/Info.plist")
        if (!Files.isRegularFile(plist)) return null
        return "${app.toAbsolutePath()}|${Files.getLastModifiedTime(plist).toMillis()}"
    }

    companion object {
        private const val LSREGISTER =
            "/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister"
        private const val PLUGINKIT = "/usr/bin/pluginkit"
    }
}
