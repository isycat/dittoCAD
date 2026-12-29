package dittocad.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The computer's files as the file dialog reads them: rows, locations typed, pasted or dropped, names, and what goes wrong. */
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class FileDiskTest {
    private val root: Path = Files.createTempDirectory("file-disk").toRealPath()
    private val disk = FileDisk(io = Dispatchers.Unconfined)

    init {
        root.resolve("parts/old").createDirectories()
        root.resolve("parts/lid.step").writeText("solid")
        root.resolve("parts/.hidden").createFile()
    }

    @AfterTest
    fun cleanUp() = root.deleteRecursively()

    @Test
    fun aDirectorysRowsSayWhatEachIs() = runBlocking {
        val rows = disk.list(root.resolve("parts").toString()).associateBy { it.name }
        assertEquals(setOf("old", "lid.step", ".hidden"), rows.keys)
        assertEquals(true to null, rows.getValue("old").let { it.directory to it.size })
        assertEquals(false to 5L, rows.getValue("lid.step").let { it.directory to it.size })
        assertEquals(true, rows.getValue(".hidden").hidden)
        assertNotNull(rows.getValue("lid.step").icon, "a file dittoCAD opens has its icon")
        Unit
    }

    @Test
    fun aLocationTypedPastedOrDroppedIsResolvedFromTheDirectoryOpen() {
        val parts = root.resolve("parts").toString()
        assertEquals(root.resolve("parts/lid.step").toString(), disk.resolve(parts, "lid.step"))
        assertEquals(root.toString(), disk.resolve(parts, ".."))
        assertEquals(root.resolve("parts/old").toString(), disk.resolve(null, root.resolve("parts/old").toString() + "/ "))
        assertEquals(root.resolve("parts/lid.step").toString(), disk.resolve(null, root.resolve("parts/lid.step").toUri().toString()))
        assertEquals(Path.of(System.getProperty("user.home")).toString(), disk.resolve(parts, "~"))
        assertNull(disk.resolve(parts, ""))
    }

    @Test
    fun aNameNoSystemTakesIsRefused() {
        listOf("", "a/b", "a:b", "a?", "a ", "a.").forEach { assertNotNull(disk.refuses(it), "\"$it\"") }
        assertNull(disk.refuses("lid 2.step"))
    }

    @Test
    fun aRowIsRenamedAndADirectoryMadeAndWhatStopsEitherIsSaid() = runBlocking {
        val lid = root.resolve("parts/lid.step").toString()
        val renamed = disk.rename(lid, "cover.step")
        assertEquals(root.resolve("parts/cover.step").toString(), renamed)
        assertEquals(root.resolve("parts/new").toString(), disk.make(root.resolve("parts").toString(), "new"))
        assertEquals(true, root.resolve("parts/new").exists())
        val refused = assertFailsWith<IOException> { disk.rename(renamed, "old") }
        assertEquals("cover.step can't be renamed: old is already there", refused.message)
        val gone = assertFailsWith<IOException> { disk.list(root.resolve("gone").toString()) }
        assertEquals("it is no longer there", gone.message)
    }

    @Test
    fun itsPlacesStartAtHome() = runBlocking {
        val home = disk.places().first()
        assertEquals("Home" to "Places", home.name to home.group)
    }
}
