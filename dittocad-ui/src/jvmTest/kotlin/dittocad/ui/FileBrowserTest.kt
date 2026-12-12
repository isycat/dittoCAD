package dittocad.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The file picker's model: what each mode chooses, typed and dropped locations, filtering, renaming. */
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
class FileBrowserTest {
    private val root: Path = Files.createTempDirectory("picker").toRealPath()
    private val step = FileType("STEP files", listOf("step", "stp"))
    private val stl = FileType("STL files", listOf("stl"))

    init {
        root.resolve("parts").createDirectories()
        root.resolve("parts/part 10.step").createFile()
        root.resolve("parts/part 2.step").createFile()
        root.resolve("parts/notes.txt").writeText("notes")
        root.resolve("parts/cup.stl").createFile()
        root.resolve("parts/old").createDirectories()
        root.resolve("parts/.hidden.step").createFile()
    }

    @AfterTest
    fun cleanUp() = root.deleteRecursively()

    private fun browser(mode: PickerMode, types: List<FileType> = listOf(step), name: String = "", at: Path = root.resolve("parts")) =
        FileBrowser(PickerRequest("t", mode, types, name), at, Dispatchers.Unconfined, HostOs.WINDOWS).also { runBlocking { it.load() } }

    private val FileBrowser.names get() = shown.map { it.name }

    @Test
    fun openShowsFoldersFirstThenFilesOfTheTypeInNaturalOrder() {
        val browser = browser(PickerMode.OPEN)
        assertEquals(listOf("old", "part 2.step", "part 10.step"), browser.names)
        browser.choose(null)
        assertEquals(listOf("old", "cup.stl", "notes.txt", "part 2.step", "part 10.step"), browser.names, "All files shows every file")
        browser.showHidden = true
        assertTrue(".hidden.step" in browser.names)
    }

    @Test
    fun exportFiltersByItsFormat() {
        val browser = browser(PickerMode.SAVE, types = listOf(stl), name = "cup")
        assertEquals(listOf("old", "cup.stl"), browser.names)
        assertEquals("cup.stl", browser.name, "the suggested name takes the format's extension")
    }

    @Test
    fun folderModeListsAndChoosesFoldersOnly() = runBlocking {
        val browser = browser(PickerMode.FOLDER, types = emptyList())
        assertEquals(listOf("old"), browser.names)
        assertEquals(root.resolve("parts"), browser.choice.confirm(), "nothing selected chooses the folder open")
        browser.click(0)
        assertEquals(root.resolve("parts/old"), browser.choice.confirm(), "a folder selected is the one chosen")
    }

    @Test
    fun openChoosesTheFileAndAFolderOpens() = runBlocking {
        val browser = browser(PickerMode.OPEN)
        assertNull(browser.choice.activate(0), "a folder opens, nothing chosen")
        assertEquals(root.resolve("parts/old"), browser.folder)
        browser.history.goBack()
        browser.load()
        assertEquals(root.resolve("parts/part 2.step"), browser.choice.activate(1))
    }

    @Test
    fun goingUpSelectsTheFolderLeft() = runBlocking {
        val browser = browser(PickerMode.OPEN)
        browser.goUp()
        browser.load()
        assertEquals(root, browser.folder)
        assertEquals("parts", browser.selected?.name)
        browser.history.goBack()
        assertEquals(root.resolve("parts"), browser.folder)
        browser.history.goForward()
        assertEquals(root, browser.folder)
    }

    @Test
    fun savingAddsTheTypesExtensionAndAsksBeforeReplacing() = runBlocking {
        val browser = browser(PickerMode.SAVE, name = "bracket")
        assertEquals("bracket.step", browser.name)
        assertEquals(root.resolve("parts/bracket.step"), browser.choice.confirm())
        browser.name = "lid"
        assertEquals(root.resolve("parts/lid.step"), browser.choice.confirm(), "a name without an extension takes the type's")
        browser.name = "part 2.stp"
        assertEquals(root.resolve("parts/part 2.stp"), browser.choice.confirm(), "an extension of the type is kept")
        browser.name = "part 2.step"
        assertNull(browser.choice.confirm(), "a file there is asked about first")
        assertEquals(root.resolve("parts/part 2.step"), browser.choice.replacing)
        browser.choice.keep()
        assertNull(browser.choice.replacing)
        assertNull(browser.choice.confirm())
        assertEquals(root.resolve("parts/part 2.step"), browser.choice.replace())
    }

    /**
     * Owner, 2026-11-26 (UX-27): Save as with the document's types offered, a name typed with .step stays .step, never
     * .step.stepx; each extension Save as offers is kept as typed.
     */
    @Test
    fun saveAsKeepsAStepExtensionTyped() = runBlocking {
        val browser = browser(PickerMode.SAVE, types = listOf(FileForm.PART, FileForm.STEPX, FileForm.STEP).map(::savedAs), name = "lid")
        listOf("dittocad", "stepx", "step", "stp").forEach { extension ->
            browser.name = "cat-door-handle-test.$extension"
            assertEquals(root.resolve("parts/cat-door-handle-test.$extension"), browser.choice.confirm(), "kept as .$extension")
        }
        browser.choose(savedAs(FileForm.STEPX))
        browser.name = "cat-door-handle-test"
        assertEquals(root.resolve("parts/cat-door-handle-test.stepx"), browser.choice.confirm(), "no extension takes the type's")
    }

    @Test
    fun choosingAnotherTypeRenamesTheExtension() {
        val browser = browser(PickerMode.SAVE, types = listOf(step, stl), name = "cup")
        assertEquals("cup.step", browser.name)
        browser.choose(stl)
        assertEquals("cup.stl", browser.name)
    }

    @Test
    fun clickingAFileWhileSavingTakesItsName() {
        val browser = browser(PickerMode.SAVE, name = "new")
        browser.click(browser.names.indexOf("part 10.step"))
        assertEquals("part 10.step", browser.name)
    }

    @Test
    fun savingAFolderNameOpensIt() = runBlocking {
        val browser = browser(PickerMode.SAVE, name = "x")
        browser.name = "old"
        assertNull(browser.choice.confirm())
        assertEquals(root.resolve("parts/old"), browser.folder)
    }

    @Test
    fun aPastedFolderOpensAndAPastedFileIsChosen() = runBlocking {
        val browser = browser(PickerMode.OPEN, at = root)
        assertNull(browser.choice.typed("\"${root.resolve("parts/old")}\""), "quotes a copied location carries are dropped")
        assertEquals(root.resolve("parts/old"), browser.folder)
        assertEquals(root.resolve("parts/part 2.step"), browser.choice.typed(root.resolve("parts/part 2.step").toString()))
        assertEquals(root.resolve("parts/part 10.step"), browser.choice.typed("../part 10.step"), "relative to the folder open")
    }

    @Test
    fun aPastedLocationWithATrailingSeparatorOrBlanksOpens() = runBlocking {
        val browser = browser(PickerMode.OPEN, at = root)
        assertNull(browser.choice.typed("${root.resolve("parts/old")}/"))
        assertEquals(root.resolve("parts/old"), browser.folder, "a trailing separator")
        assertNull(browser.choice.typed("  ${root.resolve("parts")}\n"))
        assertEquals(root.resolve("parts"), browser.folder, "blanks and a line end round it")
        assertEquals(root.resolve("parts/part 2.step"), browser.choice.typed("${root.resolve("parts/part 2.step")}\r\n"))
        assertEquals(root.resolve("parts/part 2.step"), browser.choice.typed("\"${root.resolve("parts/part 2.step")}\" "))
    }

    @Test
    fun aPastedFileAddressOpensAndChooses() = runBlocking {
        val browser = browser(PickerMode.OPEN, at = root)
        assertNull(browser.choice.typed(root.resolve("parts/old").toUri().toString()))
        assertEquals(root.resolve("parts/old"), browser.folder, "a file: address of a directory")
        assertEquals(root.resolve("parts/part 2.step"), browser.choice.typed(root.resolve("parts/part 2.step").toUri().toString()))
    }

    @Test
    fun aPastedFileOfTheTypesExtensionInAnyCaseIsChosen() = runBlocking {
        root.resolve("parts/LID.STP").createFile()
        val browser = browser(PickerMode.OPEN)
        assertEquals(root.resolve("parts/LID.STP"), browser.choice.typed(root.resolve("parts/LID.STP").toString()))
    }

    @Test
    fun aPastedFileOfAnotherTypeSaysWhy() = runBlocking {
        val browser = browser(PickerMode.OPEN)
        assertNull(browser.choice.typed(root.resolve("parts/notes.txt").toString()))
        assertEquals("notes.txt is not one of the STEP files (*.step, *.stp)", browser.problem)
    }

    @Test
    fun aPastedLocationThatIsNothingSaysSo() = runBlocking {
        val browser = browser(PickerMode.OPEN)
        assertNull(browser.choice.typed(root.resolve("nowhere").toString()))
        assertEquals("There is no directory or file at ${root.resolve("nowhere")}", browser.problem)
        assertEquals(root.resolve("parts"), browser.folder, "nothing moved")
    }

    @Test
    fun savingToAPastedNewFileOpensItsFolderWithItsName() = runBlocking {
        val browser = browser(PickerMode.SAVE, name = "x", at = root)
        assertNull(browser.choice.typed(root.resolve("parts/new.step").toString()))
        assertEquals(root.resolve("parts"), browser.folder)
        assertEquals("new.step", browser.name)
        assertEquals(root.resolve("parts/new.step"), browser.choice.confirm())
    }

    @Test
    fun aDroppedFolderOpensAndADroppedFileIsChosen() = runBlocking {
        val browser = browser(PickerMode.OPEN, at = root)
        assertNull(browser.choice.dropped(listOf(root.resolve("parts").toUri().toString())), "a file: address as the system drops it")
        assertEquals(root.resolve("parts"), browser.folder)
        assertEquals(root.resolve("parts/part 2.step"), browser.choice.dropped(listOf(root.resolve("parts/part 2.step").toString())))
    }

    @Test
    fun aDroppedFileWhileSavingTakesItsFolderAndName() = runBlocking {
        val browser = browser(PickerMode.SAVE, name = "x", at = root)
        assertNull(browser.choice.dropped(listOf(root.resolve("parts/part 2.step").toString())))
        assertEquals(root.resolve("parts"), browser.folder)
        assertEquals("part 2.step", browser.name)
    }

    @Test
    fun searchFiltersAndSelectsTheFirstFound() {
        val browser = browser(PickerMode.OPEN)
        browser.search("10")
        assertEquals(listOf("part 10.step"), browser.names)
        assertEquals(0, browser.cursor)
    }

    @Test
    fun renameAndNewFolder() = runBlocking {
        val browser = browser(PickerMode.OPEN)
        browser.edits.newFolder()
        assertTrue(root.resolve("parts/New directory").isDirectory())
        assertEquals(root.resolve("parts/New directory"), browser.edits.renaming)
        browser.edits.renameText = "bad/name"
        browser.edits.commitRename()
        assertEquals("A name cannot hold \\ / : * ? \" < > |", browser.problem)
        browser.edits.renameText = "brackets"
        browser.edits.commitRename()
        assertNull(browser.edits.renaming)
        assertTrue(root.resolve("parts/brackets").isDirectory())
        assertFalse(root.resolve("parts/New directory").exists())
        assertEquals("brackets", browser.selected?.name)
        browser.edits.newFolder()
        browser.edits.stopRename()
        browser.edits.newFolder()
        assertNotNull(browser.edits.renaming)
        assertTrue(root.resolve("parts/New directory 2").isDirectory())
    }

    @Test
    fun anUnreadableFolderSaysWhyAndMacOsSaysWhereToAllowIt() {
        assertEquals(
            "access is denied. Allow dittoCAD in System Settings, Privacy & Security, Files and Folders",
            FileBrowser.why(java.nio.file.AccessDeniedException("x"), HostOs.MAC),
        )
        assertEquals("access is denied", FileBrowser.why(java.nio.file.AccessDeniedException("x"), HostOs.WINDOWS))
        val browser = browser(PickerMode.OPEN, at = root.resolve("gone"))
        assertEquals("${root.resolve("gone")} can't be read: it is no longer there", browser.problem)
    }

    @Test
    fun stepsRunFromTheDriveDown() {
        val steps = stepsOf(root.resolve("parts/old"))
        assertEquals(root.resolve("parts/old"), steps.last().first)
        assertEquals("old", steps.last().second)
        assertEquals(root.root, steps.first().first)
        assertEquals(emptyList(), stepsOf(null))
    }

    @Test
    fun sizesAreWholeKilobytesRoundedUp() {
        assertEquals("1 KB", sizeOf(1).replace(' ', ' '))
        assertEquals("2 KB", sizeOf(1025).replace(' ', ' '))
        assertEquals("", sizeOf(-1))
    }
}
