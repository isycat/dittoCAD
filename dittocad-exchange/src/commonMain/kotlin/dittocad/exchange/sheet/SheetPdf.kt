package dittocad.exchange.sheet

import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.tan

/**
 * A sheet as a one-page PDF: every line, arc and fill a vector path in millimetres, arcs as cubic Béziers within a
 * millionth of their radius, text in the standard Helvetica every PDF reader has, so nothing is embedded. Only ASCII is
 * written, characters beyond it as escapes, so the file is a plain string.
 */
object SheetPdf {
    fun write(picture: SheetPicture): String {
        val content = content(picture)
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${number(picture.width * POINTS)} ${number(picture.height * POINTS)}] " +
                "/Resources << /Font << /F1 5 0 R >> >> /Contents 4 0 R >>",
            "<< /Length ${content.length} >>\nstream\n$content\nendstream",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
            "<< /Title ${string(picture.title)} /Producer (dittoCAD) >>",
        )
        return buildString {
            append("%PDF-1.4\n")
            val offsets = objects.mapIndexed { index, body ->
                length.also { append(index + 1).append(" 0 obj\n").append(body).append("\nendobj\n") }
            }
            val table = length
            append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
            offsets.forEach { append(it.toString().padStart(XREF_DIGITS, '0')).append(" 00000 n \n") }
            append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R /Info ${objects.size} 0 R >>\nstartxref\n$table\n%%EOF\n")
        }
    }

    private fun content(picture: SheetPicture): String = buildString {
        append("${number(POINTS)} 0 0 ${number(POINTS)} 0 0 cm 1 J 1 j\n")
        picture.marks.forEach { mark ->
            when (mark) {
                is SheetMark.Path -> if (mark.points.size >= 2) {
                    pen(mark.layer)
                    path(mark.points)
                    append(if (mark.closed) "s\n" else "S\n")
                }
                is SheetMark.Arc -> {
                    pen(mark.layer)
                    arc(mark)
                    append("S\n")
                }
                is SheetMark.Fill -> {
                    append("[] 0 d\n")
                    path(mark.points)
                    append("f\n")
                }
                is SheetMark.Text -> text(mark)
            }
        }
    }

    private fun StringBuilder.pen(layer: Layer) {
        val width = layer.width.millimetres
        val dashes = layer.style.breaks.map { it * width }
        append("${number(width)} w [${dashes.joinToString(" ") { number(it) }}] 0 d\n")
    }

    private fun StringBuilder.path(points: List<Vec2>) {
        append("${number(points.first().x)} ${number(points.first().y)} m\n")
        points.drop(1).forEach { append("${number(it.x)} ${number(it.y)} l\n") }
    }

    /** The arc as Béziers of at most a quarter turn each, whose handles are 4/3 tan(θ/4) of the radius long. */
    private fun StringBuilder.arc(arc: SheetMark.Arc) {
        val sweep = arc.to - arc.from
        val pieces = max(1, ceil(abs(sweep) / (PI / 2) - SNUG).toInt())
        val step = sweep / pieces
        val handle = HANDLE * tan(step / QUARTERS) * arc.radius
        fun at(angle: Double) = arc.centre + Vec2(cos(angle), sin(angle)) * arc.radius
        fun tangent(angle: Double) = Vec2(-sin(angle), cos(angle)) * handle
        val start = at(arc.from)
        append("${number(start.x)} ${number(start.y)} m\n")
        List(pieces) { arc.from + step * it }.forEach { a ->
            val b = a + step
            val (first, second, end) = Triple(at(a) + tangent(a), at(b) - tangent(b), at(b))
            append("${number(first.x)} ${number(first.y)} ${number(second.x)} ${number(second.y)} ${number(end.x)} ${number(end.y)} c\n")
        }
    }

    private fun StringBuilder.text(mark: SheetMark.Text) {
        val size = mark.height / CAP_HEIGHT
        val width = Helvetica.width(mark.text) * size
        val shift = when (mark.align) {
            TextAlign.LEFT -> 0.0
            TextAlign.CENTRE -> width / 2
            TextAlign.RIGHT -> width
        }
        val (c, s) = cos(mark.angle) to sin(mark.angle)
        val origin = mark.at - Vec2(c, s) * shift
        append("BT /F1 ${number(size)} Tf ${number(c)} ${number(s)} ${number(-s)} ${number(c)} ${number(origin.x)} ${number(origin.y)} Tm ")
        append(string(mark.text)).append(" Tj ET\n")
    }

    /** [text] as a PDF string in WinAnsi: brackets and backslashes escaped, characters past ASCII as octal escapes. */
    private fun string(text: String): String = text.map { char ->
        when {
            char == '(' || char == ')' || char == '\\' -> "\\$char"
            char.code in PRINTABLE -> char.toString()
            else -> "\\" + Helvetica.code(char).toString(OCTAL).padStart(OCTAL_DIGITS, '0')
        }
    }.joinToString("", "(", ")")

    /** [value] to the ten-thousandth, which is a fortieth of a micrometre on paper, without exponents or trailing zeros. */
    internal fun number(value: Double): String {
        val scaled = round(abs(value) * PLACES).toLong()
        val whole = scaled / PLACES.toLong()
        val fraction = (scaled % PLACES.toLong()).toString().padStart(DECIMALS, '0').trimEnd('0')
        val sign = if (value < 0 && scaled != 0L) "-" else ""
        return if (fraction.isEmpty()) "$sign$whole" else "$sign$whole.$fraction"
    }

    private const val POINTS = 72 / 25.4
    private const val CAP_HEIGHT = 0.718
    private const val PLACES = 10_000.0
    private const val DECIMALS = 4
    private const val XREF_DIGITS = 10
    private const val OCTAL = 8
    private const val OCTAL_DIGITS = 3
    private const val SNUG = 1e-9
    private const val HANDLE = 4.0 / 3.0
    private const val QUARTERS = 4
    private val PRINTABLE = 32..126
}

/** Helvetica's advance widths, from Adobe's metrics, in thousandths of the font's size; and WinAnsi's codes past ASCII. */
internal object Helvetica {
    private const val FIRST = 32
    private val ASCII = intArrayOf(
        278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278,
        556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
        1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778,
        667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
        333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556,
        556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584,
    )

    /** The characters past ASCII a drawing writes, their WinAnsi codes and widths. */
    private val BEYOND = mapOf('°' to (0xB0 to 400), '±' to (0xB1 to 584), '×' to (0xD7 to 584), 'Ø' to (0xD8 to 778))

    fun code(char: Char): Int = requireNotNull(BEYOND[char]) { "'$char' is not a character drawings write" }.first

    /** How wide [text] is at a size of one. */
    fun width(text: String): Double = text.sumOf { char ->
        ASCII.getOrNull(char.code - FIRST) ?: requireNotNull(BEYOND[char]) { "'$char' is not a character drawings write" }.second
    } / EM

    private const val EM = 1000.0
}
