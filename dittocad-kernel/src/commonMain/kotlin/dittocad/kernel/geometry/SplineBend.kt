package dittocad.kernel.geometry

import dittocad.kernel.math.Matrix3
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3

/**
 * How a B-spline surface bends at a point: its derivatives [du] and [dv] there and how its unit normal turns, as the
 * matrix [turn] taking a step along the surface, in parts of du and dv, to the normal's change in the same parts.
 */
private class SplineBend(val point: Vec3, val du: Vec3, val dv: Vec3, val normal: Vec3, val metric: Matrix2, val turn: Matrix2)

/**
 * The normal turns against the surface's bend towards it (Weingarten). Where a side of the net is one point the
 * derivatives cross to nothing: the normal is the one the surface comes to there, and its turn has no bound.
 */
private fun BSplineSurface.bendAt(uv: Vec2, beforeU: Boolean = false, beforeV: Boolean = false): SplineBend =
    curved(uv, beforeU, beforeV).let { at ->
        val cross = at.du cross at.dv
        val length = cross.length
        val normal = if (length > crossFloor()) cross / length else normal(uv)
        val metric = Matrix2(at.du dot at.du, at.du dot at.dv, at.du dot at.dv, at.dv dot at.dv)
        val second = Matrix2(at.duu dot normal, at.duv dot normal, at.duv dot normal, at.dvv dot normal)
        SplineBend(at.point, at.du, at.dv, normal, metric, metric.inverse() * second * -1.0)
    }

/**
 * The second derivatives of the signed distance at [p]: how the normal at the nearest point turns as [p] moves.
 * A step of [p] is a step along the surface and the normal's own turn over the distance besides, so the turn seen
 * from [p] is the surface's own with that taken out.
 */
internal fun BSplineSurface.distanceHessian(
    p: Vec3,
    beforeU: Boolean = false,
    beforeV: Boolean = false,
    uv: Vec2 = parameters(p),
): Matrix3 {
    val at = bendAt(uv, beforeU, beforeV)
    val distance = (p - at.point) dot at.normal
    val seen = at.turn * (Matrix2.IDENTITY + at.turn * distance).inverse() * at.metric.inverse()
    return Matrix3.outer(at.du, at.du) * seen[0, 0] +
        Matrix3.outer(at.du, at.dv) * seen[0, 1] +
        Matrix3.outer(at.dv, at.du) * seen[1, 0] +
        Matrix3.outer(at.dv, at.dv) * seen[1, 1]
}
