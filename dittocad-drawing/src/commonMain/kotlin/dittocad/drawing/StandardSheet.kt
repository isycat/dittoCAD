package dittocad.drawing

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.Drawing
import dittocad.model.document.ProjectionAngle
import dittocad.model.document.SheetPoint
import dittocad.model.document.ViewDirection
import dittocad.model.document.ViewKind
import dittocad.model.document.ViewSide

/**
 * Where views go on a sheet before the user moves them: a new drawing's front, top and side views and an isometric one
 * at the largest standard scale they fit at, and a new view beside the view it is made from, on the side its
 * projection puts it.
 */
object StandardSheet {
    /** The scales a drawing is given, largest first: those ISO 5455 recommends. */
    val SCALES = listOf("10:1", "5:1", "2:1", "1:1", "1:2", "1:5", "1:10", "1:20", "1:50", "1:100", "1:200", "1:500", "1:1000")

    /**
     * [drawing] with a front view, the views from above and from the side placed as its projection has them, and an
     * isometric view in the corner left over, for a part whose volumes lie in [box], at the largest of [SCALES] at which
     * all of them fit inside the frame and clear of the title block.
     */
    fun laidOut(drawing: Drawing, box: Aabb): Drawing {
        val (width, height) = drawing.sheet.let { it.first - SIDES to it.second - TOP_AND_FOOT - BLOCK }
        val size = box.max - box.min
        val (across, deep, high) = Triple(size.x, size.y, size.z)
        val iso = sizeOf(box, ViewFrame.of(ViewDirection.ISOMETRIC), 1.0)
        // Two columns, the front view's as wide as the part across, the other as wide as the side or isometric view.
        val other = maxOf(deep, iso.x)
        val first = drawing.projection == ProjectionAngle.FIRST
        // Two rows: the front view's as high as the part, the other as high as the view from above or the isometric one.
        val (upper, lower) = if (first) high to maxOf(deep, iso.y) else maxOf(deep, iso.y) to high
        val fits = { scale: Double -> scale * (across + other) + 3 * GAP <= width && scale * (upper + lower) + 3 * GAP <= height }
        val ratio = SCALES.firstOrNull { DrawingEvaluator.scaleOf(it)?.let(fits) == true } ?: SCALES.last()
        val scale = checkNotNull(DrawingEvaluator.scaleOf(ratio))
        val left = FRAME_LEFT + GAP + across * scale / 2
        val right = FRAME_LEFT + 2 * GAP + across * scale + other * scale / 2
        val top = drawing.sheet.second - FRAME - GAP - upper * scale / 2
        val bottom = top - upper * scale / 2 - GAP - lower * scale / 2
        val (frontRow, otherRow) = if (first) top to bottom else bottom to top
        val (withFront, front) = drawing.copy(scale = ratio).addingView(ViewKind.Base(ViewDirection.FRONT), SheetPoint(left, frontRow))
        val side = if (first) ViewSide.LEFT else ViewSide.RIGHT
        return withFront
            .addingView(ViewKind.Projected(front, ViewSide.ABOVE), SheetPoint(left, otherRow)).first
            .addingView(ViewKind.Projected(front, side), SheetPoint(right, frontRow)).first
            .addingView(ViewKind.Base(ViewDirection.ISOMETRIC), SheetPoint(right, otherRow)).first
    }

    /**
     * Where a view seen from [side] of [from] goes on a drawing projected by [projection]: beside it, clear of it by
     * [GAP], on the side the projection puts it: in first angle a view from the left stands on the right.
     */
    fun beside(from: DrawnView, side: ViewSide, projection: ProjectionAngle, size: Vec2): SheetPoint {
        val (low, high) = from.extent
        val placed = if (projection == ProjectionAngle.FIRST) side else opposite(side)
        return when (placed) {
            ViewSide.LEFT -> SheetPoint(high.x + GAP + size.x / 2, from.at.y)
            ViewSide.RIGHT -> SheetPoint(low.x - GAP - size.x / 2, from.at.y)
            ViewSide.ABOVE -> SheetPoint(from.at.x, low.y - GAP - size.y / 2)
            ViewSide.BELOW -> SheetPoint(from.at.x, high.y + GAP + size.y / 2)
        }
    }

    /** How large, on paper, a view in [frame] at [scale] draws a part whose volumes lie in [box]. */
    fun sizeOf(box: Aabb, frame: ViewFrame, scale: Double): Vec2 {
        val corners = listOf(box.min.x, box.max.x).flatMap { x ->
            listOf(box.min.y, box.max.y).flatMap { y -> listOf(box.min.z, box.max.z).map { z -> frame.seen(Vec3(x, y, z), Vec3.ZERO) } }
        }
        return Vec2(corners.maxOf { it.x } - corners.minOf { it.x }, corners.maxOf { it.y } - corners.minOf { it.y }) * scale
    }

    /** The first letter from A that no section or detail of [drawing] is labelled with. */
    fun nextLabel(drawing: Drawing): String {
        val taken = drawing.views.mapNotNull {
            when (val kind = it.kind) {
                is ViewKind.Section -> kind.label
                is ViewKind.Detail -> kind.label
                else -> null
            }
        }.toSet()
        return generateSequence('A') { it + 1 }.map(Char::toString).first { it !in taken }
    }

    private fun opposite(side: ViewSide): ViewSide = when (side) {
        ViewSide.LEFT -> ViewSide.RIGHT
        ViewSide.RIGHT -> ViewSide.LEFT
        ViewSide.ABOVE -> ViewSide.BELOW
        ViewSide.BELOW -> ViewSide.ABOVE
    }

    /** How far apart views stand, and from the frame, in millimetres of paper. */
    const val GAP = 20.0
    private const val FRAME = 10.0
    private const val FRAME_LEFT = 20.0
    private const val SIDES = 30
    private const val TOP_AND_FOOT = 20
    private const val BLOCK = 40
}
