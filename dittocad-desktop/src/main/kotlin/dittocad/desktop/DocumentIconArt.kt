package dittocad.desktop

import com.isycat.compose.startup.IconFile
import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color
import java.awt.GradientPaint
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import javax.imageio.ImageIO
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Generates light folded-page document icons (`dittoCAD-doc.ico`, `dittoCAD-doc.icns`, `dittoCAD-doc.png`) from the
 * borderless transparent app mark so file managers on Windows, macOS, and Linux display a consistent document sheet
 * whenever a live 3D preview thumbnail is not shown.
 */
object DocumentIconArt {
    private val ICO_SIZES = listOf(16, 24, 32, 48, 64, 128, 256)
    private val ICNS_ENTRIES = listOf(
        "icp4" to 16,
        "icp5" to 32,
        "icp6" to 64,
        "ic07" to 128,
        "ic08" to 256,
        "ic09" to 512,
        "ic10" to 1024,
    )
    private const val PNG_SIZE = 512
    private const val MARK_SCALE = 0.50

    private val SHEET_TOP = Color(0xFA, 0xFA, 0xFE)
    private val SHEET_BOTTOM = Color(0xED, 0xEC, 0xF6)
    private val SHEET_BORDER = Color(0xB8, 0xB5, 0xCC)
    private val FOLD_FILL = Color(0xD8, 0xD6, 0xE8)
    private val FOLD_SHADOW = Color(0x1D, 0x1C, 0x28, 24)
    private val DROP_SHADOW = Color(0x1D, 0x1C, 0x28, 72)

    private const val PAGE_WIDTH_RATIO = 0.78
    private const val PAGE_HEIGHT_RATIO = 0.92
    private const val FOLD_RATIO = 0.27
    private const val CORNER_RATIO = 0.085
    private const val STROKE_RATIO = 0.022
    private const val SHADOW_OFFSET_RATIO = 0.028
    private const val MARK_CENTER_Y_RATIO = 0.575
    private const val SMALL_SIZE_THRESHOLD = 32
    private const val SMALL_MARK_BONUS = 1.08
    private const val ICNS_HEADER_BYTES = 8
    private const val CHUNK_HEADER_BYTES = 8

    /** Writes `dittoCAD-doc.ico`, `dittoCAD-doc.icns`, and `dittoCAD-doc.png` into [folder]. */
    fun writeAll(mark: BufferedImage, folder: File, baseName: String = "dittoCAD") {
        folder.mkdirs()
        IconFile.write(ICO_SIZES.map { render(mark, it) }, folder.resolve("$baseName-doc.ico"))
        folder.resolve("$baseName-doc.icns").writeBytes(icns(mark))
        check(ImageIO.write(render(mark, PNG_SIZE), "png", folder.resolve("$baseName-doc.png"))) { "No PNG writer" }
    }

    /** Renders the light folded-page document icon at [size]×[size] pixels. */
    fun render(mark: BufferedImage, size: Int): BufferedImage {
        val out = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        try {
            applyHints(g)
            val geom = pageGeometry(size)
            drawPage(g, geom, size)
            drawMark(g, mark, geom, size)
        } finally {
            g.dispose()
        }
        return out
    }

    /** Encodes a multi-resolution Apple `.icns` container from an arbitrary renderer [drawAt]. */
    fun icns(drawAt: (Int) -> BufferedImage): ByteArray {
        val chunks = ICNS_ENTRIES.map { (tag, px) ->
            val png = ByteArrayOutputStream().also { ImageIO.write(drawAt(px), "png", it) }.toByteArray()
            tag to png
        }
        val total = ICNS_HEADER_BYTES + chunks.sumOf { CHUNK_HEADER_BYTES + it.second.size }
        val baos = ByteArrayOutputStream(total)
        DataOutputStream(baos).use { dos ->
            dos.write("icns".toByteArray(StandardCharsets.US_ASCII))
            dos.writeInt(total)
            for ((tag, png) in chunks) {
                dos.write(tag.toByteArray(StandardCharsets.US_ASCII))
                dos.writeInt(CHUNK_HEADER_BYTES + png.size)
                dos.write(png)
            }
        }
        return baos.toByteArray()
    }

    /** Encodes a multi-resolution Apple `.icns` container for macOS `CFBundleTypeIconFile`. */
    fun icns(mark: BufferedImage): ByteArray = icns { px -> render(mark, px) }

    private data class PageGeometry(
        val left: Double,
        val top: Double,
        val width: Double,
        val height: Double,
        val fold: Double,
        val radius: Double,
    )

    private fun pageGeometry(size: Int): PageGeometry {
        val w = size * PAGE_WIDTH_RATIO
        val h = size * PAGE_HEIGHT_RATIO
        val left = (size - w) / 2.0
        val top = (size - h) / 2.0
        return PageGeometry(left, top, w, h, w * FOLD_RATIO, w * CORNER_RATIO)
    }

    private fun applyHints(g: Graphics2D) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
    }

    private fun drawPage(g: Graphics2D, p: PageGeometry, size: Int) {
        val right = p.left + p.width
        val bottom = p.top + p.height
        val pagePath = Path2D.Double().apply {
            moveTo(p.left + p.radius, p.top)
            lineTo(right - p.fold, p.top)
            lineTo(right, p.top + p.fold)
            lineTo(right, bottom - p.radius)
            quadTo(right, bottom, right - p.radius, bottom)
            lineTo(p.left + p.radius, bottom)
            quadTo(p.left, bottom, p.left, bottom - p.radius)
            lineTo(p.left, p.top + p.radius)
            quadTo(p.left, p.top, p.left + p.radius, p.top)
            closePath()
        }
        g.paint = GradientPaint(0f, p.top.toFloat(), SHEET_TOP, 0f, bottom.toFloat(), SHEET_BOTTOM)
        g.fill(pagePath)

        val shadowShift = max(1.0, p.fold * 0.14)
        val foldShadow = Path2D.Double().apply {
            moveTo(right - p.fold, p.top + p.fold)
            lineTo(right, p.top + p.fold)
            lineTo(right, p.top + p.fold + shadowShift)
            lineTo(right - p.fold, p.top + p.fold + shadowShift)
            closePath()
        }
        g.color = FOLD_SHADOW
        g.fill(foldShadow)

        val flap = Path2D.Double().apply {
            moveTo(right - p.fold, p.top)
            lineTo(right, p.top + p.fold)
            lineTo(right - p.fold + p.radius * 0.5, p.top + p.fold)
            quadTo(right - p.fold, p.top + p.fold, right - p.fold, p.top + p.fold - p.radius * 0.5)
            closePath()
        }
        g.color = FOLD_FILL
        g.fill(flap)

        val strokeWidth = max(1f, (size * STROKE_RATIO).toFloat())
        g.color = SHEET_BORDER
        g.stroke = BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.draw(pagePath)
        g.draw(flap)
    }

    private fun drawMark(g: Graphics2D, mark: BufferedImage, p: PageGeometry, size: Int) {
        val ratio = if (size <= SMALL_SIZE_THRESHOLD) MARK_SCALE * SMALL_MARK_BONUS else MARK_SCALE
        val markSize = max(1, (size * ratio).roundToInt())
        val scaledMark = downscale(mark, markSize)
        val mx = (p.left + (p.width - markSize) / 2.0).roundToInt()
        val my = (p.top + p.height * MARK_CENTER_Y_RATIO - markSize / 2.0).roundToInt()
        val drop = max(1, (markSize * SHADOW_OFFSET_RATIO).roundToInt())
        g.drawImage(tinted(scaledMark, DROP_SHADOW), mx, my + drop, null)
        g.drawImage(scaledMark, mx, my, null)
    }

    private fun tinted(src: BufferedImage, color: Color): BufferedImage {
        val out = BufferedImage(src.width, src.height, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        try {
            g.drawImage(src, 0, 0, null)
            g.composite = AlphaComposite.SrcIn
            g.color = color
            g.fill(RoundRectangle2D.Double(0.0, 0.0, src.width.toDouble(), src.height.toDouble(), 0.0, 0.0))
        } finally {
            g.dispose()
        }
        return out
    }

    internal fun downscale(image: BufferedImage, size: Int): BufferedImage {
        val halved = generateSequence(drawScaled(image, image.width, RenderingHints.VALUE_INTERPOLATION_BILINEAR)) { cur ->
            cur.takeIf { it.width / 2 >= size }?.let { drawScaled(it, it.width / 2, RenderingHints.VALUE_INTERPOLATION_BILINEAR) }
        }.last()
        return drawScaled(halved, size, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
    }

    private fun drawScaled(image: BufferedImage, size: Int, interpolation: Any): BufferedImage =
        BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB_PRE).also { out ->
            val g = out.createGraphics()
            try {
                g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation)
                g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
                g.drawImage(image, 0, 0, size, size, null)
            } finally {
                g.dispose()
            }
        }
}
