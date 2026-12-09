package dittocad.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import toolkit.ui.host.SceneWindow
import java.awt.EventQueue
import java.awt.Window
import java.util.concurrent.TimeUnit

/**
 * What [window] shows: the next frame the host's scene presents in it, read back from its own surface, the model's
 * pictures in the viewport and the interface over them, whatever covers the window or wherever it stands. Off AWT's
 * event thread; fails where the window is not open or does not present within [PICTURE_SECONDS].
 */
internal fun windowPicture(window: Window?): Result<ImageBitmap> = runCatching {
    var asked: java.util.concurrent.CompletableFuture<java.awt.image.BufferedImage>? = null
    EventQueue.invokeAndWait { asked = window?.takeIf { it.isDisplayable }?.let(SceneWindow::of)?.capture() }
    checkNotNull(asked) { "the window is not open" }.get(PICTURE_SECONDS, TimeUnit.SECONDS).toComposeImageBitmap()
}

/** The component [window]'s interface hears the pointer and the keys on: the host's scene's canvas. On AWT's event thread. */
internal fun inputCanvas(window: Window): java.awt.Component? = SceneWindow.of(window)?.canvas

/** How long a picture of a window waits for its next frame. */
private const val PICTURE_SECONDS = 5L

/** Whether [window]'s interface shows a node tagged [tag], in its content or a layer over it. On AWT's event thread. */
@OptIn(androidx.compose.runtime.tooling.ComposeToolingApi::class)
internal fun showsTagged(window: Window, tag: String): Boolean {
    fun found(node: androidx.compose.ui.semantics.SemanticsNode): Boolean =
        node.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { null } == tag ||
            node.children.any(::found)
    return SceneWindow.of(window)?.semanticsOwners.orEmpty().any { found(it.unmergedRootSemanticsNode) }
}
