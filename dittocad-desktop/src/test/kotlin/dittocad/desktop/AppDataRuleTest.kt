package dittocad.desktop

import dittocad.art.DOC_ICON_ICO
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Duration
import java.time.Instant
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.setLastModifiedTime
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** dittoCAD keeps nothing in AppData or the system's temporary folder: no source names them, and what was left there goes. */
@OptIn(ExperimentalPathApi::class)
class AppDataRuleTest {
    private val home: Path = Files.createTempDirectory("appdata-rule")

    @AfterTest
    fun removed() = home.deleteRecursively()

    @Test
    fun noSourceNamesAppData() {
        val root = File("..").canonicalFile
        val sources = root.listFiles().orEmpty().filter { it.name.startsWith("dittocad-") || it.name in setOf("tools", "buildSrc") }
            .flatMap { module ->
                module.walk().onEnter { it.name !in SKIPPED }
                    .filter { it.isFile && it.extension in SOURCES && "/src/[^/]*[tT]est/".toRegex() !in it.invariantSeparatorsPath }
            }
        assertTrue(sources.size > 500, "the app's sources are read: ${sources.size}")
        val naming = sources.filter { file -> file.useLines { lines -> lines.any(NAMED::containsMatchIn) } }.map { it.name }
        assertEquals(listOf("AppDataLeftovers.kt"), naming.sorted(), "AppData is forbidden: keep files in ~/.dittocad (AGENTS.md)")
    }

    @Test
    fun whatWindowsNeedsStandsInTheAppsOwnFolder() {
        val own = Path.of("C:/Users/u/.dittocad")
        assertEquals(own.resolve("shell"), WindowsFileOpeners.shellFolder("C:/Users/u"))
        val pictures = CadThumbnailCache.directory("Windows 11", { "C:/Users/u/AppData/Local" }, "C:/Users/u")
        assertEquals(own.resolve("cache/thumbnails"), pictures)
    }

    @Test
    fun aRunsTemporaryFilesStandInTheAppsOwnFolderAndOldOnesGo() {
        val before = System.getProperty("java.io.tmpdir")
        try {
            val folder = home.resolve(".dittocad/temporary").createDirectories()
            val now = Instant.now()
            folder.resolve("old").writeText("x")
            folder.resolve("old").setLastModifiedTime(FileTime.from(now - Duration.ofDays(8)))
            folder.resolve("new").writeText("x")
            assertEquals(folder, startTemporary(home.toString(), now))
            assertEquals(folder.toString(), System.getProperty("java.io.tmpdir"))
            assertEquals(listOf(folder.resolve("new")), folder.listDirectoryEntries())
        } finally {
            System.setProperty("java.io.tmpdir", before)
        }
    }

    @Test
    fun buildsUnpackedThereGoAndNothingElse() {
        val builds = home.resolve("dittoCAD/builds")
        listOf("dittoCAD-a-jre", "gone-dittoCAD-b-jre").forEach {
            builds.resolve(it).resolve("app").createDirectories().resolve("dittoCAD.jar").writeText("x")
            builds.resolve(it).resolve("dittoCAD.launch").writeText("main=x")
        }
        builds.resolve("mine").createDirectories().resolve("part.dittocad").writeText("x")
        val shared = home.resolve("ditto/shell").createDirectories().resolve("toolkit-thumbnailer.dll").apply { writeText("x") }
        home.resolve("ditto/icons").createDirectories().resolve(DOC_ICON_ICO).writeText("x")
        AppDataLeftovers.clear(home) { true }
        assertEquals(listOf(builds.resolve("mine")), builds.listDirectoryEntries())
        assertTrue(shared.exists(), "what other ditto apps use stays")
        assertFalse(home.resolve("ditto/icons").exists())

        builds.resolve("mine").deleteRecursively()
        builds.resolve("dittoCAD-c-jre").createDirectories().resolve("dittoCAD.launch").writeText("main=x")
        AppDataLeftovers.clear(home) { false }
        assertFalse(home.resolve("dittoCAD").exists(), "builds wait for no registry entry, and an empty folder goes")
    }

    @Test
    fun leftoversAreLookedForOnWindowsOnly() {
        assertNull(AppDataLeftovers.folder("Linux", { "x" }, "/home/u"))
        assertTrue(AppDataLeftovers.holds("\"C:\\Users\\u\\AppData\\Local\\ditto\\icons\\dittoCAD-doc.ico\",0"))
        assertFalse(AppDataLeftovers.holds("C:\\Users\\u\\.dittocad\\shell\\toolkit-thumbnailer.dll"))
    }

    @Test
    fun theOldestPicturesGoPastTheMost() {
        val now = Instant.now()
        (1..4).forEach { age ->
            home.resolve("$age.png").apply { writeText("x") }.setLastModifiedTime(FileTime.from(now - Duration.ofHours(age.toLong())))
        }
        CadThumbnailCache.prune(home, most = 2)
        assertEquals(setOf(home.resolve("1.png"), home.resolve("2.png")), home.listDirectoryEntries().toSet())
    }

    private companion object {
        val SKIPPED = setOf("build", "node_modules", ".gradle", ".git", "target")
        val SOURCES = setOf("kt", "kts", "java", "cs", "ps1", "sh", "py", "psd1")
        val NAMED = Regex(
            """LOCALAPPDATA|\bAPPDATA\b|["'\\/]AppData\b|(Local|Common)?ApplicationData\b|GetTempPath|env:TE?MP\b""",
            RegexOption.IGNORE_CASE,
        )
    }
}
