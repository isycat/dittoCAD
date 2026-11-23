package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.Direction
import kotlin.math.ceil
import kotlin.math.max

/**
 * Where an extrusion without end in [direction] from [frame] starts along the frame's normal, and its signed distance
 * from there, in whole millimetres: reaching past everything in [box], the box all the bodies lie in together, by at
 * least [PAST], so its ends meet none. It reads of the bodies only how far they reach together, and that in whole
 * millimetres, so most changes to any of them leave it as it is ([Watched.measured]).
 */
internal fun unbounded(frame: Frame, direction: Direction, box: Aabb?): Pair<Long, Long> {
    fun past(along: Vec3) = ceil(max(0.0, box?.reachAlong(frame.origin, along) ?: 0.0) + PAST).toLong()
    return when (direction) {
        Direction.ALONG -> 0L to past(frame.z)
        Direction.AGAINST -> 0L to -past(-frame.z)
        Direction.BOTH -> -past(-frame.z) to past(-frame.z) + past(frame.z)
    }
}

// How far past the last body an extrusion without end runs, in millimetres.
private const val PAST = 1.0

/** The box [bodies] lie in together; null of none. */
internal fun boxOf(bodies: Collection<Body>): Aabb? = Reach().also { reach -> bodies.forEach(reach::add) }.box { bodies }

/**
 * The box all the volumes of a scope lie in together, kept as they come, change and go, so asking how far they reach
 * looks at none of them while none that reaches furthest goes: each side of the box counts the volumes that reach it,
 * and the box is found anew from them all only when a side has lost its last. A volume's own box is measured only when
 * the box is asked for: a file's volumes are measured edge by edge, and most scopes never ask.
 */
internal class Reach {
    private val least = DoubleArray(AXES)
    private val most = DoubleArray(AXES)
    private val atLeast = IntArray(AXES)
    private val atMost = IntArray(AXES)
    private var count = 0
    private var lost = false
    private var box: Aabb? = null

    /** The volumes come since the box was last asked for, not yet measured. */
    private val coming = ArrayList<Body>()

    /** [body] is one of them now. */
    fun add(body: Body) {
        box = null
        if (!lost) coming += body
    }

    private fun counted(body: Body) {
        val (low, high) = body.bounds.let { it.min.list() to it.max.list() }
        for (axis in 0 until AXES) {
            if (count == 0 || low[axis] < least[axis]) {
                least[axis] = low[axis]
                atLeast[axis] = 1
            } else if (low[axis] == least[axis]) {
                atLeast[axis]++
            }
            if (count == 0 || high[axis] > most[axis]) {
                most[axis] = high[axis]
                atMost[axis] = 1
            } else if (high[axis] == most[axis]) {
                atMost[axis]++
            }
        }
        count++
    }

    /** [body], one of them till now, is no longer. */
    fun remove(body: Body) {
        box = null
        if (lost) return
        val waiting = coming.indexOfLast { it === body }
        if (waiting >= 0) {
            coming.removeAt(waiting)
            return
        }
        val (low, high) = body.bounds.let { it.min.list() to it.max.list() }
        count--
        var emptied = false
        for (axis in 0 until AXES) {
            if (low[axis] == least[axis] && --atLeast[axis] == 0) emptied = true
            if (high[axis] == most[axis] && --atMost[axis] == 0) emptied = true
        }
        lost = emptied && count > 0
        if (lost) coming.clear()
    }

    /** The box they lie in together, found anew from [all] of them where a side lost its last; null of none. */
    fun box(all: () -> Collection<Body>): Aabb? {
        if (lost) {
            lost = false
            count = 0
            coming.clear()
            all().forEach(::counted)
        }
        coming.forEach(::counted)
        coming.clear()
        if (count == 0) return null
        return box ?: Aabb(Vec3(least[0], least[1], least[2]), Vec3(most[0], most[1], most[2])).also { box = it }
    }

    private fun Vec3.list() = doubleArrayOf(x, y, z)

    private companion object {
        const val AXES = 3
    }
}
