package dittocad.drawing

import dittocad.exchange.sheet.Layer
import dittocad.exchange.sheet.SheetDxf
import dittocad.exchange.sheet.SheetMark
import dittocad.exchange.sheet.SheetPdf
import dittocad.exchange.sheet.SheetPicture
import dittocad.exchange.sheet.SheetSvg
import dittocad.exchange.sheet.TextAlign
import dittocad.kernel.math.Vec2
import dittocad.model.document.CuttingLine
import dittocad.model.document.DrawingDimension
import dittocad.model.document.ProjectionAngle
import dittocad.model.document.ViewKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A drawing laid out on its sheet as ISO 128 and ISO 5457 have it: a frame inside the sheet's edge, a title block in its
 * bottom right corner, each view's lines, hatching where a section cuts, the cutting lines and detail circles on the
 * views they are taken from, and the dimensions. Everything on it comes from the drawn drawing; nothing is made up.
 */
object SheetLayout {
    fun picture(drawn: DrawnDrawing, partName: String): SheetPicture {
        val drawing = drawn.drawing
        val (width, height) = drawing.sheet.let { it.first.toDouble() to it.second.toDouble() }
        val marks = ArrayList<SheetMark>()
        marks += frame(width, height)
        marks += titleBlock(drawn, partName, width)
        drawn.views.forEach { view ->
            marks += lines(view)
            marks += hatching(view)
            view.title?.let { title ->
                val (low, high) = view.extent
                marks += SheetMark.Text(Vec2((low.x + high.x) / 2, low.y - TITLE_GAP), title, TITLE_HEIGHT, TextAlign.CENTRE)
            }
        }
        drawn.views.forEach { view ->
            val parent = drawn.views.firstOrNull { it.view.id == view.view.kind.from } ?: return@forEach
            when (val kind = view.view.kind) {
                is ViewKind.Section -> marks += cuttingLine(parent, view, kind)
                is ViewKind.Detail -> marks += detailCircle(parent, view, kind)
                else -> Unit
            }
        }
        drawn.dimensions.forEach { marks += dimensionMarks(it) }
        return SheetPicture(drawing.name, width, height, marks)
    }

    fun pdf(drawn: DrawnDrawing, partName: String): String = SheetPdf.write(picture(drawn, partName))

    fun dxf(drawn: DrawnDrawing, partName: String): String = SheetDxf.write(picture(drawn, partName))

    fun svg(drawn: DrawnDrawing, partName: String): String = SheetSvg.write(picture(drawn, partName))

    private fun frame(width: Double, height: Double): SheetMark = SheetMark.Path(
        listOf(Vec2(BINDING, MARGIN), Vec2(width - MARGIN, MARGIN), Vec2(width - MARGIN, height - MARGIN), Vec2(BINDING, height - MARGIN)),
        Layer.SHEET,
        closed = true,
    )

    /**
     * The title block, as ISO 7200 lays one out: four rows of three cells, each a label over what it says, the drawing's
     * name, number and revision; its part, the part's material and the unit lengths are in; its scale, sheet and
     * projection; and who drew and approved it, and when. What the user has not written is left blank.
     */
    private fun titleBlock(drawn: DrawnDrawing, partName: String, width: Double): List<SheetMark> {
        val drawing = drawn.drawing
        val block = drawing.titleBlock
        val right = width - MARGIN
        val left = right - BLOCK_WIDTH
        val rows = listOf(
            listOf("Drawing" to drawing.name, "Number" to block.number, "Revision" to block.revision),
            listOf("Part" to partName, "Material" to block.material, "Lengths" to "mm"),
            listOf(
                "Scale" to (DrawingEvaluator.scaleOf(drawing.scale)?.let(DrawingEvaluator::ratioOf) ?: drawing.scale),
                "Sheet" to "${drawing.size.name} ${if (drawing.landscape) "landscape" else "upright"}",
                "Projection" to if (drawing.projection == ProjectionAngle.FIRST) "first angle" else "third angle",
            ),
            listOf("Drawn by" to block.drawnBy, "Approved by" to block.approvedBy, "Date" to block.date),
        )
        val top = MARGIN + ROW * rows.size
        val box = SheetMark.Path(
            listOf(Vec2(left, MARGIN), Vec2(right, MARGIN), Vec2(right, top), Vec2(left, top)),
            Layer.SHEET,
            closed = true,
        )
        return listOf(box) + rows.reversed().flatMapIndexed { index, row ->
            val bottom = MARGIN + ROW * index
            val across = BLOCK_WIDTH / row.size
            val divider = SheetMark.Path(listOf(Vec2(left, bottom + ROW), Vec2(right, bottom + ROW)), Layer.DIMENSION)
            val splits = (1 until row.size).map { column ->
                SheetMark.Path(listOf(Vec2(left + across * column, bottom), Vec2(left + across * column, bottom + ROW)), Layer.DIMENSION)
            }
            val cells = row.flatMapIndexed { column, (label, value) ->
                val x = left + across * column + PADDING
                listOfNotNull(
                    SheetMark.Text(Vec2(x, bottom + ROW - LABEL_HEIGHT - PADDING), label, LABEL_HEIGHT),
                    value.takeIf { it.isNotBlank() }?.let { SheetMark.Text(Vec2(x, bottom + PADDING), it, VALUE_HEIGHT) },
                )
            }
            listOf(divider) + splits + cells
        }
    }

    private fun lines(view: DrawnView): List<SheetMark> = view.lines.map { line ->
        val layer = when (line.kind) {
            LineKind.VISIBLE -> Layer.VISIBLE
            LineKind.SMOOTH -> Layer.SMOOTH
            LineKind.HIDDEN -> Layer.HIDDEN
        }
        line.arc?.let { SheetMark.Arc(view.onSheet(it.centre), it.radius * view.scale, it.from, it.to, layer) }
            ?: SheetMark.Path(line.points.map(view::onSheet), layer)
    } + listOfNotNull(view.clip?.let { SheetMark.Arc(view.at, it * view.scale, 0.0, TURN, Layer.DIMENSION) })

    /**
     * Thin lines at 45° [HATCH_GAP] apart across each region a section cuts, inside an odd number of its loops; within
     * a detail's circle only.
     */
    private fun hatching(view: DrawnView): List<SheetMark> = view.cuts.flatMap { region ->
        val loops = region.map { loop -> loop.map(view::onSheet) }

        // Turned by -45°, the hatching runs across: each line is a level of v = (y - x) / √2.
        fun level(p: Vec2) = (p.y - p.x) / SQRT2
        fun along(p: Vec2) = (p.y + p.x) / SQRT2
        val levels = loops.flatten().map(::level)
        if (levels.isEmpty()) return@flatMap emptyList()
        val first = ceil(levels.min() / HATCH_GAP).toInt()
        val last = floor(levels.max() / HATCH_GAP).toInt()
        (first..last).flatMap { index ->
            val v = index * HATCH_GAP
            val crossings = loops.flatMap { loop ->
                (loop + loop.first()).zipWithNext().mapNotNull { (a, b) ->
                    val (la, lb) = level(a) to level(b)
                    if ((la <= v) == (lb <= v)) null else along(a + (b - a) * ((v - la) / (lb - la)))
                }
            }.sorted()
            crossings.chunked(2).filter { it.size == 2 }.flatMap { (u0, u1) ->
                val from = Vec2((u0 - v) / SQRT2, (u0 + v) / SQRT2)
                val to = Vec2((u1 - v) / SQRT2, (u1 + v) / SQRT2)
                withinCircle(from, to, view)
            }.map { (from, to) -> SheetMark.Path(listOf(from, to), Layer.HATCHING) }
        }
    }

    /** The piece of the line from [from] to [to] within [view]'s circle, where it is a detail; the whole line otherwise. */
    private fun withinCircle(from: Vec2, to: Vec2, view: DrawnView): List<Pair<Vec2, Vec2>> {
        val radius = (view.clip ?: return listOf(from to to)) * view.scale
        val d = to - from
        val f = from - view.at
        val a = d dot d
        val b = 2 * (f dot d)
        val c = (f dot f) - radius * radius
        val discriminant = b * b - 4 * a * c
        if (a == 0.0 || discriminant <= 0.0) return emptyList()
        val root = sqrt(discriminant)
        val (t0, t1) = max(0.0, (-b - root) / (2 * a)) to min(1.0, (-b + root) / (2 * a))
        return if (t1 > t0) listOf(from + d * t0 to from + d * t1) else emptyList()
    }

    /** The cutting line of [section] across [parent], longer than the view by [LINE_PAST], with arrows the way it is seen and its letter. */
    private fun cuttingLine(parent: DrawnView, section: DrawnView, kind: ViewKind.Section): List<SheetMark> {
        val (low, high) = parent.extent
        val cutAt = parent.onSheet(section.cut?.point ?: return emptyList())
        val (start, end) = when (kind.line) {
            CuttingLine.UPRIGHT -> Vec2(cutAt.x, low.y - LINE_PAST) to Vec2(cutAt.x, high.y + LINE_PAST)
            CuttingLine.ACROSS -> Vec2(low.x - LINE_PAST, cutAt.y) to Vec2(high.x + LINE_PAST, cutAt.y)
        }
        val looking = section.frame.toward.let { Vec2(-(it dot parent.frame.right), -(it dot parent.frame.up)) }
        val run = (end - start) * (1 / (end - start).length)
        val ends = listOf(start to run, end to run * -1.0)
        return listOf(SheetMark.Path(listOf(start, end), Layer.CUT)) + ends.flatMap { (at, inward) ->
            val thick = SheetMark.Path(listOf(at, at + inward * CUT_END), Layer.VISIBLE)
            val tail = at + inward * (CUT_END / 2)
            val tip = tail + looking * ARROW_SHAFT
            listOf(thick, SheetMark.Path(listOf(tail, tip), Layer.DIMENSION), arrow(tip, looking)) +
                SheetMark.Text(tip + looking * LETTER_GAP - Vec2(0.0, TITLE_HEIGHT / 2), kind.label, TITLE_HEIGHT, TextAlign.CENTRE)
        }
    }

    private fun detailCircle(parent: DrawnView, detail: DrawnView, kind: ViewKind.Detail): List<SheetMark> {
        val centre = parent.onSheet(Vec2(kind.centre.x, kind.centre.y))
        val radius = (detail.clip ?: 0.0) * parent.scale
        val corner = centre + Vec2(1.0, 1.0) * (radius / SQRT2 + LETTER_GAP)
        return listOf(
            SheetMark.Arc(centre, radius, 0.0, TURN, Layer.DIMENSION),
            SheetMark.Text(corner, kind.label, TITLE_HEIGHT, TextAlign.LEFT),
        )
    }

    internal fun dimensionMarks(drawn: DrawnDimension): List<SheetMark> = when (drawn) {
        is DrawnDimension.Linear -> linear(drawn)
        is DrawnDimension.Round -> round(drawn)
    }

    /**
     * A distance: extension lines from what it measures to a dimension line [DrawingDimension.offset] off to the left of
     * the way from its first point to its second, arrows at both ends, and its value above the line, slid
     * [DrawingDimension.slide] along it from its middle.
     */
    private fun linear(drawn: DrawnDimension.Linear): List<SheetMark> {
        val line = LinearPlace.of(drawn)
        val (a, b) = drawn.from to drawn.to
        val outward = if (drawn.dimension.offset >= 0) 1.0 else -1.0
        fun extension(from: Vec2, to: Vec2): SheetMark? {
            val run = to - from
            if (run.length <= EXTENSION_GAP) return null
            val unit = run * (1 / run.length)
            return SheetMark.Path(listOf(from + unit * EXTENSION_GAP, to + line.side * (outward * EXTENSION_PAST)), Layer.DIMENSION)
        }
        val angle = readable(atan2(line.direction.y, line.direction.x))
        val up = Vec2(-sin(angle), cos(angle))
        // A value slid past an end has the line carried on out to it.
        val past = listOf(line.start, line.end, line.text).sortedBy { it dot line.direction }
        return listOfNotNull(
            extension(a, line.start),
            extension(b, line.end),
            SheetMark.Path(listOf(past.first(), past.last()), Layer.DIMENSION),
            arrow(line.start, line.direction * -1.0),
            arrow(line.end, line.direction),
            SheetMark.Text(line.text + up * TEXT_GAP, drawn.text, TEXT_HEIGHT, TextAlign.CENTRE, angle, Layer.DIMENSION),
        )
    }

    /**
     * A radius from the centre out to the circle, or a diameter across it, at [LEADER_ANGLE] turned by
     * [DrawingDimension.turn], its arrows on the circle, and on [DrawingDimension.offset] past it a shelf with its value.
     */
    private fun round(drawn: DrawnDimension.Round): List<SheetMark> {
        val leader = LeaderPlace.of(drawn)
        val way = leader.way
        val rim = drawn.centre + way * drawn.radius
        val start = if (drawn.diameter) drawn.centre - way * drawn.radius else drawn.centre
        val shelfEnd = leader.bend + Vec2(leader.shelf * SHELF, 0.0)
        return listOfNotNull(
            SheetMark.Path(listOf(start, leader.bend, shelfEnd), Layer.DIMENSION),
            arrow(rim, way),
            if (drawn.diameter) arrow(start, way * -1.0) else null,
            SheetMark.Text(leader.text + Vec2(0.0, TEXT_GAP), drawn.text, TEXT_HEIGHT, TextAlign.CENTRE, layer = Layer.DIMENSION),
        )
    }

    /** Where [drawn]'s value stands on the sheet: what is grabbed to drag it. */
    fun valueAt(drawn: DrawnDimension): Vec2 = when (drawn) {
        is DrawnDimension.Linear -> LinearPlace.of(drawn).text
        is DrawnDimension.Round -> LeaderPlace.of(drawn).text
    } + Vec2(0.0, TEXT_GAP + TEXT_HEIGHT / 2)

    /** [drawn]'s dimension with its value dragged to [to] on the sheet: off and along its line, or round its circle. */
    fun dragged(drawn: DrawnDimension, to: Vec2): DrawingDimension {
        val dimension = drawn.dimension
        val at = to - Vec2(0.0, TEXT_GAP + TEXT_HEIGHT / 2)
        return when (drawn) {
            is DrawnDimension.Linear -> {
                val line = LinearPlace.of(drawn)
                val level = at dot line.side
                val (low, high) = listOf(drawn.from dot line.side, drawn.to dot line.side).let { it.min() to it.max() }
                // Between what it measures the line stays on the side it stood, against them.
                val offset = when {
                    level >= high -> level - high
                    level <= low -> level - low
                    else -> dimension.offset
                }
                dimension.copy(offset = offset, slide = (at - line.middle) dot line.direction)
            }
            is DrawnDimension.Round -> {
                // The shelf runs on away from the circle, so the bend stands half a shelf back towards it.
                val shelf = if (at.x >= drawn.centre.x) 1.0 else -1.0
                val out = at - Vec2(shelf * SHELF / 2, 0.0) - drawn.centre
                dimension.copy(offset = max(out.length - drawn.radius, ARROW_LENGTH), turn = atan2(out.y, out.x) - LEADER_ANGLE)
            }
        }
    }

    /** A distance's line as it stands: from [start] to [end] along the unit [direction], [side] square to it, its value at [text]. */
    private class LinearPlace(val start: Vec2, val end: Vec2, val direction: Vec2, val side: Vec2, val middle: Vec2, val text: Vec2) {
        companion object {
            fun of(drawn: DrawnDimension.Linear): LinearPlace {
                val side = Vec2(-drawn.along.y, drawn.along.x)
                val offset = drawn.dimension.offset
                val (a, b) = drawn.from to drawn.to
                val level = if (offset >= 0) max(a dot side, b dot side) + offset else min(a dot side, b dot side) + offset
                val (start, end) = a + side * (level - (a dot side)) to b + side * (level - (b dot side))
                val direction = (end - start).let { if (it.length > 0.0) it * (1 / it.length) else drawn.along }
                val middle = (start + end) * HALF
                return LinearPlace(start, end, direction, side, middle, middle + direction * drawn.dimension.slide)
            }
        }
    }

    /** A radius or diameter's leader: out along the unit [way] to [bend], its shelf on to the right or, [shelf] -1, the left, its value at [text]. */
    private class LeaderPlace(val way: Vec2, val bend: Vec2, val shelf: Double, val text: Vec2) {
        companion object {
            fun of(drawn: DrawnDimension.Round): LeaderPlace {
                val angle = LEADER_ANGLE + drawn.dimension.turn
                val way = Vec2(cos(angle), sin(angle))
                val bend = drawn.centre + way * (drawn.radius + drawn.dimension.offset)
                val shelf = if (way.x >= 0) 1.0 else -1.0
                return LeaderPlace(way, bend, shelf, bend + Vec2(shelf * SHELF / 2, 0.0))
            }
        }
    }

    /** A filled arrowhead with its tip at [tip], pointing along the unit [way]. */
    private fun arrow(tip: Vec2, way: Vec2): SheetMark {
        val back = tip - way * ARROW_LENGTH
        val side = Vec2(-way.y, way.x) * (ARROW_WIDTH / 2)
        return SheetMark.Fill(listOf(tip, back + side, back - side), Layer.DIMENSION)
    }

    /** [angle] turned a half turn where text along it would read upside down. */
    private fun readable(angle: Double): Double = when {
        angle > PI / 2 + SLACK -> angle - PI
        angle <= -PI / 2 + SLACK -> angle + PI
        else -> angle
    }.let { if (abs(it) < SLACK) 0.0 else it }

    private const val MARGIN = 10.0
    private const val BINDING = 20.0

    // ISO 7200's title block is at most 180 mm wide, as an A4 sheet's frame stood upright is.
    private const val BLOCK_WIDTH = 180.0
    private const val ROW = 10.0
    private const val PADDING = 1.5
    private const val LABEL_HEIGHT = 2.0
    private const val VALUE_HEIGHT = 3.5
    private const val TITLE_HEIGHT = 5.0
    private const val TITLE_GAP = 8.0
    private const val TEXT_HEIGHT = 3.5
    private const val TEXT_GAP = 1.0
    private const val HATCH_GAP = 2.5
    private const val LINE_PAST = 8.0
    private const val CUT_END = 6.0
    private const val ARROW_SHAFT = 6.0
    private const val LETTER_GAP = 4.0
    private const val ARROW_LENGTH = 3.0
    private const val ARROW_WIDTH = 1.0
    private const val EXTENSION_GAP = 1.0
    private const val EXTENSION_PAST = 2.0
    private const val SHELF = 12.0
    private const val LEADER_ANGLE = PI / 4
    private const val HALF = 0.5
    private const val SLACK = 1e-9
    private const val TURN = 2 * PI
    private val SQRT2 = sqrt(2.0)
}
