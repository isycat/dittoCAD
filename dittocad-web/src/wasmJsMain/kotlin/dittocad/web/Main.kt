package dittocad.web

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import dittocad.ui.App
import dittocad.ui.BrowserDocumentFiles
import dittocad.ui.SampleModel
import dittocad.ui.Session
import dittocad.ui.StoragePreferences
import dittocad.ui.Workspace
import kotlinx.browser.document
import kotlinx.browser.window

/** The browser app: the same interface as the desktop's, filling the page. */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val workspace = Workspace(Session(SampleModel.document(), SampleModel.TITLE), StoragePreferences(), BrowserDocumentFiles())
    // Leaving the page asks first, as the browser does, when a part has changes not saved.
    window.addEventListener("beforeunload") { event -> if (workspace.documents.any(Session::dirty)) event.preventDefault() }
    ComposeViewport(checkNotNull(document.body) { "The page has no body" }) { App(workspace) }
}
