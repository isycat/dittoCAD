package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.cos
import kotlin.math.sin

/**
 * The point at [u] and [v] and its derivatives along u and v, as [Surface.point] and [Surface.derivatives] give them,
 * written into [into] as nine numbers ([Framed]): what an integral over the surface reads at each of many points, with
 * no vector left. A B-spline and each analytic surface writes them directly as it works them out.
 */
fun Surface.framed(u: Double, v: Double, into: DoubleArray) {
    when (this) {
        is BSplineSurface -> framed(u, v, into)
        is OffsetSurface -> framedInto(u, v, into)
        is Plane -> framedPlane(u, v, into)
        is Cylinder -> framedCylinder(u, v, into)
        is Cone -> framedCone(u, v, into)
        is Sphere -> framedSphere(u, v, into)
        is Torus -> framedTorus(u, v, into)
        else -> {
            val uv = Vec2(u, v)
            val (du, dv) = derivatives(uv)
            into.put(Framed.POINT, point(uv)).put(Framed.ALONG_U, du).put(Framed.ALONG_V, dv)
        }
    }
}

private fun Plane.framedPlane(u: Double, v: Double, into: DoubleArray) {
    val o = frame.origin
    val x = frame.x
    val y = frame.y
    into.put(Framed.POINT, o.x + x.x * u + y.x * v, o.y + x.y * u + y.y * v, o.z + x.z * u + y.z * v)
    into.put(Framed.ALONG_U, x)
    into.put(Framed.ALONG_V, y)
}

private fun Cylinder.framedCylinder(u: Double, v: Double, into: DoubleArray) {
    val c = cos(u)
    val s = sin(u)
    val o = frame.origin
    val x = frame.x
    val y = frame.y
    val z = frame.z
    into.put(
        Framed.POINT,
        o.x + (x.x * c + y.x * s) * radius + z.x * v,
        o.y + (x.y * c + y.y * s) * radius + z.y * v,
        o.z + (x.z * c + y.z * s) * radius + z.z * v,
    )
    into.put(Framed.ALONG_U, (y.x * c - x.x * s) * radius, (y.y * c - x.y * s) * radius, (y.z * c - x.z * s) * radius)
    into.put(Framed.ALONG_V, z)
}

private fun Cone.framedCone(u: Double, v: Double, into: DoubleArray) {
    val c = cos(u)
    val s = sin(u)
    val r = radius + slope * v
    val o = frame.origin
    val x = frame.x
    val y = frame.y
    val z = frame.z
    val ax = x.x * c + y.x * s
    val ay = x.y * c + y.y * s
    val az = x.z * c + y.z * s
    into.put(Framed.POINT, o.x + ax * r + z.x * v, o.y + ay * r + z.y * v, o.z + az * r + z.z * v)
    into.put(Framed.ALONG_U, (y.x * c - x.x * s) * r, (y.y * c - x.y * s) * r, (y.z * c - x.z * s) * r)
    into.put(Framed.ALONG_V, ax * slope + z.x, ay * slope + z.y, az * slope + z.z)
}

private fun Sphere.framedSphere(u: Double, v: Double, into: DoubleArray) {
    val c = cos(u)
    val s = sin(u)
    val cv = cos(v)
    val sv = sin(v)
    val o = frame.origin
    val x = frame.x
    val y = frame.y
    val z = frame.z
    val ax = x.x * c + y.x * s
    val ay = x.y * c + y.y * s
    val az = x.z * c + y.z * s
    val ring = radius * cv
    into.put(
        Framed.POINT,
        o.x + (ax * cv + z.x * sv) * radius,
        o.y + (ay * cv + z.y * sv) * radius,
        o.z + (az * cv + z.z * sv) * radius,
    )
    into.put(Framed.ALONG_U, (y.x * c - x.x * s) * ring, (y.y * c - x.y * s) * ring, (y.z * c - x.z * s) * ring)
    into.put(Framed.ALONG_V, (z.x * cv - ax * sv) * radius, (z.y * cv - ay * sv) * radius, (z.z * cv - az * sv) * radius)
}

private fun Torus.framedTorus(u: Double, v: Double, into: DoubleArray) {
    val c = cos(u)
    val s = sin(u)
    val cv = cos(v)
    val sv = sin(v)
    val o = frame.origin
    val x = frame.x
    val y = frame.y
    val z = frame.z
    val ax = x.x * c + y.x * s
    val ay = x.y * c + y.y * s
    val az = x.z * c + y.z * s
    val ring = major + minor * cv
    into.put(
        Framed.POINT,
        o.x + ax * major + (ax * cv + z.x * sv) * minor,
        o.y + ay * major + (ay * cv + z.y * sv) * minor,
        o.z + az * major + (az * cv + z.z * sv) * minor,
    )
    into.put(Framed.ALONG_U, (y.x * c - x.x * s) * ring, (y.y * c - x.y * s) * ring, (y.z * c - x.z * s) * ring)
    into.put(Framed.ALONG_V, (z.x * cv - ax * sv) * minor, (z.y * cv - ay * sv) * minor, (z.z * cv - az * sv) * minor)
}

/** Writes [x], [y] and [z] from [at]. */
private fun DoubleArray.put(at: Int, x: Double, y: Double, z: Double) {
    this[at] = x
    this[at + 1] = y
    this[at + 2] = z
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
