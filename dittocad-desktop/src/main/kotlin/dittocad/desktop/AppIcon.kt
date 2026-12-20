package dittocad.desktop

import com.isycat.compose.startup.IconFile
import com.isycat.compose.startup.SplashArt
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Scales the app icon artwork into the folder named by the last argument: the exe's icon (`dittoCAD.ico`) and window
 * taskbar icon (`window-icon.png`) from the rounded-tile artwork, and the borderless mark (`app-icon.png`) for the
 * opening card and title bar. The build runs it: `gradlew :dittocad-desktop:appIcons`.
 */
fun main(args: Array<String>) {
    val files = args.map(::File)
    require(files.size == ARGS_SINGLE_ART || files.size == ARGS_SPLIT_ART) { "Pass <tilePng> [markPng] <outputFolder>" }
    val tileArt = files[0]
    val markArt = if (files.size == ARGS_SPLIT_ART) files[1] else files[0]
    val folder = files.last()
    val tileSource = checkNotNull(ImageIO.read(tileArt)) { "$tileArt is not an image ImageIO reads" }
    require(tileSource.width == tileSource.height) { "$tileArt is ${tileSource.width} by ${tileSource.height}; an icon is square" }
    val markSource = checkNotNull(ImageIO.read(markArt)) { "$markArt is not an image ImageIO reads" }
    require(markSource.width == markSource.height) { "$markArt is ${markSource.width} by ${markSource.height}; an icon is square" }
    IconFile.write(EXE_ICON_SIZES.map { scaled(tileSource, it) }, folder.resolve(ICON_FILE))
    folder.resolve(APP_ICNS_FILE).writeBytes(DocumentIconArt.icns { scaled(tileSource, it) })
    check(ImageIO.write(scaled(tileSource, WINDOW_ICON_PIXELS), "png", folder.resolve(WINDOW_ICON_FILE))) { "No PNG writer" }
    check(ImageIO.write(scaled(markSource, APP_ICON_PIXELS), "png", folder.resolve(APP_ICON_FILE))) { "No PNG writer" }
    DocumentIconArt.writeAll(markSource, folder, "dittoCAD")
}

const val ICON_FILE = "dittoCAD.ico"
const val APP_ICNS_FILE = "dittoCAD.icns"
const val DOC_ICON_ICO = "dittoCAD-doc.ico"
const val DOC_ICON_ICNS = "dittoCAD-doc.icns"
const val DOC_ICON_PNG = "dittoCAD-doc.png"
const val APP_ICON_FILE = "app-icon.png"
const val WINDOW_ICON_FILE = "window-icon.png"

// Three times the opening card's icon, so it is sharp on screens scaled up to 300 %; the bar's smaller icon is drawn from it.
private const val APP_ICON_PIXELS = SplashArt.ICON_SIZE * 3
private const val WINDOW_ICON_PIXELS = 256
private const val ARGS_SINGLE_ART = 2
private const val ARGS_SPLIT_ART = 3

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
