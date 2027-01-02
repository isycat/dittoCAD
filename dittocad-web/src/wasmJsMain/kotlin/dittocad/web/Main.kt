package dittocad.web

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.isycat.compose.web.BrowserHttp
import com.isycat.compose.web.focusCanvasOnPress
import com.isycat.editormodule.frame.BrowserEditor
import com.isycat.editormodule.host.HostDocuments
import dittocad.github.BrowserPages
import dittocad.github.BrowserRandomness
import dittocad.github.Connection
import dittocad.github.KeptInBrowser
import dittocad.github.SignedInBrowser
import dittocad.revision.BUILD_LABEL
import dittocad.ui.BrowserDocumentFiles
import dittocad.ui.DittoCadModule
import dittocad.ui.FileRequest
import dittocad.ui.GitHub
import dittocad.ui.LICENCE_LIST
import dittocad.ui.LoadLink
import dittocad.ui.SentReportPlace
import dittocad.ui.Session
import dittocad.ui.StoragePreferences
import dittocad.ui.UndeliveredKeys
import dittocad.ui.Workspace
import dittocad.ui.appIconPainter
import dittocad.ui.dittoHostSettings
import dittocad.ui.dittoProgram
import dittocad.ui.overPanelsPlaces
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image
import org.w3c.dom.events.KeyboardEvent
import org.w3c.dom.events.MouseEvent
import toolkit.files.Preferences
import toolkit.ui.LocalAppIcon
import dittocad.github.BrowserHttp as GitHubHttp

/**
 * The browser app on the editor module host, as on the desktop: its tabs, menu, keys and Preferences the host's, in
 * dittoCAD's own look, filling the page.
 */
@OptIn(ExperimentalWasmJsInterop::class)
fun main() {
    lateinit var workspace: Workspace
    var documents: HostDocuments? = null
    // The app's mark, fetched from beside the page before the interface shows, so no other icon ever stands for it.
    lateinit var encodedIcon: ByteArray
    // The first composition waits for Skia, but the icon download can finish before it is ready.
    val icon by lazy { appIconPainter(Image.makeFromEncoded(encodedIcon).toComposeImageBitmap()) }
    val circuits = CircuitEditor()
    val program = dittoProgram(
        "dittocad",
        { icon },
        licences = { BrowserHttp.get(LICENCE_LIST).decodeToString() },
        editor = circuits.editor,
    ) { workspace }
    // The keys the host binds are the ones dittoCAD runs: one keymap, the host's, kept in the page's storage.
    val store = Preferences.shared()
    val settings = dittoHostSettings(store, program)
    // The model is drawn by the GPU on a canvas of its own; a browser without WebGPU is told so where the model would be.
    val surface = if (hasWebGpu() && NO_WEBGPU !in window.location.search) WebSurface() else NoWebGpu()
    // The GPU's pipelines are made while the start page shows, before a model is opened.
    (surface as? WebSurface)?.warmUp()
    workspace = Workspace(
        null,
        StoragePreferences(),
        BrowserDocumentFiles(),
        modelDrawing = surface,
        motion = WebHidMotion.input(),
        // A page keeps no reports: the host's card opens one on dittoSPACE, where it is sent.
        bugReports = SentReportPlace(BUILD_LABEL),
        hostKeymap = settings.keymap,
        panelsBefore = overPanelsPlaces(store),
        interfaceSettings = settings.interfaceSettings,
        sharedDocuments = { documents },
        gitHub = gitHub(),
    )
    // Leaving the page asks first, as the browser does, when a part has changes not saved.
    window.addEventListener("beforeunload") { event -> if (workspace.documents.any(Session::dirty)) event.preventDefault() }
    // The mouse's back and forward buttons step through what was picked in the app; the page stays where it is.
    listOf("mousedown", "mouseup", "auxclick").forEach { type ->
        window.addEventListener(type) { event -> if (event.unsafeCast<MouseEvent>().button.toInt() in SIDE_BUTTONS) event.preventDefault() }
    }
    // Alt with a letter or digit reaches no key handler in Compose for the web, which takes it for typing; off a Mac it
    // types nothing, so it goes to the app as the keys it is, before anything else on the page sees it.
    if (!window.navigator.platform.startsWith("Mac")) {
        document.addEventListener("keydown", { event ->
            val keys = altLetter(event.unsafeCast<KeyboardEvent>())
            if (keys != null && !circuits.holds(documents?.front) && UndeliveredKeys.deliver(keys)) {
                event.preventDefault()
                event.stopPropagation()
            }
        }, true)
    }
    // A link with #load=<url> opens the file at that address, as opening it from disk does; so does pasting one later.
    fun loadFromHash() = LoadLink.urlOf(window.location.hash)?.let { workspace.files?.request(FileRequest.OpenFrom(it)) }
    loadFromHash()
    window.addEventListener("hashchange") { loadFromHash() }
    // A click that moves the page's focus onto the app, after typing in a field, counts as any other.
    focusCanvasOnPress()
    // The host's theme is the base; dittoCAD's own colours go on it inside the host's theme, where its editor module is drawn ([DittoLocals]).
    val modules = listOf(DittoCadModule(workspace), circuits)
    MainScope().launch {
        encodedIcon = BrowserHttp.get(APP_ICON)
        PageInterface(workspace) {
            CompositionLocalProvider(LocalAppIcon provides icon) {
                BrowserEditor(program, modules, settings, makeDocuments = { session ->
                    session.standardDocuments().also { documents = it }
                })
            }
        }.show()
    }
}

/** The app's borderless mark beside the page, as the build scales it for the site. */
private const val APP_ICON = "app-icon.png"

/** GitHub, signed in to where the page says; null where it says nowhere. */
private fun gitHub(): GitHub? {
    val signIn = document.querySelector("meta[name=dittocad-github]")?.getAttribute("content")?.ifEmpty { null } ?: return null
    val http = GitHubHttp(signIn)
    return GitHub(http, Connection(http, signIn, BrowserPages(), BrowserRandomness, SignedInBrowser()), ::KeptInBrowser)
}

/** [key] as the keymap writes it where it is Alt with a letter or digit, Shift or not; null for any other press. */
private fun altLetter(key: KeyboardEvent): String? {
    val name = key.code.removePrefix("Key").removePrefix("Digit").takeIf { it.length == 1 && it != key.code }
    val alone = key.altKey && !key.ctrlKey && !key.metaKey
    return name?.takeIf { alone }?.let { (if (key.shiftKey) "Shift+" else "") + "Alt+" + it }
}

/** The address's mark that has the page behave as in a browser without WebGPU, to see what such a browser shows. */
private const val NO_WEBGPU = "no-webgpu"

// The buttons the browser numbers 3 and 4: back and forward.
private val SIDE_BUTTONS = 3..4
