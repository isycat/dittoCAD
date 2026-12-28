package dittocad.model.evaluation

import dittocad.code.Solid
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Across
import dittocad.model.document.Axis
import kotlin.math.abs
import kotlin.math.floor

/**
 * How a pattern repeats a volume, whether a pattern feature or a script's `pattern` asks: the same steps, the same count
 * and the same adding together, so the window and scripts make the same copies.
 */
internal object Repeats {
    const val MAX_COPIES = Solid.Pattern.MAX_COUNT

    const val FULL_TURN = 2 * kotlin.math.PI

    /** Whether [count] is what a pattern may hold with its source: a whole number from 2 to [MAX_COPIES]. */
    fun isCount(count: Double): Boolean = count == floor(count) && count >= 2.0 && count <= MAX_COPIES

    /** The moves of copies 2 to [count] from the source, each [spacing] further along [direction] than the last. */
    fun along(direction: Vec3, spacing: Double, count: Int): List<Transform> {
        val step = direction * spacing
        return (1 until count).map { Transform.translation(step * it.toDouble()) }
    }

    /**
     * The turns of copies 2 to [count] from the source about [axis] through [point]: round a whole turn, [turn] within
     * [angular] of one, the copies share it evenly; over less, the last lands at its end.
     */
    fun around(axis: Vec3, point: Vec3, turn: Double, count: Int, angular: Double): List<Transform> {
        val whole = abs(abs(turn) - FULL_TURN) <= angular
        val step = if (whole) turn / count else turn / (count - 1)
        return (1 until count).map { Transform.rotation(axis, step * it, point) }
    }

    fun alongPath(path: SweepPath, distance: Double?, count: Int, follows: Boolean, linear: Double): List<Transform> {
        val reach = distance ?: path.length
        val closed = path.start.distanceTo(path.pieces.last().end) <= linear
        val step = if (distance == null && closed) reach / count else reach / (count - 1)
        return path.motions((1 until count).map { step * it }, follows)
    }

    /**
     * The moves of every copy of a pattern: [row], the moves of a row's copies from the source, then where it goes
     * [across], its rows in all, each its spacing further along its axis than the last, the source's own place and its
     * row's copies each moved so; its numbers read by [measures]. More rows than [MAX_COPIES] leave room for, or rows
     * not counted in whole numbers, are refused.
     */
    fun grid(row: List<Transform>, across: Across?, count: Int, measures: Measures): List<Transform> {
        across ?: return row
        val most = MAX_COPIES / count
        val rows = measures.number(across.count, "count across")
        if (rows != floor(rows) || rows < 1.0 || rows > most) {
            measures.refuse(
                Problem(
                    "the count across '${across.count}' is not a whole number from 1 to $most",
                    remedy = "count the rows, so that $count in a row by the rows make no more than $MAX_COPIES",
                ),
            )
        }
        val step = AXES.getValue(across.axis) * measures.length(across.spacing, "spacing across")
        return row + (1 until rows.toInt()).flatMap { index ->
            val shift = Transform.translation(step * index.toDouble())
            listOf(shift) + row.map { shift after it }
        }
    }

    /**
     * [bodies] added together by [add] in pairs, then pairs of those: each adding meets a body no bigger than its share,
     * where adding each to all before it would make a ring of overlapping copies cost the square of their count.
     */
    fun added(bodies: List<Body>, add: (Body, Body) -> Body): Body =
        bodies.singleOrNull() ?: added(bodies.chunked(2).map { pair -> pair.reduce(add) }, add)
}

/** The axes a pattern's directions name. */
private val AXES = mapOf(Axis.X to Vec3.X, Axis.Y to Vec3.Y, Axis.Z to Vec3.Z)

/** How a computation reads the numbers it is given, each written as an expression, [what] naming it when it fails. */
internal interface Measures {
    fun length(expression: String, what: String): Double

    fun angle(expression: String, what: String): Double

    fun number(expression: String, what: String): Double

    /** Stops the computation, the feature failing with [problem]. */
    fun refuse(problem: Problem): Nothing
}
