package dittocad.kernel.blend

import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureException
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.ballClearOf
import dittocad.kernel.geometry.curvature
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import dittocad.numbers.Message
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/** What a fillet is refused with whose ball rolls over more than one rim along the same edge. */
internal const val MORE_THAN_ONE_RIM = "a fillet whose ball rolls over more than one rim along an edge is not built yet"

/**
 * A concave fillet's ball where it rolls on [floor] and over [rim], the convex edge where [wall] turns out round the
 * body onto the face beyond, as a wall lower than the fillet's contact on it would have (report 162): the ball touches
 * the floor and passes through the rim, its centre its radius from each, and the wall under it is gone. Its contact on
 * the wall's side is the rim itself; its surface runs from its contact on the floor to the rim, where it meets the face
 * beyond at an angle.
 */
internal class OverRoll(
    val edge: Edge,
    uses: List<Pair<Face, Coedge>>,
    over: Over,
    val size: Double,
    private val tolerance: Tolerance,
    /** How far past the rim's ends, along it, a path fitted to it is worked out on the rim's curve run on, not carried on from its ends. */
    private val past: Double = 0.0,
    /**
     * Where the ball need not roll all along the rim: a place it rolls beside, its path then worked out from there only
     * as far as a ball rolls, or the two places its path runs between, which it then comes to exactly.
     */
    private val beside: List<Vec3> = emptyList(),
) {
    val floor: Face = over.floor
    val wall: Face = over.wall
    val rim: Edge = over.rim
    val first: Face = uses.single { it.second.forward }.first
    val second: Face = uses.single { !it.second.forward }.first

    private val middle = edge.curve.point((edge.start + edge.end) / 2)

    /** The rim's parameters at the places [beside] which the ball is known to roll. */
    private val known = beside.map(rim::parameterOf)

    /**
     * The centre of the ball through the rim's middle that touches the floor, on the side of the floor's tangent plane
     * the body is not, the one out from the wall's side the body is not: the other's ball would cut into the wall.
     */
    val nearCentre: Vec3 = (known.takeIf { it.isNotEmpty() }?.average() ?: ((rim.start + rim.end) / 2)).let {
        centreThrough(rim.curve.point(it), rim.curve.derivative(it))
    }

    private fun centreThrough(q: Vec3, along: Vec3): Vec3 {
        val d = along.normalized()
        val foot = floor.surface.point(floor.surface.parameters(q))
        val n = floor.normalAt(foot)
        // A rim that runs straight at the floor there has no ball through it that touches the floor.
        val across = n - d * (n dot d)
        if (across.length <= tolerance.angular) noRoll("its ball cannot touch the floor and pass through the rim", q)
        val u = across.normalized()
        val w = d cross u
        // Centres q + r(cos θ u + sin θ w) a radius off the floor's tangent plane: n·u cos θ + n·w sin θ = 1 - n·(q - foot) / r.
        val (a, b) = (n dot u) to (n dot w)
        val c = 1.0 - (n dot (q - foot)) / size
        val reach = sqrt(a * a + b * b)
        if (abs(c) > reach) noRoll("its ball cannot touch the floor and pass through the rim", q)
        val (base, spread) = atan2(b, a) to kotlin.math.acos(c / reach)
        return listOf(base + spread, base - spread).map { q + (u * kotlin.math.cos(it) + w * kotlin.math.sin(it)) * size }
            .maxBy { (it - q) dot wall.normalAt(q) }
    }

    private fun noRoll(why: String, at: Vec3): Nothing = fail(
        FailureKind.INVALID_INPUT,
        Message.say(
            "the radius of {} is too large for the fillet's ball to roll over the top of ${wall.name}: $why",
            Message.Size.Length(size),
        ),
        listOf(at),
        listOf(floor.name, wall.name),
        fix = Message.of("use a smaller radius"),
    )

    /** The floor's offset by the radius, on the side the ball is. */
    val offset: Surface = floor.surface.offset(size * (if (floor.forward) 1.0 else -1.0))

    /** The end of the rim and of the edge where the blend narrows to nothing; null where it does at none. */
    val tip: Vertex? = over.tip

    /** The rim's parameter there. */
    private val last: Double? = tip?.let { if (it === rim.startVertex) rim.start else rim.end }

    /** The ball's centre path: as far as its radius from the floor and from the rim, the branch through [nearCentre]. */
    val path: Curve = run {
        val straight = (rim.curve as? Line)?.takeIf { edge.curve is Line && floor.surface is Plane }
        // Along a spline rim no path is closed form: where it runs only part of the way or must extend past the rim's
        // ends on the rim's curve run on, it is fitted there at once.
        // Nor does a ball that narrows to nothing pass its last place but on a path that crosses itself there, which none traces.
        val fitSpline = rim.curve is BSplineCurve && (known.isNotEmpty() || past > 0.0)
        val part = if (tip != null || fitSpline) fittedPath() else null
        if (straight != null && abs(floor.normalAt(middle) dot straight.direction) <= tolerance.angular) {
            Line(nearCentre, straight.direction)
        } else if (part != null) {
            part
        } else {
            // Every centre lies a radius from a point of the rim.
            val region = Aabb(rim.bounds.min, rim.bounds.max).grown(size)
            // The rim lies on the wall, whose normal is square to it all along, as a pipe's reference must be.
            val pipe = Pipe(rim.curve, size, wall.surface, -PI)
            tried { throughCentre(pipe, region) }?.let { return@run it }
            val meeting = intersect(offset, pipe, tolerance, region)
            (meeting as? SurfaceIntersection.Curves)?.curves.orEmpty()
                .minByOrNull { it.point(it.parameter(nearCentre)).distanceTo(nearCentre) }
                ?.takeIf { it.point(it.parameter(nearCentre)).distanceTo(nearCentre) <= size }
                ?: fittedPath()
                ?: noRoll("no path holds its centre a radius from both", middle)
        }
    }

    private fun throughCentre(pipe: Pipe, region: Aabb): Curve? {
        val end = tip?.takeIf { offset is Plane && known.isEmpty() && rim.curve is IntersectionCurve } ?: return null
        val split = when (end) {
            rim.startVertex -> rim.end
            rim.endVertex -> rim.start
            else -> return null
        }
        val splitBall = centreThrough(rim.curve.point(split), rim.curve.derivative(split))
        val tipBall = end.position + floor.normalAt(end.position) * size
        val ball = RimBall((rim.start + rim.end) / 2, nearCentre)
        return pipe.rollToTip(offset, region, ball, splitBall to tipBall, tolerance)
    }

    /**
     * The rim's parameter as far past its [end], the [way] it runs on there, as a path fitted to it is worked out
     * ([past]): as far as a ball still [rolls] there, halving the way while none does.
     */
    private fun pastEnd(end: Double, way: Double, rolls: (Double) -> Boolean): Double {
        val speed = rim.curve.derivative(end).length
        val from = known.singleOrNull()
        // A ball known to roll at one place need not roll as far as the rim's end, and may roll there again beyond where
        // it does not: the furthest it rolls of the way there, half the way, a quarter and so on down, with every nearer one.
        if (from != null) {
            val ways = generateSequence(end - from) { it / 2 }.takeWhile { abs(it) * speed > tolerance.linear }.toList()
            return ways.reversed().takeWhile { rolls(from + it) }.lastOrNull()?.let { from + it } ?: from
        }
        return generateSequence(way * past / speed) { it / 2 }.takeWhile { abs(it) * speed > tolerance.linear }
            .firstOrNull { rolls(end + it) }?.let { end + it } ?: end
    }

    /**
     * The centre path along [rim] when surface intersection cannot trace it: at each rim parameter `t`, the ball centre
     * in the rim's normal plane at distance [size] from the rim and on [offset], found by Newton's steps from the tangent
     * plane guess ([centreThrough]), with its exact derivative along `v × n` where `v = c - q` and `n` is [offset]'s normal.
     */
    private fun fittedPath(): Curve? = outcomeOf {
        val between = { t: Double ->
            val q = rim.curve.point(t)
            val dc = rim.curve.derivative(t)
            val speed = dc.length
            val d = dc / speed
            val guess = centreThrough(q, d)
            val u = (guess - q).normalized()
            val w = d cross u
            val onRing = { theta: Double -> q + (u * kotlin.math.cos(theta) + w * kotlin.math.sin(theta)) * size }
            val ringTan = { theta: Double -> (-u * kotlin.math.sin(theta) + w * kotlin.math.cos(theta)) * size }
            val theta = newton(
                0.0,
                { a -> offset.signedDistance(onRing(a)) },
                { a -> onRing(a).let { p -> offset.normal(offset.parameters(p)) } dot ringTan(a) },
                tolerance,
            ) ?: noRoll("no path holds its centre a radius from both", q)
            val c = onRing(theta)
            val v = c - q
            val n = offset.normal(offset.parameters(c))
            val dir = v cross n
            val rate = dir dot d
            if (abs(rate) <= tolerance.angular) noRoll("no path holds its centre a radius from both", q)
            val scale = speed * (1.0 - (v dot rim.curve.curvature(t))) / rate
            c to (dir * scale)
        }
        val stateAt = { t: Double -> if (t == last) lastBall(t) else between(t) }
        val rolls = { t: Double -> outcomeOf { stateAt(t) }.orNull() != null }
        val (low, high) = known.takeIf { it.size > 1 }?.let { it.min() to it.max() }
            ?: (pastEnd(minOf(rim.start, rim.end), -1.0, rolls) to pastEnd(maxOf(rim.start, rim.end), 1.0, rolls))
        val spline = hermiteThrough({ stateAt(it).first }, { stateAt(it).second }, low, high, tolerance.linear)
        val (s0, v0) = stateAt(low)
        val (s1, v1) = stateAt(high)
        val w0 = spline.knots[spline.degree + 1] - low
        val w1 = high - spline.knots[spline.knots.size - spline.degree - 2]
        val a0 = (spline.points[2] - spline.points[1] * 2.0 + spline.points[0]) * (6.0 / (w0 * w0))
        val last = spline.points.lastIndex
        val a1 = (spline.points[last - 2] - spline.points[last - 1] * 2.0 + spline.points[last]) * (6.0 / (w1 * w1))
        val pad0 = minOf(size / v0.length, if (a0.length > tolerance.linear) v0.length / (2.0 * a0.length) else Double.POSITIVE_INFINITY)
        val pad1 = minOf(size / v1.length, if (a1.length > tolerance.linear) v1.length / (2.0 * a1.length) else Double.POSITIVE_INFINITY)
        val t0 = low - pad0
        val t1 = high + pad1
        val third = 1.0 / spline.degree.toDouble()
        val twoThirds = 2.0 * third
        val beforePts = listOf(
            s0 - v0 * pad0 + a0 * (pad0 * pad0 * 0.5),
            s0 - v0 * (pad0 * twoThirds) + a0 * (pad0 * pad0 / 6.0),
            s0 - v0 * (pad0 * third),
        )
        val afterPts = listOf(
            s1 + v1 * (pad1 * third),
            s1 + v1 * (pad1 * twoThirds) + a1 * (pad1 * pad1 / 6.0),
            s1 + v1 * pad1 + a1 * (pad1 * pad1 * 0.5),
        )
        val innerKnots = spline.knots.subList(spline.degree + 1, spline.knots.size - spline.degree - 1)
        val newKnots = List(spline.degree + 1) { t0 } + List(spline.degree) { low } + innerKnots +
            List(spline.degree) { high } + List(spline.degree + 1) { t1 }
        BSplineCurve(spline.degree, newKnots, beforePts + spline.points + afterPts)
    }.orNull()

    /** The ball's centre as it swings round [end], an end of the rim, resting on the floor there: from [from] all round. */
    fun swingRound(end: Vec3, from: Vec3): Curve {
        val region = Aabb(end, end).grown(2 * size)
        val round = intersect(offset, Sphere(Frame.fromZ(end, floor.normalAt(end)), size), tolerance, region)
        return (round as? SurfaceIntersection.Curves)?.curves.orEmpty().minByOrNull { it.point(it.parameter(from)).distanceTo(from) }
            ?: noRoll("it cannot swing round the rim's end", end)
    }

    /** The arc of the ball at [centre] between two points of it, the one whose middle lies nearer [near]. */
    fun arcThrough(centre: Vec3, from: Vertex, to: Vertex, near: Vec3): Edge {
        val axis = (from.position - centre) cross (to.position - centre)
        return along(Circle(Frame.fromZ(centre, axis, from.position - centre), size), from, to, near)
    }

    /**
     * The ball's centre and its way at the rim's end [t] on a plane floor where the rim touches it ([tip]): square off the
     * floor there. A rim that bends k off the floor over a length s has risen k s² / 2 there and the ball's angle round it,
     * from square to the floor, is a s with (a s)² / 2 = k s² / (2 r) - (k s)² / 2, the second for the rim's own turn.
     */
    private fun lastBall(t: Double): Pair<Vec3, Vec3> {
        val q = rim.curve.point(t)
        val dc = rim.curve.derivative(t)
        val d = dc.normalized()
        val n = floor.normalAt(q)
        val bend = rim.curve.curvature(t) dot n
        val turn = sqrt((bend / size - bend * bend).coerceAtLeast(0.0))
        if (floor.surface !is Plane || turn <= tolerance.angular) noRoll("its ball cannot touch the floor and pass through the rim", q)
        val middle = (rim.start + rim.end) / 2
        val across = rim.curve.derivative(middle).normalized() cross n
        val risen = ((nearCentre - rim.curve.point(middle)) dot across) * (middle - t)
        val rise = (d cross n) * (if (risen > 0.0) size * turn else -size * turn)
        return (q + n * size) to ((d * (1.0 - size * bend) + rise) * dc.length)
    }

    val floorContact: Curve = footOf(path, floor.surface, tolerance)

    /** Where the ball touches [face], one of the blend's two: the floor along its contact, the wall's side along the rim. */
    fun contactOn(face: Face): Curve = if (face === floor) floorContact else rim.curve

    /**
     * The ball's surface over the [centres] of its path its blend runs between: a cylinder about a straight path; otherwise
     * a pipe, seamed away from the blend, round the path between them alone. A path that closes round the rim has a ball
     * through each point of the rim on the wall's other side too, and a pipe round the whole of it would find either for
     * a point there.
     */
    fun surfaceOver(centres: List<Vec3>): Surface = when (val centre = path) {
        is Line -> Cylinder(Frame.fromZ(centre.origin, centre.direction, nearCentre - middle), size)
        else -> {
            val around = centre.parameter(nearCentre)
            val near = { p: Vec3 -> centre.parameter(p).let { t -> centre.period?.let { around + wrapped(t - around, -it / 2, it) } ?: t } }
            val at = centres.map(near)
            val spine = (centre as? IntersectionCurve)?.between(at.min(), at.max()) ?: centre
            val probe = Pipe(spine, size, floor.surface, -PI)
            val onFloor = floorContact.point(floorContact.parameter(nearCentre))
            val onRim = rim.curve.point(rim.curve.parameter(nearCentre))
            probe.copy(seam = seamBetween(probe.parameters(onFloor).y, probe.parameters(onRim).y))
        }
    }

    /**
     * Refuses where the balls of [surface] pass through the rim out of their order along it: past where its path turns back
     * the ball no longer touches both the floor and the rim, and a blend there folds over itself, enclosing the wrong volume.
     */
    fun requireFollowsRim(surface: Surface) {
        val pipe = surface as? Pipe ?: return
        val spine = pipe.spine as? IntersectionCurve
        if (surface.periodU != null || spine == null) return
        // Read at the rim's ends and at its points the traced path's own points are square to.
        val inside = spine.trace.points.map { rim.curve.parameter(it) }.filter { it > rim.start && it < rim.end }
        val on = (listOf(rim.start, rim.end) + inside).sorted()
        val along = on.map {
            val point = rim.curve.point(it)
            if (pipe.varies) surface.parameters(point).x else spine.parameter(point)
        }
        val steps = along.zipWithNext { a, b -> b - a }
        if (steps.any { it > tolerance.linear } && steps.any { it < -tolerance.linear }) {
            noRoll("its path turns back before the rim ends, where the ball no longer touches the floor", rim.midpoint)
        }
    }

    /**
     * The ball's centre where it passes through [p], a point of the rim: the centre square to the rim from [p], on the
     * side of the wall the body is not, by Newton's steps from the point a radius out from the wall there.
     */
    fun centreAt(p: Vec3): Vec3 {
        val along = rim.curve.derivative(rim.curve.parameter(p))
        val start = path.parameter(p + wall.normalAt(p) * size)
        return newton(start, { t -> (path.point(t) - p) dot along }, { t -> path.derivative(t) dot along }, tolerance)?.let(path::point)
            ?: noRoll("no ball passes through the rim there", p)
    }
}

/**
 * The parameter near [start] where [curve] crosses [surface], by Newton's steps on the distance from it taken while each
 * comes nearer; null where none comes within the resolution of it.
 */
internal fun crossing(curve: Curve, start: Double, surface: Surface, tolerance: Tolerance): Double? = newton(
    start,
    { t -> surface.signedDistance(curve.point(t)) },
    { t -> surface.normal(surface.parameters(curve.point(t))) dot curve.derivative(t) },
    tolerance,
)

/** Where [off] is zero near [start], by Newton's steps along its [slope] taken while each comes nearer; null where none comes within the resolution. */
internal fun newton(start: Double, off: (Double) -> Double, slope: (Double) -> Double, tolerance: Tolerance): Double? {
    // A step off where the curve is defined, as past a traced curve's ends, is no nearer.
    val offAt = { t: Double -> outcomeOf { abs(off(t)) }.orNull() ?: Double.POSITIVE_INFINITY }
    val steps = generateSequence(start) { t -> slope(t).let { d -> (t - off(t) / d).takeIf { d != 0.0 && it.isFinite() } } }
    val found = steps.zipWithNext().takeWhile { (was, next) -> offAt(next) < offAt(was) }.lastOrNull()?.second ?: start
    return found.takeIf { offAt(it) <= tolerance.linear }
}

/** A seam half a turn from the middle of the angular span [from] to [to], so a face between them never crosses it. */
internal fun seamBetween(from: Double, to: Double): Double = from + wrapped(to - from, -PI, TWO_PI) / 2 - PI

/**
 * A concave fillet of [radius] on [chosen] edges of [body] whose ball, rolled between an edge's two faces, would touch one
 * of them past its rim, the convex edge where it turns out round the body, as a pocket's wall lower than the fillet's
 * contact on it ([OverRoll]). Each such edge is split where its contact reaches the rim, and so is the rim there; past
 * that the ball rolls over the rim. [body] is the body with those splits, [edges] the chosen edges in it.
 */
internal class OverRims private constructor(
    val edges: List<Edge>,
    private val split: Splitting,
    private val radius: Double,
    private val name: String,
    private val tolerance: Tolerance,
) {
    val body: Body = split.body

    /** The stretches whose ball rolls over a rim, each with its floor, wall and the piece of the rim it rolls on. */
    private val over: Map<Edge, Over> = split.over

    /** Each split in a chosen edge where its ball comes to the rim, with the split it makes in the rim. */
    private val switches: Map<Vertex, Vertex> = split.switches

    val rolls: Map<Edge, OverRoll> =
        over.mapValues { (edge, roll) -> OverRoll(edge, checkNotNull(body.usesOf[edge]), roll, radius, tolerance) }

    /**
     * The rims the balls roll over, their neighbours where a ball comes to one or is capped on one, and the edges a
     * ball hands over across or is capped across: no edge for a ball to run into.
     */
    val rims: Set<Edge> = over.values.map { it.rim }.toSet() +
        (switches.values + split.handovers.values.map { it.onRim } + split.caps.values.map { it.onRim }).flatMap { body.edgesEnding(it) } +
        (split.handovers.keys + split.caps.keys).flatMap { body.edgesEnding(it) }

    /** Each wall's edges the balls take: the stretches rolled over it and the rims they roll on. */
    val taken: Map<Face, Set<Edge>> = over.entries.groupBy({ it.value.wall }, { setOf(it.key, it.value.rim) })
        .mapValues { (_, sets) -> sets.flatten().toSet() }

    private val corners = Corners(
        emptyMap(),
        emptyMap(),
        emptyMap(),
        name,
        tolerance,
        fit = tolerance.over(body),
        turnsAt = body::turnsAt,
        stray = { looselyLaid(body, it) },
    )

    private val stoppedOnWall = LinkedHashMap<Face, MutableSet<Edge>>()

    /** All edges of [face] taken by the rolled-over fillet, including wall-side edges shared with stopped end caps. */
    fun takenOn(face: Face): Set<Edge> = taken[face].orEmpty() + stoppedOnWall[face].orEmpty()

    private val joints = LinkedHashMap<Vertex, Joint?>()
    private val surfaces = LinkedHashMap<OverRoll, Surface>()

    /** Where the ball swings round a rim's end ([swungEnd]). */
    private val swung = LinkedHashSet<Vertex>()

    /**
     * Why the blend was refused with [failure]: where the ball swings round a rim's end, that such an end is not built.
     * What does not fit there is that way of ending it, which says nothing of the radius.
     */
    fun refusedFor(failure: Failure): Failure = swung.firstOrNull()?.let(::notEnded) ?: failure

    private fun notEnded(vertex: Vertex): Failure = Failure(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a fillet rolling over the top of a wall ending at this corner is not built yet",
        listOf(vertex.position),
        rolls.getValue(body.edgesEnding(vertex).first { it in rolls }).let { listOf(it.floor.name, it.wall.name) },
    )

    /**
     * The surface of [roll]'s blend: round its path from the centre at one end to the one at the other, the centres
     * over its contacts on the floor there, and on to where it is capped, whose cap runs back from there.
     */
    fun surfaceOf(roll: OverRoll): Surface = surfaces.getOrPut(roll) {
        val centres = listOf(roll.edge.startVertex, roll.edge.endVertex).flatMap { vertex ->
            val onFloor = checkNotNull(jointAt(vertex)).contacts.getValue(roll.edge to roll.floor).position
            listOfNotNull(onFloor + roll.floor.normalAt(onFloor) * radius, split.caps[vertex]?.centre)
        }
        roll.surfaceOver(centres).also(roll::requireFollowsRim)
    }

    /** The joint at [vertex] where a stretch rolled over a rim ends; null where none does. */
    fun jointAt(vertex: Vertex): Joint? = joints.getOrPut(vertex) {
        val here = body.edgesEnding(vertex).filter { it in rolls }
        when {
            here.isEmpty() -> null
            vertex in switches -> switched(vertex, here.single())
            vertex in split.handovers -> handedOver(vertex, here)
            vertex in split.caps -> capped(vertex, rolls.getValue(here.single()))
            here.size == 1 && rolls.getValue(here.single()).tip === vertex -> narrowed(vertex, rolls.getValue(here.single()))
            here.size == 2 -> metOverRims(vertex, rolls.getValue(here[0]), rolls.getValue(here[1]))
            else -> cutBySide(vertex, rolls.getValue(here.single()))
                ?: stoppedSide(vertex, rolls.getValue(here.single()))
                ?: corners.swungEnd(vertex, rolls.getValue(here.single()))?.also { swung += vertex }
                ?: throw FailureException(notEnded(vertex))
        }
    }

    /** Where the wall under a stretch rolled over its rim narrows to nothing: so does the blend, both its contacts ending there. */
    private fun narrowed(vertex: Vertex, roll: OverRoll): Joint = Joint(
        contacts = mapOf((roll.edge to roll.floor) to vertex, (roll.edge to roll.wall) to vertex),
        blendEnds = mapOf(roll.edge to emptyList()),
    )

    /**
     * Where a stretch rolled over a rim ends at a corner of its floor, its wall and a third face the rim also ends on, as
     * a bar's side cutting a step along its end: the ball's surface is cut by the third face, from where its contact on
     * the floor crosses that face to the rim's end, and the wall's edge with that face lies under the blend. Null at any
     * other corner.
     */
    private fun cutBySide(vertex: Vertex, roll: OverRoll): Joint? {
        val edges = body.edgesEnding(vertex)
        val faces = body.facesAt[vertex].orEmpty()
        val side = faces.singleOrNull { it !== roll.floor && it !== roll.wall }?.takeIf { faces.size == CORNER_FACES } ?: return null
        val across = edges.singleOrNull { edge -> body.usesOf[edge].orEmpty().map { it.first }.let { roll.floor in it && side in it } }
        val up = edges.singleOrNull { edge -> body.usesOf[edge].orEmpty().map { it.first }.let { roll.wall in it && side in it } }
        val top = up?.let { if (it.startVertex === vertex) it.endVertex else it.startVertex }
            ?.takeIf { it === roll.rim.startVertex || it === roll.rim.endVertex }
        val met = across?.let { cutOnFloor(vertex, roll, side, it) }
        if (top == null || met == null) return null
        val onFloor = Vertex(met)
        val centres = listOf(onFloor.position + roll.floor.normalAt(onFloor.position) * radius, roll.centreAt(top.position))
        val ends = listOf(onFloor.position, top.position)
        val surface = roll.surfaceOver(centres)
        requireMeetsSide(surface, side, roll, vertex)
        val section = sectionNear(surface, side.surface, top.position, radius, tolerance, ends)
        val end = along(section, onFloor, top, vertex.position)
        return Joint(
            ends = mapOf(checkNotNull(across) to onFloor),
            contacts = mapOf((roll.edge to roll.floor) to onFloor, (roll.edge to roll.wall) to top),
            links = mapOf(side to listOf(end)),
            blendEnds = mapOf(roll.edge to listOf(end)),
            gone = setOf(up),
        )
    }

    /** Where [side] cuts the contact on the floor; null where it stands on the floor and only its surface run back over the edge does. */
    private fun cutOnFloor(vertex: Vertex, roll: OverRoll, side: Face, across: Edge): Vec3? =
        crossing(roll.floorContact, roll.floorContact.parameter(vertex.position), side.surface, tolerance)?.let(roll.floorContact::point)
            ?.takeUnless { met ->
                val back = ((met - vertex.position) dot outward(roll.edge, vertex).normalized()) < -tolerance.linear
                back && concaveFaces(across, body.usesOf[across].orEmpty()) != null
            }

    /**
     * Where a stretch rolled over a rim ends at a corner where [roll]'s wall runs on smoothly into a third face not
     * filleted: capped by the plane through [vertex], the rim's end `top` along the straight wall seam `up`, and the
     * floor contact `onFloor` of the ball at `top`. `up` stays on the third face and bounds the cap, while it is taken
     * from the covered wall.
     */
    private fun stoppedSide(vertex: Vertex, roll: OverRoll): Joint? {
        val (side, up, top) = smoothWallSeam(vertex, roll) ?: return null
        val centre = outcomeOf { roll.centreAt(top.position) }.orNull()
        val onFloorPos = centre?.let { roll.floor.surface.point(roll.floor.surface.parameters(it)) }
        val plane = onFloorPos?.let { stoppedPlane(vertex, roll, top.position, it) } ?: return null
        val onFloor = Vertex(onFloorPos)
        val cap = stoppedCapEdge(roll.surfaceOver(listOf(checkNotNull(centre), roll.nearCentre)), plane, onFloor, top, vertex.position)
        val floorEdge = stoppedFloorEdge(roll.floor.surface, plane, onFloor, vertex)
        return if (cap != null && floorEdge != null) {
            val capName = FaceName(listOf(roll.floor, roll.wall, side).map { it.name.value }.sorted().joinToString("|", "$name[", "].end"))
            val capFace = Face(plane, true, listOf(closedLoop(listOf(cap, floorEdge, up), plane, true)), capName)
            stoppedOnWall.getOrPut(roll.wall) { LinkedHashSet() }.add(up)
            Joint(
                contacts = mapOf((roll.edge to roll.floor) to onFloor, (roll.edge to roll.wall) to top),
                links = mapOf(roll.floor to listOf(floorEdge)),
                blendEnds = mapOf(roll.edge to listOf(cap)),
                corners = listOf(capFace),
            )
        } else {
            null
        }
    }

    private fun smoothWallSeam(vertex: Vertex, roll: OverRoll): Triple<Face, Edge, Vertex>? {
        val faces = body.facesAt[vertex].orEmpty()
        val side = faces.singleOrNull { it !== roll.floor && it !== roll.wall }
            ?.takeIf { faces.size == CORNER_FACES && touchingAt(roll.wall, it, vertex.position, radius, tolerance.over(body)) }
            ?: return null
        val up = body.edgesEnding(vertex).singleOrNull { edge ->
            body.usesOf[edge].orEmpty().map { it.first }.let { roll.wall in it && side in it }
        }?.takeIf { it.curve is Line } ?: return null
        val top = (if (up.startVertex === vertex) up.endVertex else up.startVertex)
            .takeIf { it === roll.rim.startVertex || it === roll.rim.endVertex }
        return top?.let { Triple(side, up, it) }
    }

    private fun stoppedPlane(vertex: Vertex, roll: OverRoll, top: Vec3, onFloor: Vec3): Plane? {
        val raw = (top - vertex.position) cross (onFloor - vertex.position)
        if (raw.length <= tolerance.linear * tolerance.linear) return null
        val into = if (vertex === roll.edge.startVertex) {
            roll.edge.curve.derivative(roll.edge.start).normalized()
        } else {
            -roll.edge.curve.derivative(roll.edge.end).normalized()
        }
        val outward = raw.normalized().let { if ((it dot into) > 0.0) -it else it }
        return Plane(Frame.fromZ(vertex.position, outward))
    }

    private fun stoppedCapEdge(surface: Surface, plane: Plane, onFloor: Vertex, top: Vertex, near: Vec3): Edge? = when (surface) {
        is Pipe -> pipePlaneSection(surface, plane, onFloor, top, tolerance)
        else -> outcomeOf {
            sectionNear(surface, plane, top.position, radius, tolerance, listOf(onFloor.position, top.position))
        }.orNull()?.let { along(it, onFloor, top, near) }
    }

    private fun stoppedFloorEdge(floorSurface: Surface, plane: Plane, onFloor: Vertex, vertex: Vertex): Edge? = if (floorSurface is Plane) {
        segment(onFloor, vertex)
    } else {
        val mid = (onFloor.position + vertex.position) * 0.5
        outcomeOf {
            sectionNear(floorSurface, plane, vertex.position, radius, tolerance, listOf(onFloor.position, vertex.position))
        }.orNull()?.let { along(it, onFloor, vertex, mid) }
    }

    /**
     * Refuses at once where a ball of [roll]'s [surface] between its two ends lies clear of [side]: every ring of it there
     * lies off the side, so no one cut of the surface by the side runs from the floor's end to the rim's.
     */
    private fun requireMeetsSide(surface: Surface, side: Face, roll: OverRoll, vertex: Vertex) {
        val clear = (surface as? Pipe)?.ballClearOf(side.surface, tolerance) ?: return
        fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the fillet leaves ${side.name} between ${roll.floor.name} and the top of ${roll.wall.name} and comes back to it: " +
                "a fillet cut by a face in more than one place is not built yet",
            listOf(vertex.position, clear),
            listOf(roll.floor.name, roll.wall.name, side.name),
        )
    }

    /** At a split where the ball comes to the rim: both stretches end on the ball's arc from the floor to the rim's split. */
    private fun switched(vertex: Vertex, rolled: Edge): Joint {
        val roll = rolls.getValue(rolled)
        val normal = body.edgesEnding(vertex).single { it !== rolled }
        val onRim = switches.getValue(vertex)
        val centre = roll.centreAt(onRim.position)
        val onFloor = Vertex(roll.floor.surface.point(roll.floor.surface.parameters(centre)))
        val arc = roll.arcThrough(centre, onFloor, onRim, vertex.position)
        return Joint(
            contacts = mapOf(
                (rolled to roll.floor) to onFloor,
                (rolled to roll.wall) to onRim,
                (normal to roll.floor) to onFloor,
                (normal to roll.wall) to onRim,
            ),
            blendEnds = mapOf(rolled to listOf(arc), normal to listOf(arc)),
        )
    }

    /**
     * Where two stretches rolled over rims meet at a corner of their floor and two walls, the rims meeting at the top of
     * the edge between the walls: one ball passes through that point, both end on its arc from the floor to it, and the
     * edge between the walls lies under the blend. In an inside corner the ball rolled along either wall comes to the
     * other's rim before that point, and the two end in a mitre from where that ball stands on the floor ([mitreOver]).
     */
    private fun metOverRims(vertex: Vertex, a: OverRoll, b: OverRoll): Joint {
        val top = listOf(a.rim.startVertex, a.rim.endVertex).singleOrNull { it === b.rim.startVertex || it === b.rim.endVertex }
        val between = body.edgesEnding(vertex).singleOrNull { it !== a.edge && it !== b.edge }
            ?.takeIf { it.startVertex === top || it.endVertex === top }
        if (a.floor !== b.floor || top == null || between == null) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "fillets rolling over the tops of two walls that do not meet at one corner are not built yet",
                listOf(vertex.position),
                listOf(a.floor.name, a.wall.name, b.wall.name),
            )
        }
        val apart = a.centreAt(top.position).distanceTo(b.centreAt(top.position)) > tolerance.linear
        val inside = apart && concaveFaces(between, body.usesOf[between].orEmpty()) != null
        val centre = if (inside) centreAtBoth(vertex, a, b) else a.centreAt(top.position)
        val onFloor = Vertex(a.floor.surface.point(a.floor.surface.parameters(centre)))
        val arc = if (inside) mitreOver(a, b, centre, onFloor to top) else a.arcThrough(centre, onFloor, top, vertex.position)
        return Joint(
            contacts = mapOf(
                (a.edge to a.floor) to onFloor,
                (a.edge to a.wall) to top,
                (b.edge to b.floor) to onFloor,
                (b.edge to b.wall) to top,
            ),
            blendEnds = mapOf(a.edge to listOf(arc), b.edge to listOf(arc)),
            gone = setOf(between),
        )
    }

    /** The centre of the ball that rests on the floor and passes through the rims of [a] and [b] both, in the inside corner at [vertex]. */
    private fun centreAtBoth(vertex: Vertex, a: OverRoll, b: OverRoll): Vec3 {
        val out = listOf(a.floor, a.wall, b.wall).fold(vertex.position) { at, face -> at + face.normalAt(vertex.position) * radius }
        val rim = b.rim.curve
        val from = { t: Double -> a.path.point(t).let { it - rim.point(rim.parameter(it)) } }
        val found = newton(
            a.path.parameter(out),
            { t -> from(t).length - radius },
            { t -> from(t).normalized() dot a.path.derivative(t) },
            tolerance,
        )
        return found?.let(a.path::point) ?: noMitre(a, b, vertex.position)
    }

    /** The mitre of the blends of [a] and [b] between its [ends], from the floor under the ball at [centre] up to the corner the rims meet at. */
    private fun mitreOver(a: OverRoll, b: OverRoll, centre: Vec3, ends: Pair<Vertex, Vertex>): Edge {
        val (one, other) = listOf(a, b).map { it.surfaceOver(listOf(centre, it.nearCentre)) }
        val (from, to) = ends
        return meetingCurve(one, other, from, to, tolerance)?.let { along(it, from, to, (from.position + to.position) / 2.0) }
            ?: noMitre(a, b, to.position)
    }

    private fun noMitre(a: OverRoll, b: OverRoll, at: Vec3): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "fillets rolling over the tops of ${a.wall.name} and ${b.wall.name} do not meet in the corner between them",
        listOf(at),
        listOf(a.floor.name, a.wall.name, b.wall.name),
    )

    /**
     * Where a ball rolled over a rim passes from one floor onto the next, the two meeting smoothly along an edge the
     * fillet leaves: both stretches end on the ball's arc from where it touches that edge to the rim, and that edge
     * starts there.
     */
    private fun handedOver(vertex: Vertex, here: List<Edge>): Joint {
        val (a, b) = here.map(rolls::getValue).let { it.first() to it.last() }
        val handover = split.handovers.getValue(vertex)
        val across = body.edgesEnding(vertex).single { it !in here }
        val onFloor = Vertex(across.curve.point(across.curve.parameter(handover.centre)))
        val arc = a.arcThrough(handover.centre, onFloor, handover.onRim, vertex.position)
        return Joint(
            ends = mapOf(across to onFloor),
            contacts = mapOf(
                (a.edge to a.floor) to onFloor,
                (a.edge to a.wall) to handover.onRim,
                (b.edge to b.floor) to onFloor,
                (b.edge to b.wall) to handover.onRim,
            ),
            blendEnds = mapOf(a.edge to listOf(arc), b.edge to listOf(arc)),
        )
    }

    /**
     * Where a stretch rolled over a rim ends at the rim's own end, on the face beyond it: the ball's surface is cut by
     * that face, from where the ball comes to touch it at the rim to where its contact on the floor meets it, and the
     * rim past there and the floor's edge with that face up to there lie under the blend.
     */
    private fun capped(vertex: Vertex, roll: OverRoll): Joint {
        val cap = split.caps.getValue(vertex)
        val top = checkNotNull(body.usesOf[cap.past]).map { it.first }.single { it !== roll.wall }
        val across = body.edgesEnding(vertex).single { it !== roll.edge && it !== cap.past }
        // The ball's contact on the floor comes to the face between the stretch's other end and the ball that touches it.
        val far = if (roll.edge.startVertex === vertex) roll.edge.endVertex else roll.edge.startVertex
        if (far in split.caps) noCap(roll, vertex, "it is capped at both ends")
        val there = jointAt(far)?.contacts?.get(roll.edge to roll.floor) ?: noCap(roll, vertex, "its other end is not built")
        val (a, b) = roll.path.parameter(there.position + roll.floor.normalAt(there.position) * radius) to roll.path.parameter(cap.centre)
        val met = curveSurfaceContact(roll.floorContact, minOf(a, b), maxOf(a, b), top.surface, tolerance).parameters
            .singleOrNull { across.distanceTo(roll.floorContact.point(it)) <= tolerance.linear }
            ?: noCap(roll, vertex, "its contact on ${roll.floor.name} does not come to ${top.name}")
        val onFloor = Vertex(roll.floorContact.point(met))
        val end = capAcross(roll, top, met, b, onFloor to cap.onRim)
        return Joint(
            ends = mapOf(across to onFloor),
            contacts = mapOf((roll.edge to roll.floor) to onFloor, (roll.edge to roll.wall) to cap.onRim),
            links = mapOf(top to listOf(end)),
            blendEnds = mapOf(roll.edge to listOf(end)),
            gone = setOf(cap.past),
        )
    }

    /**
     * The cap on the plane [top] of [roll]'s ball, from its circle at the spine's parameter [from], through [onFloor],
     * to the one at [to], through [onRim]: on each circle the point the plane meets it at besides the rim's. The circle
     * at a centre c, square to the spine's direction t there, meets the plane along d = t × n, through the rim's point e
     * of it, and again at e - 2((e - c)·d)d, which is smooth along the spine even where the ball comes to touch the
     * plane at the rim and the two points are one. It is written as a cubic B-spline through those points within the
     * resolution, its control points on the plane.
     */
    private fun capAcross(roll: OverRoll, top: Face, from: Double, to: Double, ends: Pair<Vertex, Vertex>): Edge {
        val (onFloor, onRim) = ends
        val n = (top.surface as? Plane)?.frame?.z ?: noCap(roll, onRim, "${top.name} is not a plane")
        val rim = roll.rim.curve
        val at = { s: Double ->
            val c = roll.path.point(s)
            val dc = roll.path.derivative(s)
            val speed = dc.length
            val t = dc / speed
            val dt = roll.path.curvature(s) * speed
            val across = t cross n
            val d = across.normalized()
            val dAcross = dt cross n
            val dd = (dAcross - d * (d dot dAcross)) / across.length
            val tau = rim.parameter(c)
            val e = rim.point(tau)
            val de = rim.derivative(tau).let { r -> r * ((dc dot r) / ((r dot r) - ((c - e) dot rim.curvature(tau)) * (r dot r))) }
            val k = (e - c) dot d
            val dk = ((de - dc) dot d) + ((e - c) dot dd)
            (e - d * (2 * k)) to (de - (d * dk + dd * k) * 2.0)
        }
        val (low, high) = minOf(from, to) to maxOf(from, to)
        val spline = hermiteThrough({ at(it).first }, { at(it).second }, low, high, tolerance.linear)
        return if (from < to) Edge(spline, low, high, onFloor, onRim) else Edge(spline, low, high, onRim, onFloor)
    }

    private fun noCap(roll: OverRoll, vertex: Vertex, why: String): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a fillet rolling over the top of ${roll.wall.name} to its end is not capped there yet: $why",
        listOf(vertex.position),
        listOf(roll.floor.name, roll.wall.name),
    )

    companion object {
        /**
         * The rolls over rims of a [radius] fillet of [edges] of [body]; null where no ball reaches a rim. Down to nothing at [tip],
         * where that is given and a rim runs into its edge there ([tipOf]); else such an edge is left to other ways.
         */
        fun of(body: Body, edges: List<Edge>, radius: Double, name: String, tolerance: Tolerance, tip: Vertex? = null): OverRims? {
            val found = edges.distinct().flatMap { edge -> reaches(body, edge, Section.Round(radius) to name, tip, tolerance) }
            if (found.isEmpty()) return null
            return Splitting(body, found, radius, tolerance).let { split ->
                OverRims(edges.flatMap(split::piecesOf), split, radius, name, tolerance)
            }
        }

        /** Where [edge]'s ball, rolled between its faces, reaches past a rim of either. */
        private fun reaches(body: Body, edge: Edge, round: Pair<Section.Round, String>, tip: Vertex?, tolerance: Tolerance): List<Reach> {
            val (section, name) = round
            val uses = body.usesOf[edge].orEmpty()
            val (first, second) = concaveFaces(edge, uses) ?: return emptyList()
            val straight = edge.curve is Line && first.surface is Plane && second.surface is Plane
            val contactOn: (Face) -> Curve = if (straight) {
                Sweep(edge, first, second, section, tolerance)::contact
            } else {
                outcomeOf { rollingBall(edge, uses, section, name, tolerance) }.orNull()?.let { it::contactOn } ?: return emptyList()
            }
            return listOf(first to second, second to first).flatMap { (floor, wall) ->
                rimsOf(body, wall, edge, tolerance).flatMap { (rim, beyond) ->
                    val last = tip?.takeIf { tipOf(edge, rim, it, section.radius, tolerance) }
                    reach(edge, Over(floor, wall, rim, last) to beyond, contactOn(wall), tolerance)
                }
            }
        }

        /** The faces [edge] runs between, first the one it runs forward on, where it is open and concave; null otherwise. */
        private fun concaveFaces(edge: Edge, uses: List<Pair<Face, Coedge>>): Pair<Face, Face>? {
            if (uses.size != 2 || uses.count { it.second.forward } != 1 || edge.isClosed) return null
            val (first, second) = uses.single { it.second.forward }.first to uses.single { !it.second.forward }.first
            val at = edge.curve.point((edge.start + edge.end) / 2)
            val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
            return (first to second).takeIf { ((first.normalAt(at) cross tangent) dot second.normalAt(at)) >= 0.0 }
        }

        /** The convex edges of [wall] apart from [edge], each with the face beyond it. */
        private fun rimsOf(body: Body, wall: Face, edge: Edge, tolerance: Tolerance): List<Pair<Edge, Face>> =
            wall.edges.filter { it !== edge }.mapNotNull { rim ->
                val uses = body.usesOf[rim].orEmpty()
                val beyond = uses.map { it.first }.singleOrNull { it !== wall } ?: return@mapNotNull null
                val (one, other) = uses.singleOrNull { it.second.forward }?.first to uses.singleOrNull { !it.second.forward }?.first
                if (one == null || other == null) return@mapNotNull null
                val t = (rim.start + rim.end) / 2
                val p = rim.curve.point(t)
                val convex = ((one.normalAt(p) cross rim.curve.derivative(t)) dot other.normalAt(p)) < -tolerance.angular
                (rim to beyond).takeIf { convex }
            }

        /**
         * Where [contact], the ball's contact on the wall along [edge], lies past the rim [rolled] over, beyond the face there: each
         * stretch of the contact's parameter that does, between where it reaches the rim or an end of the edge.
         */
        private fun reach(edge: Edge, rolled: Pair<Over, Face>, contact: Curve, tolerance: Tolerance): List<Reach> {
            val (over, beyond) = rolled
            val middle = contact.parameter(edge.curve.point((edge.start + edge.end) / 2))
            val near = { p: Vec3 ->
                contact.parameter(p).let { t -> contact.period?.let { middle + wrapped(t - middle, -it / 2, it) } ?: t }
            }
            val (from, to) = near(edge.startVertex.position) to near(edge.endVertex.position)
            val past = { t: Double -> pastRim(edge, over.rim, beyond, contact.point(t), tolerance) }
            val atRim = { t: Double -> over.rim.parameterOf(contact.point(t)).let { it > over.rim.start && it < over.rim.end } }
            // The contact faces the rim where some of it, from its middle or an end, lies square to a point inside the rim.
            val whole = listOf(Reach(edge, over, null, null)).takeIf { past(middle) && listOf(from, middle, to).any(atRim) }.orEmpty()
            val crossings = curveSurfaceContact(contact, minOf(from, to), maxOf(from, to), beyond.surface, tolerance).parameters
                .filter(atRim)
            // A rim that comes to the edge's own end is passed whole or not at all: where the contact comes to the face
            // beyond only towards that end, the blend is cut by that face there, as any blend ending on it.
            // One that runs into the edge, touching it, leaves the wall narrower and narrower: that is passed from anywhere on.
            val touches = listOf(over.rim.startVertex, over.rim.endVertex).any { end ->
                (end === edge.startVertex || end === edge.endVertex) && end !== over.tip
            }
            return when {
                touches -> whole.takeIf { crossings.isEmpty() }.orEmpty()
                crossings.isEmpty() -> whole
                else -> stretches(
                    Reach(edge, over, null, null),
                    from to to,
                    crossings.mapNotNull { t ->
                        splitAt(edge, contact.point(t), contact.derivative(t), tolerance)?.let { Cut(contact.point(t), it, t) }
                    },
                    past,
                )
            }
        }

        /**
         * Whether [p], a point of the ball's contact on the wall along [edge], lies past [rim] itself, not only past the face
         * [beyond] it, which reaches on along the wall where the rim does not: the way across the wall from the edge to the
         * contact passes the face beyond at the rim, or near it.
         */
        private fun pastRim(edge: Edge, rim: Edge, beyond: Face, p: Vec3, tolerance: Tolerance): Boolean {
            val outward = { at: Vec3 -> beyond.surface.signedDistance(at) * (if (beyond.forward) 1.0 else -1.0) }
            val q = edge.curve.point(edge.parameterOf(p))
            val (onEdge, onContact) = outward(q) to outward(p)
            if (onContact <= tolerance.linear || onEdge >= onContact) return false
            // Where the rim ends short of the edge's end, the way from the edge's end crosses the face beyond just past
            // the rim's end: within the way's own length of the rim, it is the rim's.
            val across = q + (p - q) * (onEdge / (onEdge - onContact))
            return rim.distanceTo(across) <= p.distanceTo(q)
        }

        /**
         * The stretches of [whole]'s edge whose ball lies [past] the rim, between the [cuts] of the contact's [span] where
         * it comes to the rim: each from a cut, or the edge's end, to the next. A crossing the edge cannot be split at, at
         * or past its end, makes no cut and ends no stretch.
         */
        private fun stretches(whole: Reach, span: Pair<Double, Double>, cuts: List<Cut>, past: (Double) -> Boolean): List<Reach> {
            // Along the contact from the edge's start, so a stretch's ends come in the edge's order.
            val forward = span.first <= span.second
            val bounds = listOf<Cut?>(null) + cuts.sortedBy { if (forward) it.at else -it.at } + null
            val atOf = { cut: Cut?, end: Double -> cut?.at ?: end }
            return bounds.zipWithNext().filter { (a, b) -> past((atOf(a, span.first) + atOf(b, span.second)) / 2) }
                .map { (a, b) -> Reach(whole.edge, whole.over, a, b) }
        }

        /**
         * Where [edge] crosses the plane through [onRim] square to [along], the contact's way there: the edge's point under
         * the ball that comes to the rim, found by Newton's steps from the edge's point nearest it, taken while each comes
         * nearer the plane. Null where that lies at or past an end of the edge, more than the resolution off its own ends.
         */
        private fun splitAt(edge: Edge, onRim: Vec3, along: Vec3, tolerance: Tolerance): Double? {
            val d = along.normalized()
            val off = { t: Double -> abs((edge.curve.point(t) - onRim) dot d) }
            val steps = generateSequence(edge.parameterOf(onRim)) { t ->
                val slope = edge.curve.derivative(t) dot d
                (t - ((edge.curve.point(t) - onRim) dot d) / slope).takeIf { slope != 0.0 && it.isFinite() }
            }
            val found = steps.zipWithNext().takeWhile { (was, next) -> off(next) < off(was) }.lastOrNull()?.second
                ?: edge.parameterOf(onRim)
            val clear = listOf(edge.start, edge.end).all { edge.curve.point(it).distanceTo(edge.curve.point(found)) > tolerance.linear }
            return found.takeIf { it > edge.start && it < edge.end && clear && off(it) <= tolerance.linear }
        }
    }
}

/**
 * Whether [rim], an edge of a face [edge] bounds too, runs into it at [vertex] and touches it there: the face between them
 * narrows to nothing at that end, and so does the blend of [size] that rolls over the rim.
 */
internal fun tipOf(edge: Edge, rim: Edge, vertex: Vertex, size: Double, tolerance: Tolerance): Boolean {
    val ends = listOf(edge, rim).all { it.startVertex === vertex || it.endVertex === vertex }
    if (!ends || edge.isClosed || rim.isClosed) return false
    return (outward(edge, vertex).normalized() - outward(rim, vertex).normalized()).length <= smoothWithin(size, tolerance)
}

/** A ball's [floor], the [wall] it rolls over and the [rim] of the wall it rolls on, and the rim's end where the blend narrows to nothing. */
internal data class Over(val floor: Face, val wall: Face, val rim: Edge, val tip: Vertex? = null)

/**
 * Where a ball rolled along [edge] lies [over] its rim: from [from] to [to], each a split where its contact reaches the
 * rim, or, where null, the edge's start or end; the whole edge where both are null.
 */
internal class Reach(val edge: Edge, val over: Over, val from: Cut?, val to: Cut?) {
    val cuts: List<Cut> get() = listOfNotNull(from, to)
}

/** A split of an edge at [split] under the ball whose contact reaches the rim at [onRim], [at] along the contact. */
internal class Cut(val onRim: Vec3, val split: Double, val at: Double)

/** Where a ball rolled over a rim hands over from one floor to the next: its [centre] there, and the rim's split [onRim] it passes through. */
internal class Handover(val centre: Vec3, val onRim: Vertex)

/** Where a ball rolled over a rim is capped by the face beyond the rim at the rim's end: the rim's split [onRim] where the cap starts, and the rim's piece [past] it. */
internal class Cap(val centre: Vec3, val onRim: Vertex, val past: Edge)

/**
 * [source] with each edge [reaches] splits split there, and each rim where a ball comes to it, hands over on it from one
 * floor to the next ([Handover]) or is capped on it ([Cap]); the stretches rolled over a rim, each with its piece of it.
 */
private class Splitting(
    private val source: Body,
    private val reaches: List<Reach>,
    private val radius: Double,
    private val tolerance: Tolerance,
) {
    private val pieces = LinkedHashMap<Edge, List<Edge>>()
    val switches = LinkedHashMap<Vertex, Vertex>()
    val over = LinkedHashMap<Edge, Over>()
    val handovers = LinkedHashMap<Vertex, Handover>()
    val caps = LinkedHashMap<Vertex, Cap>()

    /** A stretch rolled over its rim: the edge's piece, and the vertices where its ball comes to the rim. */
    private class Rolled(val piece: Edge, val reach: Reach, val switched: Set<Vertex>)

    private val rimCuts = LinkedHashMap<Edge, MutableList<Vertex>>()

    private fun cut(rim: Edge, at: Vec3): Vertex = Vertex(rim.curve.point(rim.parameterOf(at))).also {
        rimCuts.getOrPut(rim) { ArrayList() }.add(it)
    }

    private fun refuse(why: String, at: List<Vec3>): Nothing = fail(FailureKind.UNSUPPORTED_GEOMETRY, why, at)

    private fun rollOf(reach: Reach): OverRoll =
        OverRoll(reach.edge, checkNotNull(source.usesOf[reach.edge]), reach.over, radius, tolerance)

    /** The rim's point the stretch [one] ends on at [vertex], an end of its edge: null where it ends on no point of its own. */
    private fun markAt(vertex: Vertex, one: Rolled, all: List<Rolled>): Vertex? {
        val rim = one.reach.over.rim
        val ends = listOf(rim.startVertex, rim.endVertex)
        val others = all.filter { it !== one && (it.piece.startVertex === vertex || it.piece.endVertex === vertex) }
        val sharing = others.singleOrNull { it.reach.over.rim === rim }
        return when {
            vertex === one.reach.over.tip -> null
            sharing != null -> (handovers[vertex] ?: handover(vertex, one, sharing)).onRim
            others.size == 1 -> ends.firstOrNull {
                it === others.single().reach.over.rim.startVertex ||
                    it === others.single().reach.over.rim.endVertex
            }
            others.isEmpty() && vertex in ends -> (caps[vertex] ?: capAt(vertex, one)).onRim
            else -> null
        }
    }

    /**
     * The ball of [one] as it passes onto [next]'s floor across the straight edge between their two floors, a plane's and
     * one meeting it smoothly there: its centre lies over that edge, square to the plane.
     */
    private fun handover(vertex: Vertex, one: Rolled, next: Rolled): Handover {
        val floor = one.reach.over.floor
        val across = source.edgesEnding(vertex).singleOrNull { edge ->
            val faces = source.usesOf[edge].orEmpty().map { it.first }
            floor in faces && next.reach.over.floor in faces
        }
        val line = across?.curve as? Line
        if (line == null || floor.surface !is Plane) {
            refuse(
                "a fillet rolling over the top of a wall from one face onto another not meeting it along a straight edge of a plane is not built yet",
                listOf(vertex.position),
            )
        }
        val normal = floor.normalAt(vertex.position)
        val square = Plane(Frame.fromZ(vertex.position, line.direction cross normal, normal))
        val roll = rollOf(one.reach)
        // From over the corner, a radius off the floor and the wall: the path has another such centre the wall's side behind it.
        val guess = vertex.position + (normal + one.reach.over.wall.normalAt(vertex.position)) * radius
        val centre = crossing(roll.path, roll.path.parameter(guess), square, tolerance)?.let(roll.path::point)
            ?: refuse(
                "the fillet's ball rolling over the top of ${one.reach.over.wall.name} cannot pass onto ${next.reach.over.floor.name}",
                listOf(vertex.position),
            )
        return Handover(centre, cut(one.reach.over.rim, centre)).also { handovers[vertex] = it }
    }

    /** The ball of [one] where it comes to touch the face beyond its rim, which its rim ends on at [vertex]. */
    private fun capAt(vertex: Vertex, one: Rolled): Cap {
        val rim = one.reach.over.rim
        val top = source.usesOf[rim].orEmpty().map { it.first }.single { it !== one.reach.over.wall }
        val roll = rollOf(one.reach)
        // The ball touches the face at the rim where its centre lies square off the face from the rim, a radius out.
        val centreOver = { t: Double -> rim.curve.point(t).let { it + top.normalAt(it) * radius } }
        val off = { t: Double -> roll.offset.signedDistance(centreOver(t)) }
        val slope = { t: Double -> centreOver(t).let { roll.offset.normal(roll.offset.parameters(it)) } dot rim.curve.derivative(t) }
        val start = rim.parameterOf(vertex.position)
        val centre = newton(start, off, slope, tolerance)?.let(centreOver)
            ?: refuse(
                "the fillet's ball rolling over the top of ${one.reach.over.wall.name} does not come to touch ${top.name}",
                listOf(vertex.position),
            )
        return Cap(centre, cut(rim, centre), rim).also { caps[vertex] = it }
    }

    /**
     * [edge] split at every cut of the stretches [along] it rolled over their rims, and each stretch's piece: one ball
     * cannot roll over two rims at once, so stretches that overlap are refused.
     */
    private fun rolledOf(edge: Edge, along: List<Reach>): Pair<List<Rolled>, List<Edge>> {
        val ordered = along.sortedBy { it.from?.split ?: edge.start }
        val overlap = ordered.zipWithNext().any { (a, b) -> (a.to?.split ?: edge.end) > (b.from?.split ?: edge.start) - tolerance.linear }
        if (overlap) {
            refuse(MORE_THAN_ONE_RIM, along.map { it.edge.midpoint })
        }
        val cuts = ordered.flatMap { it.cuts }.sortedBy { it.split }
        if (cuts.isEmpty()) return ordered.map { Rolled(edge, it, emptySet()) } to listOf(edge)
        val vertices = cuts.associateWith { Vertex(edge.curve.point(it.split)) }
        val stops = listOf(edge.startVertex) + cuts.map(vertices::getValue) + edge.endVertex
        val at = listOf(edge.start) + cuts.map { it.split } + edge.end
        val split = stops.indices.drop(1).map { k -> Edge(edge.curve, at[k - 1], at[k], stops[k - 1], stops[k]) }
        val rolled = ordered.map { reach ->
            val first = reach.from?.let(vertices::getValue) ?: edge.startVertex
            val piece = split.first { it.startVertex === first }
            reach.cuts.forEach { cut -> switches[vertices.getValue(cut)] = cut(reach.over.rim, cut.onRim) }
            Rolled(piece, reach, reach.cuts.map(vertices::getValue).toSet())
        }
        return rolled to split
    }

    val body: Body = run {
        val edgeCuts = LinkedHashMap<Edge, List<Edge>>()
        val rolled = reaches.groupBy { it.edge }.flatMap { (edge, along) ->
            val (stretches, split) = rolledOf(edge, along)
            edgeCuts[edge] = split
            stretches
        }
        val marks = rolled.associateWith { one ->
            listOf(one.piece.startVertex, one.piece.endVertex).map { vertex ->
                if (vertex in one.switched) switches.getValue(vertex) else markAt(vertex, one, rolled)
            }
        }
        if (rimCuts.keys.any {
                it in edgeCuts
            }
        ) {
            refuse("a fillet whose ball rolls over another rolled edge is not built yet", reaches.map { it.edge.midpoint })
        }
        rimCuts.forEach { (rim, cuts) -> pieces[rim] = cutInto(rim, cuts) }
        edgeCuts.forEach { (edge, split) -> if (split.size > 1) pieces[edge] = split }
        rolled.forEach { one ->
            val rim = one.reach.over.rim
            val (a, b) = marks.getValue(one)
            val near = { mark: Vertex?, vertex: Vertex ->
                mark
                    ?: listOf(rim.startVertex, rim.endVertex).minBy { it.position.distanceTo(vertex.position) }
            }
            val from = near(a, one.piece.startVertex)
            val to = near(b, one.piece.endVertex)
            val piece = piecesOf(rim).singleOrNull { setOf(it.startVertex, it.endVertex) == setOf(from, to) }
                ?: refuse(
                    "a fillet whose ball rolls over part of a rim that other stretches split is not built yet",
                    listOf(one.piece.midpoint),
                )
            over[one.piece] = one.reach.over.copy(rim = piece)
        }
        caps.entries.forEach { (vertex, cap) ->
            caps[vertex] =
                Cap(cap.centre, cap.onRim, piecesOf(cap.past).single { it.startVertex === vertex || it.endVertex === vertex })
        }
        val made = source.faces.associateWith { face ->
            if (face.edges.none { it in pieces }) {
                face
            } else {
                face.withLoops(
                    face.loops.map { loop ->
                        Loop(
                            loop.coedges.flatMap { use ->
                                pieces[use.edge]?.let { split ->
                                    (if (use.forward) split else split.reversed()).map { Coedge(it, use.forward) }
                                }
                                    ?: listOf(use)
                            },
                        )
                    },
                )
            }
        }
        over.entries.forEach { it.setValue(it.value.copy(floor = made.getValue(it.value.floor), wall = made.getValue(it.value.wall))) }
        Body(source.faces.map(made::getValue))
    }

    /** [rim] cut at [cuts], its pieces in order along it. */
    private fun cutInto(rim: Edge, cuts: List<Vertex>): List<Edge> {
        val sorted = cuts.sortedBy { rim.parameterOf(it.position) }
        val stops = listOf(rim.startVertex) + sorted + rim.endVertex
        val at = listOf(rim.start) + sorted.map { rim.parameterOf(it.position) } + rim.end
        if (stops.zipWithNext().any { (a, b) -> a.position.distanceTo(b.position) <= tolerance.linear }) {
            refuse("a fillet whose ball comes to a rim at a point of it already met is not built yet", sorted.map { it.position })
        }
        return stops.indices.drop(1).map { k -> Edge(rim.curve, at[k - 1], at[k], stops[k - 1], stops[k]) }
    }

    fun piecesOf(edge: Edge): List<Edge> = pieces[edge] ?: listOf(edge)
}
