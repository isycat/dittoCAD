package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.isycat.compose.ditto.DarkColors
import com.isycat.compose.ditto.StartAction
import com.isycat.editormodule.CarryTarget
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.DocumentSnapshot
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.FileDocumentType
import com.isycat.editormodule.extension.PanelPlace
import com.isycat.editormodule.extension.SaveOutcome
import com.isycat.editormodule.host.EditorProgram
import com.isycat.editormodule.host.ProgramAbout
import dittocad.model.document.Document
import dittocad.model.document.Part
import dittocad.revision.BUILD_LABEL
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import toolkit.appshell.keys.MarkupKeyBindings
import toolkit.files.FileKind
import toolkit.files.FilePath
import toolkit.files.FileStore
import toolkit.files.shown
import toolkit.ui.model.DocumentHistory
import kotlin.coroutines.coroutineContext

/**
 * dittoCAD as a module of the editor module host: the `.dittocad` file type, its documents opened, saved, saved as and
 * kept against a crash by the host, each a [Session] of [workspace], read and written as dittoCAD's own Open and Save
 * read and write them ([PartFiles]); its commands' keys and the scopes they act in, in the host's keymap ([CadKeys]).
 */
class DittoCadModule(private val workspace: Workspace, private val sharedGeneral: Boolean = false) : EditorExtension {
    override val id = MODULE_ID
    override val name = "dittoCAD"
    override val apiVersion = com.isycat.editormodule.extension.EditorModuleApi.VERSION

    override fun install(host: EditorExtensionHost) {
        // Files open as its documents where the platform gives it files; a workspace with none shows the parts it holds.
        val files = workspace.files
        if (files != null) host.files(DocumentType(workspace, files))
        // Over the host's window: dittoCAD's palette, dialogs and file picker; its tabs the host's documents.
        host.layer { place -> HostLayer(workspace, files, place, sharedGeneral) }
        // Its keys, each acting where it starts until made to act in any other of its scopes, the most particular first
        // (report 366); everywhere is the host's own.
        for (scope in KeyScope.entries) {
            if (scope != KeyScope.ALL) host.keyScope(scope.host) { workspace.cadActive && scope.isOn(workspace) }
        }
        host.keys(workspace.keymap.declarations)
        // The feedback card's own, for the marks on its picture.
        if (workspace.reporting != null) host.keys(MarkupKeyBindings.DECLARED.values.toList())
    }
}

/**
 * dittoCAD's file type: a document, a project or a piece of one, opened as dittoCAD's Open opens it, in each form it
 * opens; saved as a `.dittocad`, or as STEP carrying the document, and never as a form it only reads ([imports]).
 */
class DocumentType(private val workspace: Workspace, private val files: PartFiles) : FileDocumentType {
    override val id = ID
    override val name: String get() = Language.spoken.dittocadParts()
    override val icon: ImageVector = Icons.Outlined.ViewInAr
    override val extensions = FileForm.SAVED_AS_EXTENSIONS
    override val imports = FileForm.OPENED - extensions.toSet()

    override suspend fun open(context: DocumentContext, file: FilePath): EditorDocument {
        val opened = OpenedFile.of(file.name, context.files.read(file), file.shown)
        val reader = coroutineContext.minusKey(Job)
        val session = onInterface(context) {
            try {
                files.sessionOf(opened, reader = reader)
            } catch (unreadable: FileFailure) {
                throw IllegalArgumentException(unreadable.message, unreadable)
            }
        } ?: throw kotlinx.coroutines.CancellationException("${file.name} was not opened: the user cancelled")
        // A file read for its geometry alone, or imported, is saved where the user says, never over what was read.
        return onInterface(context) { hosted(context, session, session.place?.let(FilePath::of)) }
    }

    override fun new(context: DocumentContext): EditorDocument = hosted(context, workspace.newSession(), null)

    /**
     * [session] as a document of the host, of [file], and one of the window's at once: the next made is named apart from
     * it, and of several opened together each is kept should the window fail, not only the last, in front.
     */
    private fun hosted(context: DocumentContext, session: Session, file: FilePath?): EditorDocument =
        HostedDocument(context, workspace, files, session, file ?: untitledFile(context, session))
            .also { workspace.open(Tab.Part(session), told = false) }

    /**
     * The work [copy] kept of [file], as a document with that work unsaved, one step to undo back to [file] as it is saved,
     * or to an empty document where it was never saved.
     */
    override suspend fun recover(context: DocumentContext, copy: FilePath, file: FilePath?): EditorDocument {
        val kept = kept(context, copy)
        val onGitHub = file?.let { GitHubPlace.of(it.shown) }?.toString()
        val here = file?.takeIf { onGitHub == null && context.files.kind(it) == FileKind.FILE }?.let {
            OpenedFile.of(it.name, context.files.read(it), it.shown)
        }
        return onInterface(context) {
            val saved = here ?: onGitHub?.let { files.stores.of(it)?.read(it) }
            val session = saved?.let { files.sessionOf(it, kept = true) }
                ?: Session(Part(), untitledTitle(), evaluations = workspace.evaluations)
            session.changeDocument(kept, refreshing = true)
            hosted(context, session, file)
        }
    }

    /** The document [copy] kept against a crash. */
    internal suspend fun kept(context: DocumentContext, copy: FilePath): Document =
        onInterface(context) { files.keptDocument(OpenedFile.of(copy.name, context.files.read(copy), copy.shown)) }

    private fun untitledTitle(): String = Language.spoken.untitled()

    // Sessions are made, and changed, on the interface's thread, as every edit of one is.
    private suspend fun <T> onInterface(context: DocumentContext, make: suspend () -> T): T =
        withContext(context.scope.coroutineContext.minusKey(Job)) { make() }

    companion object {
        const val ID = "dittocad.document"
    }
}

/**
 * [session] as a document of the host: its tab's title and whether it has changes its file does not hold are the
 * session's; Save and Save as write it in the form its file's name says, the document whole, and the copies kept
 * against a crash as a `.dittocad` ([snapshot]); a project or a piece of one is saved with its project, as dittoCAD's Save saves it ([saveAndWait]). The host's undo,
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
    override val carryTarget: CarryTarget =
        FileCarry(workspace, session, context.files::read, context.scope) { session.view.images.carried = it }

    override suspend fun saveAndWait(): SaveOutcome = try {
        if (files?.saveNow(session) == true) SaveOutcome.Saved else SaveOutcome.NotSaved(Language.spoken.nameWasNotSaved(session.title))
    } catch (failed: FileFailure) {
        SaveOutcome.NotSaved(failed.message.orEmpty())
    }

    /** Whether it is a project or a piece of one, whose unsaved work [ProjectRecovery] keeps against a crash. */
    internal val inProject: Boolean get() = files != null && session.place in files.inProjects

    // A project's file, or a piece of one, is written with the rest of its project, as Save writes it ([saveAndWait]).
    override fun snapshot(): DocumentSnapshot? = if (files == null || inProject) {
        null
    } else {
        DocumentWritten(session.document, session.saving(), session.title) { taken, to ->
            file = to
            session.markSaved(to.nameWithoutExtension, to.shown, taken)
            files.remember(to.shown)
        }
    }

    // Kept composed while the start or another tab shows: coming back to it composed and laid its whole screen out anew,
    // a frame of 18 to 30 ms on the RC buggy (PERF-18).
    override val keptComposed: Boolean get() = true

    @Composable
    override fun Content(modifier: Modifier) {
        val shown = com.isycat.editormodule.extension.LocalDocumentShown.current
        DittoKeyed(workspace, modifier, hosted = true, shown = shown) {
            Column(Modifier.fillMaxSize()) {
                KeptPartScreen(workspace, session, shown)
            }
        }
    }

    /** dittoCAD's menu behind the host's hamburger, under its name, and quick search finds each of its commands. */
    override fun commands(): List<toolkit.ui.MenuItem> = appMenuItems(workspace)

    /** Closed in the host: its tab goes, its drawings' with it. */
    override fun close() = workspace.close(Tab.Part(session), told = false)

    /**
     * Keys nothing in the window took reach dittoCAD's keymap, as they reached its own window's ([handleKey]); one its
     * content heard and left already is not run again.
     */
    override fun keyLeft(event: androidx.compose.ui.input.key.KeyEvent): Boolean =
        !workspace.heardKeys.had(event) && handleKey(workspace, event)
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
    override suspend fun saveAndWait(): SaveOutcome = part.saveAndWait()

    override val savesByItself: Boolean get() = true

    @Composable
    override fun Content(modifier: Modifier) = DittoKeyed(workspace, modifier, hosted = true) {
        Column(Modifier.fillMaxSize()) {
            DrawingScreen(workspace, tab, Modifier.weight(1f))
        }
    }

    override fun close() = workspace.close(tab, told = false)

    override fun keyLeft(event: androidx.compose.ui.input.key.KeyEvent): Boolean =
        !workspace.heardKeys.had(event) && handleKey(workspace, event)
}

/**
 * A file being read ([tab]) as a document of the host, in a tab of its own from the moment it is asked for, which its
 * document takes the place of once read ([Workspace.replace]): nothing to save or undo, its reading shown over it.
 */
class HostedReading(private val workspace: Workspace, val tab: Tab.Reading, override val file: FilePath) : EditorDocument {
    override val untitled: Boolean get() = true
    override val title: String get() = tab.name
    override val dirty: Boolean get() = false
    override val undo: DocumentHistory? get() = null

    @Composable
    override fun Content(modifier: Modifier) = DittoKeyed(workspace, modifier, hosted = true) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize())
    }

    override fun close() = workspace.close(tab, told = false)
}

/**
 * dittoCAD's layer over the host's window: its tabs the host's documents ([HostTabs]), the one in front the host's, and
 * what dittoCAD draws over its window ([DittoLayers]). Sessions dittoCAD opened itself, as its file picker and its new
 * document do, become documents of the host as they are shown.
 */
@Composable
private fun HostLayer(workspace: Workspace, files: PartFiles?, place: PanelPlace, sharedGeneral: Boolean) {
    val context = place.documents
    val link = androidx.compose.runtime.remember(workspace, context, sharedGeneral) { HostLink(workspace, files, context, sharedGeneral) }
    androidx.compose.runtime.DisposableEffect(link) {
        onDispose { if (workspace.host === link) workspace.host = null }
    }
    val front = place.front
    androidx.compose.runtime.SideEffect {
        if (workspace.host !== link) {
            workspace.host = link
            // What was open before the host's window showed it, as files opened as the app starts: the host's documents too,
            // the one in front last.
            link.attach(front)
            workspace.settingsWaiting?.let { asked ->
                workspace.settingsWaiting = null
                link.openPreferences(asked.page)
            }
        } else {
            link.follow(front)
        }
    }
    DittoServices(workspace)
    if (!front.isCad) {
        if (workspace.picking || workspace.stepOpenings.asking != null) DittoLocals(workspace) { FileRequests(workspace) }
        return
    }
    DittoLocals(workspace) {
        // Whether its palette or a dialog has the keyboard, which a document's keyboard home then leaves there.
        val keys = Modifier.fillMaxSize().onFocusChanged { workspace.keysInLayer = it.hasFocus }
        androidx.compose.foundation.layout.Box(keys) { DittoLayers(workspace) }
    }
}

/** The host's documents as dittoCAD's tabs: each part's and drawing's tab a document of the host's. */
internal class HostLink(
    private val workspace: Workspace,
    private val files: PartFiles?,
    private val context: DocumentContext,
    private val sharedGeneral: Boolean = false,
) : HostTabs {
    private val documents = HashMap<Tab, EditorDocument>()
    private var other: EditorDocument? = null

    fun attach(front: EditorDocument?) {
        workspace.sharedDocuments()?.documents?.forEach { tabOf(it) }
        if (front != null) follow(front)
        val waiting = workspace.tabs.filter { it != Tab.Start && it !in documents }
        waiting.forEach(::show)
        if (front == null) {
            show(workspace.shown)
        } else if (waiting.isNotEmpty()) {
            context.show(front)
        }
    }

    fun follow(front: EditorDocument?) {
        val tab = tabOf(front)
        other = front.takeIf { tab == null }
        workspace.showingCad(tab != null)
        if (tab != null && tab != workspace.shown) workspace.open(tab, told = false)
    }

    /** Only an empty host shows Start. Another editor keeps its own tab. */
    fun tabOf(document: EditorDocument?): Tab? = when (document) {
        is HostedDocument -> Tab.Part(document.session).also { documents[it] = document }
        is HostedDrawing -> document.tab.also { documents[it] = document }
        is HostedReading -> document.tab.also { documents[it] = document }
        null -> Tab.Start
        else -> null
    }

    override suspend fun read(file: FilePath): ByteArray = context.files.read(file)

    override fun open(file: FilePath) {
        context.open(file)
    }

    override fun quickSearch() = context.quickSearch()

    override fun openPreferences(page: String?) =
        context.openPreferences(if (sharedGeneral && page == SettingsPages.GENERAL.id) CAD_SETTINGS else page)

    override fun closePreferences() = context.closePreferences()

    override fun show(tab: Tab) {
        if (tab == Tab.Start) return context.showStart()
        val document = documents[tab] ?: made(tab) ?: return
        context.show(document)
    }

    override fun replace(tab: Tab, with: Tab) {
        val replaced = documents.remove(tab)
        val document = documents[with] ?: made(with) ?: return
        if (replaced != null) context.replace(replaced, document) else context.show(document)
        // The host shows what takes a tab's place; the tab in front stays so where that was another.
        val front = other
        if (front != null) {
            context.show(front)
        } else if (workspace.shown != with) {
            show(workspace.shown)
        }
    }

    override fun close(tab: Tab) {
        documents.remove(tab)?.let(context::close)
        closeDrawingsOf(tab)
    }

    override fun closed(tab: Tab) {
        documents.remove(tab)
        closeDrawingsOf(tab)
    }

    override fun saved(session: Session) {
        documents[Tab.Part(session)]?.let(context::saved)
    }

    /** A part's drawings close with it. */
    private fun closeDrawingsOf(tab: Tab) {
        if (tab !is Tab.Part) return
        documents.keys.filter { it is Tab.Drawing && it.session == tab.session }.forEach { drawing ->
            documents.remove(drawing)?.let(context::close)
        }
    }

    private fun made(tab: Tab): EditorDocument? = when (tab) {
        is Tab.Part -> HostedDocument(
            context,
            workspace,
            files,
            tab.session,
            tab.session.place?.let(FilePath::of) ?: untitledFile(context, tab.session),
        )
        is Tab.Drawing -> (documents[Tab.Part(tab.session)] as? HostedDocument ?: made(Tab.Part(tab.session)) as HostedDocument?)
            ?.let { HostedDrawing(workspace, it, tab) }
        is Tab.Reading -> HostedReading(workspace, tab, untitledFile(context, tab.name))
        else -> null
    }?.also { documents[tab] = it }
}

/**
 * A document's file as it stood, [taken], [saving] written whole in the form the file it is written to names, as STEP
 * carrying the document where that is STEP ([documentBytes]); [saved] told once Save or Save as wrote it. What
 * STEP leaves out of the geometry is [said].
 */
private class DocumentWritten(
    private val taken: Document,
    private val saving: Document,
    private val title: String,
    private val saved: (Document, FilePath) -> Unit,
) : DocumentSnapshot {
    override var said: String? = null
        private set

    override suspend fun write(files: FileStore, file: FilePath) {
        val (bytes, losses) = try {
            documentBytes(saving.savingBoardPaths(file.shown), title, FileForm.of(file.name))
        } catch (failed: FileFailure) {
            throw IllegalStateException(failed.message, failed)
        }
        files.write(file, bytes)
        said = losses.takeIf { it.isNotEmpty() }?.joinToString("; ", prefix = "$title: ")
    }

    override fun savedAs(file: FilePath) = saved(taken, file)
}

/** Where a document not yet saved is suggested to be saved: in the workspace's folder, as a `.dittocad` named as it is. */
private fun untitledFile(context: DocumentContext, session: Session): FilePath = untitledFile(context, session.title)

private fun untitledFile(context: DocumentContext, title: String): FilePath =
    (context.workspace ?: FilePath.of("/")).resolve("$title.$EXTENSION")

private const val MODULE_ID = "dittocad"
private const val APP_NAME_PREFIX = "ditto"
private const val APP_NAME_SUFFIX = "CAD"
private val EXTENSION: String get() = FileForm.PART.extension

/**
 * dittoCAD's title bar wordmark: "ditto" in the text colour and "CAD" bold in the
 * lavender accent.
 */
val DittoTitleBarText: AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(color = DarkColors.onSurface, fontWeight = FontWeight.Normal)) { append(APP_NAME_PREFIX) }
    withStyle(SpanStyle(color = DarkColors.primary, fontWeight = FontWeight.Bold)) { append(APP_NAME_SUFFIX) }
}

/**
 * dittoCAD as a program of the editor module host, kept as [id], showing [workspace] once it is made: its menu's rows take
 * letters (docs/ux-standards.md §4), undo and redo list their steps, quick search is dittoCAD's palette, finding what the
 * host's would besides, and the mouse's side buttons step back and forward over the host's bar as over the model. Its
 * start page and its About show the app's [icon], and About leads to [licences], what the app
 * is packed with that others made, as the build lists it ([licencesIn]).
 */
fun dittoProgram(
    id: String,
    icon: @Composable () -> Painter,
    licences: (suspend () -> String)? = null,
    editor: HostedEditor? = null,
    workspace: () -> Workspace,
): EditorProgram = EditorProgram(
    id = id,
    name = APP_NAME,
    about = ProgramAbout(
        // Its name says what it is; the start page says it in the language chosen.
        line = "",
        // A release's number, or the next one's as a development build with the commit.
        version = BUILD_LABEL,
        mark = { icon() },
        licences = licences?.let { read -> { licencesIn(read()) } },
    ),
    menuLetters = true,
    menu = { state -> listOfNotNull(editor?.newItem(state)) },
    menuOrder = { state, rows ->
        if (editor != null && !state.worksOn.isCad) {
            rows.program + editor.menu(state, rows)
        } else {
            val now = workspace()
            dittoMenu(rows, menuItem(now, GitHubCommands.OPEN), keysReaching(now, ReportCommands.REPORT_BUG))
        }
    },
    // New, Ctrl+N and the tab bar's + make a new part at once.
    newMakesDocument = true,
    // Its documents share the one model surface its window draws: a tab pulled off the bar stays in the window.
    tearsOff = false,
    standardKeys = CadKeys.HOST_STANDARD,
    search = if (editor == null) {
        { found -> workspace().openPalette(found) }
    } else {
        null
    },
    searchables = { state -> if (editor == null || state.front.isCad) emptyList() else editor.searchables(state) },
    sideButton = { state, back -> state.front.isCad.also { active -> if (active) workspace().stepBy(back) } },
    pages = { state -> dittoPreferencesPages(workspace(), editor?.pages?.invoke(state).orEmpty()) },
    titleBar = { DittoTitleBarText },
    barStart = { state -> editor?.keepBars?.invoke(state) },
    actionBar = actionBarPiece().withEditor(editor),
    noticeTop = { state -> if (editor == null || state.front.isCad) toolkit.ui.NOTICE_TOP else editor.noticeTop(state) },
    updates = DITTOCAD_UPDATES,
    startCarryTarget = { startCarry(workspace()) },
) { state -> DittoStart(workspace(), icon(), editor?.newAction(state)) }

/** What takes files carried over the start page, read by the host's files. */
private fun startCarry(workspace: Workspace): CarryTarget =
    FileCarry(workspace, null, { checkNotNull(workspace.host).read(it) }, scope = null) { workspace.carried = it }

/**
 * The host's settings for [program], kept in [store] (none where nothing is kept): its keymap, bound as [program]'s
 * standard scheme says. The desktop and the browser each run with these; dittoCAD keeps its panels over its documents
 * itself ([dittoPanels]) rather than listing fold toggles in the host's menu.
 */
fun dittoHostSettings(
    store: toolkit.files.Preferences?,
    program: EditorProgram,
): com.isycat.editormodule.host.HostSettings<com.isycat.editormodule.Command> {
    // The settings start in the language kept, so it is among those there are by then.
    offerLanguages()
    return com.isycat.editormodule.host.HostSettings(
        store,
        com.isycat.editormodule.Command.STANDARD,
        program.keyScopes,
        program.mainView,
        standard = program.standardKeys,
    )
}

/**
 * dittoCAD's start page as the host's start, shown where no document is in front: keys reach dittoCAD's keymap from it
 * as from a document ([DittoKeyed]), and the offer to open its files stands across its top.
 */
@Composable
fun DittoStart(workspace: Workspace, icon: Painter, newAction: StartAction? = null) =
    DittoKeyed(workspace, Modifier.fillMaxSize(), hosted = true) {
        Column(Modifier.fillMaxSize()) {
            StartPage(workspace, icon, Modifier.weight(1f), newAction)
        }
        CarriedOverStart(workspace)
    }
