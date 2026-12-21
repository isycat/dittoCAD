package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * What blends along a chain of edges that run on smoothly into each other cut away, as one solid: each edge's section
 * ([VaryingSection]) carried along its own stretch, from the plane of the section where it meets the edge before to
 * the one where it meets the edge after, the two stretches sharing that section's corners and edges, so no face of
 * the cutter ends where the next begins. The section's sides stand on its contacts square to the chord between them,
 * out to a lift that leaves the faces' corner inside it at every place, and it is closed across from one side's far end
 * to the other's. Square to the faces they would turn as fast as the faces do, and past a round smaller than the lift
 * they would meet at its core. A chain that closes on itself has no ends; an open one ends in the planes of its sections at [ends], each
 * the parameter of its end piece's path there, past its edge's end where the cut runs on into the open.
 */
internal class ChainCut(
    private val pieces: List<VaryingSection>,
    private val names: List<FaceName>,
    private val closed: Boolean,
    private val ends: Pair<Double, Double>?,
    private val tolerance: Tolerance,
    private val fitSplines: Boolean = true,
) {
    /**
     * A stretch of a [piece]'s path, from where the chain comes into it to where it leaves, whether its sides are the
     * other way round, and what its faces are called.
     */
    private class Stretch(val piece: VaryingSection, val from: Double, val to: Double, val swapped: Boolean, val name: FaceName) {
        val low: Double get() = minOf(from, to)
        val high: Double get() = maxOf(from, to)
    }

    /** A stretch before its sides are matched to the one before it, and the way along its path it runs. */
    private class Run(val piece: VaryingSection, val from: Double, val to: Double, val forward: Boolean, val name: FaceName)

    private val stretches: List<Stretch> = run {
        val count = pieces.size
        val before = { i: Int -> if (i > 0) i - 1 else (count - 1).takeIf { closed && count > 1 } }
        val after = { i: Int -> if (i < count - 1) i + 1 else 0.takeIf { closed && count > 1 } }
        val jointVertex = { i: Int, j: Int ->
            if (closed && count == 2) {
                if (i == 0) pieces[0].edge.endVertex else pieces[0].edge.startVertex
            } else {
                shared(pieces[i], pieces[j])
            }
        }
        val spans = pieces.map { it.span() }
        // The way each piece is run: from the end of its span nearer the joint with the piece before, or farther from the next.
        val forward = pieces.indices.map { i ->
            val piece = pieces[i]
            val near = { at: Vertex, t: Double -> piece.path.point(t).distanceTo(at.position) }
            val (back, ahead) = before(i)?.let { jointVertex(it, i) } to after(i)?.let { jointVertex(i, it) }
            when {
                back != null -> near(back, spans[i].start) <= near(back, spans[i].endInclusive)
                ahead != null -> near(ahead, spans[i].start) > near(ahead, spans[i].endInclusive)
                else -> true
            }
        }
        val froms = pieces.indices.map { if (forward[it]) spans[it].start else spans[it].endInclusive }.toMutableList()
        val tos = pieces.indices.map { if (forward[it]) spans[it].endInclusive else spans[it].start }.toMutableList()
        val leading = LinkedHashMap<Int, Run>()
        val trailing = LinkedHashMap<Int, Run>()
        pieces.indices.mapNotNull { i -> after(i)?.let { i to it } }.forEach { (i, j) ->
            val (one, other) = pieces[i] to pieces[j]
            val vertex = jointVertex(i, j)
            if (one.radius != null) {
                tos[i] = jointAt(one, other, vertex)
                froms[j] = jointAt(other, one, vertex)
            } else {
                // Square to the edges both chamfers' sections are one in the plane through the vertex; where the face
                // beside them changes there, the one whose cut reaches the seam first is carried on past it in the other's face.
                tos[i] = one.at(vertex.position)
                froms[j] = other.at(vertex.position)
                changing(one, other)?.let { (leaving, entering) ->
                    val reaches = jointAt(one, other, vertex)
                    val leaves = jointAt(other, one, vertex)
                    if (beyond(one, reaches, tos[i], forward[i]) < 0.0) {
                        trailing[i] = Run(carried(one, leaving, entering, reaches, tos[i]), reaches, tos[i], forward[i], names[i])
                        tos[i] = reaches
                    } else if (beyond(other, leaves, froms[j], forward[j]) > 0.0) {
                        leading[j] = Run(carried(other, entering, leaving, froms[j], leaves), froms[j], leaves, forward[j], names[j])
                        froms[j] = leaves
                    }
                }
            }
        }
        val runs = pieces.indices.flatMap { i ->
            listOfNotNull(leading[i], Run(pieces[i], froms[i], tos[i], forward[i], names[i]), trailing[i])
        }
        runs.fold(emptyList()) { made, run ->
            val period = run.piece.path.period
            // A whole closed edge runs the whole way round: its span's ends are one place, a turn apart, and wrapping
            // what lies between them leaves the turn or nothing, as the last bit of rounding falls.
            val whole = period != null && pieces.size == 1 && run.piece.edge.isClosed
            val to = period?.let {
                when {
                    whole -> run.from + if (run.forward) it else -it
                    run.forward -> run.from + wrapped(run.to - run.from, 0.0, it)
                    else -> run.from - wrapped(run.from - run.to, 0.0, it)
                }
            } ?: run.to
            val swapped = made.lastOrNull()?.let { last ->
                val there = sides(last, last.to).first
                run.piece.onFirst.point(run.from).distanceTo(there) > run.piece.onSecond.point(run.from).distanceTo(there)
            } ?: false
            made + Stretch(run.piece, run.from, to, swapped, run.name)
        }
    }

    /** The face beside [one] that [other] does not share, and the one beside [other] that [one] does not; null where they share both. */
    private fun changing(one: VaryingSection, other: VaryingSection): Pair<Face, Face>? {
        val (own, theirs) = listOf(one.first, one.second) to listOf(other.first, other.second)
        val leaving = own.firstOrNull { face -> theirs.none { it === face } } ?: return null
        val entering = theirs.firstOrNull { face -> own.none { it === face } } ?: return null
        return leaving to entering
    }

    /**
     * How far past [from] the way [piece] is run [t] lies along its path, a whole turn's worth taken off or on so it is
     * the nearer way round; nought where the two places are within the tolerance of each other.
     */
    private fun beyond(piece: VaryingSection, t: Double, from: Double, forward: Boolean): Double {
        if (piece.path.point(t).distanceTo(piece.path.point(from)) <= tolerance.linear) return 0.0
        val apart = piece.path.period?.let { wrapped(t - from + it / 2, 0.0, it) - it / 2 } ?: (t - from)
        return if (forward) apart else -apart
    }

    /**
     * [piece]'s chamfer cutting [entering] where it has run past the seam from [leaving], between its path's parameters
     * [from] and [to]; refused where its cut does not fit there.
     */
    private fun carried(piece: VaryingSection, leaving: Face, entering: Face, from: Double, to: Double): VaryingSection {
        val reach = piece.path.period?.let { wrapped(to - from + it / 2, 0.0, it) - it / 2 } ?: (to - from)
        return piece.across(leaving, entering, minOf(from, from + reach)..maxOf(from, from + reach)) ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the chamfer cannot be carried on past the seam between ${leaving.name.value} and ${entering.name.value}",
            listOf(piece.edge.midpoint),
            listOf(leaving.name, entering.name),
        )
    }

    /** The vertex [one] and [other]'s edges share. */
    private fun shared(one: VaryingSection, other: VaryingSection): Vertex =
        listOf(one.edge.startVertex, one.edge.endVertex).first { it === other.edge.startVertex || it === other.edge.endVertex }

    /**
     * The parameter of [piece]'s path where it meets [other]'s at [vertex]: where the face beside [piece] that [other]
     * does not share runs on smoothly into [other]'s across the seam between them, its contact crosses that seam, and
     * both blends' sections are one. Over a slanted face that is not the section through the vertex. Between the same
     * two faces it is.
     */
    private fun jointAt(piece: VaryingSection, other: VaryingSection, vertex: Vertex): Double {
        val start = piece.at(vertex.position)
        val (leaving, entering) = changing(piece, other) ?: return start
        val seam = leaving.edges.firstOrNull { edge ->
            entering.edges.any { it === edge } && (edge.startVertex === vertex || edge.endVertex === vertex)
        } ?: return start
        val contact = if (leaving === piece.first) piece.onFirst else piece.onSecond
        val off = { t: Double ->
            val p = contact.point(t)
            val at = seam.curve.parameter(p)
            val foot = seam.curve.point(at)
            (p - foot) dot (seam.curve.derivative(at) cross leaving.normalAt(foot)).normalized()
        }
        return (0 until SETTLING).fold(start) { t, _ ->
            val step = SETTLING_STEP * (1.0 + abs(t))
            val rate = (off(t + step) - off(t - step)) / (2 * step)
            if (rate == 0.0 || abs(off(t)) <= SETTLED) t else t - off(t) / rate
        }
    }

    /** The contacts at [t] of [stretch] in the chain's order of sides. */
    private fun sides(stretch: Stretch, t: Double): Pair<Vec3, Vec3> =
        (stretch.piece.onFirst.point(t) to stretch.piece.onSecond.point(t)).let { if (stretch.swapped) it.second to it.first else it }

    /** The four curves of [stretch] at a lift, in the chain's order: on the one side, out from it, out from the other, on the other. */
    private fun curves(stretch: Stretch, lifted: Pair<Curve, Curve>): List<Curve> {
        val piece = stretch.piece
        val (on, far) = (piece.onFirst to piece.onSecond).let { if (stretch.swapped) it.second to it.first else it } to
            lifted.let { if (stretch.swapped) it.second to it.first else it }
        return listOf(on.first, far.first, far.second, on.second)
    }

    /** What the blend is called in a message. */
    private val kind: String get() = if (pieces.first().radius != null) "fillet" else "chamfer"

    /** The cutter keeps each side's lift through the chain. */
    fun cutter(): Body {
        val lift = lift()
        val curves = stretches.map { curves(it, lifted(it, lift)) }
        requireMeeting(curves)
        val (startAt, endAt) = openEnds()
        val corners = sectionCorners(curves, startAt, endAt)
        val across = corners.indices.map { j ->
            val stretch = stretches.getOrElse(j) { stretches.last() }
            val t = when {
                j == 0 -> startAt
                j < stretches.size -> stretch.from
                else -> endAt
            }
            acrossAt(stretch, t, corners[j])
        }
        val at = { i: Int -> if (closed) i % corners.size else i }
        val faces = stretches.indices.flatMap { i ->
            val span = (if (i == 0) startAt else stretches[i].from) to (if (i == stretches.lastIndex) endAt else stretches[i].to)
            facesOf(stretches[i], curves[i], span, corners[at(i)] to corners[at(i + 1)], across[at(i)] to across[at(i + 1)])
        }
        return Body(if (closed) faces else faces + caps(startAt to endAt, across.first() to across.last()))
    }

    private fun sectionCorners(curves: List<List<Curve>>, startAt: Double, endAt: Double): List<List<Vertex>> = stretches.indices.map { i ->
        val t = if (i == 0) startAt else stretches[i].from
        curves[i].map { Vertex(it.point(t)) }
    }.let { if (closed) it else it + listOf(curves.last().map { c -> Vertex(c.point(endAt)) }) }

    /** Start and end path parameters for the chain, wrapped nearest each end stretch and oriented along a single open stretch. */
    private fun openEnds(): Pair<Double, Double> {
        val (first, last) = stretches.first() to stretches.last()
        val near = { stretch: Stretch, t: Double, to: Double ->
            stretch.piece.path.period?.let { p -> to + wrapped(t - to + p / 2, 0.0, p) - p / 2 } ?: t
        }
        val ordered = ends?.takeUnless { closed }?.let { (start, end) ->
            val flipped = stretches.size == 1 && first.piece.path.period == null &&
                (end - start) * (first.to - first.from) < 0.0
            if (flipped) end to start else start to end
        }
        return ordered?.let { (start, end) -> near(first, start, first.from) to near(last, end, last.to) }
            ?: (first.from to last.to)
    }

    /** An open chain's ends: a plane at each, square to its end piece's path at [ends], bounded by the edges [across] there. */
    private fun caps(ends: Pair<Double, Double>, across: Pair<List<Edge>, List<Edge>>): List<Face> {
        val start = stretches.first().let { stretch ->
            val forward = (if (stretches.size == 1) ends.second else stretch.to) > ends.first
            val way = stretch.piece.path.derivative(ends.first).normalized() * if (forward) -1.0 else 1.0
            Triple(Plane(Frame.fromZ(stretch.piece.path.point(ends.first), way)), across.first, FaceName("${names.first().value}.$START"))
        }
        val end = stretches.last().let { stretch ->
            val forward = ends.second > (if (stretches.size == 1) ends.first else stretch.from)
            val way = stretch.piece.path.derivative(ends.second).normalized() * if (forward) 1.0 else -1.0
            Triple(Plane(Frame.fromZ(stretch.piece.path.point(ends.second), way)), across.second, FaceName("${names.last().value}.$END"))
        }
        return listOf(start, end).map { (plane, edges, name) -> Face(plane, true, listOf(closedLoop(edges, plane, true)), name) }
    }

    /** Equal lifts keep the far side parallel to the chord unless a tight hollow folds a side back. */
    private fun lift(): Pair<Double, Double> {
        val needed = stretches.maxOf { stretch -> samples(stretch).maxOf { t -> reach(stretch, t) } }
        val preferred = needed.coerceAtLeast(pieces.maxOf { it.size })
        val candidates = sequence {
            yield(preferred to preferred)
            if (needed < preferred) yield(needed to needed)
            if (needed.isFinite()) trimmedLift()?.let { yield(it to it) }
            if (preferred.isFinite() && pieces.all { it.radius != null }) {
                separateLifts(preferred)?.let { yield(it) }
                if (needed < preferred) separateLifts(needed)?.let { yield(it) }
            }
        }
        return candidates.firstOrNull(::leavesAll) ?: fail(
            FailureKind.UNSUPPORTED_GEOMETRY,
            "the faces beside the edges turn so far towards each other that the $kind's section cannot be carried along them",
            pieces.map { it.edge.midpoint },
            pieces.flatMap { listOf(it.first.name, it.second.name) }.distinct(),
        )
    }

    private fun leavesAll(heights: Pair<Double, Double>): Boolean =
        heights.first.isFinite() && heights.second.isFinite() && stretches.all { stretch ->
            val lifted = lifted(stretch, heights)
            samples(stretch).all { t -> leaves(stretch, t, lifted) }
        }

    private fun trimmedLift(): Double? {
        val floor = stretches.maxOf { stretch -> samples(stretch).maxOf { t -> cornerHeight(stretch, t) } }
        if (!floor.isFinite()) return null
        val ceiling = stretches.minOf { stretch ->
            val sides = curves(stretch, stretch.piece.lifted(1.0, stretch.low..stretch.high))
            val span = samples(stretch)
            minOf(span.minOf { foldAt(sides.first(), sides[1], it) }, span.minOf { foldAt(sides.last(), sides[2], it) })
        }
        return ((floor + ceiling) * HALF).takeIf { ceiling.isFinite() && floor < ceiling }
    }

    private fun lifted(stretch: Stretch, heights: Pair<Double, Double>): Pair<Curve, Curve> {
        val (a, b) = if (stretch.swapped) heights.second to heights.first else heights
        val span = stretch.low..stretch.high
        val first = stretch.piece.lifted(a, span)
        return if (a == b) first else first.first to stretch.piece.lifted(b, span).second
    }

    private fun separateLifts(mean: Double): Pair<Double, Double>? {
        // The circle's tangents meet over the chord midpoint, where the lifts average to the required clearance.
        val total = 2 * mean
        val limits = stretches.map { stretch ->
            val sides = curves(stretch, stretch.piece.lifted(1.0, stretch.low..stretch.high))
            val span = samples(stretch)
            span.minOf { foldAt(sides.first(), sides[1], it) } to span.minOf { foldAt(sides.last(), sides[2], it) }
        }
        val low = maxOf(0.0, total - limits.minOf { it.second })
        val high = minOf(total, limits.minOf { it.first })
        val left = (low + high) / 2
        return if (low < high) left to total - left else null
    }

    private fun foldAt(contact: Curve, lifted: Curve, t: Double): Double {
        val along = contact.derivative(t)
        val change = along dot (lifted.derivative(t) - along)
        return if (change < 0.0) -(along dot along) / change else Double.POSITIVE_INFINITY
    }

    /** The parameters of [stretch] its sections are checked at, evenly spread. */
    private fun samples(stretch: Stretch): List<Double> = (0..SAMPLES).map { stretch.low + (stretch.high - stretch.low) * it / SAMPLES }

    /**
     * How far out from the chord, square to it, the section's far side must lie at [t] to pass beyond the corner the
     * faces' tangents make there by a quarter of the blend's size; infinite where the tangents do not cross ahead of it.
     */
    private fun reach(stretch: Stretch, t: Double): Double =
        cornerHeight(stretch, t).let { if (it.isFinite()) it + stretch.piece.size * CLEARANCE else it }

    private fun cornerHeight(stretch: Stretch, t: Double): Double {
        val piece = stretch.piece
        val (one, other) = piece.onFirst.point(t) to piece.onSecond.point(t)
        val (normal, otherNormal) = piece.first.normalAt(one).normalized() to piece.second.normalAt(other).normalized()
        val out = piece.lifted(1.0, stretch.low..stretch.high).first.point(t) - one
        // Where the tangents at the two contacts cross: from each contact along its face, square to its normal, in the section.
        val along = (piece.path.derivative(t).normalized() cross normal).normalized()
        val rate = (along dot otherNormal).takeIf { abs(it) > FOLDED } ?: return Double.POSITIVE_INFINITY
        val corner = one + along * (((other - one) dot otherNormal) / rate)
        return ((corner - one) dot out).takeIf { it > 0.0 } ?: Double.POSITIVE_INFINITY
    }

    /**
     * Where one stretch runs on into the next their sections, of [curves], must be one: a fillet's ball's are, and a
     * chamfer's are where its cut is carried on past a seam. Refused where they part.
     */
    private fun requireMeeting(curves: List<List<Curve>>) {
        val joints = (if (closed) stretches.indices else stretches.indices.drop(1)).map { i ->
            (i + stretches.size - 1) % stretches.size to
                i
        }
        val meet = joints.all { (one, other) ->
            (0 until CURVES).all { k ->
                curves[one][k].point(stretches[one].to).distanceTo(curves[other][k].point(stretches[other].from)) <=
                    tolerance.linear
            }
        }
        if (!meet) {
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "the $kind's sections either side of where its edges run on into each other part, where the face beside " +
                    "them changes across a seam: carried past the edges there it is not built yet",
                joints.map { (_, other) -> curves[other].first().point(stretches[other].from) },
                pieces.flatMap { listOf(it.first.name, it.second.name) }.distinct(),
            )
        }
    }

    /**
     * The faces of [stretch] over its path's parameters [span], along its four [curves]: its three sides and the blend's
     * own face, between the [sections] at its two ends, whose edges across are [across].
     */
    private fun facesOf(
        stretch: Stretch,
        curves: List<Curve>,
        span: Pair<Double, Double>,
        sections: Pair<List<Vertex>, List<Vertex>>,
        across: Pair<List<Edge>, List<Edge>>,
    ): List<Face> {
        val (from, to) = span
        val low = minOf(from, to)
        val high = maxOf(from, to)
        val fitted = fittedRails(stretch, curves, low, high)
        val used = if (fitted != null && stretch.piece.radius != null) {
            listOf(curves[0], fitted[1], fitted[2], curves[3])
        } else {
            fitted ?: curves
        }
        val long = (0 until CURVES).map { k -> edgeAlong(used[k], from, to, sections.first[k], sections.second[k]) }
        val middle = (from + to) / 2
        val inside = (midOfBlend(stretch, used, middle) + (used[1].point(middle) + used[2].point(middle)) * HALF) * HALF
        val sides = (0 until SIDES).map { k ->
            val surface = fitted?.let { ruledSpline(it[k], it[k + 1]) } ?: between(used[k], used[k + 1], low..high)
            val at = (used[k].point(middle) + used[k + 1].point(middle)) * HALF
            val bounds = listOf(long[k], long[k + 1], across.first[k], across.second[k])
            face(surface, at, inside, bounds, FaceName("${stretch.name.value}.${SIDE_NAMES[k]}"))
        }
        val bounds = listOf(long.first(), long.last(), across.first[SIDES], across.second[SIDES])
        val blendSurface = fitted?.takeIf { stretch.piece.radius == null }?.let { ruledSpline(it.first(), it.last()) }
            ?: stretch.piece.surface
        return sides + face(blendSurface, midOfBlend(stretch, used, middle), inside, bounds, stretch.name)
    }

    private fun fittedRails(stretch: Stretch, curves: List<Curve>, low: Double, high: Double): List<BSplineCurve>? {
        if (!fitSplines) return null
        val piece = stretch.piece
        val slow = piece.first.surface.let { it is BSplineSurface || it is OffsetSurface } ||
            piece.second.surface.let { it is BSplineSurface || it is OffsetSurface }
        val eligible = (piece.radius != null || piece.surface is Ruled) && high > low && (!closed || stretches.size > 1) && slow
        return if (!eligible) {
            null
        } else {
            outcomeOf { hermitesThrough(curves.map { c -> c::point to c::derivative }, low, high, tolerance.linear) }.orNull()
        }
    }

    private fun ruledSpline(one: BSplineCurve, other: BSplineCurve): BSplineSurface =
        BSplineSurface(one.degree, 1, one.knots, listOf(0.0, 0.0, 1.0, 1.0), one.points.zip(other.points) { p, q -> listOf(p, q) })

    /** The edge along [curve] between its points at [from] and [to], ending at [enter] and [leave]. */
    private fun edgeAlong(curve: Curve, from: Double, to: Double, enter: Vertex, leave: Vertex): Edge =
        if (from <= to) Edge(curve, from, to, enter, leave) else Edge(curve, to, from, leave, enter)

    /** The surface between two of the section's curves over [span] of them: a plane between two parallel lines, else ruled. */
    private fun between(one: Curve, other: Curve, span: ClosedFloatingPointRange<Double>): Surface {
        if (one is Line && other is Line && (one.direction cross other.direction).length <= PARALLEL) {
            val across = other.origin - one.origin
            return Plane(Frame.fromZ(one.origin, one.direction cross across, one.direction))
        }
        return Ruled(one, other, span)
    }

    /** A face of the cutter on [surface], its outward normal away from [inside], bounded by [edges]. */
    private fun face(surface: Surface, at: Vec3, inside: Vec3, edges: List<Edge>, name: FaceName): Face {
        val outwards = (surface.normal(surface.parameters(at)) dot (at - inside)) > 0.0
        if (closed) {
            val (one, other) = edges[0] to edges[1]
            if (one.startVertex === one.endVertex &&
                stretches.size == 1
            ) {
                return Face(surface, outwards, band(surface, outwards, one, other), name)
            }
        }
        return Face(surface, outwards, listOf(closedLoop(edges.distinct(), surface, outwards)), name)
    }

    /** A band's two loops round a closed path, each one closed edge, the face on the left of each about its outward normal. */
    private fun band(surface: Surface, outwards: Boolean, one: Edge, other: Edge): List<Loop> {
        val t = (one.start + one.end) * HALF
        val (here, there) = one.curve.point(t) to other.curve.point(t)
        val normal = surface.normal(surface.parameters(here)) * if (outwards) 1.0 else -1.0
        val forward = ((normal cross one.curve.derivative(t)) dot (there - here)) > 0.0
        return listOf(Loop(listOf(Coedge(one, forward))), Loop(listOf(Coedge(other, !forward))))
    }

    /**
     * The section's edges across at [t] of [stretch] between its [corners] (on the one side, out from it, out from the
     * other, on the other): its two sides, its far side, and the blend's own arc or line.
     */
    private fun acrossAt(stretch: Stretch, t: Double, corners: List<Vertex>): List<Edge> {
        val (onOne, farOne, farOther, onOther) = corners
        val piece = stretch.piece
        val own = piece.radius?.let { r ->
            val centre = piece.path.point(t)
            val circle = Circle(Frame.fromZ(centre, piece.path.derivative(t).normalized(), onOne.position - centre), r)
            along(circle, onOne, onOther, (onOne.position + onOther.position) * HALF)
        } ?: segment(onOne, onOther)
        return listOf(segment(onOne, farOne), segment(farOne, farOther), segment(farOther, onOther), own)
    }

    /** The middle of the blend's arc or line in the section at [t]. */
    private fun midOfBlend(stretch: Stretch, curves: List<Curve>, t: Double): Vec3 {
        val (one, other) = curves.first().point(t) to curves.last().point(t)
        val centre = stretch.piece.centreAt(t) ?: return (one + other) * HALF
        return centre + ((one + other) * HALF - centre).normalized() * checkNotNull(stretch.piece.radius)
    }

    /** Whether at [t] each side of [stretch] leaves its face outward, its far curve of [lifted] running on the way its contact does. */
    private fun leaves(stretch: Stretch, t: Double, lifted: Pair<Curve, Curve>): Boolean {
        val piece = stretch.piece
        val (one, other) = piece.onFirst.point(t) to piece.onSecond.point(t)
        val (normal, otherNormal) = piece.first.normalAt(one).normalized() to piece.second.normalAt(other).normalized()
        return ((lifted.first.point(t) - one).normalized() dot normal) > FOLDED &&
            ((lifted.second.point(t) - other).normalized() dot otherNormal) > FOLDED &&
            !folds(piece.onFirst, lifted.first, t) && !folds(piece.onSecond, lifted.second, t)
    }

    /** Whether [lifted] off [contact] runs back the other way at [t], or all but stops: lifted past the face's hollow. */
    private fun folds(contact: Curve, lifted: Curve, t: Double): Boolean {
        val (on, off) = contact.derivative(t) to lifted.derivative(t)
        return (on dot off) <= FOLDED * on.length * off.length.coerceAtLeast(on.length)
    }

    private companion object {
        const val SAMPLES = 16
        const val SETTLING = 40
        const val SETTLING_STEP = 1e-7
        const val SETTLED = 1e-12
        const val CLEARANCE = 0.25
        const val FOLDED = 0.05
        const val HALF = 0.5
        const val SIDES = 3
        const val CURVES = 4
        const val PARALLEL = 1e-9
        val SIDE_NAMES = listOf("side0", "far", "side1")
        const val START = "start"
        const val END = "end"
    }
}
