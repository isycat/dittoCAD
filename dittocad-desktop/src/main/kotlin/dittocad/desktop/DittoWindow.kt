package dittocad.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import com.isycat.editormodule.Log
import com.isycat.editormodule.frame.EditorRun
import com.isycat.editormodule.frame.EditorWindow
import com.isycat.editormodule.frame.FinderFiles
import com.isycat.editormodule.frame.LocalWindowLaidOut
import com.isycat.editormodule.frame.rememberHostWindowState
import com.isycat.editormodule.host.DocumentRecovery
import com.isycat.editormodule.host.EditorProgram
import com.isycat.editormodule.host.EditorSession
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.HostRecovery
import com.isycat.editormodule.host.InputRouter
import com.isycat.editormodule.host.SessionHome
import com.isycat.editormodule.host.hostKey
import com.isycat.editormodule.host.hostKeys
import com.isycat.editormodule.host.hostTitle
import com.isycat.editormodule.host.sessionHome
import com.isycat.editormodule.host.swallowsChordSpace
import dittocad.ui.DittoOnHost
import dittocad.ui.HostedDocument
import dittocad.ui.ProjectRecovery
import dittocad.ui.rememberDittoSearch
import dittocad.ui.reportKey
import dittotrace.app.TraceModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import toolkit.files.filePath
import toolkit.ui.AwtWindowControls
import toolkit.ui.CustomTitleBar
import toolkit.ui.EditorTheme
import toolkit.ui.LocalInterfaceSize
import toolkit.ui.OffScreen
import toolkit.ui.SwingPainting
import toolkit.ui.Theme
import toolkit.ui.TitleBar
import toolkit.ui.host.AppWindow
import toolkit.ui.host.AppWindowScope
import java.awt.EventQueue
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.nio.file.Path
import kotlin.system.exitProcess

/**
 * Runs [ditto]'s program in dittoCAD's own window: the editor module host keeps its documents, files, keys
 * and settings and gives the base its widgets are drawn from, and dittoCAD's look goes on top of it ([DittoOnHost]):
 * its colours, its icon, and Preferences drawn in its window rather than in a window of the host's. The host's own
 * runner (editor-module-frame's runEditor) draws its window in the host's look alone, which no program can put its own
 * on top of, so dittoCAD runs its window itself (docs/ux-standards.md, "The app's look is its own").
 *
 * [args] are the host runner's own (`--off-screen`, `--timed`, `--quit-after`, files); [ditto]'s home is where the
 * person's choices, unsaved work and logs are kept, and [workspace]'s parts and drawings are the documents. [main] is
 * composed in the window before what it holds. A failure that ends the window is told to [failure], and the host's copies of the
 * unsaved work are written before the window goes; the process then ends with 1.
 */
internal fun runDittoWindow(
    ditto: DittoProgram,
    args: Array<String>,
    workspace: dittocad.ui.Workspace,
    failure: WindowFailure,
    main: @Composable AppWindowScope.() -> Unit,
): Nothing {
    val program = ditto.program
    if ("--off-screen" in args) toolkit.ui.host.PrivateDesktop.startThere(args)?.let { exitProcess(it) }
    val run = EditorRun.of(args) ?: exitProcess(2)
    // First, before any window: the program's taskbar id, so its windows share its pinned icon's button (Windows alone).
    toolkit.shell.AppUserModel.claim()
    toolkit.shell.Outside.forPerson = !run.offScreen
    if (run.offScreen) toolkit.ui.OffScreen.start()
    FinderFiles.install()
    toolkit.ui.InterfaceSetup.prepare()
    val kept = keptFor(ditto, run)
    val log = Log(file = kept.log)
    // A check's run asks nothing.
    val updates = if (run.offScreen || run.quitAfter != null) null else NewVersions.OWN.asked(kept, log::info)
    javax.swing.SwingUtilities.invokeAndWait(toolkit.ui.SwingPainting::dark)
    if (!run.offScreen) javax.swing.SwingUtilities.invokeAndWait(toolkit.ui.SwingPainting::tiled)
    var editor: RunningEditor? = null
    val ran = runCatching {
        toolkit.ui.host.runApplication(
            onFailure = { fault ->
                log.error("${program.name} failed", fault)
                // The host's copies are written whatever becomes of dittoCAD's own.
                try {
                    failure.ending(fault)
                } finally {
                    editor?.keepAfterFailure()
                }
            },
        ) {
            val scope = rememberCoroutineScope()
            val running = remember {
                RunningEditor(ditto, workspace, scope, kept, log, onQuit = ::exitApplication).also {
                    editor = it
                    ditto.documents = it.session.documents
                    it.session.documents.updates = updates
                    it.open(run)
                }
            }
            val session = running.session
            LaunchedEffect(Unit) { running.projects?.run() }
            LaunchedEffect(Unit) { running.keepRestored(workspace) }
            run.quitAfter?.let { seconds ->
                LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay((seconds * MILLIS).toLong())
                    exitApplication()
                }
            }
            val painted = rememberAppIcon()
            val windowIcon = rememberWindowIcon()
            CompositionLocalProvider(toolkit.ui.LocalAppIcon provides painted) {
                DittoWindow(workspace, session.documents, program, rememberHostWindowState(kept.preferences), windowIcon, main)
            }
        }
    }
    if (ran.isSuccess) NewVersions.OWN.ended(updates, editor?.session?.documents?.startsAnewWith)
    ran.exceptionOrNull()?.let { fault ->
        System.err.println("${program.name}: it failed: $fault")
        failure.failed(fault)
    }
    exitProcess(if (ran.isSuccess) 0 else 1)
}

/** Where [ditto]'s run keeps what lasts: its home; nothing is kept off the screen. */
private fun keptFor(ditto: DittoProgram, run: EditorRun): SessionHome = if (run.offScreen) {
    SessionHome.NOTHING
} else {
    sessionHome(ditto.home.filePath, ditto.program.id, CoroutineScope(kotlinx.coroutines.Dispatchers.IO))
}

/**
 * The host's session of [ditto]'s program and, beside it, what keeps the unsaved work in projects against a crash: the
 * host keeps a file's, not a project's, which is many files. Quitting takes this run's copies before the program ends.
 */
private class RunningEditor(
    ditto: DittoProgram,
    workspace: dittocad.ui.Workspace,
    private val scope: CoroutineScope,
    kept: SessionHome,
    private val log: Log,
    onQuit: () -> Unit,
) {
    private val projectCopies = kept.recovery?.let { HostRecovery(ditto.home.resolve(PROJECT_RECOVERY).filePath) }

    /**
     * The copies the run restored from left ([DittoProgram.restored]), taken before anything offers them: its documents are open again with more
     * than a copy holds. They go once this run keeps those documents itself ([keepRestored]).
     */
    private val taken: List<Pair<DocumentRecovery, List<DocumentRecovery.Kept>>> = ditto.restored?.let { restored ->
        listOfNotNull(kept.recovery, projectCopies).map { copies ->
            // Not taken, they are only offered back too: no reason not to start.
            copies to runCatching { runBlocking { copies.claimRestored(restored) } }
                .onFailure { log.warning("Could not take the copies of what was restored: ${it.message}") }.getOrDefault(emptyList())
        }
    }.orEmpty()

    val session: EditorSession = EditorSession(
        ditto.program,
        listOf(dittocad.ui.DittoCadModule(workspace, sharedGeneral = true), dittocad.ui.CadGitModule(workspace), TraceModule()),
        scope,
        // Open and Save As ask in the file dialog drawn in the window.
        workspace.fileDialogs ?: com.isycat.editormodule.frame.WindowDialogs,
        kept.afterRestoring(ditto.restored),
        onQuit = {
            scope.launch {
                projects?.close()
                onQuit()
            }
        },
        log = log,
        shared = ditto.settings,
    )

    /** None where nothing is kept, as off the screen. */
    val projects: ProjectRecovery? =
        projectCopies?.let { ProjectRecovery(session.documents, it) }

    /** Keeps the documents restored in [workspace] as this run's, then lets go of the copies the run before it left of them. */
    suspend fun keepRestored(workspace: dittocad.ui.Workspace) {
        if (taken.all { (_, work) -> work.isEmpty() }) return
        // The host has them once its window has composed.
        snapshotFlow { session.documents.documents.count { it is HostedDocument } >= workspace.documents.size }.first { it }
        if (!session.documents.keepForSystemEnd()) return
        projects?.keep()
        withContext(kotlinx.coroutines.Dispatchers.IO) { taken.forEach { (copies, work) -> copies.release(work) } }
    }

    /** Keeps what is unsaved, files' work and projects', as a failure ends the program: on the window's thread, which waits. */
    fun keepAfterFailure() {
        val done = runBlocking {
            withTimeoutOrNull(KEPT_WITHIN_MILLIS) {
                session.documents.keepAfterFailure()
                projects?.keep()
                true
            }
        }
        if (done == null) log.warning("The unsaved work was not kept within $KEPT_WITHIN_MILLIS ms")
    }

    /** Opens the files [run] names, and those the system hands over from here on. */
    fun open(run: EditorRun) {
        val waiting = FinderFiles.openWith { session.documents.open(it.filePath) }
        scope.launch { session.documents.openAtLaunch(run.files + waiting) }
    }
}

// The host selects a tab when its reader finishes, so start the next file after that selection.
internal suspend fun HostDocuments.openAtLaunch(files: List<Path>) {
    for ((index, file) in files.withIndex()) {
        val path = file.filePath
        open(path)
        if (index != files.lastIndex) snapshotFlow { path !in opening }.first { it }
    }
}

/**
 * dittoCAD's window: placed as [windowState] says, wearing dittoCAD's [icon], its tab bar taking the caption's place
 * where the system lets it, and everything it holds in dittoCAD's look ([DittoOnHost]). Preferences, the shortcuts and
 * the save prompt open in the window ([dittocad.ui.DittoWindows]), never as windows of their own in another look. Every key pressed
 * in it reaches the program ([hostKey]).
 */
@Composable
private fun DittoWindow(
    workspace: dittocad.ui.Workspace,
    state: HostDocuments,
    program: EditorProgram,
    windowState: WindowState,
    icon: Painter?,
    main: @Composable AppWindowScope.() -> Unit,
) {
    var searching by remember { mutableStateOf(false) }
    val search = rememberDittoSearch(workspace, state, program) { searching = true }
    val keys = remember(state) { InputRouter(state, toolkit.ui.TextFocus(), search) }
    CompositionLocalProvider(LocalInterfaceSize provides state.settings.interfaceSize.toFloat()) {
        AppWindow(
            onCloseRequest = state::quit,
            ownTitleBar = true,
            state = windowState,
            title = hostTitle(program, state.workspace),
            icon = icon,
            // Off the screen, it never takes the keyboard from what the person is using.
            focusable = !OffScreen.running,
            // Seen before anything in the window, also where nothing in it has the keyboard, as in Preferences just opened.
            onPreviewKeyEvent = workspace::reportKey,
            // The keys that report a bug are the keymap's, F12 or others the user chose.
            ownsKey = { true },
            onKeyEvent = hostKeys(keys),
        ) {
            // Laid out once the window stands where it opens: never first at its size before it is maximised.
            val laidOut = rememberLaidOut(windowState)
            CompositionLocalProvider(LocalWindowLaidOut provides laidOut) { main() }
            DittoFrame(workspace, state, program, keys, windowState, search, searching, laidOut) { searching = false }
        }
    }
}

/** What dittoCAD's window holds: the host's tab bar and documents, in dittoCAD's look, once it is [laidOut]. */
@Composable
private fun AppWindowScope.DittoFrame(
    workspace: dittocad.ui.Workspace,
    state: HostDocuments,
    program: EditorProgram,
    keys: InputRouter,
    windowState: WindowState,
    search: () -> Unit,
    searching: Boolean,
    laidOut: Boolean,
    onSearched: () -> Unit,
) {
    // Dark behind all it holds from its first paint, whatever Compose made it with.
    remember(window) {
        for (behind in listOf(window, window.rootPane, window.layeredPane, window.contentPane)) behind.background = SwingPainting.BEHIND
    }
    dittocad.ui.FeedbackRowReports(workspace, state)
    // Every key pressed in the window reaches the program, whatever has the keyboard.
    DisposableEffect(window) {
        val window = window
        val dispatcher = java.awt.KeyEventDispatcher { key ->
            val elsewhere = javax.swing.SwingUtilities.getWindowAncestor(key.component) !== window && key.component !== window
            // Pressed while the feedback card shows, it is the card's; one let go may be one the program had held.
            val cards =
                key.id != java.awt.event.KeyEvent.KEY_RELEASED && toolkit.ui.host.SceneWindow.of(window)?.keysTaken?.invoke() == true
            if (elsewhere || cards) return@KeyEventDispatcher false
            hostKey(keys, key, interfaceHasKeys = toolkit.ui.host.SceneWindow.drawsInterface(key.component))
        }
        java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(dispatcher)
        onDispose { java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(dispatcher) }
    }
    // Turned to, it is the window in use.
    DisposableEffect(window) {
        val window = window
        val turned = object : WindowAdapter() {
            override fun windowActivated(event: WindowEvent) {
                state.active = null
            }
        }
        window.addWindowListener(turned)
        onDispose { window.removeWindowListener(turned) }
    }
    val raised = state.windows.mainRaised
    LaunchedEffect(raised) { if (raised > 0) window.toFront() }
    // Whether the window's caption came off, its tab bar then its title bar.
    var ownTitleBar by remember { mutableStateOf(false) }
    DisposableEffect(window) {
        val window = window
        val opened = object : WindowAdapter() {
            override fun windowOpened(event: WindowEvent) {
                ownTitleBar = CustomTitleBar.install(window)
            }
        }
        if (window.isDisplayable) ownTitleBar = CustomTitleBar.install(window) else window.addWindowListener(opened)
        onDispose {
            window.removeWindowListener(opened)
            CustomTitleBar.remove(window)
        }
    }
    if (!laidOut) return
    CompositionLocalProvider(toolkit.ui.LocalCommandFailures provides state.log.failures, toolkit.ui.LocalTextFocus provides keys.text) {
        // The host's theme gives the base; dittoCAD's look goes on top of it.
        EditorTheme {
            DittoOnHost(state) {
                TitleBar(Theme.colors.header)
                val controls = if (ownTitleBar) remember(window, windowState) { AwtWindowControls(window, windowState) } else null
                val keymap = state.settings.keymap
                val dialogsOver = remember(workspace) { dittocad.ui.DittoWindows(workspace) }
                EditorWindow(
                    state, program, dialogsOver, keys, composeKeys = false, search, searching, onSearched, null, controls,
                    // The space Alt+Space types after a chord the keymap runs is the chord's.
                    onPreviewKey = { swallowsChordSpace(keymap, it) },
                )
            }
        }
    }
}

/**
 * Whether the window's interface may be laid out: at once where [state] opens it restored; where it opens maximised,
 * once the window has opened and the events queued by then are handled, so the interface is never laid out first at
 * its size before it is maximised.
 */
@Composable
private fun AppWindowScope.rememberLaidOut(state: WindowState): Boolean {
    var placed by remember { mutableStateOf(state.placement != WindowPlacement.Maximized) }
    if (!placed) {
        DisposableEffect(Unit) {
            val settle = { EventQueue.invokeLater { placed = true } }
            val opening = object : WindowAdapter() {
                override fun windowOpened(event: WindowEvent) = settle()
            }
            if (window.isShowing) settle() else window.addWindowListener(opening)
            onDispose { window.removeWindowListener(opening) }
        }
    }
    return placed
}

private const val MILLIS = 1000

/** The directory, beside the host's own for files, the unsaved work in projects is kept in against a crash. */
private const val PROJECT_RECOVERY = "project-recovery"

/** How long the host's copies may take as a failure ends the program: the host waits ten seconds for all of it. */
private const val KEPT_WITHIN_MILLIS = 5_000L
