package dittocad.web

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import com.isycat.compose.web.focusCanvasOnPress
import dittocad.ui.App
import dittocad.ui.BrowserDocumentFiles
import dittocad.ui.SampleModel
import dittocad.ui.Session
import dittocad.ui.StoragePreferences
import dittocad.ui.Workspace
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.events.MouseEvent

/** The browser app: the same interface as the desktop's, filling the page. */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalWasmJsInterop::class)
fun main() {
    val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), StoragePreferences(), BrowserDocumentFiles())
    // Leaving the page asks first, as the browser does, when a part has changes not saved.
    window.addEventListener("beforeunload") { event -> if (workspace.documents.any(Session::dirty)) event.preventDefault() }
    // The mouse's back and forward buttons step through what was picked in the app; the page stays where it is.
    listOf("mousedown", "mouseup", "auxclick").forEach { type ->
        window.addEventListener(type) { event -> if (event.unsafeCast<MouseEvent>().button.toInt() in SIDE_BUTTONS) event.preventDefault() }
    }
    // A click that moves the page's focus onto the app, after typing in a field, counts as any other.
    focusCanvasOnPress()
    ComposeViewport(checkNotNull(document.body) { "The page has no body" }) { App(workspace) }
}

// The buttons the browser numbers 3 and 4: back and forward.
private val SIDE_BUTTONS = 3..4
