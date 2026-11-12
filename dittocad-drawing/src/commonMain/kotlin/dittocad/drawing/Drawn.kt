package dittocad.drawing

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.DimensionId
import dittocad.model.document.Drawing
import dittocad.model.document.DrawingDimension
import dittocad.model.document.DrawingView
import dittocad.model.document.ViewId

/**
 * What is wrong with a drawing, in the user's words: what, on which view or dimension, why where it is known, and
 * what would fix it.
 */
data class DrawingProblem(val said: String, val view: ViewId? = null, val dimension: DimensionId? = null, val fix: String? = null)

/**
 * How a view sees the part and where it stands: in [frame], about [middle], the point of the part at its middle, at
 * [scale], with that middle at [at] on the sheet.
 */
data class ViewPlace(val frame: ViewFrame, val middle: Vec3, val scale: Double, val at: Vec2) {
    fun onSheet(seen: Vec2): Vec2 = at + seen * scale

    fun onSheet(point: Vec3): Vec2 = onSheet(frame.seen(point, middle))
}

/** Where a section cuts: through [point], taking away the part on the side [away] points to. */
data class Cut(val point: Vec3, val away: Vec3)

/**
 * A view as made from the part: what it is, where it stands, and what it shows, its lines and cut regions in
 * millimetres of the part across and up from its middle. A detail shows only what lies within [clip] of its middle.
 * [title] is written under it, where it has one; a section's [cut] is where it cuts.
 */
class DrawnView(
    val view: DrawingView,
    val place: ViewPlace,
    val shown: Projected,
    val clip: Double? = null,
    val title: String? = null,
    val cut: Cut? = null,
) {
    val frame: ViewFrame get() = place.frame
    val middle: Vec3 get() = place.middle
    val scale: Double get() = place.scale
    val at: Vec2 get() = place.at
    val lines: List<ViewLine> get() = shown.lines
    val cuts: List<List<List<Vec2>>> get() = shown.cuts

    fun onSheet(seen: Vec2): Vec2 = place.onSheet(seen)

    fun onSheet(point: Vec3): Vec2 = place.onSheet(point)

    /** The corners of the box it takes on the sheet: a detail's circle's, else its lines', or its middle alone where it has none. */
    val extent: Pair<Vec2, Vec2> by lazy {
        val circle = clip?.let { radius -> listOf(at - Vec2(radius, radius) * scale, at + Vec2(radius, radius) * scale) }
        val points = circle ?: lines.flatMap { it.points }.map(::onSheet).ifEmpty { listOf(at) }
        Vec2(points.minOf { it.x }, points.minOf { it.y }) to Vec2(points.maxOf { it.x }, points.maxOf { it.y })
    }
}

/** A dimension as measured on the part as it is now: its [value] in millimetres, written as [text]. */
sealed interface DrawnDimension {
    val dimension: DrawingDimension
    val value: Double
    val text: String

    /** A distance between [from] and [to] on the sheet, measured along the unit [along] on the sheet. */
    data class Linear(
        override val dimension: DrawingDimension,
        val from: Vec2,
        val to: Vec2,
        val along: Vec2,
        override val value: Double,
        override val text: String,
    ) : DrawnDimension

    /** A round edge's radius or diameter, the circle about [centre] of [radius] on the sheet. */
    data class Round(
        override val dimension: DrawingDimension,
        val centre: Vec2,
        val radius: Double,
        val diameter: Boolean,
        override val value: Double,
        override val text: String,
    ) : DrawnDimension
}

/** A drawing as made from its part: its views, its dimensions, and what could not be made, why and how to fix it. */
class DrawnDrawing(
    val drawing: Drawing,
    val views: List<DrawnView>,
    val dimensions: List<DrawnDimension>,
    val problems: List<DrawingProblem>,
)
