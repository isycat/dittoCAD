package dittocad.drawing

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/** The box round [points]. */
internal fun boxOf(points: List<Vec3>): Aabb = points.drop(1).fold(Aabb(points[0], points[0]), Aabb::including)

/** The eight corners of [box]. */
internal fun corners(box: Aabb): List<Vec3> = listOf(box.minX, box.maxX).flatMap { x ->
    listOf(box.minY, box.maxY).flatMap { y -> listOf(box.minZ, box.maxZ).map { z -> Vec3(x, y, z) } }
}

/** A box in a view, across and up from where the part's origin is seen, and the nearest the reader what it holds comes. */
internal class SeenBox(val low: Vec2, val high: Vec2, val nearest: Double) {
    fun covers(at: Vec2): Boolean = at.x in low.x..high.x && at.y in low.y..high.y

    infix fun overlaps(other: SeenBox): Boolean =
        low.x <= other.high.x && other.low.x <= high.x && low.y <= other.high.y && other.low.y <= high.y

    companion object {
        /** [box] as [frame] sees it, from its corners. */
        fun of(box: Aabb, frame: ViewFrame): SeenBox {
            val corners = corners(box)
            val seen = corners.map { frame.seen(it, Vec3.ZERO) }
            return SeenBox(
                Vec2(
                    seen.minOf {
                        it.x
                    },
                    seen.minOf { it.y },
                ),
                Vec2(seen.maxOf { it.x }, seen.maxOf { it.y }),
                corners.maxOf(frame::depth),
            )
        }
    }
}

/**
 * [faces], each of a solid where it stands and carried as the solid is, as they may hide what lies behind them in
 * [frame], each filed in the cells of a grid over the view its box covers.
 */
internal class Occluders(private val faces: List<Pair<Face, SeenSolid>>, private val frame: ViewFrame, private val tolerance: Tolerance) {
    private val boxes = faces.map { (face, on) ->
        SeenBox.of(on.motion?.let { at -> boxOf(corners(face.bounds).map(at::point)) } ?: face.bounds, frame)
    }
    private val low = Vec2(boxes.minOfOrNull { it.low.x } ?: 0.0, boxes.minOfOrNull { it.low.y } ?: 0.0)
    private val high = Vec2(boxes.maxOfOrNull { it.high.x } ?: 0.0, boxes.maxOfOrNull { it.high.y } ?: 0.0)
    private val cell = max(max(high.x - low.x, high.y - low.y) / max(1, sqrt(faces.size.toDouble()).toInt()), MIN_CELL)
    private val columns = floor((high.x - low.x) / cell).toInt() + 1
    private val rows = floor((high.y - low.y) / cell).toInt() + 1
    private val cells: Array<IntArray> = Array(columns * rows) { ArrayList<Int>() }.also { lists ->
        boxes.forEachIndexed { index, box ->
            for (row in rowOf(box.low.y)..rowOf(box.high.y)) {
                for (column in columnOf(box.low.x)..columnOf(box.high.x)) lists[row * columns + column] += index
            }
        }
    }.map { it.toIntArray() }.toTypedArray()

    /** How many faces were asked whether they hide a point. */
    var tests = 0L
        private set

    private fun columnOf(x: Double) = floor((x - low.x) / cell).toInt().coerceIn(0, columns - 1)

    private fun rowOf(y: Double) = floor((y - low.y) / cell).toInt().coerceIn(0, rows - 1)

    /**
     * Whether a face lies between [point] and the reader: the line from it towards the reader passes through the face,
     * inside its edges, having left the face's surface by more than [CLEAR] tolerances on the way, so neither a face the
     * point lies on nor one the line only grazes there hides it.
     */
    fun hides(point: Vec3): Boolean {
        if (faces.isEmpty()) return false
        val at = frame.seen(point, Vec3.ZERO)
        val depth = frame.depth(point)
        val clear = tolerance.linear * CLEAR
        return cells[rowOf(at.y) * columns + columnOf(at.x)].any { index ->
            val box = boxes[index]
            val (face, on) = faces[index]
            if (box.nearest <= depth || !box.covers(at)) return@any false
            tests++
            // Asked where the face's solid stands: a motion keeps every distance along the ray.
            val ray = Line(on.back(point), on.backAlong(frame.toward))
            curveSurfaceContact(ray, clear, box.nearest - depth + tolerance.linear, face.surface, tolerance).parameters.any { t ->
                t > clear && abs(face.surface.signedDistance(ray.point(t / 2))) > clear &&
                    face.locate(ray.point(t), tolerance) == Containment.INSIDE
            }
        }
    }

    private companion object {
        const val MIN_CELL = 1e-6

        /** How many tolerances from a point a face must be met for it to hide the point, not merely to pass through it. */
        const val CLEAR = 10.0
    }
}
