package dittocad.drawing

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.model.document.CuttingLine
import dittocad.model.document.ViewDirection
import dittocad.model.document.ViewSide

/**
 * How a view sees the part: [right] across the paper, [up] up it, and [toward] out of the paper at the reader, each a
 * unit vector of the part's and each square to the others, `right × up = toward`. A view looks along -[toward].
 */
data class ViewFrame(val right: Vec3, val up: Vec3, val toward: Vec3) {
    /** Where [point] of the part lies in the view, across and up from [middle] in millimetres of the part. */
    fun seen(point: Vec3, middle: Vec3): Vec2 = (point - middle).let { Vec2(it dot right, it dot up) }

    /** How near the reader [point] is: larger is nearer. */
    fun depth(point: Vec3): Double = point dot toward

    /** The view the part turned a quarter towards [side] shows: seen from that side of this view. */
    fun projected(side: ViewSide): ViewFrame = when (side) {
        ViewSide.RIGHT -> ViewFrame(-toward, up, right)
        ViewSide.LEFT -> ViewFrame(toward, up, -right)
        ViewSide.ABOVE -> ViewFrame(right, -toward, up)
        ViewSide.BELOW -> ViewFrame(right, toward, -up)
    }

    /**
     * The view square to a cut along [line] across this view: an upright line is seen from the left, the part to its
     * right kept, and a line across from below, the part above it kept; [flipped] looks from the other side.
     */
    fun sectioned(line: CuttingLine, flipped: Boolean): ViewFrame = projected(sideOf(line, flipped))

    companion object {
        fun of(direction: ViewDirection): ViewFrame = when (direction) {
            ViewDirection.FRONT -> ViewFrame(Vec3.X, Vec3.Z, -Vec3.Y)
            ViewDirection.BACK -> ViewFrame(-Vec3.X, Vec3.Z, Vec3.Y)
            ViewDirection.TOP -> ViewFrame(Vec3.X, Vec3.Y, Vec3.Z)
            ViewDirection.BOTTOM -> ViewFrame(Vec3.X, -Vec3.Y, -Vec3.Z)
            ViewDirection.LEFT -> ViewFrame(-Vec3.Y, Vec3.Z, -Vec3.X)
            ViewDirection.RIGHT -> ViewFrame(Vec3.Y, Vec3.Z, Vec3.X)
            ViewDirection.ISOMETRIC -> {
                val toward = Vec3(1.0, -1.0, 1.0).normalized()
                val up = (Vec3.Z - toward * (Vec3.Z dot toward)).normalized()
                ViewFrame(up cross toward, up, toward)
            }
        }

        /** The side a section along [line] is seen from, as a projected view of the view the line is drawn on. */
        fun sideOf(line: CuttingLine, flipped: Boolean): ViewSide = when (line) {
            CuttingLine.UPRIGHT -> if (flipped) ViewSide.RIGHT else ViewSide.LEFT
            CuttingLine.ACROSS -> if (flipped) ViewSide.ABOVE else ViewSide.BELOW
        }
    }
}
