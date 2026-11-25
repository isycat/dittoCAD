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
    is Cylinder -> {
        val offset = p - frame.origin
        val (along, across) = (offset dot frame.x) to (offset dot frame.y)
        val out = hypot(along, across)
        if (out > 0.0) (frame.x * along + frame.y * across) / out else null
    }
    is Torus -> {
        val offset = p - frame.origin
        val (along, across) = (offset dot frame.x) to (offset dot frame.y)
        val out = hypot(along, across)
        val (beyond, up) = (out - major) to (offset dot frame.z)
        val off = hypot(beyond, up)
        if (out > 0.0 && off > 0.0) (frame.x * along + frame.y * across) * (beyond / (out * off)) + frame.z * (up / off) else null
    }
    else -> null
}
