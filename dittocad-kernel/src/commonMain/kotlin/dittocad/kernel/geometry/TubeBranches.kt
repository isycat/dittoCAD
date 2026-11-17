package dittocad.kernel.geometry

import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The branches where a plane meets a torus it neither holds the axis of nor lies square to, by a formula along the
 * torus's circles: no cell is searched, however nearly along the torus the plane runs, as a plane a face is moved to
 * beside a fillet does. The circles turn as a cylinder's lines do ([rulingBranches]): where every one crosses the plane
 * twice two branches go all round, and between two that touch it the two crossings close into one loop. A plane
 * nearer square to the axis is met along the tube's circles, each at an angle about the axis; one nearer along the
 * axis along the circles about the axis, each at an angle round the tube: a plane all but holding the axis crosses the
 * tube's circles only over a sliver of the angles about it, where the two crossings cannot be told apart.
 */
internal fun tubeBranches(plane: Plane, torus: Torus, tolerance: Tolerance): SurfaceIntersection.Curves {
    val normal = plane.frame.z
    val rise = normal dot torus.frame.z
    val lean = Harmonic(0.0, normal dot torus.frame.x, normal dot torus.frame.y)
    val off = plane.signedDistance(torus.frame.origin)
    val lines = if (rise * rise > HALF) aboutTheAxis(torus, lean, rise, off) else roundTheTube(plane, torus, rise, off)
    val size = if (rise * rise > HALF) torus.major else torus.minor
    val (discriminant, at, deepest) = lines
    val turns = Turns(discriminant, size, tolerance) { abs(plane.signedDistance(deepest(it))) <= tolerance.linear }
    return turningBranches(Meeting(plane, torus), Turned(discriminant, turns.touches, turns.crossings, size), at, deepest)
}

/**
 * The tube's circle at the angle θ about the axis lies `a(θ) cos v + b sin v - c(θ)` off the plane at its own angle v:
 * the curve is `v = ψ ± acos(c / r)` with `ψ = atan2(b, a)` and `r² = a² + b²`, wherever `r² - c²` is positive.
 */
private fun aboutTheAxis(torus: Torus, lean: Harmonic, rise: Double, off: Double): Lines {
    val a = lean * torus.minor
    val b = rise * torus.minor
    val c = Harmonic(-off) - lean * torus.major
    val discriminant = (a product a) + Harmonic(b * b) - (c product c)
    val facing = { theta: Double -> atan2(b, a(theta)) }
    val spread = { theta: Double -> acos((c(theta) / hypot(a(theta), b)).coerceIn(-1.0, 1.0)) }
    val at = { theta: Double, sign: Double -> torus.point(Vec2(theta, facing(theta) + sign * spread(theta))) }
    val deepest = { theta: Double -> torus.point(Vec2(theta, facing(theta) + if (c(theta) < 0.0) PI else 0.0)) }
    return Triple(discriminant, at, deepest)
}

/**
 * The circle about the axis at the angle v round the tube, of radius `ρ(v) = major + minor cos v`, lies
 * `l ρ(v) cos(θ - θ₀) - c(v)` off the plane at the angle θ about the axis, l the plane's lean from square to the axis
 * and θ₀ the way it leans: the curve is `θ = θ₀ ± acos(c / (l ρ))`, wherever `l² ρ² - c²` is positive.
 */
private fun roundTheTube(plane: Plane, torus: Torus, rise: Double, off: Double): Lines {
    val (leanX, leanY) = (plane.frame.z dot torus.frame.x) to (plane.frame.z dot torus.frame.y)
    val reach = Harmonic(torus.major, torus.minor) * hypot(leanX, leanY)
    val c = Harmonic(-off, 0.0, -rise * torus.minor)
    val discriminant = (reach product reach) - (c product c)
    val towards = atan2(leanY, leanX)
    val spread = { v: Double -> acos((c(v) / reach(v)).coerceIn(-1.0, 1.0)) }
    val at = { v: Double, sign: Double -> torus.point(Vec2(towards + sign * spread(v), v)) }
    val deepest = { v: Double -> torus.point(Vec2(towards + if (c(v) * reach(v) < 0.0) PI else 0.0, v)) }
    return Triple(discriminant, at, deepest)
}

/** Where the circles cross the plane twice, the curve's point on the circle at an angle by its root's sign, and the point midway. */
private typealias Lines = Triple<Harmonic, (Double, Double) -> Vec3, (Double) -> Vec3>

private const val HALF = 0.5
