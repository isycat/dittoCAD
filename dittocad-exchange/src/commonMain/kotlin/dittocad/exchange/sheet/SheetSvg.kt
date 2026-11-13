package dittocad.exchange.sheet

import dittocad.exchange.sheet.SheetPdf.number
import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A sheet as an SVG picture, its size in millimetres and every mark in millimetres: lines, arcs and fills as paths, each
 * of a class named for its layer whose width and breaks one style sheet gives, and text in Helvetica or the nearest font
 * the reader has. SVG measures down from the top where a sheet measures up from the bottom, so each point is turned over.
 */
object SheetSvg {
    fun write(picture: SheetPicture): String = buildString {
        val (width, height) = number(picture.width) to number(picture.height)
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"${width}mm\" height=\"${height}mm\" viewBox=\"0 0 $width $height\">\n")
        append("<title>${escaped(picture.title)}</title>\n<style>\n")
        append("path { fill: none; stroke: black; stroke-linecap: round; stroke-linejoin: round }\n")
        append("path.fill { fill: black; stroke: none }\n")
        append("text { fill: black; font-family: Helvetica, Arial, sans-serif }\n")
        Layer.entries.forEach { layer ->
            val dashes = layer.style.breaks.map { it * layer.width.millimetres }
            val dashed = if (dashes.isEmpty()) "" else "; stroke-dasharray: ${dashes.joinToString(" ") { number(it) }}"
            append("path.${classOf(layer)} { stroke-width: ${number(layer.width.millimetres)}$dashed }\n")
        }
        append("</style>\n<rect width=\"$width\" height=\"$height\" fill=\"white\"/>\n")
        picture.marks.forEach { mark ->
            when (mark) {
                is SheetMark.Path -> if (mark.points.size >= 2) {
                    append(path(mark.points, picture.height, mark.closed, classOf(mark.layer)))
                }
                is SheetMark.Arc -> append(arc(mark, picture.height))
                is SheetMark.Fill -> append(path(mark.points, picture.height, closed = true, "fill"))
                is SheetMark.Text -> append(text(mark, picture.height))
            }
        }
        append("</svg>\n")
    }

    private fun classOf(layer: Layer) = layer.name.lowercase()

    private fun point(at: Vec2, height: Double) = "${number(at.x)} ${number(height - at.y)}"

    private fun path(points: List<Vec2>, height: Double, closed: Boolean, style: String): String {
        val through = points.mapIndexed { index, at -> (if (index == 0) "M" else "L") + point(at, height) }.joinToString(" ")
        return "<path class=\"$style\" d=\"$through${if (closed) " Z" else ""}\"/>\n"
    }

    /**
     * The arc as SVG's own arcs, a whole circle as two halves: counterclockwise on the sheet is clockwise once turned
     * over, which SVG's sweep flag of 0 says.
     */
    private fun arc(arc: SheetMark.Arc, height: Double): String {
        val sweep = arc.to - arc.from
        val whole = abs(sweep) >= TURN - SNUG
        fun at(angle: Double) = arc.centre + Vec2(cos(angle), sin(angle)) * arc.radius
        val radius = number(arc.radius)
        val ends = if (whole) listOf(arc.from + PI, arc.from + TURN) else listOf(arc.to)
        val large = if (!whole && abs(sweep) > PI) 1 else 0
        val pieces = ends.joinToString(" ") { "A$radius $radius 0 $large 0 ${point(at(it), height)}" }
        return "<path class=\"${classOf(arc.layer)}\" d=\"M${point(at(arc.from), height)} $pieces\"/>\n"
    }

    private fun text(mark: SheetMark.Text, height: Double): String {
        val anchor = when (mark.align) {
            TextAlign.LEFT -> "start"
            TextAlign.CENTRE -> "middle"
            TextAlign.RIGHT -> "end"
        }
        val (x, y) = number(mark.at.x) to number(height - mark.at.y)
        val turned = if (mark.angle == 0.0) "" else " transform=\"rotate(${number(-mark.angle * DEGREES)} $x $y)\""
        return "<text x=\"$x\" y=\"$y\" font-size=\"${number(mark.height / CAP_HEIGHT)}\" text-anchor=\"$anchor\"$turned>" +
            "${escaped(mark.text)}</text>\n"
    }

    private fun escaped(text: String) = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private const val TURN = 2 * PI
    private const val SNUG = 1e-9
    private const val DEGREES = 180 / PI

    // Helvetica's capitals stand this much of its size, as the PDF's text is sized.
    private const val CAP_HEIGHT = 0.718
}
