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

/**
 * Each thread's own place to work out a surface's second derivatives for [BSplineSurface.distanceBendAlong]: read before
 * that thread next asks, and an array for each was made at every step of every point a trace found.
 */
internal val bendScratch = perThread { DoubleArray(CurvedAt.SIZE) }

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

/**
 * The form along [along] of the second derivatives of the signed distance, at a point [distance] off a surface along
 * its unit [normal] where its derivatives are [curved] ([CurvedAt]): the surface's turn seen from that point, the
 * normal's own turn over the distance taken out, as [BSplineSurface.distanceHessian] works it with matrices.
 */
internal fun distanceBendAlong(curved: DoubleArray, normal: Vec3, distance: Double, along: Vec3): Double {
    val a = dot(curved, CurvedAt.ALONG_U, CurvedAt.ALONG_U)
    val b = dot(curved, CurvedAt.ALONG_U, CurvedAt.ALONG_V)
    val d = dot(curved, CurvedAt.ALONG_V, CurvedAt.ALONG_V)
    val e = along(curved, CurvedAt.UU, normal)
    val f = along(curved, CurvedAt.UV, normal)
    val h = along(curved, CurvedAt.VV, normal)
    // The first form's inverse.
    val det = a * d - b * b
    val ia = d / det
    val ib = -b / det
    val ic = -b / det
    val id = a / det
    // The surface's turn: that inverse, times the second form, times -1.
    val ta = (ia * e + ib * f) * -1.0
    val tb = (ia * f + ib * h) * -1.0
    val tc = (ic * e + id * f) * -1.0
    val td = (ic * f + id * h) * -1.0
    // One and the turn over the distance, inverted.
    val ga = 1.0 + ta * distance
    val gb = tb * distance
    val gc = tc * distance
    val gd = 1.0 + td * distance
    val gdet = ga * gd - gb * gc
    val ja = gd / gdet
    val jb = -gb / gdet
    val jc = -gc / gdet
    val jd = ga / gdet
    // The turn seen from the point: the turn, times that, times the first form's inverse.
    val ma = ta * ja + tb * jc
    val mb = ta * jb + tb * jd
    val mc = tc * ja + td * jc
    val md = tc * jb + td * jd
    val sa = ma * ia + mb * ic
    val sb = ma * ib + mb * id
    val sc = mc * ia + md * ic
    val sd = mc * ib + md * id
    val u = along(curved, CurvedAt.ALONG_U, along)
    val v = along(curved, CurvedAt.ALONG_V, along)
    return sa * u * u + (sb + sc) * u * v + sd * v * v
}

private fun dot(at: DoubleArray, one: Int, other: Int): Double =
    at[one] * at[other] + at[one + 1] * at[other + 1] + at[one + 2] * at[other + 2]

private fun along(at: DoubleArray, from: Int, v: Vec3): Double = at[from] * v.x + at[from + 1] * v.y + at[from + 2] * v.z
