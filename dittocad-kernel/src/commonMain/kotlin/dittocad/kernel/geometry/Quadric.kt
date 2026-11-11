package dittocad.kernel.geometry

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** A quadric `pᵀMp + 2 bᵀp + c = 0` in coordinates about some origin, M symmetric and given by its action. */
internal class Quadric(val m: (Vec3) -> Vec3, val b: Vec3, val c: Double)

/** The cylinder as a quadric about [origin]: the squared distance from its axis less its squared radius. */
internal fun Cylinder.quadric(origin: Vec3): Quadric {
    val axis = frame.z
    val across = { v: Vec3 -> v - axis * (v dot axis) }
    val centre = frame.origin - origin
    return Quadric(across, -across(centre), (centre dot across(centre)) - radius * radius)
}

/** The sphere as a quadric about [origin]. */
internal fun Sphere.quadric(origin: Vec3): Quadric {
    val centre = frame.origin - origin
    return Quadric({ it }, -centre, (centre dot centre) - radius * radius)
}

/**
 * The branches where a cylinder meets a quadric that every line of the cylinder crosses in a proper quadratic: along the
 * line at angle θ, at height h, the quadric's value is `a h² + 2 β(θ) h + γ(θ)`, so the curve is `h = (-β ± √D) / a` with
 * `D = β² - aγ`, a harmonic of degree two. Where D is positive all round, two branches circle the cylinder; between two
 * of its zeros, the turning points where a line touches the quadric, the two roots close into one loop. A loop runs
 * with `θ = m - w cos φ` over the span `m ± w` and the root's sign that of `sin φ`, so its parameter is smooth through
 * the turning points.
 */
internal fun rulingBranches(cylinder: Cylinder, other: Surface, quadric: Quadric, tolerance: Tolerance): SurfaceIntersection.Curves {
    val q1 = cylinder.frame.x * cylinder.radius
    val q2 = cylinder.frame.y * cylinder.radius
    val w = cylinder.frame.z
    val mw = quadric.m(w)
    val a = w dot mw
    val beta = Harmonic(quadric.b dot w, mw dot q1, mw dot q2)
    val (m1, m2) = quadric.m(q1) to quadric.m(q2)
    val gamma = Harmonic(
        quadric.c + ((q1 dot m1) + (q2 dot m2)) / 2,
        2 * (quadric.b dot q1),
        2 * (quadric.b dot q2),
        ((q1 dot m1) - (q2 dot m2)) / 2,
        q1 dot m2,
    )
    val discriminant = (beta product beta) - gamma * a
    val height = { theta: Double, sign: Double -> (-beta(theta) + sign * sqrt(max(0.0, discriminant(theta)))) / a }
    val at = { theta: Double, sign: Double -> cylinder.point(Vec2(theta, height(theta, sign))) }
    val meeting = Meeting(cylinder, other)
    val zeros = discriminant.zeros()
    // The two roots at an angle lie 2 √D / a apart: where that comes within the tolerance without reaching zero, they touch.
    val grazing = discriminant.grazes((a * tolerance.linear / 2).let { it * it }).filter { graze ->
        zeros.none {
            abs(wrapped(it.at - graze, -PI, TWO_PI)) <=
                SAME_ANGLE
        }
    }
    // Two crossings with nothing between them but a sliver thinner than the tolerance are one touching point, which
    // rounding in the surfaces' places pushed through: an arc of the cylinder that wide rises 2 r sin²(width / 4).
    val simple = zeros.filterNot { it.double }.map { it.at }
    val slivers = simple.indices.map { it to (it + 1) % simple.size }.filter { (i, j) ->
        val width = wrapped(simple[j] - simple[i], 0.0, TWO_PI)
        i != j && discriminant(simple[i] + width / 2) < 0.0 &&
            sin(width / QUARTER).let { 2 * cylinder.radius * it * it } <= tolerance.linear
    }
    val touchAngles = zeros.filter { it.double && discriminant.bendAt(it.at) > 0.0 }.map { it.at } + grazing +
        slivers.map { (i, j) -> wrapped(simple[i] + wrapped(simple[j] - simple[i], 0.0, TWO_PI) / 2, 0.0, TWO_PI) }
    val crossings = simple.filterIndexed { index, _ -> slivers.none { (i, j) -> index == i || index == j } }
    val touched = { from: Double, to: Double -> touchAngles.any { wrapped(it, from, TWO_PI) < from + (to - from) } }
    val plain = when {
        crossings.isEmpty() && (discriminant(0.0) <= 0.0 || touchAngles.isNotEmpty()) -> emptyList()
        crossings.isEmpty() -> listOf(1.0, -1.0).map { sign ->
            IntersectionCurve(cylinder, other, meeting.trace(0.0..TWO_PI, true) { theta -> at(theta, sign) })
        }
        else -> crossings.zip(crossings.drop(1) + (crossings.first() + TWO_PI))
            .filter { (from, to) -> discriminant((from + to) / 2) > 0.0 && !touched(from, to) }
            .map { (from, to) ->
                val middle = (from + to) / 2
                val half = (to - from) / 2
                val guide = { phi: Double -> at(middle - half * cos(phi), if (sin(phi) >= 0.0) 1.0 else -1.0) }
                IntersectionCurve(cylinder, other, meeting.trace(0.0..TWO_PI, true, guide))
            }
    }
    if (touchAngles.isEmpty()) return SurfaceIntersection.Curves(plain)
    val touches = touchAngles.map { Touch(cylinder, other, cylinder.point(Vec2(it, -beta(it) / a))) }
    val reached = List(REGION_SAMPLES) { TWO_PI * it / REGION_SAMPLES }.filter { discriminant(it) >= 0.0 }
        .flatMap { listOf(at(it, 1.0), at(it, -1.0)) } + touches.map(Touch::point)
    val box = Aabb.of(reached)
    val margin = Vec3(1.0, 1.0, 1.0) * (box.size.length * REGION_MARGIN + cylinder.radius * REGION_MARGIN)
    val region = Aabb(box.min - margin, box.max + margin)
    return SurfaceIntersection.Curves(plain + touchingBranches(meeting, touches, region), touches.map(Touch::point))
}

private const val REGION_SAMPLES = 64
private const val QUARTER = 4.0

/** Angles this close are one: a minimum found beside a zero is that zero. */
private const val SAME_ANGLE = 1e-6
private const val REGION_MARGIN = 0.25
