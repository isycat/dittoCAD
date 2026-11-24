package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3

/**
 * The point at [u] and [v] and its derivatives along u and v, as [Surface.point] and [Surface.derivatives] give them,
 * written into [into] as nine numbers ([Framed]): what an integral over the surface reads at each of many points, with
 * no vector left. A B-spline writes them from its sums as it works them out.
 */
fun Surface.framed(u: Double, v: Double, into: DoubleArray) {
    if (this is BSplineSurface) return framed(u, v, into)
    val uv = Vec2(u, v)
    val (du, dv) = derivatives(uv)
    into.put(Framed.POINT, point(uv)).put(Framed.ALONG_U, du).put(Framed.ALONG_V, dv)
}

/** Where [Surface.framed] writes each vector's x, y and z: the point, then the derivative along u, then along v. */
object Framed {
    const val POINT = 0
    const val ALONG_U = 3
    const val ALONG_V = 6
    const val SIZE = 9
}

/** Writes [v]'s x, y and z from [at]. */
internal fun DoubleArray.put(at: Int, v: Vec3): DoubleArray = apply {
    this[at] = v.x
    this[at + 1] = v.y
    this[at + 2] = v.z
}
