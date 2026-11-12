package dittocad.render

import dittocad.viewport.RenderedFrame
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** Where the render tests leave what they drew, for people to look at. */
private val reports = File("build/reports/render")

/** A face id as a colour that tells neighbouring ids apart at a glance. */
private fun shown(id: Int): Int = if (id == 0) 0x1e2024 else (id * 0x9E3779B1.toInt()) or 0x404040 and 0xffffff

private fun write(name: String, width: Int, height: Int, rgb: (Int, Int) -> Int) {
    reports.mkdirs()
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
    for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, rgb(x, y))
    ImageIO.write(image, "png", File(reports, "$name.png"))
}

/** Writes the GPU's ids, the reference's ids and where they differ (red) or differ only beside a face boundary (yellow). */
fun writePictures(name: String, gpu: Captured, reference: RenderedFrame, nearBoundary: (Int, Int) -> Boolean) {
    write("$name-gpu", gpu.width, gpu.height) { x, y -> shown(gpu.idAt(x, y)) }
    write("$name-reference", reference.width, reference.height) { x, y -> shown(reference.idAt(x, y)) }
    write("$name-difference", gpu.width, gpu.height) { x, y ->
        when {
            gpu.idAt(x, y) == reference.idAt(x, y) -> shown(gpu.idAt(x, y)) shr 2 and 0x3f3f3f
            nearBoundary(x, y) -> 0xffd000
            else -> 0xff2020
        }
    }
}

/** Writes the GPU's colours, the reference's and where they differ by more than one level (red), or beside a boundary or edge (yellow). */
fun writeColours(name: String, gpu: Captured, reference: RenderedFrame, excused: (Int, Int) -> Boolean) {
    write("$name-gpu", gpu.width, gpu.height) { x, y -> gpu.rgbAt(x, y) }
    write("$name-reference", reference.width, reference.height) { x, y -> reference.colors[y * reference.width + x] and 0xffffff }
    write("$name-difference", gpu.width, gpu.height) { x, y ->
        val a = gpu.rgbAt(x, y)
        val b = reference.colors[y * reference.width + x] and 0xffffff
        val far = (0..2).any { kotlin.math.abs((a shr 8 * it and 0xff) - (b shr 8 * it and 0xff)) > 1 }
        when {
            !far -> a shr 2 and 0x3f3f3f
            excused(x, y) -> 0xffd000
            else -> 0xff2020
        }
    }
}
