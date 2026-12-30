package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.sqrt

/**
 * A surface's recent evaluations on each thread: the parameters and the nine numbers ([Framed]) they gave, held in a
 * fixed per-thread table of preallocated arrays so [keeping] never allocates and threads evaluating one surface never
 * contend. Each instance stores only its set index (no reference to its surface), so dead surfaces are collected freely
 * and [forget] clears only this surface's slots on the calling thread.
 */
internal class KeptEvaluations {
    internal val base: Int = run {
        val h = hashCode()
        ((h xor (h ushr halfIntBits)) and evalSetMask) shl 1
    }

    /** This thread's evaluation at [u] and [v], if kept; the parameters compared by IEEE bit identity. */
    fun held(u: Double, v: Double): DoubleArray? = threadEvaluations.get().held(this, u, v)

    /** Where this thread writes its evaluation at [u] and [v], kept from now on without allocating. */
    fun keeping(u: Double, v: Double): DoubleArray = threadEvaluations.get().keeping(this, u, v)

    /** Lets this thread's evaluations of this surface go: what it asks next is evaluated anew. */
    fun forget() = threadEvaluations.get().forget(this)
}

internal fun forgetKeptEvaluations() = threadEvaluations.get().clear()

private val halfIntBits = Int.SIZE_BITS / 2
private val evalSetCount = Int.SIZE_BITS
private val evalSetMask = evalSetCount - 1

private val threadEvaluations = perThread { ThreadEvaluations() }

private class ThreadEvaluations {
    private val slots = Array(evalSetCount * 2) { Evaluations() }
    private var toggle = 0L

    fun held(owner: KeptEvaluations, u: Double, v: Double): DoubleArray? {
        val first = slots[owner.base]
        val second = slots[owner.base + 1]
        return when {
            first.owner === owner -> first.held(u, v)
            second.owner === owner -> second.held(u, v)
            else -> null
        }
    }

    fun keeping(owner: KeptEvaluations, u: Double, v: Double): DoubleArray {
        val first = slots[owner.base]
        val second = slots[owner.base + 1]
        val slot = when {
            first.owner === owner -> first
            second.owner === owner -> second
            first.owner == null -> first
            second.owner == null -> second
            else -> slots[nextWay(owner.base)]
        }
        return slot.keeping(owner, u, v)
    }

    fun forget(owner: KeptEvaluations) {
        slots[owner.base].forget(owner)
        slots[owner.base + 1].forget(owner)
    }

    fun clear() {
        slots.forEach { it.clear() }
        toggle = 0L
    }

    private fun nextWay(base: Int): Int {
        val bit = 1L shl (base ushr 1)
        val second = (toggle and bit) != 0L
        toggle = toggle xor bit
        return if (second) base + 1 else base
    }
}

// Evict both points together so another surface in the same set never halves this one's history.
private class Evaluations {
    var owner: KeptEvaluations? = null
        private set
    private var newest = AtPoint()
    private var older = AtPoint()
    private var both = false

    fun held(u: Double, v: Double): DoubleArray? = newest.held(u, v) ?: if (both) older.held(u, v) else null

    fun keeping(surface: KeptEvaluations, u: Double, v: Double): DoubleArray {
        if (owner === surface) {
            held(u, v)?.let { return it }
            val previous = newest
            newest = older
            older = previous
            both = true
        } else {
            owner = surface
            both = false
        }
        return newest.keeping(u, v)
    }

    fun forget(surface: KeptEvaluations) {
        if (owner === surface) clear()
    }

    fun clear() {
        owner = null
    }
}

private class AtPoint {
    private var uBits = 0L
    private var vBits = 0L
    private val frame = DoubleArray(Framed.SIZE)

    fun held(u: Double, v: Double): DoubleArray? = frame.takeIf { uBits == u.toBits() && vBits == v.toBits() }

    fun keeping(u: Double, v: Double): DoubleArray {
        uBits = u.toBits()
        vBits = v.toBits()
        return frame
    }
}

/** The vector whose x, y and z stand from [at]. */
internal fun DoubleArray.vectorAt(at: Int): Vec3 = Vec3(this[at], this[at + 1], this[at + 2])

internal inline fun <T> DoubleArray.withCross(read: (Double, Double, Double) -> T): T {
    val u = Framed.ALONG_U
    val v = Framed.ALONG_V
    val x = this[u + 1] * this[v + 2] - this[u + 2] * this[v + 1]
    val y = this[u + 2] * this[v] - this[u] * this[v + 2]
    val z = this[u] * this[v + 1] - this[u + 1] * this[v]
    return read(x, y, z)
}

internal fun DoubleArray.unitCross(floor: Double): Vec3? = withCross { x, y, z ->
    val length = sqrt(x * x + y * y + z * z)
    if (length > floor) Vec3(x / length, y / length, z / length) else null
}

private val frameScratch = perThread { DoubleArray(Framed.SIZE) }

/** Evaluates [this] at ([u], [v]) keeping it on this thread, returning the point without making a [Vec2]. */
internal fun BSplineSurface.pointAt(u: Double, v: Double): Vec3 {
    val at = frameScratch.get()
    framed(u, v, at, keep = true)
    return at.vectorAt(Framed.POINT)
}

/** Evaluates [this] at ([u], [v]) keeping it on this thread, returning the unit normal without making a [Vec2]. */
internal fun BSplineSurface.normalAt(u: Double, v: Double): Vec3 {
    val at = frameScratch.get()
    framed(u, v, at, keep = true)
    return at.unitCross(crossFloor) ?: normal(Vec2(u, v))
}

/** The point [distance] along the unit normal at ([u], [v]), avoiding intermediate vectors. */
internal fun BSplineSurface.offsetPointAt(u: Double, v: Double, distance: Double): Vec3 {
    val at = frameScratch.get()
    framed(u, v, at, keep = true)
    val px = at[Framed.POINT]
    val py = at[Framed.POINT + 1]
    val pz = at[Framed.POINT + 2]
    return at.withCross { x, y, z ->
        val length = sqrt(x * x + y * y + z * z)
        if (length > crossFloor) {
            Vec3(px + (x / length) * distance, py + (y / length) * distance, pz + (z / length) * distance)
        } else {
            val n = normal(Vec2(u, v))
            Vec3(px + n.x * distance, py + n.y * distance, pz + n.z * distance)
        }
    }
}

/** Writes the signed distance and unsigned gap from [p] to [this] at [uv] into [into]`[0]` and `[1]`, making no vectors. */
internal fun BSplineSurface.signedAndGapInto(p: Vec3, uv: Vec2, into: DoubleArray) {
    val at = frameScratch.get()
    framed(uv.x, uv.y, at, keep = true)
    val dx = p.x - at[Framed.POINT]
    val dy = p.y - at[Framed.POINT + 1]
    val dz = p.z - at[Framed.POINT + 2]
    into[1] = sqrt(dx * dx + dy * dy + dz * dz)
    into[0] = at.withCross { x, y, z ->
        val length = sqrt(x * x + y * y + z * z)
        if (length > crossFloor) {
            dx * (x / length) + dy * (y / length) + dz * (z / length)
        } else {
            val n = normal(uv)
            dx * n.x + dy * n.y + dz * n.z
        }
    }
}
