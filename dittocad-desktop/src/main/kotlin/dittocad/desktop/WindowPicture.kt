package dittocad.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.platform.win32.GDI32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinDef
import com.sun.jna.platform.win32.WinGDI
import dittocad.render.SurfacePicture
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.toBufferedImage
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Robot
import java.awt.Window
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt

/** Has PrintWindow draw what the window shows as the screen would, the GPU's surface included, not only what GDI paints. */
private const val PW_RENDERFULLCONTENT = 2

/** Has PrintWindow draw the window's content alone, without the frame Windows draws round it. */
private const val PW_CLIENTONLY = 1

private const val BYTES_PER_PIXEL = 4

/**
 * [picture] of the model drawn where it is shown: Windows' picture of the window may miss the GPU's surface, as it did
 * of a window off the screen (2026-11-16, the F12 step of --window-check: "0.0% of its middle coloured"), and the
 * model's own picture, read back from the GPU, never does. [drawInterface] then puts back what lies over it.
 */
private fun BufferedImage.drawModel(picture: SurfacePicture) {
    val model = BufferedImage(picture.width, picture.height, BufferedImage.TYPE_INT_RGB)
    model.setRGB(0, 0, picture.width, picture.height, picture.pixels, 0, picture.width)
    val graphics = createGraphics()
    try {
        graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        graphics.drawImage(model, picture.at.x, picture.at.y, picture.at.width, picture.at.height, null)
    } finally {
        graphics.dispose()
    }
}

/**
 * The interface Compose last drew, see-through over the viewport, laid over the picture at the picture's size: drawn
 * while its bitmap is open, as the image read from it reads the bitmap's own memory, freed as it closes.
 */
private fun BufferedImage.drawInterface(layer: SkiaLayer) {
    layer.screenshot()?.use { bitmap ->
        val graphics = createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            graphics.drawImage(bitmap.toBufferedImage(), 0, 0, width, height, null)
        } finally {
            graphics.dispose()
        }
    }
}

/**
 * What [window] shows: the screen's pixels where it is in front and wholly on its screen, exactly as the user sees it;
 * else from its own pixels: Windows draws the window, the GPU's surface with the model under the interface included,
 * into a picture of its own, so what covers it, or a screen it is partly off, does not show (PrintWindow with
 * PW_RENDERFULLCONTENT), with [model]'s picture in the viewport and the interface over it. Fails where the window is not open or the platform
 * is not Windows.
 */
internal fun pictureOf(window: Window?, model: () -> SurfacePicture? = { null }): Result<ImageBitmap> = runCatching {
    check(System.getProperty("os.name").startsWith("Windows")) { "taking the window's pixels is built for Windows only" }
    checkNotNull(window?.takeIf { it.isDisplayable }) { "the window is not open" }
    // The window in front and all on its screen: the screen's own pixels there are exactly what the user sees, the
    // interface, the panels and the model as last presented, and taking them draws nothing again (owner, 2026-11-17:
    // the model's picture drawn over the window hid the sidebar, and drawing it again un-darkened a dark viewport).
    shownOnScreen(window)?.let { return@runCatching it.toComposeImageBitmap() }
    val handle = WinDef.HWND(Native.getWindowPointer(window))
    val user = User32.INSTANCE
    val gdi = GDI32.INSTANCE
    val bounds = WinDef.RECT().also { check(user.GetClientRect(handle, it)) { "Windows gave no size for the window" } }
    val width = bounds.right - bounds.left
    val height = bounds.bottom - bounds.top
    check(width > 0 && height > 0) { "the window has no size: it is minimised" }
    val screen = user.GetDC(handle)
    val drawn = gdi.CreateCompatibleDC(screen)
    val bitmap = gdi.CreateCompatibleBitmap(screen, width, height)
    val before = gdi.SelectObject(drawn, bitmap)
    try {
        check(user.PrintWindow(handle, drawn, PW_CLIENTONLY or PW_RENDERFULLCONTENT)) { "Windows did not draw the window" }
        val info = WinGDI.BITMAPINFO().apply {
            bmiHeader.biWidth = width
            // Negative: rows from the top down, as an image's are.
            bmiHeader.biHeight = -height
            bmiHeader.biPlanes = 1
            bmiHeader.biBitCount = (BYTES_PER_PIXEL * Byte.SIZE_BITS).toShort()
            bmiHeader.biCompression = WinGDI.BI_RGB
        }
        val pixels = Memory(width.toLong() * height * BYTES_PER_PIXEL)
        gdi.SelectObject(drawn, before)
        check(gdi.GetDIBits(drawn, bitmap, 0, height, pixels, info, WinGDI.DIB_RGB_COLORS) == height) { "Windows gave back no pixels" }
        // Windows leaves the alpha byte unset; an RGB image ignores it.
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        pixels.read(0, (image.raster.dataBuffer as DataBufferInt).data, 0, width * height)
        model()?.let { picture ->
            image.drawModel(picture)
            findLayer(window)?.let { image.drawInterface(it) }
        }
        image.toComposeImageBitmap()
    } finally {
        gdi.DeleteObject(bitmap)
        gdi.DeleteDC(drawn)
        user.ReleaseDC(handle, screen)
    }
}

/**
 * What [window] shows on its screen, read from the screen at the screen's own pixels, where the window is the one in
 * front and wholly on its screen, so nothing covers it; null otherwise.
 */
private fun shownOnScreen(window: Window): BufferedImage? {
    if (!window.isActive || !window.isShowing) return null
    val config = window.graphicsConfiguration ?: return null
    val insets = window.insets
    val at = window.locationOnScreen
    val client = Rectangle(
        at.x + insets.left,
        at.y + insets.top,
        window.width - insets.left - insets.right,
        window.height - insets.top - insets.bottom,
    )
    if (client.isEmpty || !config.bounds.contains(client)) return null
    val shot = Robot(config.device).createMultiResolutionScreenCapture(client)
    // The largest of the pictures taken is at the screen's own pixels.
    val largest = shot.resolutionVariants.maxByOrNull { it.getWidth(null) * it.getHeight(null) } ?: return null
    return BufferedImage(largest.getWidth(null), largest.getHeight(null), BufferedImage.TYPE_INT_RGB).also { image ->
        val graphics = image.createGraphics()
        try {
            graphics.drawImage(largest, 0, 0, null)
        } finally {
            graphics.dispose()
        }
    }
}
