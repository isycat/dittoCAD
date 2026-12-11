package dittocad.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import toolkit.ui.host.SceneWindow
import java.awt.EventQueue
import java.awt.Window

/**
 * What [window] shows: the next frame the host's scene presents in it, read back from its own surface, the model's
 * pictures in the viewport and the interface over them, whatever covers the window or wherever it stands. Off AWT's
 * event thread; fails where the window is not open, and waits on its frame under the hang guard.
 */
internal fun windowPicture(window: Window?): Result<ImageBitmap> = runCatching {
    var asked: java.util.concurrent.CompletableFuture<java.awt.image.BufferedImage>? = null
    EventQueue.invokeAndWait { asked = window?.takeIf { it.isDisplayable }?.let(SceneWindow::of)?.capture() }
    val picture = checkNotNull(asked) { "the window is not open" }
    // Drawn as the window's next frame: one that never comes is the hang guard's to report.
    HangGuard.waitingFor({ "the window's next frame, for its picture" }) { picture.get() }.toComposeImageBitmap()
}

/** The component [window]'s interface hears the pointer and the keys on: the host's scene's canvas. On AWT's event thread. */
internal fun inputCanvas(window: Window): java.awt.Component? = SceneWindow.of(window)?.canvas
