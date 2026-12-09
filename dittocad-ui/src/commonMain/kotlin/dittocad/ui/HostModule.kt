package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.DocumentSnapshot
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.FileDocumentType
import com.isycat.editormodule.extension.SaveOutcome
import com.isycat.editormodule.host.EditorProgram
import dittocad.exchange.fileText
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Part
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import toolkit.files.FileKind
import toolkit.files.FilePath
import toolkit.files.FileStore
import toolkit.files.shown
import toolkit.ui.model.DocumentHistory

/**
 * dittoCAD as a module of the editor module host: the `.dittocad` file type, its documents opened, saved, saved as and
 * kept against a crash by the host, each a [Session] of [workspace], read and written as dittoCAD's own Open and Save
 * read and write them ([PartFiles]); its commands' keys and the scopes they act in, in the host's keymap ([CadKeys]).
 */
class DittoCadModule(private val workspace: Workspace, private val quit: () -> Unit = {}) : EditorExtension {
    override val id = MODULE_ID
    override val name = "dittoCAD"

    override fun install(host: EditorExtensionHost) {
        // Files open as its documents where the platform gives it files; a workspace with none shows the parts it holds.
        val files = workspace.files
        if (files != null) host.files(DocumentType(workspace, files))
        // Over the host's window: dittoCAD's palette, dialogs and file picker; its tabs the host's documents.
        host.layer { place -> HostLayer(workspace, files, place, quit) }
        // Its keys, each acting where it starts until made to act in any other of its scopes, the most particular first
        // (report 366); everywhere is the host's own.
        for (scope in KeyScope.entries) if (scope != KeyScope.ALL) host.keyScope(scope.host) { scope.isOn(workspace) }
        host.keys(workspace.keymap.declarations)
    }
}

/** The `.dittocad` file type: a document, a project or a piece of one, opened as dittoCAD's Open opens it. */
class DocumentType(private val workspace: Workspace, private val files: PartFiles) : FileDocumentType {
    override val id = TYPE_ID
    override val name: String get() = Language.spoken.dittocadParts()
    override val icon: ImageVector = Icons.Outlined.ViewInAr
    override val extensions = listOf(FileForm.PART.extension)

    override suspend fun open(context: DocumentContext, file: FilePath): EditorDocument {
        val opened = OpenedFile.of(file.name, context.files.read(file), file.shown)
        val session = onInterface(context) {
            try {
                files.sessionOf(opened)
            } catch (unreadable: FileFailure) {
                throw IllegalArgumentException(unreadable.message, unreadable)
            }
        }
        return HostedDocument(context, workspace, files, session, file)
    }

    override fun new(context: DocumentContext): EditorDocument {
        val session = Session(Part(), untitledTitle(), evaluations = workspace.evaluations)
        return HostedDocument(
            context,
            workspace,
            files,
            session,
            (context.workspace ?: FilePath.of("/")).resolve("${session.title}.$EXTENSION"),
        )
    }

    /**
     * The work [copy] kept of [file], as a document with that work unsaved, one step to undo back to [file] as it is saved,
     * or to an empty document where it was never saved.
     */
    override suspend fun recover(context: DocumentContext, copy: FilePath, file: FilePath?): EditorDocument {
        val kept = DocumentFormat.decode(fileText(context.files.read(copy)))
        val saved = file?.takeIf {
            context.files.kind(it) == FileKind.FILE
        }?.let { OpenedFile.of(it.name, context.files.read(it), it.shown) }
        val session = onInterface(context) {
            (saved?.let { files.sessionOf(it) } ?: Session(Part(), untitledTitle(), evaluations = workspace.evaluations))
                .also { it.changeDocument(kept) }
        }
        return HostedDocument(context, workspace, files, session, file ?: copy.sibling("${session.title}.$EXTENSION"))
    }

    private fun untitledTitle(): String = Language.spoken.untitled()

    // Sessions are made, and changed, on the interface's thread, as every edit of one is.
    private suspend fun <T> onInterface(context: DocumentContext, make: suspend () -> T): T =
        withContext(context.scope.coroutineContext.minusKey(Job)) { make() }
}

/**
 * [session] as a document of the host: its tab's title and whether it has changes its file does not hold are the
 * session's; Save, Save as and the copies kept against a crash write it as one `.dittocad` file ([snapshot]), and a
 * project or a piece of one is saved with its project, as dittoCAD's Save saves it ([saveAndWait]). The host's undo,
 * redo and History are the session's own history ([SessionHistory]).
 */
class HostedDocument(
    private val context: DocumentContext,
    private val workspace: Workspace,
    private val files: PartFiles?,
    val session: Session,
    file: FilePath,
) : EditorDocument {
    init {
        workspace.adopt(session)
        files?.readOn(session)
    }

    override var file: FilePath by mutableStateOf(file)
        private set
    override val untitled: Boolean get() = session.place == null

    // Read by the host's tab and bar, which hear of an edit only where it changes what they show.
    private val titled = androidx.compose.runtime.derivedStateOf { session.title }
    private val changed = androidx.compose.runtime.derivedStateOf { session.dirty }
    override val title: String get() = titled.value
    override val dirty: Boolean get() = changed.value
    override val undo: DocumentHistory = SessionHistory(session)

    override fun save() {
        context.scope.launch { saveAndWait() }
    }

    override suspend fun saveAndWait(): SaveOutcome = try {
        if (files?.saveNow(session) == true) SaveOutcome.Saved else SaveOutcome.NotSaved(Language.spoken.nameWasNotSaved(session.title))
    } catch (failed: FileFailure) {
        SaveOutcome.NotSaved(failed.message.orEmpty())
    }

    // A project's file, or a piece of one, is written with the rest of its project, as Save writes it ([saveAndWait]).
    override fun snapshot(): DocumentSnapshot? = if (files == null || files.inProject(session.place)) {
        null
    } else {
        DocumentText(session.document, DocumentFormat.encode(session.saving())) { taken, to ->
            file = to
            session.markSaved(to.nameWithoutExtension, to.shown, taken)
        }
    }

    @Composable
    override fun Content(modifier: Modifier) = DittoKeyed(workspace, modifier, hosted = true) {
        Column(Modifier.fillMaxSize()) {
            FileTypesBar(workspace.fileTypes)
            KeptPartScreen(workspace, session, shown = true)
        }
    }

    /** dittoCAD's menu behind the host's hamburger, under its name, and quick search finds each of its commands. */
    override fun commands(): List<toolkit.ui.MenuItem> = appMenuItems(workspace)

    /** Closed in the host: its tab goes, its drawings' with it. */
    override fun close() = workspace.close(Tab.Part(session), told = false)

    /** Keys nothing in the window took reach dittoCAD's keymap, as they reached its own window's ([handleKey]). */
    override fun keyLeft(event: androidx.compose.ui.input.key.KeyEvent): Boolean = handleKey(workspace, event)
}

/**
 * Drawing [tab] of a part's document as a document of the host, beside its part's: the same document, saved, undone and
 * kept with it, and closed with it ([HostTabs.close]).
 */
class HostedDrawing(private val workspace: Workspace, private val part: HostedDocument, val tab: Tab.Drawing) : EditorDocument {
    override val file: FilePath get() = part.file
    override val title: String get() = tab.session.document.drawingsById[tab.drawing]?.name ?: part.title
    override val dirty: Boolean get() = false
    override val undo: DocumentHistory = part.undo

    // Saved with its part, whose document it is.
    override fun save() = part.save()

    override val savesByItself: Boolean get() = true

    @Composable
    override fun Content(modifier: Modifier) = DittoKeyed(workspace, modifier, hosted = true) {
        Column(Modifier.fillMaxSize()) {
            FileTypesBar(workspace.fileTypes)
            DrawingScreen(workspace, tab, Modifier.weight(1f))
        }
    }

    override fun close() = workspace.close(tab, told = false)

    override fun keyLeft(event: androidx.compose.ui.input.key.KeyEvent): Boolean = handleKey(workspace, event)
}

/**
 * dittoCAD's layer over the host's window: its tabs the host's documents ([HostTabs]), the one in front the host's, and
 * what dittoCAD draws over its window ([DittoLayers]). Sessions dittoCAD opened itself, as its file picker and its new
 * document do, become documents of the host as they are shown.
 */
@Composable
private fun HostLayer(workspace: Workspace, files: PartFiles?, place: com.isycat.editormodule.extension.PanelPlace, quit: () -> Unit) {
    val context = place.documents
    val link = androidx.compose.runtime.remember(workspace, context) { HostLink(workspace, files, context) }
    androidx.compose.runtime.DisposableEffect(link) {
        onDispose { if (workspace.host === link) workspace.host = null }
    }
    val front = place.front
    androidx.compose.runtime.SideEffect {
        if (workspace.host !== link) {
            workspace.host = link
            // What was open before the host's window showed it, as files opened as the app starts: the host's documents too,
            // the one in front last.
            workspace.tabs.forEach(link::show)
            link.show(workspace.shown)
            workspace.settingsWaiting?.let { asked ->
                workspace.settingsWaiting = null
                link.openPreferences(asked.page)
            }
        } else {
            workspace.open(link.tabOf(front), told = false)
        }
    }
    DittoServices(workspace)
    DittoLocals(workspace) {
        // Whether its palette or a dialog has the keyboard, which a document's keyboard home then leaves there.
        val keys = Modifier.fillMaxSize().onFocusChanged { workspace.keysInLayer = it.hasFocus }
        androidx.compose.foundation.layout.Box(keys) { DittoLayers(workspace, quit) }
    }
}

/** The host's documents as dittoCAD's tabs: each part's and drawing's tab a document of the host's. */
private class HostLink(private val workspace: Workspace, private val files: PartFiles?, private val context: DocumentContext) : HostTabs {
    private val documents = HashMap<Tab, EditorDocument>()

    /** The tab [document] shows; the start page where none is in front. */
    fun tabOf(document: EditorDocument?): Tab = when (document) {
        is HostedDocument -> Tab.Part(document.session).also { documents[it] = document }
        is HostedDrawing -> document.tab.also { documents[it] = document }
        else -> Tab.Start
    }

    override fun quickSearch() = context.quickSearch()

    override fun runWindowKey(pressed: toolkit.appshell.keys.KeyChord) = context.runWindowKey(pressed)

    override fun openPreferences(page: String?) = context.openPreferences(page)

    override fun closePreferences() = context.closePreferences()

    override fun show(tab: Tab) {
        if (tab == Tab.Start) return context.showStart()
        val document = documents[tab] ?: made(tab) ?: return
        context.show(document)
    }

    override fun close(tab: Tab) {
        val document = documents.remove(tab) ?: return
        context.close(document)
        // A part's drawings close with it.
        if (tab is Tab.Part) {
            documents.keys.filter { it is Tab.Drawing && it.session == tab.session }.forEach { drawing ->
                documents.remove(drawing)?.let(context::close)
            }
        }
    }

    private fun made(tab: Tab): EditorDocument? = when (tab) {
        is Tab.Part -> HostedDocument(
            context,
            workspace,
            files,
            tab.session,
            tab.session.place?.let {
                FilePath.of(it)
            } ?: (context.workspace ?: FilePath.of("/")).resolve("${tab.session.title}.$EXTENSION"),
        )
        is Tab.Drawing -> (documents[Tab.Part(tab.session)] as? HostedDocument ?: made(Tab.Part(tab.session)) as HostedDocument?)
            ?.let { HostedDrawing(workspace, it, tab) }
        else -> null
    }?.also { documents[tab] = it }
}

/** A document's file as it stood, [taken], its [text] written whole; [saved] told once Save or Save as wrote it. */
private class DocumentText(private val taken: Document, private val text: String, private val saved: (Document, FilePath) -> Unit) :
    DocumentSnapshot {
    override suspend fun write(files: FileStore, file: FilePath) = files.write(file, text.encodeToByteArray())

    override fun savedAs(file: FilePath) = saved(taken, file)
}

private const val MODULE_ID = "dittocad"
private const val TYPE_ID = "dittocad.document"
private val EXTENSION: String get() = FileForm.PART.extension

/**
 * dittoCAD as a program of the editor module host, kept as [id], showing [workspace] once it is made: its menu's rows take
 * letters (docs/ux-standards.md §4), undo and redo list their steps, quick search is dittoCAD's palette, finding what the
 * host's would besides, and the mouse's side buttons step back and forward over the host's bar as over the model.
 */
fun dittoProgram(id: String, workspace: () -> Workspace): EditorProgram = EditorProgram(
    id = id,
    name = APP_NAME,
    menuLetters = true,
    undoSteps = true,
    search = { found -> workspace().openPalette(found) },
    sideButton = { _, back -> true.also { workspace().stepBy(back) } },
    pages = { dittoPreferencesPages(workspace()) },
) { DittoStart(workspace()) }

/**
 * dittoCAD's start page as the host's start, shown where no document is in front: keys reach dittoCAD's keymap from it
 * as from a document ([DittoKeyed]), and the offer to open its files stands across its top.
 */
@Composable
fun DittoStart(workspace: Workspace) = DittoKeyed(workspace, Modifier.fillMaxSize(), hosted = true) {
    Column(Modifier.fillMaxSize()) {
        FileTypesBar(workspace.fileTypes)
        StartPage(workspace, Modifier.weight(1f))
    }
}
