package dittocad.desktop

import com.isycat.compose.startup.IconFile
import com.isycat.compose.startup.SplashArt
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Scales the app icon (the PNG named by the first argument) into the folder named by the second: the exe's icon
 * (`dittoCAD.ico`) and the app's own (`app-icon.png`), which the opening card, the title bar and the window show. The
 * build runs it: `gradlew :dittocad-app:appIcons`.
 */
fun main(args: Array<String>) {
    val (art, folder) = args.map(::File).also { require(it.size == 2) { "The icon's PNG, and where to write its sizes" } }
    val source = checkNotNull(ImageIO.read(art)) { "$art is not an image ImageIO reads" }
    require(source.width == source.height) { "$art is ${source.width} by ${source.height}; an icon is square" }
    IconFile.write(EXE_ICON_SIZES.map { scaled(source, it) }, folder.resolve(ICON_FILE))
    check(ImageIO.write(scaled(source, APP_ICON_PIXELS), "png", folder.resolve(APP_ICON_FILE))) { "No PNG writer" }
}

const val ICON_FILE = "dittoCAD.ico"
const val APP_ICON_FILE = "app-icon.png"

// Three times the opening card's icon, so it is sharp on screens scaled up to 300 %; the bar's smaller icon is drawn from it.
private const val APP_ICON_PIXELS = SplashArt.ICON_SIZE * 3

// Lists, the taskbar, the desktop and large views.
private val EXE_ICON_SIZES = listOf(16, 24, 32, 48, 64, 256)

/**
 * [image] scaled to [size] pixels square: halved while it is at least twice as large, each half averaging its four
 * pixels, then drawn to size; on premultiplied alpha, so the edges keep their colour rather than the clear pixels'.
 */
private fun scaled(image: BufferedImage, size: Int): BufferedImage {
    val halved = generateSequence(drawn(image, image.width, RenderingHints.VALUE_INTERPOLATION_BILINEAR)) { current ->
        current.takeIf { it.width / 2 >= size }?.let { drawn(it, it.width / 2, RenderingHints.VALUE_INTERPOLATION_BILINEAR) }
    }.last()
    return drawn(halved, size, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
}

private fun drawn(image: BufferedImage, size: Int, interpolation: Any): BufferedImage =
    BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB_PRE).also { scaled ->
        val g = scaled.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.drawImage(image, 0, 0, size, size, null)
        } finally {
            g.dispose()
        }
    }
