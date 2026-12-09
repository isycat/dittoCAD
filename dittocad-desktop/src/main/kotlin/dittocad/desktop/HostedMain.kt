package dittocad.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.isycat.editormodule.Command
import com.isycat.editormodule.frame.runEditor
import com.isycat.editormodule.host.HostSettings
import dittocad.ui.DittoCadModule
import dittocad.ui.ModelDrawing
import dittocad.ui.Workspace
import dittocad.ui.caught
import dittocad.ui.dittoPanels
import dittocad.ui.dittoProgram
import dittocad.ui.pickerDialogs
import toolkit.files.Preferences
import toolkit.files.Product
import toolkit.ui.host.AppWindowScope
import toolkit.ui.host.SceneWindow

/**
 * dittoCAD as a program of the editor module host: its start page the workspace's, once it is made ([runs]), and the
 * person's keys the host's settings, kept in what the host keeps for dittoCAD ([HOST_HOME]) and read by dittoCAD's own
 * keymap: one keymap. A check's ([offScreen]) keeps nothing.
 */
internal class DittoProgram(offScreen: Boolean) {
    private lateinit var workspace: Workspace

    val program = dittoProgram(PROGRAM_ID) { workspace }

    /** Where the host keeps dittoCAD's window, keys and logs: beside dittoCAD's own choices, in a folder of its own. */
    val home: java.nio.file.Path = Product.home().resolve(HOST_HOME)

    private val store = Preferences(home.resolve("preferences")).takeUnless { offScreen }

    val settings = HostSettings(store, Command.STANDARD, program.keyScopes, program.mainView, overPanels = dittoPanels(store))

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
 * Runs [workspace] in [program] on the editor module host: its window, title bar, tabs, keys and Preferences the host's
 * ([runEditor]), each part and drawing a document of the host's ([DittoCadModule]), and [drawing], the model, drawn as the
 * host's interface shows it. [args] are the host's own (`--off-screen`, `--quit-after <seconds>`, `--timed`). What runs in
 * the main window's composition is [main]; [failed] is told what failed before the process ends with 1, and [uncaught]
 * what failed on any other thread.
 */
internal fun runOnHost(
    program: DittoProgram,
    workspace: Workspace,
    window: HostedWindow,
    args: List<String>,
    failed: (Throwable) -> Unit = workspace::caught,
    uncaught: (Throwable) -> Unit = workspace::caught,
    main: @Composable AppWindowScope.() -> Unit,
): Nothing {
    program.runs(workspace)
    Thread.setDefaultUncaughtExceptionHandler { _, fault -> uncaught(fault) }
    runEditor(
        program.program,
        args.toTypedArray(),
        // The host asks what becomes of changes not saved as it quits, document by document.
        modules = listOf(DittoCadModule(workspace)),
        home = program.home,
        main = {
            with(window) { Shown() }
            // The pointer's moves are handed on as each frame of the window is drawn.
            LaunchedEffect(Unit) { PointerPace.installed?.handOnFrames() }
            main()
        },
        failed = failed,
        settings = program.settings,
        // Open and Save As ask in dittoCAD's own picker, drawn in the window.
        dialogs = workspace.pickerDialogs() ?: com.isycat.editormodule.frame.SystemDialogs,
    )
}

/**
 * What a run on the host off every screen ([Launch.hostCheck]) says a little before it quits: the documents it opened, the
 * one in front, whether the model warmed up, and how many of the model's pictures the GPU drew for the interface to show.
 */
internal suspend fun hostCheck(workspace: Workspace, drawing: ModelDrawing, seconds: Double) {
    kotlinx.coroutines.delay(((seconds - HOST_CHECK_TOLD) * MILLIS_IN_SECOND).toLong().coerceAtLeast(0))
    val front = workspace.front
    val showing = java.awt.Window.getWindows().count { it.isShowing }
    val viewed = drawing as? ViewedSurface
    println(
        "host check: ${workspace.documents.size} documents open, ${front?.title ?: "none"} in front, evaluating ${front?.evaluating}, " +
            "warmed ${viewed?.warmed}, ${viewed?.presents} pictures drawn (${viewed?.describe()}), $showing windows showing",
    )
}

/** How long before a run on the host off every screen quits it says what it did, in seconds. */
private const val HOST_CHECK_TOLD = 2.0

private const val MILLIS_IN_SECOND = 1000

/** dittoCAD's id: the folder it keeps the person's choices in (~/.dittocad) and its program on the host. */
internal const val PROGRAM_ID = "dittocad"

/** The folder, in dittoCAD's own, the editor module host keeps dittoCAD's window, keys and logs in. */
private const val HOST_HOME = "host"

/** Who makes dittoCAD, as the toolkit names the app on the taskbar: isycat.dittocad. */
internal const val COMPANY = "isycat"
