package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.hypot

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
    else -> null
}

/**
 * [gradient] at [p], written [into] three places from [at]: a cylinder's as numbers, with no vector made, to the last
 * bit as [normalNear] gives it. Each step of every point a trace finds over a spline's parameters asks it of the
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
    into.put(at, gradient(p))
}
