package dittocad.exchange.sheet

import dittocad.kernel.math.Vec2

/**
 * How a line on paper is broken: unbroken, in dashes for what is hidden, or in long and short dashes for centres and
 * cuts. [breaks] are its dashes and gaps in turn, in widths of the line, as ISO 128-20 has them.
 */
enum class LineStyle(val breaks: List<Double>) {
    CONTINUOUS(emptyList()),
    DASHED(listOf(DASH, GAP)),
    CHAIN(listOf(LONG_DASH, GAP, DOT, GAP)),
}

// ISO 128-20's breaks, in line widths: a dash of 12 and a gap of 3; a long dash of 24 and a dot of half a width.
private const val DASH = 12.0
private const val GAP = 3.0
private const val LONG_DASH = 24.0
private const val DOT = 0.5

/** How wide a line is on paper, in millimetres: the two widths of ISO 128, thick for outlines and thin for the rest. */
enum class LineWidth(val millimetres: Double) {
    THIN(THIN_LINE),
    THICK(THICK_LINE),
}

private const val THIN_LINE = 0.25
private const val THICK_LINE = 0.5

/**
 * What a mark on a sheet means, which says how it is drawn and the layer it goes on where a format has layers: a format
 * that cannot say a line's width or breaks says them by its layer.
 */
enum class Layer(val title: String, val style: LineStyle, val width: LineWidth) {
    VISIBLE("Visible", LineStyle.CONTINUOUS, LineWidth.THICK),
    SMOOTH("Smooth", LineStyle.CONTINUOUS, LineWidth.THIN),
    HIDDEN("Hidden", LineStyle.DASHED, LineWidth.THIN),
    CENTRE("Centre", LineStyle.CHAIN, LineWidth.THIN),
    CUT("Cut", LineStyle.CHAIN, LineWidth.THIN),
    HATCHING("Hatching", LineStyle.CONTINUOUS, LineWidth.THIN),
    DIMENSION("Dimension", LineStyle.CONTINUOUS, LineWidth.THIN),
    SHEET("Sheet", LineStyle.CONTINUOUS, LineWidth.THICK),
    TEXT("Text", LineStyle.CONTINUOUS, LineWidth.THIN),
}

/** Where a text stands from the point it is placed at, along its baseline. */
enum class TextAlign { LEFT, CENTRE, RIGHT }

/** One mark on a sheet, in millimetres from the sheet's bottom left corner. */
sealed interface SheetMark {
    val layer: Layer

    /** A line through [points] in turn, and back to the first where [closed]. */
    data class Path(val points: List<Vec2>, override val layer: Layer, val closed: Boolean = false) : SheetMark

    /** The arc of the circle about [centre] of [radius], counterclockwise from angle [from] to [to] in radians; a whole circle where they are a turn apart. */
    data class Arc(val centre: Vec2, val radius: Double, val from: Double, val to: Double, override val layer: Layer) : SheetMark

    /** A filled polygon through [points], as an arrowhead. */
    data class Fill(val points: List<Vec2>, override val layer: Layer) : SheetMark

    /** [text] on a baseline through [at] turned [angle] radians counterclockwise, its capitals [height] tall. */
    data class Text(
        val at: Vec2,
        val text: String,
        val height: Double,
        val align: TextAlign = TextAlign.LEFT,
        val angle: Double = 0.0,
        override val layer: Layer = Layer.TEXT,
    ) : SheetMark
}

/** A sheet of paper [width] by [height] millimetres, its [marks] in the order they are drawn, named [title]. */
class SheetPicture(val title: String, val width: Double, val height: Double, val marks: List<SheetMark>)
