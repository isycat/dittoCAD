package dittocad.exchange.sheet

import dittocad.kernel.math.Vec2
import kotlin.math.PI
import kotlin.math.abs

/**
 * A sheet as a DXF drawing in millimetres, R12 entities as [dittocad.exchange.dxf.Dxf] writes a sketch's: each mark on
 * the layer of its [Layer], whose line type gives its breaks, with the sheet's corner at the origin. Lines go as LINE
 * entities, exact; arcs and circles as ARC and CIRCLE; fills as SOLID triangles; text as TEXT in the standard font,
 * with Ø, ° and ± written as the control codes every DXF reader knows.
 */
object SheetDxf {
    fun write(picture: SheetPicture): String = Writer().apply {
        group(COMMENT, "dittoCAD ${picture.title}: millimetres")
        header(picture)
        tables()
        group(0, "SECTION")
        group(2, "ENTITIES")
        picture.marks.forEach(::mark)
        group(0, "ENDSEC")
        group(0, "EOF")
    }.text

    /** The file as it is written, group by group: a code and its value, each on a line of its own. */
    private class Writer {
        private val out = StringBuilder()
        val text: String get() = out.toString()

        fun group(code: Int, value: Any) {
            out.append(code).append('\n').append(value).append('\n')
        }

        fun number(code: Int, value: Double) = group(code, SheetPdf.number(value))

        fun point(x: Double, y: Double, offset: Int = 0) {
            number(X + offset, x)
            number(Y + offset, y)
            number(Z + offset, 0.0)
        }

        fun point(at: Vec2, offset: Int = 0) = point(at.x, at.y, offset)

        fun entity(kind: String, layer: Layer) {
            group(0, kind)
            group(LAYER, layer.title)
        }

        fun header(picture: SheetPicture) {
            group(0, "SECTION")
            group(2, "HEADER")
            group(VARIABLE, "\$ACADVER")
            group(1, "AC1009")
            group(VARIABLE, "\$INSUNITS")
            group(FLAGS, MILLIMETRES)
            group(VARIABLE, "\$MEASUREMENT")
            group(FLAGS, 1)
            group(VARIABLE, "\$EXTMIN")
            point(0.0, 0.0)
            group(VARIABLE, "\$EXTMAX")
            point(picture.width, picture.height)
            group(0, "ENDSEC")
        }

        /** The line types, one for each way a line is broken, and the layers, one for each meaning a mark has. */
        fun tables() {
            group(0, "SECTION")
            group(2, "TABLES")
            group(0, "TABLE")
            group(2, "LTYPE")
            group(FLAGS, LineStyle.entries.size)
            LineStyle.entries.forEach { style ->
                val pattern = PATTERNS.getValue(style)
                group(0, "LTYPE")
                group(2, typeName(style))
                group(FLAGS, 0)
                group(DESCRIPTION, style.name.lowercase())
                group(ALIGNMENT, 'A'.code)
                group(DASH_COUNT, pattern.size)
                number(PATTERN_LENGTH, pattern.sumOf(::abs))
                pattern.forEach { number(DASH_LENGTH, it) }
            }
            group(0, "ENDTAB")
            group(0, "TABLE")
            group(2, "LAYER")
            group(FLAGS, Layer.entries.size)
            Layer.entries.forEach { layer ->
                group(0, "LAYER")
                group(2, layer.title)
                group(FLAGS, 0)
                group(COLOUR, if (layer.width == LineWidth.THICK) WHITE else GREY)
                group(LINE_TYPE, typeName(layer.style))
            }
            group(0, "ENDTAB")
            group(0, "ENDSEC")
        }

        fun mark(mark: SheetMark) {
            when (mark) {
                is SheetMark.Path -> {
                    val points = if (mark.closed) mark.points + mark.points.first() else mark.points
                    points.zipWithNext().forEach { (from, to) ->
                        entity("LINE", mark.layer)
                        point(from)
                        point(to, offset = 1)
                    }
                }
                is SheetMark.Arc -> arc(mark)
                is SheetMark.Fill -> mark.points.drop(1).zipWithNext().forEach { (b, c) ->
                    entity("SOLID", mark.layer)
                    point(mark.points.first())
                    point(b, offset = 1)
                    point(c, offset = 2)
                    point(c, offset = 3)
                }
                is SheetMark.Text -> text(mark)
            }
        }

        private fun arc(mark: SheetMark.Arc) {
            val whole = abs(mark.to - mark.from) >= 2 * PI - TURN_SLACK
            entity(if (whole) "CIRCLE" else "ARC", mark.layer)
            point(mark.centre)
            number(RADIUS, mark.radius)
            if (!whole) {
                number(START_ANGLE, mark.from * DEGREES)
                number(END_ANGLE, mark.to * DEGREES)
            }
        }

        private fun text(mark: SheetMark.Text) {
            entity("TEXT", mark.layer)
            point(mark.at)
            number(HEIGHT, mark.height)
            group(1, mark.text.map { CONTROL[it] ?: it.toString() }.joinToString(""))
            number(TEXT_ANGLE, mark.angle * DEGREES)
            if (mark.align != TextAlign.LEFT) {
                group(JUSTIFY, if (mark.align == TextAlign.CENTRE) 1 else 2)
                point(mark.at, offset = 1)
            }
        }
    }

    private fun typeName(style: LineStyle): String = when (style) {
        LineStyle.CONTINUOUS -> "CONTINUOUS"
        LineStyle.DASHED -> "DASHED"
        LineStyle.CHAIN -> "CENTER"
    }

    // The breaks in millimetres at a thin line's width, as the PDF draws them: dashes positive, gaps negative.
    private val PATTERNS = LineStyle.entries.associateWith { style ->
        style.breaks.mapIndexed { index, length -> length * LineWidth.THIN.millimetres * if (index % 2 == 0) 1 else -1 }
    }

    private val CONTROL = mapOf('Ø' to "%%c", '°' to "%%d", '±' to "%%p")

    private const val COMMENT = 999
    private const val VARIABLE = 9
    private const val LAYER = 8
    private const val LINE_TYPE = 6
    private const val DESCRIPTION = 3
    private const val X = 10
    private const val Y = 20
    private const val Z = 30
    private const val HEIGHT = 40
    private const val RADIUS = 40
    private const val PATTERN_LENGTH = 40
    private const val DASH_LENGTH = 49
    private const val START_ANGLE = 50
    private const val END_ANGLE = 51
    private const val TEXT_ANGLE = 50
    private const val COLOUR = 62
    private const val FLAGS = 70
    private const val ALIGNMENT = 72
    private const val JUSTIFY = 72
    private const val DASH_COUNT = 73
    private const val MILLIMETRES = 4
    private const val WHITE = 7
    private const val GREY = 8
    private const val DEGREES = 180 / PI
    private const val TURN_SLACK = 1e-9
}
