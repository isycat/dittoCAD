package dittocad.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.ImageBitmap
import dittocad.ui.HostedEditor
import dittocad.ui.LICENCE_LIST
import dittocad.ui.Workspace
import dittocad.ui.caught
import dittocad.ui.dittoHostSettings
import dittocad.ui.dittoProgram
import dittocad.ui.overPanelsPlaces
import dittotrace.app.DesignType
import dittotrace.app.TraceProgram
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import toolkit.files.Preferences
import toolkit.files.Product
import toolkit.ui.host.AppWindowScope
import toolkit.ui.host.SceneWindow

/**
 * dittoCAD as a program of the editor module host: its start page the workspace's, once it is made ([runs]), and the
 * person's keys the host's settings, kept in what the host keeps for dittoCAD ([HOST_HOME]) and read by dittoCAD's own
 * keymap: one keymap. A check's ([offScreen]) keeps nothing. [restored] is the run, by its process, whose documents the
 * workspace starts with ([Recovery]), its copies of them then not offered back as well.
 */
internal class DittoProgram(offScreen: Boolean, val restored: String? = null) {
    private lateinit var workspace: Workspace

    /** The host's documents of the window it runs in, once it stands: what the window check opens About in. */
    @Volatile var documents: com.isycat.editormodule.host.HostDocuments? = null

    val program = dittoProgram(
        PROGRAM_ID,
        { rememberAppIcon() },
        { withContext(Dispatchers.IO) { packedLicences() } },
        editor = HostedEditor(
            fileType = DesignType,
            newTitle = "New design",
            menu = TraceProgram::menu,
            searchables = TraceProgram::searchables,
            noticeTop = TraceProgram::noticeTop,
            actionBar = TraceProgram.actionBar,
            pages = TraceProgram::pages,
            keepBars = { TraceProgram.KeepBars(it) },
        ),
    ) { workspace }

    /** Where the host keeps dittoCAD's window, keys and logs: beside dittoCAD's own choices, in a folder of its own. */
    val home: java.nio.file.Path = Product.home().resolve(HOST_HOME)

    private val store = Preferences(home.resolve("preferences")).takeUnless { offScreen }

    val settings = dittoHostSettings(store, program)

    /** How the panels stood when the host kept them. */
    val panelsBefore = overPanelsPlaces(store)

    /** The workspace the program shows, made with [settings]' keymap. */
    fun runs(made: Workspace) {
        workspace = made
    }
}

/**
 * The host's main window dittoCAD runs in, once it composes: its frame, and the scene its interface is drawn on, whose
 * picture a bug report takes ([picture]).
 */
internal class HostedWindow {
    @Volatile var frame: javax.swing.JFrame? = null
        private set

    /** The scene drawing [frame]'s interface; on AWT's event thread. */
    val scene: SceneWindow? get() = frame?.let(SceneWindow::of)

    /** The window as it next presents, the model as the interface shows it; off AWT's event thread. */
    fun picture(): Result<ImageBitmap> = windowPicture(frame)

    @Composable
    fun AppWindowScope.Shown() = SideEffect { frame = window }
}

/**
 * Runs [workspace] in [program] on the editor module host, in dittoCAD's own look on top of the host's base
 * ([runDittoWindow]): each part and drawing a document of the host's (dittocad.ui.DittoCadModule). [args] are the host's own
 * (`--off-screen`). What runs in the main window's composition is [main]; [failure] is told what
 * failed, before the process ends with 1 where that ended the window.
 */
internal fun runOnHost(
    program: DittoProgram,
    workspace: Workspace,
    window: HostedWindow,
    args: List<String> = emptyList(),
    failure: WindowFailure,
    main: @Composable AppWindowScope.() -> Unit,
): Nothing {
    program.runs(workspace)
    Thread.setDefaultUncaughtExceptionHandler { _, fault -> failure.uncaught(fault) }
    runDittoWindow(program, args.toTypedArray(), workspace, failure) {
        with(window) { Shown() }
        // The pointer's moves are handed on as each frame is drawn: once, here, for every window the host opens, as
        // all its windows share one frame clock; a second would hand on twice a frame.
        LaunchedEffect(Unit) { PointerPace.installed?.handOnFrames() }
        main()
    }
}

/** dittoCAD's id: the folder it keeps the person's choices in (~/.dittocad) and its program on the host. */
internal const val PROGRAM_ID = "dittocad"

/** The folder, in dittoCAD's own, the editor module host keeps dittoCAD's window, keys and logs in. */
private const val HOST_HOME = "host"

/** Who makes dittoCAD, as the toolkit names the app on the taskbar: isycat.dittocad. */
internal const val COMPANY = "isycat"

/** The licences of what the app is packed with, as the build wrote them into its resources. */
internal fun packedLicences(): String =
    checkNotNull(DittoProgram::class.java.getResourceAsStream("/dittocad/$LICENCE_LIST")) { "dittocad/$LICENCE_LIST is not in the app" }
        .use { it.readBytes().decodeToString() }
