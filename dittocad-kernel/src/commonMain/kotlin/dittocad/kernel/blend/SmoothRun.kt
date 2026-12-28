package dittocad.kernel.blend

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/**
 * Two blends of one kind and size sharing face `s`, whose edges run on into each other smoothly at [vertex] while their
 * other faces `x` and `y` meet there without a crease along the edge `g`, as a straight edge runs on into the arc of a
 * rounded corner.
 *
 * Two fillets roll one ball through: the paths of its centre join over the point of `g` both contacts reach, and both
 * end on the ball's arc there between its contacts. Where `s` is square to `g` that arc lies across the vertex; where it
 * slants, as a sloping floor under an upright rounded corner, it lies along the edge from it.
 *
 * Two chamfers end on one line across the vertex where their cuts in `x` and `y` meet on it. Where `s` slants they do
 * not: each cut lies at the chamfer's distance from its own edge, and one reaches `g` before its edge reaches the
 * vertex. From there to the vertex that edge's chamfer is cut in the other blend's face instead, a band of its own
 * between the two chamfers.
 */
internal class SmoothRun(
    private val vertex: Vertex,
    private val a: Ending,
    private val b: Ending,
    private val between: (Face, Face) -> Edge,
    private val cornerName: (List<Face>) -> FaceName,
    private val tolerance: Tolerance,
    /** The resolution the body was made at: a file's faces that run on into each other meet only as nearly as it fits. */
    private val fit: Tolerance = tolerance,
) {
    private val at = vertex.position
    private val s = listOf(a.first, a.second).single { it === b.first || it === b.second }
    private val x = other(a)
    private val y = other(b)
    private val g by lazy { between(x, y) }
    private val t = a.edge.curve.derivative(a.edge.parameterOf(at)).normalized()
    private val across = Plane(Frame.fromZ(at, t))

    private fun other(ending: Ending) = if (ending.first === s) ending.second else ending.first

    private val near = maxOf(a.size * SMOOTH, fit.linear)

    private fun reaches(curve: Curve, p: Vec3) = curve.point(curve.parameter(p)).distanceTo(p) <= near

    /**
     * Whether [curve], a contact of one of two fillets, passes [p], where the other's ball touches. Faces a file laid
     * to run on into each other at the vertex part a little along `g`, so the two balls' contacts pass each other
     * there by less than can be kept or shown ([LOOSEST_FIT]): the fillets are one run all the same, and the joint's
     * vertices lie that loosely on them ([Joint.loose]).
     */
    private fun rollsBy(curve: Curve, p: Vec3) = curve.point(curve.parameter(p)).distanceTo(p) <= maxOf(near, LOOSEST_FIT)

    /**
     * How nearly a contact must cross `g` to meet it there: as nearly as the contacts must meet each other. The two run
     * along `g`'s faces as a file put them, which are tangent only as nearly as its edges lie on them (report 405).
     */
    private val meeting = tolerance.copy(linear = near)

    /** The joint, or null where the blends do not run on smoothly or their contacts do not meet as either kind's do. */
    fun joint(): Joint? {
        val smooth = smoothWithin(a.size, fit)
        val runsOn = turnBetween(a, b, at) <= smooth &&
            (x.normalAt(at) - y.normalAt(at)).length <= smooth
        return when {
            !runsOn || a.flat != b.flat || abs(a.size - b.size) > tolerance.linear -> null
            a.flat -> straightAcross() ?: handedOver()
            else -> rolledThrough()
        }
    }

    private fun rolledThrough(): Joint? {
        val onSide = tried { crossingNear(a.contactOn(x), g.curve, at, meeting) }?.takeIf { rollsBy(b.contactOn(y), it) } ?: return null
        // The ball touches `x` there from one side or the other: from the side its contact on `s` is the blends' own.
        val (centre, onS) = listOf(1.0, -1.0).firstNotNullOfOrNull { way ->
            val centre = onSide + x.normalAt(onSide) * (a.size * way)
            // Past a side of a file's face the foot lies on the face carried on, as its signed distance has it.
            val foot = centre - s.surface.gradient(centre) * s.surface.signedDistance(centre)
            val touches = abs(centre.distanceTo(foot) - a.size) <= near
            (centre to foot).takeIf { touches && rollsBy(a.contactOn(s), foot) && rollsBy(b.contactOn(s), foot) }
        } ?: return null
        val axis = ((onS - centre) cross (onSide - centre)).normalized()
        val (from, to) = Vertex(onS) to Vertex(onSide)
        return ended(from, to, along(Circle(Frame.fromZ(centre, axis), a.size), from, to, at))
    }

    private fun straightAcross(): Joint? {
        val onS = Vertex(crossingNear(a.contactOn(s), across, at, a.size, tolerance))
        val onSide = Vertex(crossingNear(a.contactOn(x), across, at, a.size, tolerance))
        if (s.surface is Cylinder && b.edge.curve is Circle && missed(g.curve, onSide) > tolerance.linear) return null
        if (!reaches(b.contactOn(s), onS.position) || !reaches(b.contactOn(y), onSide.position)) return null
        return ended(onS, onSide, segment(onS, onSide))
    }

    /** Both blends ending on one [section] from their contact on `s` to their contact beside it, on `g`. */
    private fun ended(onS: Vertex, onSide: Vertex, section: Edge): Joint {
        val loose = mapOf(
            onS to maxOf(missed(a.contactOn(s), onS), missed(b.contactOn(s), onS)),
            onSide to maxOf(missed(a.contactOn(x), onSide), missed(b.contactOn(y), onSide)),
        ).filterValues { it > tolerance.linear }
        return Joint(
            ends = mapOf(g to onSide),
            contacts = mapOf((a.edge to s) to onS, (a.edge to x) to onSide, (b.edge to s) to onS, (b.edge to y) to onSide),
            blendEnds = mapOf(a.edge to listOf(section), b.edge to listOf(section)),
            loose = loose,
            looseEdges = loose.values.maxOrNull()?.let { mapOf(section to it) }.orEmpty(),
        )
    }

    /** How far [curve] passes from [end]: no further than [near], as the faces the blends run on along meet. */
    private fun missed(curve: Curve, end: Vertex) = curve.point(curve.parameter(end.position)).distanceTo(end.position)

    /** Where [ending]'s cut beside `s` reaches `g`, by its edge's parameter there; null where it does not. */
    private fun reachOf(ending: Ending): Pair<Vec3, Double>? {
        val on = tried { crossingNear(ending.contactOn(other(ending)), g.curve, at, meeting) } ?: return null
        val curve = ending.edge.curve
        val corner = ending.edge.parameterOf(at)
        val raw = curve.parameter(on)
        return on to (curve.period?.let { corner + wrapped(raw - corner, -it / 2, it) } ?: raw)
    }

    /** Whether [reach], by the parameter of [ending]'s edge, lies on the edge short of the vertex. */
    private fun shortOfCorner(ending: Ending, reach: Double): Boolean {
        val edge = ending.edge
        val corner = edge.parameterOf(at)
        val short = abs(reach - corner) * edge.curve.derivative(corner).length > tolerance.linear
        return short && reach > edge.start && reach < edge.end
    }

    private fun handedOver(): Joint? {
        val (over, reach) = listOf(a, b).mapNotNull { ending -> reachOf(ending)?.let { ending to it } }
            .singleOrNull { (ending, reach) -> shortOfCorner(ending, reach.second) } ?: return null
        val under = if (over === a) b else a
        val beside = other(under)
        val corner = over.edge.parameterOf(at)
        val span = minOf(reach.second, corner)..maxOf(reach.second, corner)
        val underOnS = crossingNear(under.contactOn(s), across, at, a.size, tolerance)
        val underBeside = crossingNear(under.contactOn(beside), across, at, a.size, tolerance)
        val foot = { surface: Surface, towards: Vec3 ->
            val side = if (((surface.gradient(at) cross over.edge.curve.derivative(corner)) dot (towards - at)) > 0.0) 1.0 else -1.0
            NormalFoot(over.edge.curve, surface, a.size, side, span)
        }
        val band = Ruled(foot(s.surface, underOnS), foot(beside.surface, underBeside))
        val cuts = { cut: Curve, t: Double, wanted: Vec3 -> cut.point(t).distanceTo(wanted) <= near }
        val met = reaches(over.contactOn(s), band.first.point(reach.second)) && cuts(band.first, corner, underOnS) &&
            cuts(band.second, corner, underBeside) && cuts(band.second, reach.second, reach.first)
        if (!met) return null
        val (overOnS, onG) = Vertex(band.first.point(reach.second)) to Vertex(reach.first)
        val (underS, underSide) = Vertex(underOnS) to Vertex(underBeside)
        val stretch = { curve: Curve, there: Vertex, here: Vertex ->
            if (reach.second < corner) Edge(curve, reach.second, corner, there, here) else Edge(curve, corner, reach.second, here, there)
        }
        val (cutS, cutBeside) = stretch(band.first, overOnS, underS) to stretch(band.second, onG, underSide)
        val (overEnd, underEnd) = segment(overOnS, onG) to segment(underS, underSide)
        val forward = facesOut(band, over, span, at)
        val loop = closedLoop(listOf(cutS, underEnd, cutBeside, overEnd), band, forward)
        val face = Face(band, forward, listOf(loop), cornerName(listOf(s, x, y)))
        return Joint(
            ends = mapOf(g to onG),
            contacts = mapOf(
                (over.edge to s) to overOnS,
                (over.edge to other(over)) to onG,
                (under.edge to s) to underS,
                (under.edge to beside) to underSide,
            ),
            links = mapOf(s to listOf(cutS), beside to listOf(cutBeside)),
            blendEnds = mapOf(over.edge to listOf(overEnd), under.edge to listOf(underEnd)),
            corners = listOf(face),
        )
    }
}

private const val HALF = 0.5

/**
 * Whether [band], a chamfer along [span] of [along]'s edge, faces the way its natural normal does near [at], an end of
 * that edge: towards an edge it removes, away from one it fills.
 */
internal fun facesOut(band: Ruled, along: Ending, span: ClosedFloatingPointRange<Double>, at: Vec3): Boolean {
    val middle = Vec2((span.start + span.endInclusive) / 2, HALF)
    val contact = along.contactOn(along.first).let { it.point(it.parameter(at)) }
    val convex = (along.second.normalAt(at) dot (contact - at)) < 0.0
    return ((band.normal(middle) dot (along.edge.curve.point(middle.x) - band.point(middle))) > 0.0) == convex
}

/**
 * Two fillets of one size whose edges run on into each other smoothly at [vertex], where each of the first's faces runs
 * on without a crease into one of the second's across an edge not blended: four faces, as where an upright edge runs on
 * over the round at a wall's foot. One ball rolls through: its contacts cross those two edges where it touches both
 * there, and both fillets end on its arc between them, or where it comes to one of the edges before the other, on an arc
 * each at either ([StaggeredPass]). Null where the contacts do not cross the edges so.
 */
internal class SmoothPass(
    private val vertex: Vertex,
    private val a: Ending,
    private val b: Ending,
    /** The edges at the vertex, each with the faces it lies between. */
    private val edges: Map<Edge, List<Face>>,
    private val cornerName: (List<Face>) -> FaceName,
    private val tolerance: Tolerance,
    private val fit: Tolerance = tolerance,
) {
    private val at = vertex.position
    private val near = maxOf(a.size * SMOOTH, fit.linear)
    private val meeting = tolerance.copy(linear = near)
    private val smooth = if (a.flat) smoothWithin(a.size, fit) else SMOOTH

    /** How far [curve], a contact, passes from [p], where the other blend's ball touches. */
    private fun missed(curve: Curve, p: Vec3) = curve.point(curve.parameter(p)).distanceTo(p)

    /** Whether [curve] passes [p] as nearly as faces a file laid to run on into each other let it, as [SmoothRun] has it. */
    private fun reaches(curve: Curve, p: Vec3) = missed(curve, p) <= maxOf(near, LOOSEST_FIT)

    /** Each face of [a] with the face of [b] it runs on into, and the edge between them. */
    private fun paired(): List<FacePair>? = listOf(a.first, a.second).map { f ->
        edges.filterKeys { it !== a.edge && it !== b.edge }.firstNotNullOfOrNull { (g, two) ->
            val h = two.singleOrNull { it !== f }?.takeIf { f in two && (it === b.first || it === b.second) }
            h?.takeIf { (f.normalAt(at) - it.normalAt(at)).length <= smooth }?.let { FacePair(f, it, g) }
        } ?: return null
    }.takeIf { (p, q) -> p.into !== q.into }

    /** Whether the two are fillets of one size whose edges run on into each other without a turn. */
    private fun alike(): Boolean {
        val sizes = a.flat == b.flat && abs(a.size - b.size) <= tolerance.linear
        return sizes && turnBetween(a, b, at) <= smooth
    }

    fun joint(): Joint? = paired()?.takeIf { alike() }?.let { pairs ->
        if (a.flat) {
            ChamferPass(vertex, a, b, pairs.map { SidePass(it.from, it.into, it.seam) }, tolerance, near).joint(cornerName)
        } else {
            through(pairs[0], pairs[1]) ?: StaggeredPass(vertex, a, b, pairs, cornerName, tolerance, fit).joint()
        }
    }

    /** Where [a]'s contact on the first of [pair] crosses the edge between them, [b]'s on the second reaching it too. */
    private fun crossing(pair: FacePair): Vec3? =
        tried { crossingNear(a.contactOn(pair.from), pair.seam.curve, at, meeting) }?.takeIf { reaches(b.contactOn(pair.into), it) }

    /** The ball through the crossings on [p]'s and [q]'s edges, both fillets ending on its arc between them. */
    private fun through(p: FacePair, q: FacePair): Joint? {
        val (onP, onQ) = listOf(p, q).map { crossing(it) ?: return null }
        val (from, to) = Vertex(onP) to Vertex(onQ)
        val section = along(sectionThrough(p.from to onP, q.from to onQ) ?: return null, from, to, at)
        val across = strayed(section)
        if (across > maxOf(near, LOOSEST_FIT)) return null
        val loose = mapOf(
            from to maxOf(missed(a.contactOn(p.from), onP), missed(b.contactOn(p.into), onP)),
            to to maxOf(missed(a.contactOn(q.from), onQ), missed(b.contactOn(q.into), onQ)),
        ).filterValues { it > tolerance.linear }
        return Joint(
            ends = mapOf(p.seam to from, q.seam to to),
            contacts = mapOf(
                (a.edge to p.from) to from,
                (a.edge to q.from) to to,
                (b.edge to p.into) to from,
                (b.edge to q.into) to to,
            ),
            blendEnds = mapOf(a.edge to listOf(section), b.edge to listOf(section)),
            loose = loose,
            looseEdges = mapOf(section to maxOf(across, loose.values.maxOrNull() ?: 0.0)).filterValues { it > tolerance.linear },
        )
    }

    /** How far [section] strays from either fillet's surface, at its middle and the middles of its halves. */
    private fun strayed(section: Edge): Double {
        val middle = (section.start + section.end) / 2
        return listOf((section.start + middle) / 2, middle, (middle + section.end) / 2).map(section.curve::point)
            .maxOf { on -> listOf(a, b).maxOf { abs(it.surface.signedDistance(on)) } }
    }

    /**
     * The ball's section between its contacts on two faces, each given with where the ball touches it: a circle where one
     * ball touches both there, its centre a radius off each face along its normal, on the side the fillets roll.
     */
    private fun sectionThrough(p: Pair<Face, Vec3>, q: Pair<Face, Vec3>): Curve? {
        val (onP, onQ) = p.second to q.second
        val (normalP, normalQ) = p.first.normalAt(onP) to q.first.normalAt(onQ)
        val (byP, byQ) = listOf(a.size, -a.size).map { way -> onP + normalP * way to onQ + normalQ * way }
            .minBy { (one, other) -> one.distanceTo(other) }
        val once = byP.distanceTo(byQ) <= near && ((byP - onQ).normalized() cross normalQ).length <= SMOOTH
        if (!once) return slanted(byP to onP, byQ to onQ)
        return Circle(Frame.fromZ(byP, ((onP - byP) cross (onQ - byP)).normalized()), a.size)
    }

    /**
     * The section from [first] to [last], each the ball's centre and its contact where it crosses one of the edges, for a
     * ball that crosses the one a little before the other: it turns from one contact to the other as it goes.
     */
    private fun slanted(first: Pair<Vec3, Vec3>, last: Pair<Vec3, Vec3>): Curve? {
        val (from, to) = listOf(first, last).map { (centre, on) -> (on - centre).normalized() }
        val turn = acos((from dot to).coerceIn(-1.0, 1.0))
        val goes = last.first - first.first
        if (turn <= SMOOTH || goes.length >= a.size) return null
        val square = (to - from * cos(turn)) * (1 / sin(turn))
        return hermiteThrough(
            { s -> first.first + goes * s + (from * cos(turn * s) + square * sin(turn * s)) * a.size },
            { s -> goes + (square * cos(turn * s) - from * sin(turn * s)) * (a.size * turn) },
            0.0,
            1.0,
            tolerance.linear,
        )
    }
}

/** The sine between the ways two blends' edges run at [at], by whichever says it nearer: the edges' curves, or the faces they lie between. */
internal fun turnBetween(a: Ending, b: Ending, at: Vec3): Double {
    val curves = listOf(a, b).map { it.edge.curve.derivative(it.edge.parameterOf(at)).normalized() }
    // A file fits an edge's curve to where its faces meet, so the faces say which way the edge goes more nearly than it does.
    val faces = listOf(a, b).map { (it.first.normalAt(at) cross it.second.normalAt(at)) }
    val byFaces = if (faces.all { it.length > SMOOTH }) (faces[0].normalized() cross faces[1].normalized()).length else Double.MAX_VALUE
    return minOf((curves[0] cross curves[1]).length, byFaces)
}
