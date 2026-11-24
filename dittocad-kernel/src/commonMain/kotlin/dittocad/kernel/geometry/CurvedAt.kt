package dittocad.kernel.geometry

import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Where a B-spline surface writes each vector's x, y and z as it works out its second derivatives number by number
 * ([BSplineSurface.curved]): the point, its derivatives, then its second derivatives.
 */
internal object CurvedAt {
    const val POINT = 0
    const val ALONG_U = 3
    const val ALONG_V = 6
    const val UU = 9
    const val UV = 12
    const val VV = 15
    const val SIZE = 18
}

/** The point, derivatives and second derivatives [at] holds ([CurvedAt]). */
internal fun curvedOf(at: DoubleArray): BSplineSurface.Curved = BSplineSurface.Curved(
    at.vectorAt(CurvedAt.POINT),
    at.vectorAt(CurvedAt.ALONG_U),
    at.vectorAt(CurvedAt.ALONG_V),
    at.vectorAt(CurvedAt.UU),
    at.vectorAt(CurvedAt.UV),
    at.vectorAt(CurvedAt.VV),
)

/**
 * The larger of the two principal curvatures where a surface's derivatives are [curved] ([CurvedAt]) and its unit
 * normal is [normal], whichever way each bends: the normal turns against the surface's bend towards it (Weingarten).
 * Worked number by number, as the matrices of the first and second forms work it: a surface's bends are read at
 * every point of its spread, and each made a dozen vectors and five matrices.
 */
internal fun largestCurvature(curved: DoubleArray, normal: Vec3): Double {
    val a = dot(curved, CurvedAt.ALONG_U, CurvedAt.ALONG_U)
    val b = dot(curved, CurvedAt.ALONG_U, CurvedAt.ALONG_V)
    val d = dot(curved, CurvedAt.ALONG_V, CurvedAt.ALONG_V)
    val e = along(curved, CurvedAt.UU, normal)
    val f = along(curved, CurvedAt.UV, normal)
    val h = along(curved, CurvedAt.VV, normal)
    // The first form's inverse, times the second, times -1.
    val det = a * d - b * b
    val ia = d / det
    val ib = -b / det
    val ic = -b / det
    val id = a / det
    val ta = (ia * e + ib * f) * -1.0
    val tb = (ia * f + ib * h) * -1.0
    val tc = (ic * e + id * f) * -1.0
    val td = (ic * f + id * h) * -1.0
    val mean = (ta + td) / 2.0
    return abs(mean) + sqrt(maxOf(0.0, mean * mean - (ta * td - tb * tc)))
}

private fun dot(at: DoubleArray, one: Int, other: Int): Double =
    at[one] * at[other] + at[one + 1] * at[other + 1] + at[one + 2] * at[other + 2]

private fun along(at: DoubleArray, from: Int, v: Vec3): Double = at[from] * v.x + at[from + 1] * v.y + at[from + 2] * v.z
