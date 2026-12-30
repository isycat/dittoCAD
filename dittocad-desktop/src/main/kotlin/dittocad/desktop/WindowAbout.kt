package dittocad.desktop

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.isycat.compose.ditto.DittoWords
import com.isycat.editormodule.host.HostDocuments
import java.awt.Component
import java.awt.Window
import java.io.File
import javax.imageio.ImageIO

internal const val ABOUT_LICENCES = "about-licences"

/**
 * `about-licences`: About opened over the window, its "Third-party licences" clicked with the pointer: the list of what
 * the app is packed with shows, a licence chosen with its text. Its Close clicked, the list is gone. About and the list
 * are saved as pictures for a person to look at.
 */
internal fun aboutLicences(documents: HostDocuments, window: Window, target: Component, steps: WindowSteps) = with(steps) {
    val words = DittoWords()
    val scale = window.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
    val clickOn = { text: String ->
        var bounds: Rect? = null
        awaitUntil("$text laid out") {
            bounds = boundsOf(window) { node -> text in node.texts }?.takeIf { it.width > 0f && it.height > 0f }
            bounds != null
        }
        click(target, checkNotNull(bounds), scale)
    }
    val licenceShown = { boundsOf(window) { node -> node.texts.any { it.length >= LICENCE_TEXT } } != null }
    onWindow { documents.aboutOpen = true }
    awaitUntil("About open, with ${words.licences}") { boundsOf(window) { words.licences in it.texts } != null }
    if (licenceShown()) stop("a licence's text shows before ${words.licences} is clicked")
    val about = kept(window, "about")
    clickOn(words.licences)
    awaitUntil("the licences shown, a licence's text among them", licenceShown)
    val list = kept(window, "about-licences")
    clickOn(words.close)
    awaitUntil("the licences closed") { !licenceShown() }
    println("Window check: $ABOUT_LICENCES: a click on About's ${words.licences} showed the list, Close closed it: $about, $list")
}

/** [window]'s picture, saved as [name] for a person to look at. */
private fun kept(window: Window, name: String): File {
    val folder = File(System.getProperty(PICTURES_PROPERTY) ?: System.getProperty("java.io.tmpdir")).also { it.mkdirs() }
    return folder.resolve("$name.png").also { file ->
        windowPicture(window).getOrNull()?.let { ImageIO.write(it.toAwtImage(), "png", file) }
    }
}

private val SemanticsNode.texts: List<String> get() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

/** At least this many characters: a piece of a licence's text, not a name or a button's word. */
private const val LICENCE_TEXT = 200
