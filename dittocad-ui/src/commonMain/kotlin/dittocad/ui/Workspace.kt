package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.type
import com.isycat.compose.ditto.PanelPlaces
import com.isycat.editormodule.host.HostDialogs
import com.isycat.editormodule.host.HostDocuments
import dittocad.model.document.DrawingId
import dittocad.model.document.Part
import kotlinx.coroutines.CompletableDeferred
import toolkit.appshell.InterfaceSettings
import toolkit.files.FilePath

/** What a title-bar tab shows: a part, a drawing of one, the start page, or the settings. */
sealed interface Tab {
    data class Part(val session: Session) : Tab

    /** Drawing [drawing] of [session]'s document: the same document as its part's tab, edited and undone with it. */
    data class Drawing(val session: Session, val drawing: DrawingId) : Tab

    /**
     * File [name] being read, in its own tab from the moment it is asked for, which its document's tab takes the place
     * of once read: an opening shows where it will be, never on the start page. Each reading its own.
     */
    class Reading(val name: String) : Tab

    /** The start page: always open, pinned first, and never closed. */
    data object Start : Tab
}

/** The question whether the .step [name] opens as the document it carries or as STEP, answered through [answer]. */
class StepOpening(val name: String) {
    val answer = CompletableDeferred<Boolean?>()
}

/** The question asked as a .step that carries a dittoCAD document opens, one at a time (regression case 299). */
class StepOpenings {
    /** The question being asked, until the user answers it. */
    var asking: StepOpening? by mutableStateOf(null)
        private set

    /**
     * Asks whether the .step [name], which carries a dittoCAD document, opens as that document (true) or as its solids
     * (false); null where the user cancels.
     */
    suspend fun ask(name: String): Boolean? {
        val question = StepOpening(name)
        asking = question
        return try {
            question.answer.await()
        } finally {
            asking = null
        }
    }
}

/**
 * The tabs open in the window and the one in front: the start page alone, or [first] in front of it. Commands for a
 * part act on the part in front ([front]); the start page's tab is always first and cannot be closed, so the window
 * always shows something. The user's keys, panel places, recent files
 * and how views project are kept in [preferences]; parts are opened and saved through the platform's [documentFiles],
 * where it has them. Parts it opens are evaluated by [evaluations].
 * Where the platform can make the running dittoCAD open its files on a double click ([fileOpeners]), it offers to.
 * Where it has a GPU ([modelDrawing]), the GPU draws the model and nothing is ordered for painting.
 */
class Workspace(
    first: Session? = null,
    preferences: Preferences = RunPreferences(),
    documentFiles: DocumentFiles? = null,
    evaluations: Evaluations = EvaluateNow,
    fileOpeners: FileOpeners? = null,
    val modelDrawing: ModelDrawing? = null,
    /** The platform's six-axis controllers, where it reads them. */
    val motion: MotionInput? = null,
    /** Where the platform serves dittoCAD to MCP clients, where it can. */
    mcpHost: McpHost? = null,
    /** Where the platform takes the window's pixels and keeps bug reports, where it can. */
    bugReports: BugReportPlace? = null,
    /** How the platform starts slicers with a mesh, where it can. */
    slicerLauncher: SlicerLauncher? = null,
    /** The host's keymap, where dittoCAD runs on the editor module host: its keys bound there ([CadKeys]). */
    hostKeymap: toolkit.appshell.keys.Keymap<com.isycat.editormodule.Command>? = null,
    /** How the panels stood when the host kept them, for a person who has not moved them since ([overPanelsPlaces]). */
    panelsBefore: String? = null,
    /** What the person chose for the interface of every program on the host: its language, its search bar and how full its action bars are. */
    val interfaceSettings: InterfaceSettings = InterfaceSettings(null),
    /** How the platform talks to Git for open projects (desktop alone; the browser has [gitHub]). */
    gitBackend: GitBackend? = null,
    /** The repositories on GitHub worked in, where the platform can sign in to it. */
    val gitHub: GitHub? = null,
    /** A window shared with another editor offers all its files in Open. */
    internal val sharedDocuments: () -> HostDocuments? = { null },
) {
    internal val behindPicture = BehindPicture(evaluations) { awaitsPicture }

    /** Where the parts opened are evaluated, what nobody waits for only once the window shows what is in front. */
    val evaluations: Evaluations get() = behindPicture

    init {
        // Before anything reads a word. What was chosen while dittoCAD kept these itself is the host's from now on.
        preferences[OWN_LANGUAGE]?.let(interfaceSettings::chooseLanguage)
        if (preferences[OWN_SEARCH_BAR] == "off") interfaceSettings.chooseSearchBar(false)
        preferences[OWN_LANGUAGE] = null
        preferences[OWN_SEARCH_BAR] = null
        Language.speak(Language.of(interfaceSettings))
    }

    var tabs: List<Tab> by mutableStateOf(listOfNotNull(Tab.Start, first?.let(Tab::Part)))
        private set
    private var inFront: Tab by mutableStateOf(tabs.last())

    /** The tab in front. Another brought to front ends the tool open in the one that was, first (report 590). */
    var shown: Tab
        get() = inFront
        private set(next) {
            if (next != inFront) {
                val leaving = (inFront as? Tab.Part)?.session ?: (inFront as? Tab.Drawing)?.session
                leaving?.leaveTool()
                if (leaving != null && (next as? Tab.Part)?.session !== leaving) leaving.view.picks.unloadIdle(keepOpen = false)
            }
            inFront = next
            layouts.inFront = panelsOf(next)
            usedTabs.remove(next)
            usedTabs.add(0, next)
        }

    /** The tabs in the order they were last in front, the one in front first: what Ctrl+Tab steps through. */
    internal val usedTabs = mutableListOf<Tab>()
    var paletteOpen: Boolean by mutableStateOf(false)

    /** The quick list the palette is open on, by its number, its commands alone listed; null for every command. */
    var paletteList: Int? by mutableStateOf(null)

    /** What the host's quick search would find, which the palette finds too while it is open on every command; none where null. */
    var hostFound: (() -> List<toolkit.ui.SearchResult>)? = null

    /** The menus, palettes and questions open over the window. */
    val popups = OpenPopups()

    /** The tool hold menu open, if one is (docs/ux-standards.md §3). */
    val holdMenus = HoldMenus()

    /** The tool key held down, if one is (docs/ux-standards.md §2). */
    val heldKeys = HeldKeys()

    /** What was copied last, of whatever kind, to paste where it can go. */
    var copied: Copied? by mutableStateOf(null)

    /** Whether a text field has the keyboard, so keys bound without Ctrl or Alt are left to it. */
    var typing: Boolean by mutableStateOf(false)

    /**
     * Whether something in the window other than the window itself has the keyboard: a text field that marks itself or
     * not (the palette's search, a dialog's), a menu. Its keys are its own first (regression case 640).
     */
    var keysAway: Boolean by mutableStateOf(false)

    /**
     * Whether what dittoCAD draws over the editor module host's window, its palette or a dialog, has the keyboard: a
     * document's own keyboard home then leaves it there ([DittoKeyed]).
     */
    var keysInLayer: Boolean by mutableStateOf(false)

    /** The commands run, by any key, button or menu, the last [RUN_KEPT]: what a test of the keys reads. */
    val commandsRun: MutableList<String> = ArrayDeque()

    /** The keys a document's content heard and gave the keymap: one the host hands on as left over is not run again. */
    val heardKeys = HeardKeys()

    /** Whether keys go to what has the keyboard before the keymap: a text field, or anything else away from the window. */
    val keysOwned: Boolean get() = typing || keysAway || keysInLayer || popups.keysInDialog

    /**
     * Whether a key pressed is another's before the keymap's: [keysOwned], or the palette is open, whose search stands in a
     * popup of its own, which hands the window the keys it types as left over. Its commands stay as available as before.
     */
    internal val keysElsewhere: Boolean get() = keysOwned || paletteOpen || toolkit.ui.TextFocus.typing

    /** A part with changes not saved whose tab is asked to close, until the user says what becomes of them. */
    var closing: Tab.Part? by mutableStateOf(null)

    /** Whether a .step carrying a document opens as the document or as STEP, as the user is asked. */
    val stepOpenings = StepOpenings()

    /** Each drawing tab's view picked, picking mode and framing, kept while it is behind another tab. */
    val drawingEditors = DrawingEditors()

    /** What the export dialog is open for, until it exports or closes. */
    var exporting: Exporting? by mutableStateOf(null)

    /** What was exported last, chosen first when the export dialog opens again. */
    var lastExport: ExportKind by mutableStateOf(ExportForm.STEP)

    /** Whether a STEP export carries the dittoCAD document, as last chosen; off at first, as it shares the whole document. */
    var exportsDocument: Boolean by mutableStateOf(false)

    /** What each tab has to tell the user, until it is dismissed or the tab closes. */
    val notices = Notices()

    /** Told how long each file took to open, once its model is handed to the window: the platform keeps the record. */
    var opened: (OpenTime) -> Unit = {}

    val keymap = hostKeymap?.let(::CadKeys) ?: CadKeys(preferences)

    /** The commands last run from the palette, listed first there. */
    val recentCommands = RecentCommands(preferences)

    /** The user's quick lists, each opening the palette on its commands alone. */
    val quickLists = QuickLists(preferences)

    /** The commands at the top of the palette while nothing is typed in it, numbered. */
    val quickActions = QuickActions(preferences)

    /** The materials the user saved, shared by every document. */
    val materials = MaterialLibrary(preferences)

    /** Where the panels stand, in each tab. */
    internal val layouts = PanelLayouts(preferences, panelsBefore).also { it.inFront = panelsOf(inFront) }

    /** The panels over what the tab in front shows. */
    val panels: PanelPlaces get() = layouts.front

    /** Where the view cube and the action bar stand, and the settings of what stands over the viewport. */
    val places = ViewPlaces(preferences)
    val viewing = Viewing(preferences)
    val motionSettings = MotionSettings(preferences)
    val modelling = Modelling(preferences)

    /** How long a key or a press is held to be a hold, as chosen in the settings. */
    val holdTime = HoldTime(preferences)
    val codeThemes = CodeThemeChoice(preferences)

    /** The offer to open dittoCAD's files on a double click, made as the window opens. */
    val fileTypes = FileTypesOffer(preferences, fileOpeners)

    /** How volumes are meshed for export and for slicers, as set in the export dialog and in Settings. */
    val meshExporting = MeshExporting(preferences)

    /** The slicers meshes are sent to, as listed in Settings. */
    val slicers = Slicers(preferences, slicerLauncher)

    /** dittoCAD served to MCP clients, off unless turned on in Settings. */
    val mcp = Mcp(preferences, mcpHost) { this }

    /** Bug reports filed from inside the app, where the platform keeps them. */
    val reporting: BugReporting? = bugReports?.let { BugReporting(it, preferences) }
    internal val documentFiles = documentFiles

    /** What the host asks which file to open and where to save with; null where the platform has its own. */
    val fileDialogs: HostDialogs? get() = documentFiles?.dialogs

    internal fun chooseFile() = sharedDocuments()?.chooseFile() ?: checkNotNull(files).request(FileRequest.Open)

    /** The files held over the start page, and what letting them go would do; null while none are. */
    internal var carried: CarriedFiles? by mutableStateOf(null)

    /** Whether the file picker is open, asking for a file or a folder: its keys act, and nothing else in the window does. */
    val picking: Boolean get() = documentFiles?.picking == true
    val commands: List<Command>
        get() {
            val own = materials.commands
            val standard = Commands.STANDARD
            return withMaterials?.takeIf { it.first === own && it.second === standard }?.third
                ?: (standard + own).also { withMaterials = Triple(own, standard, it) }
        }

    /** The commands by id, found again only when they change; the first of an id. */
    val commandsById: Map<String, Command>
        get() {
            val all = commands
            return byId?.takeIf { it.first === all }?.second ?: all.asReversed().associateBy { it.id }.also { byId = all to it }
        }

    private var byId: Pair<List<Command>, Map<String, Command>>? = null

    // The commands with the saved materials' own, made again only when the library changes.
    private var withMaterials: Triple<List<Command>, List<Command>, List<Command>>? = null

    /** What the selection in front offers in the action bar, as last asked ([Offers]). */
    internal val offers = Offers()

    /** Whether each way of the hold tools places a datum from what is picked, found once for it ([WaysPlaced]). */
    internal val waysPlaced = WaysPlaced()
    val files: PartFiles? = documentFiles?.let { PartFiles(this, it, preferences, gitHub?.let(::GitHubProjects)) }

    /** Internal CAD Git controller for open project directories inside a Git repository. */
    val git = GitController(this, gitHub?.let { GitWhereItIs(gitBackend, GitHubBackend(it)) } ?: gitBackend)

    /** Whether GitHub can be signed in to here, found out as the window opens. */
    internal var gitHubOffered: Boolean by mutableStateOf(false)

    /** The repository being connected, while its dialog asks for it. */
    internal var gitHubConnecting: GitHubConnecting? by mutableStateOf(null)

    /** The question where a document is saved, while it waits: as a file, or into a repository on GitHub. */
    internal var saveQuestion: CompletableDeferred<SaveAnswer?>? by mutableStateOf(null)

    /** The part in front, if a part's tab is in front. */
    val front: Session? get() = (shown as? Tab.Part)?.session

    /** The document in front, whether its part's tab or one of its drawings' is: what is undone, redone and saved. */
    val document: Session? get() = when (val tab = shown) {
        is Tab.Part -> tab.session
        is Tab.Drawing -> tab.session
        else -> null
    }

    /** The documents open, one per tab. */
    val documents: List<Session> get() = tabs.filterIsInstance<Tab.Part>().map { it.session }

    /** Runs command [id] if it is available; returns whether it ran. */
    fun runCommand(id: String): Boolean {
        val command = commandsById[id]?.takeIf { it.actsOnPicks(this) && it.available(this) }
            ?: return false.also { if (id == Commands.DELETE) notifyLastPartKept() }
        // The tool open, chosen again by its button or its key, closes, as leaving it does.
        if (front?.closesTool(id) == true) return true
        // Another tool started ends the one open first, as going anywhere else does (report 590), what is picked kept for
        // the new one.
        front?.takeIf { command.category == Commands.CREATE && it.openTool() != null }?.let { session ->
            val picked = session.view.selection
            session.leaveTool()
            session.view.select(picked)
            if (!command.available(this)) return false
        }
        commandsRun += id
        if (commandsRun.size > RUN_KEPT) commandsRun.removeAt(0)
        val session = front
        session?.view?.lastMade = null
        command.run(this)
        // What a command made opens as a tool, whichever way the command was started (regression case 658).
        session?.openMadeAsTool()
        if (id == SketchCommands.EXTRUDE) session?.holdFromStart()
        return true
    }

    private fun notifyLastPartKept() {
        front?.takeIf { it.view.sketch.feature == null && it.deletion().keptLastPart }?.let { session ->
            notices.notify(Tab.Part(session), Notice(Language.spoken.cannotDeleteLastPart(), failed = false))
        }
    }

    /**
     * Shows [tab], where it is open, or in a new tab beside the one in front; its document in the host's too, unless the
     * host showed it and told this ([told] false).
     */
    fun open(tab: Tab, told: Boolean = true) {
        if (tab in tabs) shown = tab else place(tab)
        if (told) host?.show(tab)
    }

    /**
     * The editor module host's documents, where dittoCAD runs on it: a part's or drawing's tab is a document of the
     * host's, shown and closed there ([HostTabs]), and the one in front there is the one in front here.
     */
    var host: HostTabs? = null

    internal var cadActive by mutableStateOf(true)
        private set

    internal fun showingCad(active: Boolean) {
        if (cadActive == active) return
        cadActive = active
        if (!active) {
            heldKeys.cancel()
            holdMenus.close()
            paletteOpen = false
            paletteList = null
            hostFound = null
            keysInLayer = false
            document?.let {
                it.view.peeking = false
                it.view.reaching?.planes = false
                it.leaveTool()
                it.view.picks.unloadIdle(keepOpen = false)
            }
        }
    }

    /** Shows the start page, whose tab is always open: the host's start, where dittoCAD runs on it. */
    fun openStart() {
        shown = Tab.Start
        host?.show(Tab.Start)
    }

    /** Shows the settings, in their tab if it is open, or a tab of their own, at the setting [showing] names where given. */
    fun openSettings(showing: String? = null, page: String? = null) {
        settingSought = showing
        val asked = page ?: SettingsPages.GENERAL.id.takeIf { showing != null }
        host?.openPreferences(asked) ?: run { settingsWaiting = SettingsAsked(asked) }
    }

    /** The settings asked for before the host's window showed, which open as it does. */
    internal var settingsWaiting: SettingsAsked? = null

    /** The general setting, by its title, the settings are asked to show, until it has been. */
    var settingSought: String? by mutableStateOf(null)

    /** Closes [tab], first asking what becomes of its changes when it is a part with changes not saved. */
    fun requestClose(tab: Tab) {
        if (tab is Tab.Part && tab.session.dirty) closing = tab else close(tab)
    }

    /**
     * Closes [tab]; the tab after it comes to front, or the one before when it was last. The start page never closes. Its
     * document closes in the host too, unless the host closed it and told this ([told] false).
     */
    fun close(tab: Tab, told: Boolean = true) {
        val index = tabs.indexOf(tab)
        if (index < 0 || tab == Tab.Start) return
        if (told) host?.close(tab) else host?.closed(tab)
        // A document's drawings close with it: they are its drawings, not files of their own.
        val going = setOf(tab) + if (tab is Tab.Part) tabs.filter { it is Tab.Drawing && it.session == tab.session } else emptyList()
        val rest = tabs - going
        if (closing == tab) closing = null
        going.forEach(notices::dismiss)
        going.filterIsInstance<Tab.Drawing>().forEach {
            it.session.showDrawing(it.drawing, false)
            drawingEditors.forget(it)
        }
        tabs = rest
        if (shown in going) shown = rest[index.coerceAtMost(rest.lastIndex)]
        going.forEach { layouts.forget(panelsOf(it)) }
    }

    /** Brings open [tab] forward, in the host's window too where dittoCAD runs on it. */
    fun show(tab: Tab) {
        if (tab !in tabs) return
        shown = tab
        host?.show(tab)
    }

    /** Opens a tab for file [name] while it is read, in front: the tab its document takes the place of ([replace]). */
    fun openReading(name: String): Tab.Reading = Tab.Reading(name).also { reading ->
        place(reading)
        host?.show(reading)
    }

    /**
     * Puts [tab] where [reading] stands, as the document read opens in the tab its reading had, in front where that was;
     * opened as [open] opens it where the reading's tab has gone, as closed. In the host's window too, in front there
     * where the reading was.
     */
    fun replace(reading: Tab.Reading, tab: Tab) {
        val at = tabs.indexOf(reading)
        val front = shown == reading
        if (at < 0) return open(tab)
        val before = shown
        place(tab)
        tabs = tabs.filter { it != tab }.toMutableList().apply { set(at, tab) }
        shown = if (front) tab else before
        host?.replace(reading, tab)
    }

    init {
        first?.let { adopt(it) }
    }

    /** What a tab's panels are told apart by: its part's session, or the tab itself. */
    private fun panelsOf(tab: Tab): Any = (tab as? Tab.Part)?.session ?: tab

    private fun place(tab: Tab) {
        (tab as? Tab.Part)?.session?.let { adopt(it) }
        if (shown == Tab.Start) notices.dismiss(Tab.Start)
        tabs = tabs + tab
        shown = tab
    }
}

/** Where a part's and a drawing's tabs are documents of the editor module host's ([Workspace.host]). */
interface HostTabs {
    /** Shows [tab]'s document in front, opening it in the host where it is not yet. */
    fun show(tab: Tab)

    /** Closes [tab]'s document in the host. */
    fun close(tab: Tab)

    /** [tab]'s document was closed in the host: it is let go of, and a part's drawings close with it there. */
    fun closed(tab: Tab)

    /** A project save has written [session] outside the host's file saver. */
    fun saved(session: Session)

    /** Puts [with]'s document where [tab]'s stands in the host, in front where that was, and closes [tab]'s. */
    fun replace(tab: Tab, with: Tab)

    /** Reads [file], which the host's files hold, one let go of over a browser's page too. */
    suspend fun read(file: FilePath): ByteArray

    /** Opens [file] in a tab of the host's. */
    fun open(file: FilePath)

    /** Opens the host's quick search, which is dittoCAD's palette ([dittoProgram]). */
    fun quickSearch()

    /** Opens the host's Preferences at the page [page] names, by its id; at the first where null. */
    fun openPreferences(page: String?)

    /** Puts the host's Preferences away. */
    fun closePreferences()
}

/**
 * Makes [session] one of the window's documents: meshed to print, viewed and modelled as the settings say, and each
 * edit that makes something newly fail reported without asking, where reports are kept.
 */
internal fun Workspace.adopt(session: Session) {
    reporting?.let { reporting ->
        session.newFailures.told = { before, after, problems -> reporting.fileFailure(session, before, after, problems) }
    }
    session.printSettings = { meshExporting.settings }
    viewing.applyTo(session)
    modelling.applyTo(session)
}

/** Shows drawing [id] of [session]'s document, in its tab if it is open, or a tab of its own. */
fun Workspace.openDrawing(session: Session, id: DrawingId) {
    session.showDrawing(id, true)
    open(Tab.Drawing(session, id))
}

/** Shows [session]'s document in its part's tab. */
fun Workspace.open(session: Session) = open(Tab.Part(session))

/** How many of the commands run [Workspace.commandsRun] keeps. */
private const val RUN_KEPT = 64

/** What the user is doing in each open drawing tab, kept from when it was last in front till it closes. */
class DrawingEditors {
    private val editors = mutableMapOf<Tab.Drawing, DrawingEditor>()

    fun of(tab: Tab.Drawing): DrawingEditor = editors.getOrPut(tab) { DrawingEditor(tab.session, tab.drawing) }

    internal fun forget(tab: Tab.Drawing) {
        editors.remove(tab)
    }
}

/** Opens a new document of one empty part, in a tab of its own, named apart from the documents open. */
fun Workspace.newDocument() = open(newSession())

/** A new document of one empty part, named apart from the documents open, not yet shown. */
internal fun Workspace.newSession(): Session {
    val taken = documents.map(Session::title).toSet()
    val title = generateSequence(1) { it + 1 }.map { if (it == 1) UNTITLED else "$UNTITLED $it" }.first { it !in taken }
    return Session(Part(), title, evaluations = evaluations)
}

private val UNTITLED: String get() = Language.spoken.untitled()

/** Opens the palette on every command, finding what the host's quick search would ([found]) besides. */
fun Workspace.openPalette(found: () -> List<toolkit.ui.SearchResult>) {
    hostFound = found
    paletteList = null
    paletteOpen = true
}

/** Opens quick search, which is the palette: through the host, so it finds what the host's would too. */
fun Workspace.searchEverything() {
    host?.quickSearch() ?: openPalette { emptyList() }
}

/** The settings asked for, at the page [page] names; the first where null. */
internal class SettingsAsked(val page: String?)

/** Puts the settings away, as their close button does. */
fun Workspace.closeSettings() {
    host?.closePreferences()
}

/** The key event a document's content heard last ([heard]): one the host hands on as left over is not run again. */
class HeardKeys {
    private var press: Any? = null
    private var release: Any? = null

    /** Notes that a document's content heard [event] and offered it to the keymap ([handleKey]). */
    fun heard(event: androidx.compose.ui.input.key.KeyEvent) {
        // A press and its release each: the release heard after it never makes the press look unheard.
        if (event.type ==
            androidx.compose.ui.input.key.KeyEventType.KeyDown
        ) {
            press = event.nativeKeyEvent
        } else {
            release = event.nativeKeyEvent
        }
    }

    /** Whether a document's content heard [event] already, so the keymap has had it. */
    fun had(event: androidx.compose.ui.input.key.KeyEvent): Boolean = event.nativeKeyEvent.let { it === press || it === release }
}

private const val OWN_LANGUAGE = "language"
private const val OWN_SEARCH_BAR = "title-bar.command-box"
