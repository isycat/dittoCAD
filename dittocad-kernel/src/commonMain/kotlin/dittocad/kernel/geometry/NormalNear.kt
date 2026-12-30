package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The unit natural normal at the point of the surface nearest [p], told where a surface can without its parameters:
 * a cylinder's and a torus's from the step to [p] from the axis or the core circle, with no angle taken round. It is
 * the normal [Surface.parameters] give, to the last bits; null where a surface has no such rule, or [p] lies on the
 * axis or the core circle.
 */
internal fun Surface.normalNear(p: Vec3): Vec3? = when (this) {
    // Worked as numbers, the one vector made the normal itself: each step of a trace asks it, often of a cylinder.
    is Cylinder -> {
        val x = frame.x
        val y = frame.y
        val ox = p.x - frame.origin.x
        val oy = p.y - frame.origin.y
        val oz = p.z - frame.origin.z
        val along = ox * x.x + oy * x.y + oz * x.z
        val across = ox * y.x + oy * y.y + oz * y.z
        val out = hypot(along, across)
        if (out >
            0.0
        ) {
            Vec3((x.x * along + y.x * across) / out, (x.y * along + y.y * across) / out, (x.z * along + y.z * across) / out)
        } else {
            null
        }
    }
    is Torus -> {
        val x = frame.x
        val y = frame.y
        val z = frame.z
        val ox = p.x - frame.origin.x
        val oy = p.y - frame.origin.y
        val oz = p.z - frame.origin.z
        val along = ox * x.x + oy * x.y + oz * x.z
        val across = ox * y.x + oy * y.y + oz * y.z
        val out = hypot(along, across)
        val beyond = out - major
        val up = ox * z.x + oy * z.y + oz * z.z
        val off = hypot(beyond, up)
        if (out > 0.0 && off > 0.0) {
            val round = beyond / (out * off)
            val rise = up / off
            Vec3(
                (x.x * along + y.x * across) * round + z.x * rise,
                (x.y * along + y.y * across) * round + z.y * rise,
                (x.z * along + y.z * across) * round + z.z * rise,
            )
        } else {
            null
        }
    }
    is Cone -> coneNormalNear(p)
    is Pipe -> if (!varies) pipeNormalNear(p) else null
    else -> null
}

/**
 * A cone's unit normal at its nearest point to [p], given [to] as its three coordinates: the angle round its axis
 * [Cone.parameters] gives, and [Cone.normal] there, each worked a coordinate at a time in the order the vectors' sums
 * take, so to the last bit what they give, with no vector made. Every point a trace finds on a cone asks it.
 */
private inline fun <T> Cone.coneNormal(p: Vec3, to: (Double, Double, Double) -> T): T {
    val x = frame.x
    val y = frame.y
    val z = frame.z
    val ox = p.x - frame.origin.x
    val oy = p.y - frame.origin.y
    val oz = p.z - frame.origin.z
    val u = wrapped(atan2(ox * y.x + oy * y.y + oz * y.z, ox * x.x + oy * x.y + oz * x.z), 0.0, TWO_PI)
    val c = cos(u)
    val s = sin(u)
    val nx = x.x * c + y.x * s - z.x * slope
    val ny = x.y * c + y.y * s - z.y * slope
    val nz = x.z * c + y.z * s - z.z * slope
    val length = sqrt(nx * nx + ny * ny + nz * nz)
    return to(nx / length, ny / length, nz / length)
}

/**
 * [gradient] at [p], written [into] three places from [at]: a cylinder's and a cone's as numbers, with no vector made,
 * to the last bit as [normalNear] gives it. Each step of every point a trace finds over a spline's parameters asks it of the
 * surface met, most often a cylinder.
 */
internal fun Surface.gradientInto(p: Vec3, into: DoubleArray, at: Int) {
    if (this is Cylinder) {
        val ox = p.x - frame.origin.x
        val oy = p.y - frame.origin.y
        val oz = p.z - frame.origin.z
        val x = frame.x
        val y = frame.y
        val along = ox * x.x + oy * x.y + oz * x.z
        val across = ox * y.x + oy * y.y + oz * y.z
        val out = hypot(along, across)
        if (out > 0.0) {
            into[at] = (x.x * along + y.x * across) / out
            into[at + 1] = (x.y * along + y.y * across) / out
            into[at + 2] = (x.z * along + y.z * across) / out
            return
        }
    }
    if (this is Cone) return coneNormalInto(p, into, at)
    into.put(at, gradient(p))
}

// Apart from what asks them, which stay small enough for the compiler to work into their callers whole.
private fun Cone.coneNormalNear(p: Vec3): Vec3 = coneNormal(p) { x, y, z -> Vec3(x, y, z) }

private fun Cone.coneNormalInto(p: Vec3, into: DoubleArray, at: Int) = coneNormal(p) { x, y, z ->
    into[at] = x
    into[at + 1] = y
    into[at + 2] = z
}

private fun Pipe.pipeNormalNear(p: Vec3): Vec3? = pipeNormalAt(spine.parameter(p), p)

internal fun Pipe.pipeNormalAt(u: Double, p: Vec3): Vec3? {
    val offset = p - spine.point(u)
    val velocity = spine.derivative(u)
    val speed = velocity.length
    if (speed == 0.0) return null
    val tangent = velocity / speed
    val square = offset - tangent * (offset dot tangent)
    val length = square.length
    return if (length > 0.0) square / length else null
}
