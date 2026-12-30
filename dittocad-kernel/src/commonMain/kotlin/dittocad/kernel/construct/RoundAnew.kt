package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Parabola
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.bending
import dittocad.kernel.geometry.checkOffsetFits
import dittocad.kernel.geometry.eitherWay
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2

/**
 * A round beside a face moved that cannot be carried whole, the faces it runs between along its length no longer
 * lying as they did to each other: the fillet between a plate's top and a countersink, the round root between a
 * tooth's flanks, the round end of a slot between its walls. It is made anew between the two where they then lie.
 */
internal interface RoundAnew {
    val face: FaceName

    /** Whether the round runs smoothly into [face] along its length, along a line the move makes anew. */
    fun touches(face: Face): Boolean

    /** The round with each face it runs between lying where [placing] says. */
    fun made(placing: Placing): Made

    /** Where a move puts the faces a round runs between. */
    interface Placing {
        fun surfaceOf(face: Face): Surface

        fun turned(face: Face): Boolean = false

        /** How far the point of [face] nearest [p] goes: no way for a face that stays. */
        fun gone(face: Face, p: Vec3): Vec3

        /** Where the faces made so far put the corner at [vertex]; null where they do not say. */
        fun cornerAt(vertex: Vertex): Vec3? = null
    }

    /** A round made anew. */
    interface Made {
        val surface: Surface

        /** The cylinder, torus or other surface [surface] is, where it is written as a B-spline to face its way. */
        val standsFor: Surface get() = surface

        /** Whether [surface] faces the other way from the round as it was: its face then holds the body on its other side. */
        val turned: Boolean get() = false

        /** How far the point of the round nearest [p] goes with it. */
        fun gone(p: Vec3): Vec3

        /** How far the round's middle goes along its outward normal, to first order. */
        val distance: Double

        /**
         * Where the round touches [on], a face it runs between, at the place along it that [p] lay at: where [beside],
         * the middle line of another round that [p] lies on too, touches its own.
         */
        fun footNear(p: Vec3, on: Surface, beside: Curve? = null): Vec3

        /** The line the round's middle runs along, where it has one of its own: none for a round that fills the way between two walls. */
        val spine: Curve?

        /**
         * [edge]'s curve, where the round ended beside another on its own line, of middle line [beside]: where the two
         * middle lines touch, or at the place along it that it lay at.
         */
        fun section(edge: Edge, beside: Curve?): Curve

        /**
         * The line along the round through [p], a point of it as it lay, as far round its middle line as [p] lay round
         * the old one: where the round is in pieces, the line two of them part along. None where its middle is no line.
         */
        fun ruling(p: Vec3): Line? = null

        /** [edge]'s curve, along which the round touched [beside], where it touches it now that [beside] lies on [on]. */
        fun touching(edge: Edge, beside: Face, on: Surface): Curve
    }

    companion object {
        /**
         * [round] to be made anew between [sides], each the pieces of one face it runs into along its length: a round
         * that fills the whole way between two flat faces ([FullRound]), or one rolled at its radius ([RolledRound]).
         */
        fun of(round: Face, sides: Pair<List<Face>, List<Face>>, tolerance: Tolerance, exact: Boolean = false): RoundAnew {
            val flat = listOf(sides.first, sides.second).map { it.first().surface as? Plane }
            val facing = flat.filterNotNull().takeIf { it.size == 2 }?.let { (a, b) ->
                (a.frame.z cross b.frame.z).length <=
                    tolerance.angular
            }
            return if (round.surface is Cone || (round.surface is Cylinder && facing == true)) {
                FullRound(round, sides, tolerance)
            } else {
                RolledRound(round, sides, tolerance, exact = exact)
            }
        }
    }
}

/**
 * The point of [mine] where [other] touches it, running along it, nearest [near]: on a circle where a line runs along
 * it, the point of the circle whose way is the line's; on a line, the foot of the circle's point so found; and between
 * two circles in one plane, the point of the first on the line through both centres. Of two lines it is the point they
 * cross at, as those of two fillets in turn do where a wall turns a little; none where they run one way. None for circles
 * whose centres are one to [tolerance], as the middle lines of two pieces of one round: the way from one centre to the
 * other is then a rounding error, and no point of the circle is where they touch.
 */
private fun touchingAt(mine: Curve, other: Curve, near: Vec3, tolerance: Tolerance): Vec3? = when {
    mine is IntersectionCurve -> alongTraced(mine, other, near, tolerance)
    other is IntersectionCurve -> alongTraced(other, mine, near, tolerance)?.let { mine.point(mine.parameter(it)) }
    mine is Line && other is Line -> crossing(mine, other, tolerance)
    other is Line -> alongLine(mine, other.direction, near, tolerance)
    mine is Line -> alongLine(other, mine.direction, near, tolerance)?.let { mine.point(mine.parameter(it)) }
    mine is Circle && other is Circle -> circlesTouching(mine, other, near, tolerance)
    else -> null
}

/** The point of [curve] nearest [near] whose tangent runs along [direction], or none where no closed form applies. */
private fun alongLine(curve: Curve, direction: Vec3, near: Vec3, tolerance: Tolerance): Vec3? = when (curve) {
    is Circle -> alongCircle(curve, direction, near, tolerance)
    is Ellipse -> alongEllipse(curve, direction, near, tolerance)
    is Parabola -> alongParabola(curve, direction, tolerance)
    else -> null
}

/** The point of [mine] nearest [near] where coplanar [other] touches it, or none where their centres coincide to [tolerance]. */
private fun circlesTouching(mine: Circle, other: Circle, near: Vec3, tolerance: Tolerance): Vec3? =
    (other.frame.origin - mine.frame.origin).let { apart ->
        val across = apart - mine.frame.z * (apart dot mine.frame.z)
        across.takeIf { it.length > tolerance.linear }?.let { way ->
            listOf(1.0, -1.0).map { mine.frame.origin + way.normalized() * (it * mine.radius) }.minBy { it.distanceTo(near) }
        }
    }

/** The point of [ellipse] nearest [near] whose way round it is [way]'s, or none where [way] runs out of its plane to [tolerance]. */
private fun alongEllipse(ellipse: Ellipse, way: Vec3, near: Vec3, tolerance: Tolerance): Vec3? {
    val (across, up) = (way dot ellipse.frame.x) to (way dot ellipse.frame.y)
    if (across * across + up * up <= tolerance.angular * tolerance.angular) return null
    // Its way at t, (−a sin t, b cos t), lies along (across, up) where tan t = −b·across / (a·up).
    val t = atan2(-ellipse.minor * across, ellipse.major * up)
    return listOf(t, t + PI).map(ellipse::point).minBy { it.distanceTo(near) }
}

/** The point of [circle] nearest [near] whose way round it is [way]'s, or none where [way] runs out of its plane to [tolerance]. */
private fun alongCircle(circle: Circle, way: Vec3, near: Vec3, tolerance: Tolerance): Vec3? =
    (circle.frame.z cross way).takeIf { it.length > tolerance.angular }?.normalized()?.let { out ->
        listOf(1.0, -1.0).map { circle.frame.origin + out * (it * circle.radius) }.minBy { it.distanceTo(near) }
    }

/** The point of [parabola] whose way along it is [way]'s, or none where [way] runs out of its plane to [tolerance]. */
private fun alongParabola(parabola: Parabola, way: Vec3, tolerance: Tolerance): Vec3? {
    val plane = (parabola.derivative(0.0) cross parabola.bend).takeIf { it.length > tolerance.angular }?.normalized() ?: return null
    if (abs(way dot plane) > tolerance.angular) return null
    return parabola.extremes((plane cross way).normalized()).singleOrNull()?.let(parabola::point)
}

/** The point of traced [curve] nearest [near] where [other] runs smoothly along it, or none where it nowhere does to [tolerance]. */
private fun alongTraced(curve: IntersectionCurve, other: Curve, near: Vec3, tolerance: Tolerance): Vec3? =
    TracedTouch(curve, other, tolerance).nearest(near)

/** Finds where a traced [curve] runs smoothly along [other] by refining local distance minima among [curve]'s knots. */
private class TracedTouch(private val curve: IntersectionCurve, private val other: Curve, private val tolerance: Tolerance) {
    private val knots = curve.knots
    private val period = curve.period
    private val count = if (period != null && knots.size > 1) knots.size - 1 else knots.size

    private fun perp(p: Vec3): Vec3 = p - other.point(other.parameter(p))

    private fun tangentOf(p: Vec3): Vec3 = other.derivative(other.parameter(p)).normalized()

    private fun isTouching(t: Double, p: Vec3): Boolean =
        perp(p).length <= tolerance.linear && (curve.derivative(t).normalized() cross tangentOf(p)).length <= tolerance.angular

    fun nearest(near: Vec3): Vec3? {
        if (count == 0) return null
        val perps = List(count) { perp(curve.point(knots[it])) }
        val dists = perps.map(Vec3::length)
        // Two coincident pieces of one round lie on each other all along: no single point is where they touch.
        if (dists.all { it <= tolerance.linear }) return null
        return (0 until count).mapNotNull { touchAt(it, perps, dists) }.minByOrNull { it.distanceTo(near) }
    }

    private fun touchAt(i: Int, perps: List<Vec3>, dists: List<Double>): Vec3? {
        val prev = neighbour(i, -1)
        val next = neighbour(i, 1)
        if (listOfNotNull(prev, next).any { dists[i] > dists[it] }) return null
        val a = shifted(i, prev)
        val b = shifted(i, next)
        if (dists[i] > maxOf(knots[i] - a, b - knots[i]) + curve.errorBound + tolerance.linear) return null
        val t = if (prev != null && next != null) refine(knots[i], a to b, perps[prev] to perps[next]) else knots[i]
        return curve.point(t).takeIf { isTouching(t, it) }
    }

    private fun neighbour(i: Int, step: Int): Int? = when {
        i + step in 0 until count -> i + step
        period != null -> (i + step + count) % count
        else -> null
    }

    private fun shifted(i: Int, otherIndex: Int?): Double = when {
        otherIndex == null -> knots[i]
        i == 0 && otherIndex == count - 1 && period != null -> knots[otherIndex] - period
        i == count - 1 && otherIndex == 0 && period != null -> knots[otherIndex] + period
        else -> knots[otherIndex]
    }

    private fun refine(knot: Double, bracket: Pair<Double, Double>, offsets: Pair<Vec3, Vec3>): Double {
        val atKnot = curve.point(knot)
        if (isTouching(knot, atKnot)) return knot
        val base = tangentOf(atKnot)
        val project = { v: Vec3 -> v - base * (v dot base) }
        val normal = project(offsets.first + offsets.second).takeIf { it.length > tolerance.linear }?.normalized()
            ?: listOf(offsets.first, offsets.second).map(project).maxBy { it.length }.takeIf { it.length > tolerance.linear }?.normalized()
            ?: return knot
        val angle = OfNumber { s ->
            val u = curve.derivative(s).normalized()
            val v = tangentOf(curve.point(s))
            (u - v * if ((u dot v) >= 0.0) 1.0 else -1.0) dot normal
        }
        val (sa, sb) = angle(bracket.first) to angle(bracket.second)
        return if (sa * sb <= 0.0) monotoneRoot(angle, bracket.first, bracket.second, sa, sb) else knot
    }
}

/**
 * A round of one radius, as a ball rolled between the two faces it runs between leaves: made anew at that radius
 * between [sides] where they then lie. Its middle line is where the two meet once each is offset by the radius to the
 * round's side: a line gives a cylinder and a circle a torus about its axis, and the round touches each face along
 * that line's foot on it.
 */
internal class RolledRound(
    private val round: Face,
    private val sides: Pair<List<Face>, List<Face>>,
    private val tolerance: Tolerance,
    private val size: Double? = null,
    private val exact: Boolean = size != null,
    private val passing: Vec3? = null,
    private val rolls: Double? = null,
    private val followOnly: Boolean = false,
) : RoundAnew {
    override val face: FaceName get() = round.name

    private val between: Set<FaceName> = (sides.first + sides.second).mapTo(LinkedHashSet()) { it.name }

    private val middle: Vec3 = round.edges.first().midpoint

    /** How near its radius the round's middle lies from each face it runs between: a file's own fit for a file's round. */
    private val within: Double = if (round.surface is BSplineSurface) maxOf(tolerance.linear, LOOSEST_FIT) else tolerance.linear

    /**
     * A circle across a file's round written as a B-spline, where it ends on another round: its radius and centre are
     * the round's, exactly, where the surface's bend tells them only as nearly as the file fitted it.
     */
    private val section: Circle? = if (round.surface is BSplineSurface && rolls == null) {
        round.edges.mapNotNull { it.curve as? Circle }.firstOrNull { circle ->
            listOf(sides.first, sides.second).all {
                abs(abs(it.first().surface.signedDistance(circle.frame.origin)) - circle.radius) <=
                    within
            }
        }
    } else {
        null
    }

    /** The radius the round is made anew at: [size] where it is resized, its own otherwise. */
    val wanted: Double get() = size ?: radius

    /** [length], a length across the round as it was, at the radius it is made anew at: the same where it keeps its own. */
    private fun scaled(length: Double): Double = if (size == null) length else length / radius * size

    /** How far the middle is to lie from a side it lay [far] from: its radius where it is made [exact] or as a [ball] rolls, however loosely a file fitted it. */
    private fun reached(far: Double): Double = when {
        !exact && (section != null || ball == null) -> scaled(far)
        far < 0.0 -> -wanted
        else -> wanted
    }

    /** The radius of the ball that touches both faces and passes through the middle of a file's round, which its fit bends a little off. */
    private val ball: Double? by lazy {
        (round.surface as? BSplineSurface)?.let { surface ->
            BallBetween(sides.first.first().surface, sides.second.first().surface, tolerance.linear)
                .radiusThrough(middle, inward(surface), 1.0 / abs(surface.bending(middle).sharpest))
        }
    }

    private val radius: Double = when (val surface = round.surface) {
        is Sphere -> surface.radius
        is Torus -> surface.minor
        is Cylinder -> surface.radius
        is Pipe -> surface.radius
        // A file's round written as a B-spline is rolled at the radius it bends at across its length.
        is BSplineSurface -> rolls ?: section?.radius ?: ball ?: (1.0 / abs(surface.bending(middle).sharpest))
        else -> notBuilt(
            "a ${surface::class.simpleName} that runs smoothly from the face moved into a face the move parts it from is not made anew yet",
        )
    }

    /** Where the ball that rolls at the radius told stands beside [near]; [near] where none is told. */
    private fun standing(near: Vec3): Vec3 = rolls?.let { size ->
        BallBetween(sides.first.first().surface, sides.second.first().surface, tolerance.linear).standing(near, size)?.centre
    } ?: near

    /** The way from the middle of a round written as [surface] to its middle line. */
    private fun inward(surface: BSplineSurface): Vec3 =
        surface.gradient(middle).normalized() * (if (surface.bending(middle).sharpest < 0.0) 1.0 else -1.0)

    /** A point of the round's middle line, and how far it lies from each of the two faces, by their own normals. */
    private val centre: Vec3 = when (val surface = round.surface) {
        is BSplineSurface -> section?.frame?.origin ?: standing(middle + inward(surface) * radius)
        // On its own spine: an edge a file fitted along the round lies a little off it, and its middle line would too.
        is Cylinder -> surface.frame.origin + surface.frame.z * ((middle - surface.frame.origin) dot surface.frame.z)
        is Torus -> (middle - surface.frame.origin).let { offset ->
            val radial = offset - surface.frame.z * (offset dot surface.frame.z)
            surface.frame.origin + (if (radial.length > tolerance.linear) radial.normalized() else surface.frame.x) * surface.major
        }
        is Pipe -> surface.spine.point(surface.spine.parameter(middle))
        is Sphere -> surface.frame.origin
        else -> middle - surface.gradient(middle) * radius
    }

    private val apart: Pair<Double, Double> =
        (sides.first.first().surface.signedDistance(centre) to sides.second.first().surface.signedDistance(centre)).also {
            if (abs(abs(it.first) - radius) > within || abs(abs(it.second) - radius) > within) {
                notBuilt("a round whose middle is not its radius from both faces it runs between is not made anew yet")
            }
        }

    private fun notBuilt(what: String): Nothing = fail(FailureKind.UNSUPPORTED_GEOMETRY, what, listOf(middle), listOf(round.name) + between)

    override fun touches(face: Face): Boolean = face.name in between

    /** Fails in O(1) before resurfacing if the resized ball cannot fit inside an unmoved analytic curved support. */
    internal fun checkStaticWallsFit(moving: Set<FaceName>) {
        val pairs = listOf(sides.first to apart.first, sides.second to apart.second)
        for ((side, far) in pairs) {
            val support = side.first()
            if (support.name !in moving) support.surface.checkOffsetFits(reached(far))
        }
    }

    override fun made(placing: RoundAnew.Placing): RoundAnew.Made = Rolled(placing)

    /**
     * The round made anew: its middle line, of the lines the offsets meet in the one beside where it lay. It goes along
     * that line as the face of its two that goes furthest takes it.
     */
    private inner class Rolled(private val placing: RoundAnew.Placing) : RoundAnew.Made {
        override val spine: Curve = (passing ?: ballAtEnd() ?: (centre + gone(centre))).let { near ->
            val (first, second) = listOf(sides.first to apart.first, sides.second to apart.second).map { (side, far) ->
                val support = side.first()
                // The signed distance belongs to the original support, whose replacement may face the other way.
                placing.surfaceOf(support).offset(if (placing.turned(support)) -reached(far) else reached(far))
            }
            if (level(first, second, near)) {
                notBuilt("a round whose two faces lie level where its ball touches them has none to roll between and is not made anew yet")
            }
            val region = if (followOnly) null else regionNear(near)
            val met = intersect(first, second, tolerance, region) as? SurfaceIntersection.Curves
                ?: notBuilt("a round between two faces whose offsets meet in no line or circle is not made anew yet")
            met.curves.minByOrNull { it.point(it.parameter(near)).distanceTo(near) }?.let { alongRound(it, near) }
                ?: notBuilt("the faces a round runs between leave no room for it at its radius where the move takes one of them")
        }

        /** The middle of the ball at an end of the round whose corner the faces made before it place; null where they place none. */
        private fun ballAtEnd(): Vec3? = round.edges.filter { edge -> (sides.first + sides.second).none { edge in it.edges } }
            .flatMap { listOf(it.startVertex, it.endVertex) }.firstNotNullOfOrNull { vertex ->
                val (wall, far) = listOf(sides.first to apart.first, sides.second to apart.second).firstNotNullOfOrNull { (side, far) ->
                    val rails = round.edges.filter { edge -> vertex in listOf(edge.startVertex, edge.endVertex) }
                    side.firstOrNull { wall -> rails.any { it in wall.edges } }?.let { it to far }
                } ?: return@firstNotNullOfOrNull null
                placing.cornerAt(vertex)?.let { corner ->
                    corner + placing.surfaceOf(wall).gradient(corner) * if (placing.turned(wall)) -reached(far) else reached(far)
                }
            }

        /**
         * Whether [first] and [second], the offsets of the round's two faces, face one way at [near] and lie as far from it:
         * the ball touches both faces at one point there, and the offsets run on each other, not across.
         */
        private fun level(first: Surface, second: Surface, near: Vec3): Boolean {
            val facing = first.gradient(near).normalized() to second.gradient(near).normalized()
            return (facing.first - facing.second).length <= tolerance.angular &&
                abs(first.signedDistance(near) - second.signedDistance(near)) <= tolerance.linear
        }

        /**
         * [curve] through [near] the way the round runs: one that leaves a point the offsets touch at and comes back to it
         * runs to that point both ways, and the round, which ends there, lies along one of them.
         */
        private fun alongRound(curve: Curve, near: Vec3): Curve {
            val ways = (curve as? TouchingBranch)?.eitherWay(tolerance) ?: return curve
            val within = round.edges.map { it.midpoint }.let { points -> points.reduce(Vec3::plus) / points.size.toDouble() }
            return ways.minBy { way -> way.point(way.parameter(near) / 2.0).distanceTo(within + gone(within)) }
        }

        /**
         * Where the middle line is wanted, traced where it has no closed form: round the round's edges where the move
         * takes them, and [near], as far again as the round is wide and the move goes.
         */
        private fun regionNear(near: Vec3): Aabb {
            val points = round.edges.flatMap { it.samples(REGION_SAMPLES) }.map { it + gone(it) } + near
            val reach = Aabb.of(points).let { it.max.distanceTo(it.min) } / 2.0 + radius * 2.0
            return Aabb.of(points).let { Aabb(it.min - Vec3(reach, reach, reach), it.max + Vec3(reach, reach, reach)) }
        }

        private val at: Vec3 = spine.point(spine.parameter(passing ?: (centre + gone(centre))))

        override val standsFor: Surface = round.surface.let { was ->
            when {
                was is Torus && spine is Circle && (spine.frame.z cross was.frame.z).length <= tolerance.angular ->
                    Torus(was.frame.copy(origin = spine.frame.origin), spine.radius, wanted, was.seam)
                was is Cylinder && spine is Line && (spine.direction cross was.frame.z).length <= tolerance.angular ->
                    Cylinder(was.frame.copy(origin = at + was.frame.z * ((was.frame.origin - at) dot was.frame.z)), wanted)
                // A file's round is made anew as the cylinder or torus it stands for.
                (was is BSplineSurface || was is Pipe || was is Sphere) && spine is Line -> Cylinder(
                    Frame.fromZ(at, spine.direction),
                    wanted,
                )
                (was is BSplineSurface || was is Pipe || was is Sphere) && spine is Circle ->
                    // Its tube angle starts anew opposite the face, so none of the face's edges runs along the start.
                    Torus(spine.frame, spine.radius, wanted).let { it.copy(seam = it.parameters(middle + gone(middle)).y - PI) }
                // Between a flat face and a cylinder it is not square to, the middle line is an ellipse: a ball rolled
                // along it sweeps a pipe, as a rolling-ball fillet's does.
                // Between faces whose offsets meet in no closed form, the middle line is traced, and the ball sweeps a
                // pipe along it as well.
                spine is Ellipse || spine is Parabola || spine is IntersectionCurve || spine is TouchingBranch ->
                    Pipe(spine, wanted, placing.surfaceOf(sides.first.first()), -PI)
                else -> notBuilt(
                    "a round whose middle line becomes a ${spine::class.simpleName} of another kind or axis is not made anew yet",
                )
            }
        }

        override val turned: Boolean = (standsFor is Pipe || round.surface is Pipe) && !outward(round.surface, standsFor)

        // A round that faces in toward its middle line, as a file's B-spline may, is written as a B-spline facing so.
        override val surface: Surface = standsFor.let { made ->
            when {
                round.surface !is BSplineSurface || outward(round.surface, made) || turned -> made
                made is Cylinder -> made.written(middle + gone(middle), -reach, reach, false)
                made is Torus -> made.written(middle + gone(middle), false)
                else -> notBuilt("a round that faces in toward its middle line is not made anew as a ${made::class.simpleName} yet")
            }
        }

        /** Whether [made] faces the way [was] did, out from its middle line, where the round's middle goes. */
        private fun outward(was: Surface, made: Surface): Boolean {
            val p = middle + gone(middle)
            return (made.normal(made.parameters(p)) dot was.normal(was.parameters(middle))) > 0.0
        }

        /** How far along its middle line from [at] a round written as a B-spline reaches: as far as the face did, and as far again. */
        private val reach: Double
            get() = round.edges.flatMap { listOf(it.start, it.end).map(it.curve::point) }.maxOf { it.distanceTo(centre) } * 2.0

        override val distance: Double = -surface.signedDistance(middle) * if (round.forward != turned) 1.0 else -1.0

        override fun gone(p: Vec3): Vec3 = listOf(sides.first, sides.second).map { placing.gone(it.first(), p) }.maxBy { it.length }

        override fun footNear(p: Vec3, on: Surface, beside: Curve?): Vec3 = (p + gone(p)).let { near ->
            val at = beside?.let { touchingAt(spine, it, near, tolerance) } ?: spine.point(spine.parameter(near))
            at - on.gradient(at) * on.signedDistance(at)
        }

        /**
         * A circle round the round's middle line square to it, where [beside], the other's middle line, touches it: a round
         * along a wall that runs into a round end, both made anew, part where the line of the one touches the circle of
         * the other, and that slides along the wall many times as far as the wall goes where the slot tapers. Where the
         * two lines do not touch so, at the place along the line that [edge]'s lay at.
         */
        override fun section(edge: Edge, beside: Curve?): Curve = when (val curve = edge.curve) {
            is Circle -> curve.frame.origin.let { was ->
                val near = was + gone(was)
                squareAt(beside?.let { touchingAt(spine, it, near, tolerance) } ?: spine.point(spine.parameter(near)), curve)
            }
            is Line -> ruled(edge, curve)
            else -> notBuilt("a round made anew that ends beside another along a ${curve::class.simpleName} is not built yet")
        }

        /** [line], a ruling where the round ends beside another, running the way it ran. */
        private fun ruled(edge: Edge, line: Line): Line = ruling(edge.midpoint)
            ?.takeIf { (it.direction cross line.direction).length <= tolerance.angular }
            ?.let { Line(it.origin, line.direction) }
            ?: notBuilt("a round made anew that ends beside another along a Line across its middle line is not built yet")

        override fun ruling(p: Vec3): Line? = (spine as? Line)?.let { line ->
            val out = (p - centre).let { it - line.direction * (it dot line.direction) }
            val at = line.point(line.parameter(p + gone(p)))
            Line(at + out.normalized() * wanted, line.direction).takeIf { out.length > tolerance.linear }
        }

        /** [circle] moved to [at], a point of the middle line, square to the line there and turning the way it turned. */
        private fun squareAt(at: Vec3, circle: Circle): Circle {
            val along = spine.derivative(spine.parameter(at)).normalized().let { if ((it dot circle.frame.z) < 0.0) it * -1.0 else it }
            val x = (circle.frame.x - along * (circle.frame.x dot along)).normalized()
            return Circle(Frame(at, x, along cross x), scaled(circle.radius))
        }

        /** The foot of the round's middle line on [on], running the way [edge] ran. */
        override fun touching(edge: Edge, beside: Face, on: Surface): Curve {
            val foot = at - on.gradient(at) * on.signedDistance(at)
            if (!touches(beside) || abs(on.signedDistance(foot)) > tolerance.linear) {
                notBuilt("a round made anew beside ${beside.name}, which it ran smoothly into, is not built yet")
            }
            val ran = edge.curve.derivative((edge.start + edge.end) / 2)
            // Asked where the edge goes: across a small closed line from where it was the line runs the other way.
            val near = edge.midpoint + gone(edge.midpoint)
            val backward = { curve: Curve -> (curve.derivative(curve.parameter(near)) dot ran) < 0.0 }
            return when (spine) {
                is Line -> Line(foot, spine.direction).let { if (backward(it)) Line(foot, spine.direction * -1.0) else it }
                is Circle -> {
                    val centred = spine.frame.origin + spine.frame.z * ((foot - spine.frame.origin) dot spine.frame.z)
                    val frame = spine.frame.copy(origin = centred)
                    Circle(frame, foot.distanceTo(centred)).let {
                        if (backward(it)) Circle(Frame(centred, frame.x, frame.y * -1.0), it.radius) else it
                    }
                }
                is IntersectionCurve -> ContactCurve(spine, on).let { forward ->
                    if (backward(forward)) ContactCurve(spine.reversed(), on) else forward
                }
                // It runs from the point the offsets touch at, whichever way the edge ran: a move turns the edge to it.
                is TouchingBranch -> ContactCurve(spine, on)
                is Ellipse -> ContactCurve(spine, on).let { forward ->
                    val reversed = Ellipse(spine.frame.copy(y = spine.frame.y * -1.0), spine.major, spine.minor)
                    if (backward(forward)) ContactCurve(reversed, on) else forward
                }
                is Parabola -> ContactCurve(spine, on).let { forward ->
                    val reversed = Parabola(spine.end, spine.control, spine.start)
                    if (backward(forward)) ContactCurve(reversed, on) else forward
                }
                else -> notBuilt("a round made anew along a ${spine::class.simpleName} is not built yet")
            }
        }
    }
}

/** How many pieces each edge of a round is read in, for the box its middle line is traced in. */
private const val REGION_SAMPLES = 8
