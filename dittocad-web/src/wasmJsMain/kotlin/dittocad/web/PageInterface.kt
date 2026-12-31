package dittocad.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import com.isycat.compose.ditto.takePinches
import dittocad.render.GraphicsAgain
import dittocad.ui.FileRequest
import dittocad.ui.Session
import dittocad.ui.Workspace
import kotlinx.browser.document
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.w3c.dom.Element
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLDivElement
import kotlin.time.Duration

/**
 * The interface, [content], on the page: drawn on a canvas of its own with the browser's graphics, and made again on
 * another whenever the browser loses them, as it does when the driver stops or its GPU process ends. Compose never
 * draws again on a canvas whose graphics are lost. All of [workspace], its documents, their undo steps and what is
 * picked, is kept outside the interface and stays as it was; what only the interface held, as a menu left open, does not.
 *
 * Until the browser has graphics again the page says so in its own words, with a button to save each document that has
 * changes, as those need no graphics.
 */
internal class PageInterface(private val workspace: Workspace, private val content: @Composable () -> Unit) {
    private val scope = MainScope()
    private val again = GraphicsAgain()

    @OptIn(ExperimentalComposeUiApi::class)
    fun show() = ComposeViewport(body()) {
        // The canvas is in the page by the time its first composition is.
        LaunchedEffect(Unit) { watch() }
        content()
    }

    private fun body() = checkNotNull(document.body) { "the page has no body to draw in" }

    /** Has the interface made again once the canvas it is drawn on loses its graphics. */
    private fun watch() {
        val made = checkNotNull(document.querySelector(INTERFACE)) { "the interface is not in the page" }
        val canvas = checkNotNull(canvasOf(made)) { "the interface has no canvas" }
        again.had()
        // No pinch zooms the page, with no view open either.
        takePinches()
        canvas.focus()
        canvas.addEventListener("webglcontextlost") {
            println("The graphics the interface is drawn with are lost")
            // Taken from the page, it is let go: Compose does so as its element goes.
            made.remove()
            showAgain()
        }
    }

    private fun showAgain() {
        scope.launch {
            var wait = again.wait()
            var waiting: Element? = null
            while (wait > Duration.ZERO || !hasGraphics()) {
                if (waiting == null) waiting = saysWaiting()
                delay(wait)
                if (hasGraphics()) break
                wait = again.wait()
            }
            // The page is emptied of what it says meanwhile as the interface is put in it.
            show()
        }
    }

    /** Says on the page itself that there are no graphics, with a button to save each document that has changes. */
    private fun saysWaiting(): Element {
        val panel = document.createElement("div") as HTMLDivElement
        panel.id = WAITING
        panel.setAttribute("role", "alert")
        panel.style.cssText =
            "max-width: 460px; margin: 20vh auto 0; font: 15px/1.5 system-ui, sans-serif; color: #e6e6ea; text-align: center"
        panel.appendChild(paragraph(INTERFACE_STOPPED_TITLE))
        panel.appendChild(paragraph(INTERFACE_STOPPED_HELP))
        workspace.documents.filter(Session::dirty).forEach { panel.appendChild(saves(it)) }
        body().appendChild(panel)
        return panel
    }

    private fun paragraph(text: String) = document.createElement("p").apply { textContent = text }

    private fun saves(session: Session) = (document.createElement("button") as HTMLButtonElement).apply {
        textContent = "Save ${session.title}"
        style.cssText = "display: block; margin: 8px auto; padding: 6px 14px; font: inherit"
        addEventListener("click") {
            scope.launch { workspace.files?.perform(FileRequest.Save(session, ask = false)) }
        }
    }

    private companion object {
        /** The element Compose puts the interface in. */
        const val INTERFACE = "compose-component"

        /** The id of what the page says while there are no graphics, read by the browser check. */
        const val WAITING = "dittocad-no-graphics"
    }
}

/** The canvas Compose draws on, inside the shadow root of what it put in the page, [made]. */
@Suppress("UnusedParameter")
@OptIn(ExperimentalWasmJsInterop::class)
private fun canvasOf(made: Element): HTMLCanvasElement? = js("made.firstElementChild?.shadowRoot?.querySelector('canvas') ?? null")

/** Whether the browser has graphics to draw the interface with now: a context it gives, let go at once. */
@OptIn(ExperimentalWasmJsInterop::class)
private fun hasGraphics(): Boolean = js(
    """{
        const made = document.createElement('canvas').getContext('webgl2');
        if (!made || made.isContextLost()) return false;
        made.getExtension('WEBGL_lose_context')?.loseContext();
        return true;
    }""",
)
