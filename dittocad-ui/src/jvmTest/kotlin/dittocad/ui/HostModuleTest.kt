package dittocad.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.DarkColors
import com.isycat.editormodule.Command
import com.isycat.editormodule.LetGo
import com.isycat.editormodule.Log
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.FileDocumentType
import com.isycat.editormodule.extension.SaveType
import com.isycat.editormodule.host.ActionBarPiece
import com.isycat.editormodule.host.DesktopHost
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostExtensions
import com.isycat.editormodule.host.perform
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import toolkit.files.FilePath
import toolkit.files.filePath
import toolkit.files.systemFiles
import toolkit.ui.model.DocumentHistory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** dittoCAD's documents as the editor module host opens, saves, saves as and recovers them, through dittoCAD's module. */
class HostModuleTest {
    private val folder: Path = Files.createTempDirectory("host-module")
    private val workspace = Workspace(documentFiles = DesktopFiles(), sharedDocuments = ::sharedDocuments)
    private val documents = HostDocuments(
        "dittoCAD",
        HostExtensions.of(listOf(DittoCadModule(workspace))),
        Log(),
        NoDialogs,
        CoroutineScope(Dispatchers.Unconfined),
        platform = DesktopHost(Dispatchers.Unconfined),
    )

    private fun sharedDocuments(): HostDocuments = documents

    @AfterTest
    fun removeFiles() {
        folder.toFile().deleteRecursively()
    }

    private fun fileOf(name: String, vararg parts: String): Path {
        val document = parts.drop(1).fold(Document.of(Part(name = parts.first()))) { made, part -> made.addingPart(part).first }
        return folder.resolve("$name.dittocad").also { it.writeText(DocumentFormat.encode(document)) }
    }

    /** Saves [opened] and waits for its file, which is written off the window's thread. */
    private fun saved(opened: HostedDocument) {
        documents.save(opened)
        OffWindow.awaitQuiet()
    }

    private fun partsIn(file: Path): List<String> = DocumentFormat.decode(file.readText()).parts.map { it.name }

    private class Design(private val path: FilePath, private val onPath: () -> Unit = {}) : EditorDocument {
        override val file: FilePath get() = path.also { onPath() }

        override val title = "Design"
        override val dirty = false
        override val undo: DocumentHistory? = null

        @Composable
        override fun Content(modifier: Modifier) = Unit
    }

    private fun withDesigns(onSearch: () -> Unit) = HostedEditor(
        fileType = object : FileDocumentType by documents.extensions.files.single() {
            override val id = "test.design"
            override val extensions = listOf("design")

            override fun new(context: DocumentContext) = Design(folder.resolve("board.design").filePath)
        },
        newTitle = "New design",
        menu = { _, rows -> listOf(rows.new) },
        searchables = {
            onSearch()
            emptyList()
        },
        noticeTop = { 11.dp },
        actionBar = ActionBarPiece(emptyList(), emptyList()),
        pages = { dittoPreferencesPages(workspace).take(1) },
        keepBars = {},
    )

    @Test
    fun aBrowserDropOpensEachDesignOnceBesideTheParts() {
        val page = Workspace(documentFiles = object : DocumentFiles by DesktopFiles() {}, sharedDocuments = ::sharedDocuments)
        val carry = FileCarry(page, null, { error("Only images need a picture") }, null) {}
        val type = withDesigns {}.fileType
        var reads = 0
        documents.extensions.files(
            object : FileDocumentType by type {
                override val saveTypes = listOf(SaveType("Project directory", emptyList()))

                override suspend fun open(context: DocumentContext, file: FilePath): EditorDocument {
                    reads++
                    return Design(file)
                }
            },
        )
        val part = fileOf("bracket", "Bracket").filePath
        assertTrue(carry.dropped(LetGo(listOf(part)), Offset.Zero))
        assertIs<HostedDocument>(documents.front)
        val directory = Files.createDirectory(folder.resolve("project")).filePath
        assertTrue(carry.dropped(LetGo(emptyList(), directories = listOf(directory)), Offset.Zero))
        assertEquals(directory, assertIs<Design>(documents.front).file)
        var tabs = 0
        var paths = 0
        for (size in listOf(10, 1_000)) {
            for (index in tabs until size) documents.show(Design(FilePath.of("/file-$index.design")) { paths++ })
            tabs = size
            val design = folder.resolve("board-$size.design").also { it.writeText("board") }.filePath
            val before = reads
            paths = 0
            assertTrue(carry.dropped(LetGo(listOf(design)), Offset.Zero))
            val fresh = paths
            assertEquals(design, assertIs<Design>(documents.front).file)
            assertTrue(carry.dropped(LetGo(listOf(part)), Offset.Zero))
            assertIs<HostedDocument>(documents.front)
            paths = 0
            documents.open(design)
            val direct = paths
            assertEquals(design, assertIs<Design>(documents.front).file)
            documents.open(part)
            assertIs<HostedDocument>(documents.front)
            paths = 0
            assertTrue(carry.dropped(LetGo(listOf(design, FilePath.of("/plan.png"))), Offset.Zero))
            println("Unrelated paths among $size tabs for new drop $fresh, direct reopen $direct, mixed drop $paths")
            assertEquals(direct, paths)
            assertEquals(design, assertIs<Design>(documents.front).file)
            assertEquals(1, reads - before)
        }
        assertFalse(carry.dropped(LetGo(listOf(FilePath.of("/unknown.xyzzy"))), Offset.Zero))
    }

    @Test
    fun anotherEditorKeepsTheKeyboardAndLeavesTheLastPartReady() {
        documents.open(fileOf("bracket", "Bracket").filePath)
        val part = assertIs<HostedDocument>(documents.front)
        val link = HostLink(workspace, null, documents.documentContext).also { workspace.host = it }
        link.attach(part)
        workspace.openPalette { emptyList() }
        part.session.view.peeking = true
        val design = Design(folder.resolve("board.design").filePath)
        documents.show(design)
        link.follow(documents.front)
        assertEquals(Tab.Part(part.session), workspace.shown)
        assertFalse(workspace.runKeys("F"))
        assertTrue(workspace.keyScopes().isEmpty())
        assertFalse(workspace.paletteOpen)
        assertFalse(part.session.view.peeking)
        documents.show(part)
        link.follow(documents.front)
        assertTrue(workspace.runKeys("F"))
        link.follow(null)
        assertEquals(Tab.Start, workspace.shown)
    }

    @Test
    fun aPartAlreadyOpenBehindADesignIsNotAddedAgainAsTheWindowAppears() {
        documents.open(fileOf("bracket", "Bracket").filePath)
        val part = assertIs<HostedDocument>(documents.front)
        val design = Design(folder.resolve("board.design").filePath)
        documents.show(design)
        val link = HostLink(workspace, null, documents.documentContext).also { workspace.host = it }
        link.attach(design)
        assertEquals(design, documents.front)
        link.show(Tab.Part(part.session))
        assertEquals(part, documents.front)
        assertEquals(2, documents.documents.size)
    }

    @Test
    fun finishingAReadInTheBackgroundDoesNotCoverTheOtherEditor() {
        val link = HostLink(workspace, null, documents.documentContext).also { workspace.host = it }
        val tab = workspace.openReading("Bracket")
        val design = Design(folder.resolve("board.design").filePath)
        documents.show(design)
        link.follow(documents.front)
        workspace.replace(tab, Tab.Part(Session(Document.of(Part()), "Bracket")))
        assertEquals(design, documents.front)
        assertFalse(workspace.cadActive)
        assertEquals("Bracket", documents.documents.filterIsInstance<HostedDocument>().single().title)
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun oneWindowRoutesSearchToTheEditorInFront() = uiTest {
        var asked = 0
        val program = dittoProgram("dittocad", NO_ICON, editor = withDesigns { asked++ }) { workspace }
        val link = HostLink(workspace, null, documents.documentContext)
        var starts = 0
        var shown = 0
        lateinit var search: () -> Unit
        setContent {
            search = rememberDittoSearch(workspace, documents, program) { shown++ }
            DittoOnHost(documents) {
                DisposableEffect(Unit) {
                    starts++
                    onDispose {}
                }
            }
        }
        waitForIdle()
        val shortcut = search
        shortcut()
        assertTrue(workspace.paletteOpen)
        program.searchables(documents)
        assertEquals(0, asked)
        program.menu(documents).single().action()
        assertIs<Design>(documents.front)
        link.follow(documents.front)
        waitForIdle()
        shortcut()
        assertEquals(1, shown)
        assertFalse(workspace.paletteOpen)
        assertFalse(program.sideButton(documents, true))
        assertEquals("New design", program.menu(documents).single().label)
        assertEquals(11.dp, program.noticeTop(documents))
        val ids = program.pages(documents).map { it.id }
        assertEquals(1, ids.count { it == SettingsPages.GENERAL.id })
        assertTrue(CAD_SETTINGS in ids)
        for (size in listOf(10, 1_000)) {
            repeat(size) { link.tabOf(HostedReading(workspace, Tab.Reading("file-$it"), FilePath.of("/file-$it"))) }
            val before = asked
            program.searchables(documents)
            assertEquals(1, asked - before)
        }
        documents.documentContext.showStart()
        link.follow(documents.front)
        waitForIdle()
        shortcut()
        assertTrue(workspace.paletteOpen)
        assertEquals(1, starts)
    }

    @Test
    fun theHostOpensADittocadFileAsADocumentOfItsParts() {
        val type = documents.extensions.files.single()
        assertEquals(
            listOf("dittocad", "stepx", "step", "stp"),
            type.extensions,
            "the forms a document is saved in, the module's own first",
        )
        assertEquals(setOf("f3d", "dxf"), type.imports.toSet(), "the forms opened, never saved")
        documents.open(fileOf("bracket", "Bracket").filePath)
        val opened = assertIs<HostedDocument>(documents.front, "opened: ${documents.problem}")
        assertEquals("bracket", opened.title)
        assertEquals(listOf("Bracket"), opened.session.document.parts.map { it.name })
        assertFalse(opened.dirty)
        assertFalse(opened.untitled)
    }

    @Test
    fun anEditIsUnsavedUntilTheHostSavesItToItsFile() {
        val file = fileOf("bracket", "Bracket")
        documents.open(file.filePath)
        val opened = assertIs<HostedDocument>(documents.front)
        opened.session.changeDocument(opened.session.document.addingPart("Plate").first)
        assertTrue(documents.unsaved(opened), "an edit is unsaved")
        saved(opened)
        assertFalse(documents.unsaved(opened), "saved: ${documents.problem}")
        assertEquals(listOf("Bracket", "Plate"), partsIn(file))
        assertTrue(opened.session.canUndo, "saving leaves the history as it was")
    }

    @Test
    fun theHostsUndoRedoAndHistoryAreTheSessionsOwn() {
        val file = fileOf("bracket", "Bracket")
        documents.open(file.filePath)
        val opened = assertIs<HostedDocument>(documents.front)
        opened.session.changeDocument(opened.session.document.addingPart("Plate").first)
        opened.session.changeDocument(opened.session.document.addingPart("Lid").first)
        assertEquals(2, opened.undo.history.size)
        assertEquals(opened.session.undoSteps.first(), opened.undo.history.last().name, "the newest step is worded as the session words it")
        assertEquals(0, opened.undo.savedAt, "saved as opened")
        perform(documents, Command.UNDO)
        assertEquals(listOf("Bracket", "Plate"), opened.session.document.parts.map { it.name })
        assertEquals(1, opened.undo.future.size)
        perform(documents, Command.REDO)
        assertEquals(listOf("Bracket", "Plate", "Lid"), opened.session.document.parts.map { it.name })
        opened.undo.jumpTo(0)
        assertEquals(listOf("Bracket"), opened.session.document.parts.map { it.name }, "a jump in the History panel")
        assertFalse(opened.dirty)
        opened.undo.jumpTo(2)
        saved(opened)
        assertEquals(2, opened.undo.savedAt, "saved after both steps")
    }

    @Test
    fun saveAsWritesTheDocumentAsItWasTakenAndTheTabFollowsTheNewFile() = runBlocking {
        documents.open(fileOf("bracket", "Bracket").filePath)
        val opened = assertIs<HostedDocument>(documents.front)
        opened.session.changeDocument(opened.session.document.addingPart("Plate").first)
        val taken = checkNotNull(opened.snapshot())
        // An edit made while the copy is written is no part of it, and stays unsaved.
        opened.session.changeDocument(opened.session.document.addingPart("Lid").first)
        val other = folder.resolve("copy.dittocad")
        taken.write(systemFiles, other.filePath)
        taken.savedAs(other.filePath)
        assertEquals(listOf("Bracket", "Plate"), partsIn(other))
        assertEquals("copy", opened.title)
        assertEquals(other.filePath, opened.file)
        assertTrue(opened.dirty, "the part added while it was written is not saved")
    }

    @Test
    fun aCrashCopyReopensAsUnsavedWorkOnTheFileItWasOf() = runBlocking {
        val file = fileOf("bracket", "Bracket")
        val copy = fileOf("kept", "Bracket", "Plate")
        val type = documents.extensions.files.single()
        val recovered = assertIs<HostedDocument>(type.recover(documents.documentContext, copy.filePath, file.filePath))
        assertEquals(listOf("Bracket", "Plate"), recovered.session.document.parts.map { it.name })
        assertTrue(recovered.dirty, "the kept work is not saved")
        assertEquals(file.filePath, recovered.file)
        recovered.session.undo()
        assertEquals(listOf("Bracket"), recovered.session.document.parts.map { it.name }, "one undo goes back to the file as saved")
    }

    @Test
    fun aCrashCopyOfADocumentNeverSavedReopensUntitled() = runBlocking {
        val copy = fileOf("kept", "Bracket")
        val type = documents.extensions.files.single()
        val recovered = assertIs<HostedDocument>(type.recover(documents.documentContext, copy.filePath, null))
        assertTrue(recovered.untitled)
        assertTrue(recovered.dirty)
        assertEquals(listOf("Bracket"), recovered.session.document.parts.map { it.name })
    }

    private object NoDialogs : HostDialogs {
        override suspend fun openFile(title: String, directory: FilePath?, patterns: List<String>, description: String): FilePath? = null

        override suspend fun saveFile(title: String, suggested: FilePath, patterns: List<String>, description: String): FilePath? = null
    }

    private fun stepxOf(name: String, part: String): Path = folder.resolve("$name.stepx").also { file ->
        val written = runBlocking { writeStep(blockOf(part), name, "2026-12-10T00:00:00Z", embed = true) }
        file.writeText(written.text)
    }

    // STEP holds volumes: a part with a block.
    private fun blockOf(part: String): Document = Document.of(
        Part(name = part).adding("block", ExtrudeFeature(ProfileDefinition.Rectangle("30 mm", "20 mm"), "4 mm")).first,
    )

    // STEP is read on a worker of its own: opened as the host opens it, and waited for.
    private fun openedStep(file: Path): HostedDocument = runBlocking {
        assertIs<HostedDocument>(documents.extensions.files.single().open(documents.documentContext, file.filePath))
    }.also(documents::show)

    private fun stepPartsIn(file: Path): List<String> = runBlocking {
        val read = readStep(file.readText(), file.fileName.toString())
        assertTrue(read.embedded, "${file.fileName} still carries its document")
        read.document.parts.map { it.name }
    }

    @Test
    fun aStepxFileSavedByTheHostStaysAStepFileCarryingItsDocument() {
        val file = stepxOf("bracket", "Bracket")
        val opened = openedStep(file)
        assertEquals(listOf("Bracket"), opened.session.document.parts.map { it.name })
        opened.session.changeDocument(opened.session.document.addingPart("Plate").first)
        // As the host's Save writes it, off the interface's thread, to the file it came from.
        val taken = checkNotNull(opened.snapshot())
        runBlocking { taken.write(systemFiles, opened.file) }
        taken.savedAs(opened.file)
        assertFalse(documents.unsaved(opened))
        assertTrue(file.readText().startsWith("ISO-10303-21"), "a STEP file, never dittoCAD's own text")
        assertEquals(listOf("Bracket", "Plate"), stepPartsIn(file))
    }

    @Test
    fun saveAsInAStepFormWritesThatForm() = runBlocking {
        val file = folder.resolve("bracket.dittocad").also { it.writeText(DocumentFormat.encode(blockOf("Bracket"))) }
        documents.open(file.filePath)
        val opened = assertIs<HostedDocument>(documents.front)
        val other = folder.resolve("bracket.step")
        val taken = checkNotNull(opened.snapshot())
        taken.write(systemFiles, other.filePath)
        taken.savedAs(other.filePath)
        assertEquals(listOf("Bracket"), stepPartsIn(other))
        assertFalse(opened.dirty, "a .step carrying the document holds it whole")
    }

    @Test
    fun aCrashCopyOfAStepxDocumentReopens() = runBlocking {
        val file = stepxOf("bracket", "Bracket")
        val opened = openedStep(file)
        opened.session.changeDocument(opened.session.document.addingPart("Plate").first)
        // Written as a copy under the form's own extension: a .stepx keeps the document whole.
        val copy = folder.resolve("kept.stepx")
        checkNotNull(opened.snapshot()).write(systemFiles, copy.filePath)
        val type = documents.extensions.files.single()
        val recovered = assertIs<HostedDocument>(type.recover(documents.documentContext, copy.filePath, file.filePath))
        assertEquals(listOf("Bracket", "Plate"), recovered.session.document.parts.map { it.name })
        assertTrue(recovered.dirty)
    }

    @Test
    fun aPartClosedInTheHostTakesItsDrawingsThereWithIt() {
        val link = HostLink(workspace, null, documents.documentContext).also { workspace.host = it }
        val file = folder.resolve("sample.dittocad").also { it.writeText(DocumentFormat.encode(Document.of(SampleModel.document()))) }
        documents.open(file.filePath)
        val opened = assertIs<HostedDocument>(documents.front)
        workspace.open(Tab.Part(opened.session), told = false)
        link.tabOf(opened)
        assertTrue(workspace.runCommand(DrawingCommands.NEW_DRAWING))
        assertTrue(documents.documents.any { it is HostedDrawing }, "the drawing has a tab in the host")
        // Closed by its tab's X in the host's window.
        documents.close(opened)
        // Its new drawing is a change not saved: let go of, as asked.
        documents.discardAsked()
        assertEquals(emptyList(), documents.documents.toList(), "its drawing closes with it there")
    }

    @Test
    fun filesAndWorkOpenedTogetherAreEachTheWindowsBeforeItShowsAny() {
        val kept = fileOf("kept", "Bracket", "Plate")
        listOf("bracket", "lid").forEach { documents.open(fileOf(it, it).filePath) }
        runBlocking { documents.extensions.files.single().recover(documents.documentContext, kept.filePath, null) }
        assertEquals(listOf("bracket", "lid", "Untitled"), workspace.documents.map { it.title })
    }

    @Test
    fun eachNewDocumentIsNamedApartAndSuggestsAFileOfItsOwn() {
        val type = documents.extensions.files.single()
        repeat(2) { documents.new(type) }
        val made = documents.documents.filterIsInstance<HostedDocument>()
        assertEquals(listOf("Untitled", "Untitled 2"), made.map { it.title })
        assertEquals(2, made.map { it.file }.distinct().size, "saving the second never writes the first's file")
    }

    @Test
    @OptIn(ExperimentalTestApi::class, androidx.compose.ui.InternalComposeUiApi::class)
    fun aKeyTheDocumentsContentHeardIsNotRunAgainAsLeftOver() = uiTest {
        documents.open(fileOf("bracket", "Bracket").filePath)
        val opened = assertIs<HostedDocument>(documents.front)
        // In front in dittoCAD too, as the host's window tells it as it shows the document.
        workspace.open(Tab.Part(opened.session), told = false)
        // The key as the document's content hears it, which the host's window then hands on as left over.
        var pressed: androidx.compose.ui.input.key.KeyEvent? = null
        setContent {
            Box(
                Modifier.onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown) pressed = it
                    false
                },
            ) { opened.Content(Modifier.fillMaxSize()) }
        }
        waitForIdle()
        onNodeWithTag(APP_ROOT).performKeyInput { pressKey(Key.F) }
        waitForIdle()
        val ran = workspace.commandsRun.toList()
        assertTrue(ran.isNotEmpty(), "the content ran F")
        assertFalse(opened.keyLeft(checkNotNull(pressed)), "a key the content heard is not run a second time")
        assertEquals(ran, workspace.commandsRun.toList())
        val never = androidx.compose.ui.input.key.KeyEvent(
            Key.F,
            KeyEventType.KeyDown,
            nativeEvent = java.awt.event.KeyEvent(
                object : java.awt.Component() {},
                java.awt.event.KeyEvent.KEY_PRESSED,
                0L,
                0,
                java.awt.event.KeyEvent.VK_F,
                'f',
            ),
        )
        assertTrue(opened.keyLeft(never), "a key the content never heard reaches the keymap")
    }

    @Test
    fun itsPartsStayComposedAndKeepToTheWindowTheyShareTheModelIn() {
        val program = dittoProgram("dittocad", NO_ICON) { workspace }
        assertFalse(program.tearsOff, "a tab pulled off the bar stays in the window")
        documents.open(fileOf("bracket", "Bracket").filePath)
        assertTrue(assertIs<HostedDocument>(documents.front).keptComposed, "kept composed behind the start (PERF-18)")
    }

    @Test
    @OptIn(ExperimentalTestApi::class)
    fun itsTitleBarShowsPlainDittoAndBoldLavenderCad() = uiTest {
        val program = dittoProgram("dittocad", NO_ICON) { workspace }
        var shown: AnnotatedString? = null
        setContent { shown = program.titleBar?.invoke(documents) }
        waitForIdle()
        val title = checkNotNull(shown)
        assertEquals(APP_NAME, title.text)
        val split = "ditto".length
        val dittoSpan = title.spanStyles.first { it.start == 0 && it.end == split }
        assertEquals(DarkColors.onSurface, dittoSpan.item.color)
        assertEquals(FontWeight.Normal, dittoSpan.item.fontWeight)
        val cadSpan = title.spanStyles.first { it.start == split && it.end == APP_NAME.length }
        assertEquals(DarkColors.primary, cadSpan.item.color)
        assertEquals(FontWeight.Bold, cadSpan.item.fontWeight)
    }
}
