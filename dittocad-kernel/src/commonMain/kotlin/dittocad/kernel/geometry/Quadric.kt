package dittocad.kernel.geometry

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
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

/** What a cylinder's lines see of another quadric: its discriminant, the two roots on each line, and the point midway. */
private class Ruling(
    val discriminant: Harmonic,
    val at: (Double, Double) -> Vec3,
    val deepest: (Double) -> Vec3,
    val shallow: (Double, Tolerance) -> Boolean,
)

private fun cylinderRuling(a: Cylinder, b: Cylinder, normal: Vec3): Ruling {
    val sine = normal.length
    val across = normal / sine
    val along = b.frame.z cross across
    val delta = a.frame.origin - b.frame.origin
    fun projected(axis: Vec3) = Harmonic(delta dot axis, a.radius * (a.frame.x dot axis), a.radius * (a.frame.y dot axis))
    val gap = projected(across)
    val start = projected(along)
    // In the plane across b the squared distance to its axis is gap² + (start + height * sine)².
    val discriminant = Harmonic(b.radius * b.radius) - (gap product gap)
    val deepest = { t: Double -> a.point(Vec2(t, -start(t) / sine)) }
    val at = { t: Double, side: Double ->
        a.point(Vec2(t, (side * sqrt(max(0.0, discriminant(t))) - start(t)) / sine))
    }
    return Ruling(discriminant, at, deepest) { t, within -> abs(abs(gap(t)) - b.radius) <= within.linear }
}

private fun quadricRuling(cylinder: Cylinder, other: Surface, about: (Vec3) -> Quadric): Ruling {
    val q1 = cylinder.frame.x * cylinder.radius
    val q2 = cylinder.frame.y * cylinder.radius
    val w = cylinder.frame.z
    val base = about(cylinder.frame.origin)
    val mw = base.m(w)
    val a = w dot mw
    // A nonzero crossing angle can still have a cosine that rounds to one.
    if (other is Cylinder && (a <= 0.0 || abs(w dot other.frame.z) >= 1.0)) {
        return cylinderRuling(cylinder, other, w cross other.frame.z)
    }
    val level = -(base.b dot w) / a
    val quadric = about(cylinder.frame.origin + w * level)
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
    val at = { theta: Double, sign: Double -> cylinder.point(Vec2(theta, level + height(theta, sign))) }
    val deepest = { theta: Double -> cylinder.point(Vec2(theta, level - beta(theta) / a)) }
    return Ruling(discriminant, at, deepest) { t, within -> abs(other.signedDistance(deepest(t))) <= within.linear }
}

/** The cylinder as a quadric about [origin]: the squared distance from its axis less its squared radius. */
internal fun Cylinder.quadric(origin: Vec3): Quadric {
    val axis = frame.z
    val across = { v: Vec3 -> v - axis * (v dot axis) }
    val centre = frame.origin - origin
    return Quadric(across, -across(centre), (centre dot across(centre)) - radius * radius)
}

/**
 * The cone as a quadric about [origin]: the squared distance from its axis less its squared radius at that height, on
 * both nappes.
 */
internal fun Cone.quadric(origin: Vec3): Quadric {
    val axis = frame.z
    val steep = 1.0 + slope * slope
    val m = { v: Vec3 -> v - axis * ((v dot axis) * steep) }
    val centre = frame.origin - origin
    val mc = m(centre)
    return Quadric(m, -mc - axis * (radius * slope), (centre dot mc) + 2 * radius * slope * (centre dot axis) - radius * radius)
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
 *
 * The quadric is taken [about] the level of the axis where β has no constant part, the level the curve lies about: D is
 * the same about any level, but about one a distance L off it is the difference of two numbers the size of L², and
 * whether surfaces made to touch are found to touch would turn on that difference's last digits.
 */
internal fun rulingBranches(
    cylinder: Cylinder,
    other: Surface,
    about: (Vec3) -> Quadric,
    tolerance: Tolerance,
    keep: (Vec3) -> Boolean = { true },
): SurfaceIntersection.Curves {
    val ruling = quadricRuling(cylinder, other, about)
    val branches = { within: Tolerance ->
        val turns = Turns(ruling.discriminant, cylinder.radius, within) { ruling.shallow(it, within) }
        val turned = Turned(ruling.discriminant, turns.touches, turns.crossings, cylinder.radius)
        turningBranches(Meeting(cylinder, other), turned, ruling.at, ruling.deepest, keep)
    }
    // Surfaces that pass deeper into each other than rounding leaves them, though no deeper than a loose file's tolerance,
    // touch at no point a branch could leave: where none can be followed from there, the curve is the one they cross in.
    val found = outcomeOf { branches(tolerance) }
    return if (found is Outcome.Failed && tolerance.linear > Tolerance.DEFAULT.linear) branches(Tolerance.DEFAULT) else found.orFail()
}

/**
 * The one closed branch where a cylinder meets another cylinder or a cone that passes nearest [near], traced alone
 * along the cylinder's lines without tracing the pair's other branch. Null for any other pair, for pairs with a closed
 * form, or where the two surfaces touch.
 */
internal fun rulingBranchNear(a: Surface, b: Surface, near: Vec3, tolerance: Tolerance): IntersectionCurve? = when {
    a is Cylinder && b is Cylinder -> cylinderBranchNear(a, b, near, tolerance)
    a is Cylinder && b is Cone -> cylinderConeBranchNear(a, b, near, tolerance)
    a is Cone && b is Cylinder -> cylinderConeBranchNear(b, a, near, tolerance)
    else -> null
}

private fun cylinderBranchNear(a: Cylinder, b: Cylinder, near: Vec3, tolerance: Tolerance): IntersectionCurve? {
    val normal = a.frame.z cross b.frame.z
    if (normal.length <= tolerance.angular) return null
    val skew = ((b.frame.origin - a.frame.origin) dot normal) / normal.length
    if (abs(skew) <= tolerance.linear && abs(a.radius - b.radius) <= tolerance.linear) return null
    val (one, other) = if (a.radius <= b.radius) a to b else b to a
    return rulingBranch(one, other, other::quadric, near, tolerance)
}

private fun cylinderConeBranchNear(cylinder: Cylinder, cone: Cone, near: Vec3, tolerance: Tolerance): IntersectionCurve? {
    val coaxial = (cylinder.frame.z cross cone.frame.z).length <= tolerance.angular &&
        ((cone.frame.origin - cylinder.frame.origin) cross cylinder.frame.z).length <= tolerance.linear
    if (coaxial || abs(cone.slope) <= tolerance.angular) return null
    val along = cylinder.frame.z dot cone.frame.z
    val apex = cone.frame.origin - cone.frame.z * (cone.radius / cone.slope)
    val followed = abs(1.0 - (1.0 + cone.slope * cone.slope) * along * along) > tolerance.angular &&
        abs(cylinder.signedDistance(apex)) > tolerance.linear
    val onNappe = { p: Vec3 -> cone.radius + cone.slope * ((p - cone.frame.origin) dot cone.frame.z) > 0.0 }
    return if (followed) rulingBranch(cylinder, cone, cone::quadric, near, tolerance, onNappe) else null
}

private fun rulingBranch(
    cylinder: Cylinder,
    other: Surface,
    about: (Vec3) -> Quadric,
    near: Vec3,
    tolerance: Tolerance,
    keep: (Vec3) -> Boolean = { true },
): IntersectionCurve? {
    val ruling = quadricRuling(cylinder, other, about)
    val angle = cylinder.parameters(near).x
    val branch = { within: Tolerance ->
        val turns = Turns(ruling.discriminant, cylinder.radius, within) { ruling.shallow(it, within) }
        val turned = Turned(ruling.discriminant, turns.touches, turns.crossings, cylinder.radius)
        turningBranchNear(Meeting(cylinder, other), turned, ruling.at, angle, near, keep)
    }
    val found = outcomeOf { branch(tolerance) }
    return if (found is Outcome.Failed && tolerance.linear > Tolerance.DEFAULT.linear) {
        outcomeOf { branch(Tolerance.DEFAULT) }.orNull()
    } else {
        found.orNull()
    }
}

/**
 * The one branch of [meeting] among those [turned] gives that passes nearest [near] at ruling parameter [angle],
 * traced alone without tracing the other branch. Null where the surfaces touch or no non-touching branch exists.
 */
internal fun turningBranchNear(
    meeting: Meeting,
    turned: Turned,
    at: (Double, Double) -> Vec3,
    angle: Double,
    near: Vec3,
    keep: (Vec3) -> Boolean = { true },
): IntersectionCurve? {
    if (turned.touches.isNotEmpty()) return null
    val discriminant = turned.positive
    return if (turned.crossings.isEmpty()) {
        val lowest = discriminant.minima().minOfOrNull(discriminant::invoke) ?: discriminant(0.0)
        if (lowest <= 0.0) {
            null
        } else {
            val sign = if (near.distanceTo(at(angle, 1.0)) <= near.distanceTo(at(angle, -1.0))) 1.0 else -1.0
            if (keep(at(0.0, sign))) {
                TracingWork.rulingRings++
                IntersectionCurve(meeting.first, meeting.second, meeting.trace(0.0..TWO_PI, true) { theta -> at(theta, sign) })
            } else {
                null
            }
        }
    } else {
        loopBranchNear(meeting, turned, at, angle, near, keep)
    }
}

private fun loopBranchNear(
    meeting: Meeting,
    turned: Turned,
    at: (Double, Double) -> Vec3,
    angle: Double,
    near: Vec3,
    keep: (Vec3) -> Boolean = { true },
): IntersectionCurve? {
    val discriminant = turned.positive
    val crossings = turned.crossings
    val (from, to) = crossings.zip(crossings.drop(1) + (crossings.first() + TWO_PI))
        .filter { (start, end) -> discriminant((start + end) / 2) > 0.0 && keep(at((start + end) / 2, 1.0)) }
        .minByOrNull { (start, end) ->
            val mid = (start + end) / 2
            val half = (end - start) / 2
            val clamped = mid + wrapped(angle - mid, -PI, TWO_PI).coerceIn(-half, half)
            minOf(near.distanceTo(at(clamped, 1.0)), near.distanceTo(at(clamped, -1.0)))
        } ?: return null
    val middle = (from + to) / 2
    val half = (to - from) / 2
    val guide = { phi: Double -> at(middle - half * cos(phi), if (sin(phi) >= 0.0) 1.0 else -1.0) }
    TracingWork.rulingRings++
    return IntersectionCurve(meeting.first, meeting.second, meeting.trace(0.0..TWO_PI, true, guide))
}

/**
 * What the lines of one surface, each at an angle, do at another, told by the discriminant [positive] where a line
 * crosses it twice: the angles of its [touches] and [crossings], and the [size] of the surface the lines are of.
 */
internal class Turned(val positive: Harmonic, val touches: List<Double>, val crossings: List<Double>, val size: Double)

/**
 * The branches of [meeting] its lines' turns give: two that go all round where every line crosses twice, a loop
 * between two crossings, and the branches through each touch. [at] is the curve's point on the line at an angle, by
 * the sign of its root; [deepest] the point midway between the two. Only the branches and touches [keep] holds a point
 * of are had: a cone's quadric holds both nappes, and the cone only the one its radius runs on to.
 */
internal fun turningBranches(
    meeting: Meeting,
    turned: Turned,
    at: (Double, Double) -> Vec3,
    deepest: (Double) -> Vec3,
    keep: (Vec3) -> Boolean = { true },
): SurfaceIntersection.Curves {
    val (first, other) = meeting.first to meeting.second
    val (discriminant, touchAngles, crossings) = Triple(turned.positive, turned.touches, turned.crossings)
    val touched = { from: Double, to: Double -> touchAngles.any { wrapped(it, from, TWO_PI) < from + (to - from) } }
    // Without crossings every line crosses twice only where even the lowest D does: any one angle may be where a line
    // touches, D zero there but for rounding.
    val lowest = discriminant.minima().minOfOrNull(discriminant::invoke) ?: discriminant(0.0)
    val plain = when {
        crossings.isEmpty() && (lowest <= 0.0 || touchAngles.isNotEmpty()) -> emptyList()
        crossings.isEmpty() -> listOf(1.0, -1.0).filter { keep(at(0.0, it)) }.map { sign ->
            TracingWork.rulingRings++
            IntersectionCurve(first, other, meeting.trace(0.0..TWO_PI, true) { theta -> at(theta, sign) })
        }
        else -> crossings.zip(crossings.drop(1) + (crossings.first() + TWO_PI))
            .filter { (from, to) -> discriminant((from + to) / 2) > 0.0 && !touched(from, to) && keep(at((from + to) / 2, 1.0)) }
            .map { (from, to) ->
                val middle = (from + to) / 2
                val half = (to - from) / 2
                val guide = { phi: Double -> at(middle - half * cos(phi), if (sin(phi) >= 0.0) 1.0 else -1.0) }
                TracingWork.rulingRings++
                IntersectionCurve(first, other, meeting.trace(0.0..TWO_PI, true, guide))
            }
    }
    if (touchAngles.isEmpty()) return SurfaceIntersection.Curves(plain)
    val touches = touchAngles.map { Touch(first, other, deepest(it)) }.filter { keep(it.point) }
    if (touches.isEmpty()) return SurfaceIntersection.Curves(plain)
    val reached = List(REGION_SAMPLES) { TWO_PI * it / REGION_SAMPLES }.filter { discriminant(it) >= 0.0 }
        .flatMap { listOf(at(it, 1.0), at(it, -1.0)).filter(keep) } + touches.map(Touch::point)
    val box = Aabb.of(reached)
    val margin = Vec3(1.0, 1.0, 1.0) * (box.size.length * REGION_MARGIN + turned.size * REGION_MARGIN)
    val region = Aabb(box.min - margin, box.max + margin)
    return SurfaceIntersection.Curves(plain + touchingBranches(meeting, touches, region), touches.map(Touch::point))
}

/**
 * Where the lines of a cylinder of [radius] touch a quadric, and where they start and stop crossing it, told by the
 * [discriminant] D of the quadric along them: its [touches] and [crossings], as angles. [shallow] says whether the line at
 * an angle passes no deeper into the quadric than the tolerance.
 */
internal class Turns(discriminant: Harmonic, radius: Double, tolerance: Tolerance, shallow: (Double) -> Boolean) {
    private val zeros = discriminant.zeros()

    // Where D comes down to a minimum without reaching zero, the line there passes through the quadric, deepest midway
    // between its two roots. No deeper than the tolerance, the surfaces touch there as nearly as their places are known:
    // rounding pushed one a little way into the other. The depth is what tells, not how far apart the roots lie, which
    // is 2 √(2 R depth) for a quadric of radius R: thousands of times the rounding that caused it.
    private val grazing = discriminant.grazes(shallow).filter { graze ->
        zeros.none { abs(wrapped(it.at - graze, -PI, TWO_PI)) <= SAME_ANGLE }
    }

    // Two crossings with nothing between them but a sliver thinner than the tolerance are one touching point, which
    // rounding in the surfaces' places pulled apart: an arc of the cylinder that wide rises 2 r sin²(width / 4).
    private val simple = zeros.filterNot { it.double }.map { it.at }
    private val slivers = simple.indices.map { it to (it + 1) % simple.size }.filter { (i, j) ->
        val width = wrapped(simple[j] - simple[i], 0.0, TWO_PI)
        i != j && discriminant(simple[i] + width / 2) < 0.0 && sin(width / QUARTER).let { 2 * radius * it * it } <= tolerance.linear
    }

    // Two crossings with a loop between them that passes no deeper than the tolerance are one touching point too: a
    // collet's round written to reach exactly to a hex's flat passed two hundredths of a picometre through it, and the
    // loop between, too slight for any piece of it to be proven to bend little, was traced and refused.
    private val lenses = simple.indices.map { it to (it + 1) % simple.size }.filter { (i, j) ->
        val width = wrapped(simple[j] - simple[i], 0.0, TWO_PI)
        i != j && discriminant(simple[i] + width / 2) > 0.0 && shallow(wrapped(simple[i] + width / 2, 0.0, TWO_PI))
    }

    // A touch is where D is least. A double zero, and a sliver's two ends, are found only to about the square root of
    // D's rounding; the minimum beside it is a plain root of D's rate, found as closely as a crossing is.
    private val minima = discriminant.minima()

    private fun least(angle: Double, within: Double): Double =
        minima.minByOrNull { abs(wrapped(it - angle, -PI, TWO_PI)) }?.takeIf { abs(wrapped(it - angle, -PI, TWO_PI)) <= within } ?: angle

    // A touch found twice, as a double zero and as the minimum beside a sliver both found where D grazes zero, is one: a
    // branch traced from each of its copies came round the same loop again (two crossed cylinders, one inside the
    // other's turn, report 405).
    val touches: List<Double> = (
        zeros.filter { it.double && discriminant.bendAt(it.at) > 0.0 }.map { least(it.at, NEAR_LEAST) } + grazing +
            slivers.map { (i, j) ->
                val half = wrapped(simple[j] - simple[i], 0.0, TWO_PI) / 2
                least(wrapped(simple[i] + half, 0.0, TWO_PI), half)
            } + lenses.map { (i, j) -> wrapped(simple[i] + wrapped(simple[j] - simple[i], 0.0, TWO_PI) / 2, 0.0, TWO_PI) }
        ).fold(emptyList()) { kept, angle -> if (kept.any { abs(wrapped(it - angle, -PI, TWO_PI)) <= SAME_ANGLE }) kept else kept + angle }

    val crossings: List<Double> = simple.filterIndexed { index, _ -> (slivers + lenses).none { (i, j) -> index == i || index == j } }
}

private const val REGION_SAMPLES = 64
private const val QUARTER = 4.0

/** How far from D's minimum a double zero may be found: well over the cube root of D's rounding, where a zero of order three lies. */
private const val NEAR_LEAST = 1e-4

/** Angles this close are one: a minimum found beside a zero is that zero. */
private const val SAME_ANGLE = 1e-6
private const val REGION_MARGIN = 0.25
