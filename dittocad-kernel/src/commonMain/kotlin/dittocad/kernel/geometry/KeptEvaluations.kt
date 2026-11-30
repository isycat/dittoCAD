package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.sqrt

/**
 * A surface's last evaluation on each thread: the parameters and the nine numbers ([Framed]) they gave, rewritten in
 * place. A new one for every evaluation was a tenth of what a collision search left behind it (MiniSB, 2026-11-24). Each is
 * written and read only by the thread that made it ([evaluatingThread]); another thread asking makes its own.
 */
internal class KeptEvaluations {
    private var last: KeptEvaluation? = null

    /** This thread's evaluation at [u] and [v], if that is the last it kept; the parameters compared as numbers are equal. */
    fun held(u: Double, v: Double): DoubleArray? {
        val kept = last?.takeIf { it.owner === evaluatingThread() } ?: return null
        return kept.framed.takeIf { kept.holds && kept.u.compareTo(u) == 0 && kept.v.compareTo(v) == 0 }
    }

    /** Where this thread writes its evaluation at [u] and [v], kept from now on as that one. */
    fun keeping(u: Double, v: Double): DoubleArray {
        val thread = evaluatingThread()
        val kept = last?.takeIf { it.owner === thread } ?: KeptEvaluation(thread).also { last = it }
        kept.u = u
        kept.v = v
        kept.holds = true
        return kept.framed
    }

    /** Lets this thread's evaluation go: what it asks next is evaluated anew. */
    fun forget() {
        last?.takeIf { it.owner === evaluatingThread() }?.holds = false
    }
}

private class KeptEvaluation(val owner: Any) {
    var u = 0.0
    var v = 0.0
    var holds = false
    val framed = DoubleArray(Framed.SIZE)
}

/** The vector whose x, y and z stand from [at]. */
internal fun DoubleArray.vectorAt(at: Int): Vec3 = Vec3(this[at], this[at + 1], this[at + 2])

/**
 * The unit normal of the derivatives [Framed] numbers hold, crossed, as [Vec3.cross] and [Vec3.normalized] give it, with
 * no vector made on the way; or none where they cross to no longer than [floor].
 */
internal fun DoubleArray.unitCross(floor: Double): Vec3? {
    val u = Framed.ALONG_U
    val v = Framed.ALONG_V
    val x = this[u + 1] * this[v + 2] - this[u + 2] * this[v + 1]
    val y = this[u + 2] * this[v] - this[u] * this[v + 2]
    val z = this[u] * this[v + 1] - this[u + 1] * this[v]
    val length = sqrt(x * x + y * y + z * z)
    return if (length > floor) Vec3(x / length, y / length, z / length) else null
}
