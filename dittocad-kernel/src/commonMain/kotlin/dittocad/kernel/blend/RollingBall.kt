package dittocad.kernel.blend

import dittocad.kernel.construct.ruledAsSpline
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meet
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.OnSheets
import dittocad.kernel.geometry.PAST_BORDER
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.Seed
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.Wanted
import dittocad.kernel.geometry.beyond
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.geometry.checkOffsetFits
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.endTangent
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.leg
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.ranOn
import dittocad.kernel.geometry.sweepWay
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * A fillet along an edge between any two faces: a ball of the radius rolled between them. Its centre runs where the
 * faces' offsets by the radius meet, on the branch beside the edge, and it touches each face at the centre's nearest
 * point. A centre path that is a line or a circle sweeps a cylinder or a torus, which keep volumes exact; any other path
 * sweeps a pipe round it. Along a closed edge the blend is a band; along an open one its ends are its corners' work.
 */
internal class RollingBall(
    val edge: Edge,
    uses: List<Pair<Face, Coedge>>,
    section: Section,
    private val name: String,
    private val tolerance: Tolerance,
    /**
     * The path the ball rolls on the faces as a file drew them, where these are those run on past their borders: the
     * path is then that, walked on where it leaves them ([ranOn]), neither followed nor searched for anew.
     */
    private val drawnPath: Curve? = null,
    /**
     * The far edge of each face the ball passes over whole and turns on ([OverValley]): its centre stays the radius from that
     * edge, and from the other face, and it touches the edge where it would have touched the face past it.
     */
    private val turning: Map<Face, Edge> = emptyMap(),
    /**
     * How far past the edge's ends the ball's path is wanted where that is further than the ball itself reaches: out to
     * where its fillet meets one of another radius at a corner ([BlendBuild]).
     */
    private val pastEnds: Double = 0.0,
) {
    val first: Face = uses.single { it.second.forward }.first
    val second: Face = uses.single { !it.second.forward }.first

    /** The ball's radius. */
    val size: Double = (section as? Section.Round)?.radius ?: fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "chamfers on curved edges other than square rims are not built yet: their contacts are offset curves on each face",
        listOf(edge.midpoint),
        listOf(first.name, second.name),
    )
    private val middle = edge.curve.point((edge.start + edge.end) / 2)
    private val travel = edge.curve.derivative((edge.start + edge.end) / 2).normalized()
    private val intoFirst = first.normalAt(middle) cross travel

    init {
        BlendWork.rolled()
        if ((intoFirst + (travel cross second.normalAt(middle))).length <= tolerance.angular) {
            fail(
                FailureKind.INVALID_INPUT,
                "${first.name} and ${second.name} run on smoothly into each other at this edge: no ball rolls between them",
                listOf(middle),
                listOf(first.name, second.name),
            )
        }
    }

    val convex: Boolean = (intoFirst dot second.normalAt(middle)) < 0.0

    /** How far a face's offset lies along its surface's normal: the ball's centre is the radius off the face, on its side. */
    private fun offsetBy(face: Face): Double = size * (if (convex) -1.0 else 1.0) * (if (face.forward) 1.0 else -1.0)

    private fun offsetOf(face: Face): Surface = turning[face]?.let { about(it, face) } ?: rolledOn(face).offset(offsetBy(face))

    /** The surface the ball rolls on: a chamfer's along a curved edge has no offset of its own kind, so it is written as a spline. */
    private fun rolledOn(face: Face): Surface = when (val surface = face.surface) {
        is Ruled -> face.ruledAsSpline(surface, tolerance) ?: surface
        is BSplineSurface -> runPastEnd(surface) ?: surface
        else -> surface
    }

    private val cornerReach by lazy { pastSharpCorners(edge, first to second, size, tolerance) }

    // One contact can reach the end cut while the other still lies beyond it.
    private fun runPastEnd(surface: BSplineSurface): BSplineSurface? {
        if (turns) return null
        val tip = vanishing.singleOrNull() ?: return runPastCorners(surface)
        val end = if (tip === edge.startVertex) edge.endVertex else edge.startVertex
        val at = surface.parameters(end.position)
        val other = surface.parameters(tip.position)
        return surface.pastRuling(at, other, size)
    }

    private fun runPastCorners(surface: BSplineSurface): BSplineSurface? {
        if (convex || edge.curve !is Line || vanishing.isNotEmpty()) return null
        val floor = if (first.surface === surface) second else first
        if (floor.surface !is Plane || cornerReach <= 0.0) return null
        val start = surface.parameters(edge.startVertex.position)
        val end = surface.parameters(edge.endVertex.position)
        return surface.pastFoot(start, end, cornerReach + size)
    }

    private fun supportOf(face: Face): Surface {
        if (face.surface !is BSplineSurface) return face.surface
        val offset = if (face === first) firstOffset else secondOffset
        return (offset as? OffsetSurface)?.base ?: face.surface
    }

    /** Where a ball's centre may lie that passes through [turned], the edge of [face] it turns on: the radius from it all round. */
    private fun about(turned: Edge, face: Face): Surface = when (val curve = turned.curve) {
        is Line -> Cylinder(Frame.fromZ(curve.origin, curve.direction), size)
        is Circle -> Torus(curve.frame, curve.radius, size)
        else -> Pipe(curve, size, face.surface, -PI)
    }

    /** Whether the ball turns on an edge of either face. */
    val turns: Boolean get() = turning.isNotEmpty()

    /** Where the ball centred at [centre] touches the edge of [face] it turns on; null where it rolls on the face itself. */
    fun turnedAt(face: Face, centre: Vec3): Vec3? = turning[face]?.let { it.curve.point(it.curve.parameter(centre)) }

    /** The ball where its centre lies on or past the axis its faces are turned about: their offsets have none of it. */
    private val pastAxis: BallPastAxis? = BallPastAxis.of(edge, first to second, if (convex) -size else size, tolerance)

    init {
        if (pastAxis == null && drawnPath == null) {
            if (first !in turning) first.surface.checkOffsetFits(offsetBy(first))
            if (second !in turning) second.surface.checkOffsetFits(offsetBy(second))
        }
    }

    private val firstOffset by lazy { offsetOf(first) }
    private val secondOffset by lazy { offsetOf(second) }

    /**
     * As far out as a ball's centre is sought: the two faces' box grown by as much again and the radius. A ball placed
     * further than that by the faces' tangent planes, or by a step from them, is placed nowhere near the faces: where
     * the planes all but run into each other they place it out to thousands of digits.
     */
    private val within = first.bounds.union(second.bounds).let { it.grown(it.size.length + size) }

    /**
     * The ball's centre beside the edge's middle: first as the faces' tangent planes there place it, then carried by
     * Newton's steps onto both faces' offsets, across the edge. Where the faces meet at a shallow angle the planes place
     * it poorly: a hole that only just breaks through a face, its wall 25° off it, has its 0.4 mm ball touch both over a
     * millimetre from the lip. Where the steps do not settle, the planes' place stands.
     */
    val nearCentre: Vec3 by lazy {
        pastAxis?.centre ?: placedBeside(middle, travel).let { placed ->
            settled(placed) ?: onFaces?.point ?: placed
        }
    }

    /** [nearCentre] where the ball's contacts run beside it; null past the axis of its faces, where they run opposite it. */
    val centreBesideContacts: Vec3? get() = nearCentre.takeIf { pastAxis == null }

    /**
     * The ball's centre beside the point [at] of an edge heading along [along], as the faces' tangent planes there place
     * it, or where they place it past [within], the radius off the first face, as where the faces touch.
     */
    private fun placedBeside(at: Vec3, along: Vec3): Vec3 {
        val inFirst = first.normalAt(at) cross along
        val bisector = (inFirst + (along cross second.normalAt(at))).normalized()
        val half = (inFirst dot bisector).coerceIn(-1.0, 1.0)
        val placed = at + bisector * (size / sqrt(maxOf(1.0 - half * half, Double.MIN_VALUE)))
        return placed.takeIf(within::contains) ?: (at + first.normalAt(at) * (if (convex) -size else size))
    }

    /** [start] carried onto both offsets, each step the least move that meets both as their tangent planes have it. */
    private fun settled(start: Vec3): Vec3? = generateSequence(start, ::stepped).take(SETTLING_STEPS).firstOrNull(::onBoth)

    private fun onBoth(at: Vec3): Boolean = listOf(firstOffset, secondOffset).all {
        abs(it.signedDistance(at)) <= tolerance.linear * SETTLED
    }

    /**
     * One Newton's step from [at] towards both offsets: the step α a + β b with a·step and b·step closing each gap; null
     * where none, as where the step runs out past [within]: across faces nearly parallel it runs off to thousands of
     * digits, and no surface is asked there.
     */
    private fun stepped(at: Vec3): Vec3? {
        val (gapFirst, gapSecond) = firstOffset.signedDistance(at) to secondOffset.signedDistance(at)
        val a = firstOffset.normal(firstOffset.parameters(at))
        val b = secondOffset.normal(secondOffset.parameters(at))
        val across = a dot b
        val det = 1.0 - across * across
        val alpha = (-gapFirst + across * gapSecond) / det
        val beta = (-gapSecond + across * gapFirst) / det
        return (at + a * alpha + b * beta).takeIf {
            det > tolerance.angular * tolerance.angular && within.contains(it)
        }
    }

    /**
     * The face the ball rolls on where the edge it turns on in place of the other face ends at [end], an end of its own
     * edge: that point lies on both, so the ball touches them there at the one point. Null at any other end.
     */
    private fun rolledOnTo(end: Vertex): Face? = turning.entries.singleOrNull()
        ?.takeIf { (_, turned) -> turned.startVertex === end || turned.endVertex === end }
        ?.let { (face, _) -> if (face === first) second else first }

    /**
     * The ends of the edge where its two faces touch, running on into each other, or where the edge the ball turns on
     * ends ([rolledOnTo]): the fillet narrows to nothing there.
     */
    val vanishing: Set<Vertex> = listOf(edge.startVertex, edge.endVertex)
        .filterTo(LinkedHashSet()) { end -> !edge.isClosed && vanishes(end) }

    /** Whether the fillet narrows to nothing at [end]. */
    private fun vanishes(end: Vertex): Boolean = rolledOnTo(end) != null || touchingAt(first, second, end.position, size, tolerance)

    /** The ball's centre where the fillet narrows to nothing at [end]: the radius in from where it touches both ([touchAt]). */
    private fun centreAt(end: Vertex): Vec3 {
        val (face, touch) = rolledOnTo(end)?.let { it to end.position } ?: (first to touchAt(end))
        return touch + face.normalAt(touch) * (if (convex) -size else size)
    }

    private val touched = LinkedHashMap<Vertex, Vec3>()

    /**
     * Where the faces touch at [end], a vertex they touch at. A vertex found where two faces cross, at the end where they
     * come to touch, lies off the point they touch at by as much as the square root of the resolution over how
     * differently they bend: a micron for a round run into a round of near its size. Their offsets then touch only there,
     * and the ball's path heading for the vertex would come to that point and find no step on.
     */
    private fun touchAt(end: Vertex): Vec3 = touched.getOrPut(end) { touchNear(end.position) }

    /**
     * The point near [at] where the faces touch, their normals parallel: by Newton's steps over one face, as well posed as
     * the two bend apart, over the first face or else the second. Where they bend alike, as two faces touching all along
     * a line do, where the steps do not settle, or where the point found does not lie on both, [at] stands.
     */
    private fun touchNear(at: Vec3): Vec3 =
        touchOver(first.surface, second.surface, at) ?: touchOver(second.surface, first.surface, at) ?: at

    /** The point near [at] where [a] and [b] touch, found by Newton's steps over [a]; null where they do not settle on both. */
    private fun touchOver(a: Surface, b: Surface, at: Vec3): Vec3? {
        val onA = { q: Vec3 -> a.point(a.parameters(q)) }
        val parting = { q: Vec3 -> onA(q).let { on -> a.gradient(on) cross b.gradient(on) } }
        // A step as far above the resolution surfaces are worked to as below the radius, not the file's fit: the rate is then
        // read as finely as rounding allows.
        val probe = sqrt(size * Tolerance.DEFAULT.linear)
        var p = onA(at)
        repeat(SETTLING_STEPS) {
            val across = a.gradient(p).anyPerpendicular().normalized()
            val (u, v) = across to (a.gradient(p) cross across).normalized()
            val here = parting(p)
            // Measured on whichever side moves: a face ending where they touch, as a round at a wall, holds still past its border.
            val rate = { w: Vec3 ->
                listOf(parting(p + w * probe) - here, here - parting(p - w * probe)).maxBy { it.length } / probe
            }
            val (du, dv) = rate(u) to rate(v)
            val (uu, uv, vv) = Triple(du dot du, du dot dv, dv dot dv)
            val det = uu * vv - uv * uv
            // The rates are read only to within the step over the radius: two that part by no more are as one.
            if (det <= (uu + vv) * (uu + vv) * probe / size) return null
            val (x, y) = (-(here dot du) * vv + (here dot dv) * uv) / det to (-(here dot dv) * uu + (here dot du) * uv) / det
            val step = u * x + v * y
            p = onA(p + step)
            if (step.length <= tolerance.linear * SETTLED) {
                return p.takeIf { abs(b.signedDistance(it)) <= tolerance.linear && it.distanceTo(at) <= size }
            }
        }
        return null
    }

    /**
     * How far the contacts may end from each [vanishing] end: the faces touch there only as closely as their surfaces
     * were fitted, so the ball's feet from its centre at the end miss the vertex by as much as their normals part, times
     * the radius, and by as far as the file left the vertex off either face.
     */
    val vanishingGaps: Map<Vertex, Double> = vanishing.associateWith { end ->
        val at = end.position
        size * (first.normalAt(at) - second.normalAt(at)).length + abs(first.surface.signedDistance(at)) +
            abs(second.surface.signedDistance(at)) + at.distanceTo(touchAt(end))
    }

    /**
     * Where the centre path ends at a [vanishing] end: the ball touches both faces at the vertex itself, its centre the
     * radius in from it along their shared normal. The offsets touch there rather than cross.
     */
    private val tangentEnds: List<Vec3> = vanishing.map(::centreAt)

    /**
     * The open edges [first] and [second] share, this one among them: the pieces of a chain the two faces meet along,
     * whose balls all ask one meeting of the same two offsets ([path]).
     */
    private val shared: List<Edge> = first.edges.filter { !it.isClosed && it in second.edges }.ifEmpty { listOf(edge) }

    /** The vertices of the edges [first] and [second] share where the faces touch: the centre path ends at each. */
    private val touchingAlong: List<Vertex> = shared.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().filter { vanishes(it) }

    /**
     * The pieces of [shared] one centre path runs along with this edge: those reached from it through vertices where the
     * faces do not touch, at which the path would end. A closed edge is its own.
     */
    private val chain: List<Edge> = if (edge.isClosed) {
        listOf(edge)
    } else {
        val reached = linkedSetOf(edge)
        generateSequence(listOf(edge)) { last ->
            last.flatMap { listOf(it.startVertex, it.endVertex) }.filter { it !in touchingAlong }
                .flatMap { vertex -> shared.filter { (it.startVertex === vertex || it.endVertex === vertex) && reached.add(it) } }
                .takeIf { it.isNotEmpty() }
        }.last()
        reached.toList()
    }

    private val onFaces: OnSheets? by lazy { centreOnFaces() }

    /**
     * A centre of the ball touching both faces beside the [chain], with the parameters of its feet on each offset, or null
     * where none is found with both feet on the faces' surfaces. It is found across the edge at the middle of the chain's
     * piece the faces cross most steeply at: the ball touching [first] a distance in from the edge across it, its centre
     * the radius off that face, is moved in until its centre lies on [second]'s offset too (out from the edge, twice as
     * far each time, to a ball past that offset, then false position between), then settled on both offsets
     * from its feet's own parameters. A centre settled from the tangent planes' place alone, two B-spline faces crossing
     * at 0.13°, lay on the other branch beside it, its foot 14 µm past [first]'s border, where an offset is its border
     * carried straight on and a ball centred on it touches no face; one whose foot lies past a border is no centre here.
     */
    private fun centreOnFaces(): OnSheets? {
        if (turns) return null
        val piece = chain.maxBy { it.midpoint.let { at -> (first.normalAt(at) cross second.normalAt(at)).length } }
        val half = (piece.start + piece.end) / 2
        val at = piece.curve.point(half)
        val (normalA, normalB) = first.normalAt(at) to second.normalAt(at)
        val onFirst = first.loops.flatMap(Loop::coedges).firstOrNull { it.edge === piece }
        val onSecond = if (onFirst == null) second.loops.flatMap(Loop::coedges).firstOrNull { it.edge === piece } else null
        val side = when {
            onFirst != null -> SeedSide(first, normalA, secondOffset, onFirst.forward)
            onSecond != null -> SeedSide(second, normalB, firstOffset, onSecond.forward)
            else -> return null
        }
        // Into [side.face] across the edge: its coedge runs with the face on its left, seen along the face's normal.
        val inward = (side.normal cross piece.curve.derivative(half).normalized()) * (if (side.forward) 1.0 else -1.0)
        val centreIn = { into: Double -> Across(into, ballOn(side.face, at + inward * into), side.otherOffset) }
        val atEdge = centreIn(0.0)
        // Out from the edge, twice as far each time from where the tangent planes place the contact, to the first ball
        // past the other's offset from the side the edge's is on, while the contact still moves over the face, and no
        // further out than the face reaches: a cone's surface runs on without end, and its normal at its apex is none.
        val planed = size * (normalA cross normalB).length / (1.0 + (normalA dot normalB))
        val farthest = side.face.bounds.size.length + size
        // Faces that all but touch along the edge place it past them: the ball then rests where they bend apart.
        val found = generateSequence(centreIn(planed.takeIf { it <= farthest } ?: size)) { last ->
            (last.into * 2).takeIf { it <= farthest }?.let(centreIn)?.takeIf { it.centre != last.centre }
        }
            .firstOrNull { (it.gap > 0.0) != (atEdge.gap > 0.0) }?.let { past -> between(atEdge, past, centreIn) } ?: return null
        val sheet = { offset: Surface -> (offset as? OffsetSurface)?.parameters(found.centre) }
        return Meeting(firstOffset, secondOffset).nearestOnSheets(found.centre, sheet(firstOffset), sheet(secondOffset))
            ?.takeIf { seed -> onBoth(seed.point) && listOf(firstOffset, secondOffset).all { it.beyond(seed.point) <= 0.0 } }
    }

    /** Which of the two faces owns the edge to step across, its normal there, the other's offset, and the edge's orientation on it. */
    private class SeedSide(val face: Face, val normal: Vec3, val otherOffset: Surface, val forward: Boolean)

    /**
     * The ball between [inner] and [outer], on either side of the second's offset, whose centre lies on it: steps of
     * the false position, the end that stays held halved in weight (Illinois), until the gap settles or the two ends
     * come together. Null where they come together with the gap unsettled.
     */
    private fun between(inner: Across, outer: Across, centreIn: (Double) -> Across): Across? {
        val settledness = tolerance.linear * SETTLED
        var (low, high) = inner to outer
        var (lowGap, highGap) = inner.gap to outer.gap
        while (true) {
            val into = (low.into * highGap - high.into * lowGap) / (highGap - lowGap)
            if (!(into > minOf(low.into, high.into) && into < maxOf(low.into, high.into))) return null
            val tried = centreIn(into)
            if (abs(tried.gap) <= settledness) return tried
            if ((tried.gap > 0.0) == (highGap > 0.0)) {
                high = tried
                highGap = tried.gap
                lowGap /= 2
            } else {
                low = tried
                lowGap = tried.gap
                highGap /= 2
            }
        }
    }

    /** The centre of the ball touching [face] at its point nearest [near]: the radius off it, on the ball's side. */
    private fun ballOn(face: Face, near: Vec3): Vec3 = face.surface.parameters(near).let { uv ->
        face.surface.point(uv) + face.surface.normal(uv) * offsetBy(face)
    }

    /** A ball touching one face [into] in from the edge across it: its [centre], and how far that lies off [otherOffset]. */
    private class Across(val into: Double, val centre: Vec3, otherOffset: Surface) {
        val gap: Double = otherOffset.signedDistance(centre)
    }

    /**
     * How far past the edge's corners the ball may still touch its two faces, where the edge runs on smoothly into
     * another: a side of either face that leaves the corner at a shallow angle to the edge is crossed only that much
     * further along, though never past the side's far end.
     */
    private fun rollsPast(): Double = listOf(edge.startVertex, edge.endVertex).maxOf { corner ->
        val along = edge.curve.endTangent(edge.parameterOf(corner.position))
        val (onward, sides) = listOf(first, second).flatMap(Face::edges)
            .filter { it !in shared && (it.startVertex === corner || it.endVertex === corner) }
            .map { it to (it.curve.endTangent(it.parameterOf(corner.position)) cross along).length }
            .partition { (_, turn) -> turn <= SMOOTH }
        val far = sides.map { (side, turn) -> minOf(size / turn, side.startVertex.position.distanceTo(side.endVertex.position)) }
        if (onward.isEmpty()) 0.0 else far.maxOrNull() ?: 0.0
    }

    // Along a restored edge the ball can cross a spline border before reaching the part drawn in the file.
    private fun overBorder(region: Aabb, ends: List<Vec3>, out: Double): IntersectionCurve? {
        if (out <= 0.0 || turns || edge.isClosed) return null
        val offsets = listOf(firstOffset, secondOffset)
        if (offsets.none { it is OffsetSurface } || offsets.none { it is Cylinder }) return null
        val meeting = Meeting(firstOffset, secondOffset)
        val over = meeting.beyond(nearCentre)
        if (over <= 0.0 || over > out || !onBoth(nearCentre)) return null
        val trace = tried { branchNear(firstOffset, secondOffset, nearCentre, region, ends, out + size, halvesWithin = over) }
        return trace?.takeIf { path ->
            path.point(path.parameter(nearCentre)).distanceTo(nearCentre) <= tolerance.linear &&
                path.trace.points.any { meeting.beyond(it) == 0.0 }
        }
    }

    /** The ball's centre path: the branch of the offsets' meeting nearest the edge, ending where the fillet narrows to nothing. */
    val path: Curve = pastAxis?.path ?: alongSweeps() ?: run {
        val corners = cornerReach + size
        val reach = maxOf(size * REGION_IN_RADII, corners, size + rollsPast(), pastEnds)
        // The meeting is sought about every edge the two faces share, the ends where they touch on any of them, so that the
        // ball of each piece of a chain finds the one meeting the first worked out ([intersect] keeps it): an edge split
        // in eight pieces had the same two offsets met eight times over boxes that differed by a piece.
        val region = shared.map(Edge::bounds).reduce(Aabb::union).grown(reach).including(nearCentre)
        val ends = touchingAlong.map(::centreAt)
        // An edge run on past where a file drew a face, as one a round was taken off along, has its ball's path out there
        // too: it is followed as far past the border as the edge's ends lie and the ball reaches beyond them. Its centre
        // beside the edge may lie further out than a search of the region seeds, and the branch is then followed from it,
        // settled on both offsets.
        val out = shared.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.maxOf {
            maxOf(first.surface.beyond(it), second.surface.beyond(it))
        }
        val past = if (out > 0.0) out + size else 0.0
        val asked = Meet(firstOffset, secondOffset, tolerance, region, null, ends = ends, followedPast = past)
        val kept = { meeting: SurfaceIntersection ->
            (meeting as? SurfaceIntersection.Curves)?.curves.orEmpty().filter { !edge.isClosed || it.period != null }
                .filter { it.point(it.parameter(nearCentre)).distanceTo(nearCentre) <= size }
        }
        // The path is the branch through any true centre of the ball, followed from one without covering the region in
        // cells: covering it found every branch to keep the nearest, in cells as small as the faces' crossing angle asks
        // all along the path (60,824 for two B-spline faces crossing at 0.13°, the create's most work).
        val followed = drawnPath?.let { path ->
            listOf((path as? IntersectionCurve)?.let { ranOn(it, firstOffset, secondOffset, region, ends) } ?: path)
        } ?: overBorder(region, ends, out)?.let(::listOf) ?: onFaces?.let { seed ->
            val key = FollowedFrom(seed.point)
            kept(intersect(asked.copy(within = key), Wanted(key, { false }, from = Seed(seed, ends, past))) { true })
        }.orEmpty()
        // A ball turned on an edge has no foot on a face to seed its path from: between surfaces that meet in no line or
        // circle, the branch is followed from its centre beside the edge, the region not covered in cells either.
        val exact = listOf(firstOffset, secondOffset).all { it is Plane || it is Cylinder || it is Torus }
        val searched = followed.ifEmpty {
            when {
                drawnPath != null -> emptyList()
                turns && !exact ->
                    listOfNotNull(nearCentre.takeIf(::onBoth)?.let { branchNear(firstOffset, secondOffset, it, region, ends, past) })
                else -> kept(intersect(asked, null) { true })
            }
        }
        val centreOut = maxOf(firstOffset.beyond(nearCentre), secondOffset.beyond(nearCentre))
        val unsearched = centreOut > region.size.length * PAST_BORDER
        searched.minByOrNull { it.point(it.parameter(nearCentre)).distanceTo(nearCentre) }?.let(::betweenEnds)
            ?: nearCentre.takeIf { unsearched && onBoth(it) }?.let {
                branchNear(firstOffset, secondOffset, it, region, tangentEnds, maxOf(past, centreOut + size))
            }
            ?: fail(
                FailureKind.INVALID_INPUT,
                "the fillet's ball does not fit between ${first.name} and ${second.name} all along the edge",
                listOf(edge.midpoint),
                listOf(first.name, second.name),
                remedy = "use a smaller radius",
            )
    }

    // A translated profile keeps its normal along each ruling, so its offset carries the same section straight along it.
    private fun alongSweeps(): Line? {
        if (turns || drawnPath != null || edge.isClosed) return null
        val a = (first.surface as? BSplineSurface)?.sweepWay(Tolerance.DEFAULT) ?: return null
        val b = (second.surface as? BSplineSurface)?.sweepWay(Tolerance.DEFAULT) ?: return null
        if ((a cross b).length > Tolerance.DEFAULT.angular || (a cross travel).length > Tolerance.DEFAULT.angular) return null
        if (!onBoth(nearCentre)) return null
        return Line(nearCentre, if ((a dot travel) > 0.0) a else -a)
    }

    /** Where the ball touches [face]: the centre path moved back onto it ([footOf]). */
    private fun contact(face: Face): Curve = turning[face]?.curve ?: roundAxis(face.surface) ?: footOf(path, face.surface, tolerance)

    /** The contact on a cone [surface] round whose axis the ball rolls all the way: a circle about it ([aboutAxis]). */
    private fun roundAxis(surface: Surface): Circle? = (path as? Circle)?.takeIf { edge.isClosed }?.let { centres ->
        (surface as? Cone)?.let { aboutAxis(centres, it, tolerance) }
    }

    val firstContact: Curve = pastAxis?.firstContact ?: contact(first)
    val secondContact: Curve = pastAxis?.secondContact ?: contact(second)

    /** The contact curve on [face], one of the blend's two. */
    fun contactOn(face: Face): Curve = if (face === first) firstContact else secondContact

    private fun nearMiddle(curve: Curve): Vec3 = curve.point(curve.parameter(middle))

    /** The ball's surface: a cylinder about a straight path, a torus about a circular one, a pipe otherwise, seamed away from the blend. */
    val surface: Surface = pastAxis?.surface?.let { probe ->
        probe.copy(seam = seamFor(probe.parameters(nearMiddle(firstContact)).y, probe.parameters(nearMiddle(secondContact)).y))
    } ?: when (val centre = path) {
        is Line -> Cylinder(Frame.fromZ(centre.origin, centre.direction, nearCentre - middle), size)
        is Circle -> {
            val probe = Torus(centre.frame, centre.radius, size)
            probe.copy(seam = seamFor(probe.parameters(nearMiddle(firstContact)).y, probe.parameters(nearMiddle(secondContact)).y))
        }
        else -> {
            // A pipe's angles are read from a normal square to its path: that of a face the ball turns past is not.
            val rolled = listOf(first, second).firstOrNull { it !in turning } ?: first
            val probe = Pipe(centre, size, supportOf(rolled), -PI)
            probe.copy(seam = seamFor(probe.parameters(nearMiddle(firstContact)).y, probe.parameters(nearMiddle(secondContact)).y))
        }
    }

    /** Whether the blend face's outward normal is its surface's natural one: away from a convex fillet's centre path. */
    val surfaceForward: Boolean get() = convex

    /** A seam half a turn from the middle of the blend's angular span, so the face never crosses it. */
    private fun seamFor(from: Double, to: Double): Double = from + wrapped(to - from, -PI, TWO_PI) / 2 - PI

    /**
     * No edge of the two faces but its neighbours at its corners may reach into the ball's tube where the ball rolls, or
     * the ball would roll into it. The tube's surface goes on round the whole of its centre's path; only where the ball
     * rolls along the edge counts: an edge further round it, as on the far side of a rounded corner or lying on the tube
     * where another fillet's contact runs on the same circle, is no matter. Nor are the edges [ended] on the ball's own
     * contact, where it rolls on across them onto the next face, nor those [smooth] between one of its faces and one that
     * face runs on into smoothly, which it rolls on across the same way. At an end [handed] on to another blend the ball goes no
     * further than the edge does: the other blend's has it from there.
     */
    fun requireRoom(
        ended: Set<Edge> = emptySet(),
        handed: Set<Vertex> = emptySet(),
        endsAt: Map<Vertex, List<Vec3>> = emptyMap(),
        smooth: (Edge) -> Boolean = { false },
    ) {
        val ends = setOf(edge.startVertex, edge.endVertex)
        val window = rollWindow(handed, endsAt)
        val candidates = roomCandidates(window)
        val crowding = candidates.filter {
            it !== edge && it !in ended && it.startVertex !in ends && it.endVertex !in ends && !smooth(it)
        }.filter { other ->
            RollingBallWork.checked()
            curveSurfaceContact(other.curve, other.start, other.end, surface, tolerance).let { contact ->
                if (contact.liesOnSurface) {
                    liesWhereRolled(other, window)
                } else {
                    contact.parameters.any { window.contains(other.curve.point(it)) }
                }
            }
        }
        if (crowding.isNotEmpty()) {
            fail(
                FailureKind.INVALID_INPUT,
                "the fillet is too large for this edge: its ball reaches ${crowding.size} edge(s) beside it",
                crowding.map { it.midpoint },
                listOf(first.name, second.name),
                remedy = "use a smaller radius",
            )
        }
    }

    private fun roomCandidates(window: RollWindow): List<Edge> {
        val box = window.tubeBox(size + tolerance.linear) ?: return first.edges + second.edges
        return first.edgeTree.overlapping(box, tolerance.linear).map(first.edges::get) +
            second.edgeTree.overlapping(box, tolerance.linear).map(second.edges::get)
    }

    /**
     * Whether [other], an edge lying on the ball's tube, as another fillet's contact on the circle this one's contact
     * runs along, lies anywhere the ball rolls: one of its ends does, or the edge passes the ball at the blended edge's
     * middle.
     */
    private fun liesWhereRolled(other: Edge, window: RollWindow): Boolean {
        if (listOf(other.startVertex, other.endVertex).any { window.contains(it.position) }) return true
        val passing = other.parameterOf(middle)
        return passing > other.start && passing < other.end && window.contains(other.curve.point(passing))
    }

    /**
     * The stretch of [branch] the ball rolls along: from the [tangentEnds] it passes nearest before the edge's middle to
     * the nearest after. Two offsets touching at a vanishing end meet there in a node, where a branch may run on past it,
     * or loop back to it; the ball's path ends at the node.
     */
    private fun betweenEnds(branch: Curve): Curve {
        if (branch is TouchingBranch) return backShort(branch)
        if (branch !is IntersectionCurve || branch.period != null || tangentEnds.isEmpty()) return branch
        val knots = branch.trace.knots
        val at = branch.parameter(nearCentre)
        val nodes = branch.trace.points.indices.filter { index ->
            tangentEnds.any { it.distanceTo(branch.trace.points[index]) <= tolerance.linear }
        }.map { knots[it] }
        val from = nodes.filter { it < at }.maxOrNull() ?: knots.first()
        val to = nodes.filter { it > at }.minOrNull() ?: knots.last()
        // A branch that leaves the node and comes back to it, with one end of the edge vanishing: the ball runs from the
        // node the near way, and the far way only past the edge's other end as far as the ball reaches beyond it.
        val looped = from in nodes && to in nodes && vanishing.size == 1
        val (start, end) = if (looped) shortOfReturning(branch, at, from, to) else from to to
        return if (start <= knots.first() && end >= knots.last()) branch else branch.between(start, end)
    }

    /**
     * The stretch of [branch], one that leaves the edge's one [vanishing] end and comes back round to it, as round an
     * upright narrowing to nothing inside a round of near its size, that the ball rolls along: from the vanishing end
     * the way that passes the ball beside the edge, as far as where the loop, past the edge's other end, turns back: a
     * path that closed on itself would leave each point of the contacts two parameters, and the ball's ends the wrong way
     * round between them.
     */
    private fun backShort(branch: TouchingBranch): Curve {
        val home = branch.start.touch.point
        if (vanishing.size != 1 || branch.end?.touch?.point?.let { it.distanceTo(home) <= tolerance.linear } != true) return branch
        val other = listOf(edge.startVertex, edge.endVertex).single { it !in vanishing }.position
        return branch.leg({ it.parameter(nearCentre) <= it.span / 2 }) { way ->
            val at = way.parameter(nearCentre)
            val steps = listOf(0.0) + way.joins + way.span
            val far = steps.filter { it > at }.minByOrNull { way.point(it).distanceTo(other) } ?: way.span
            val turn = steps.filter { it >= far }.maxByOrNull { way.point(it).distanceTo(home) } ?: far
            turn
        } ?: branch
    }

    /**
     * The stretch of [branch], a loop from a node at [from] back to it at [to], that the ball rolls along from the near
     * node past [at]: on the far way no further than the ball reaches past the edge's other end, nor past where the loop
     * turns back to the node.
     */
    private fun shortOfReturning(branch: IntersectionCurve, at: Double, from: Double, to: Double): Pair<Double, Double> {
        val knots = branch.trace.knots
        val other = listOf(edge.startVertex, edge.endVertex).single { it !in vanishing }
        val nearFrom = at - from <= to - at
        val (low, high) = if (nearFrom) at to to else from to at
        val far = knots.filter { it > low && it < high }.minByOrNull { branch.point(it).distanceTo(other.position) } ?: return from to to
        val node = branch.point(if (nearFrom) from else to)
        val beyond = knots.filter { if (nearFrom) it in far..to else it in from..far }
        val turn = beyond.maxByOrNull { branch.point(it).distanceTo(node) } ?: far
        return if (nearFrom) from to minOf(to, far + size, turn) else maxOf(from, far - size, turn) to to
    }

    /**
     * The stretch of [path] where the ball rolls: the edge's stretch, plus a radius past either open end that is neither
     * [handed] on nor [vanishing], or where [endsAt] places a corner. Computed once per [requireRoom] call so both the
     * edge-tree box query and every contact-point check share it.
     */
    private fun rollWindow(handed: Set<Vertex>, endsAt: Map<Vertex, List<Vec3>>): RollWindow {
        if (edge.isClosed) return RollWindow.Closed(path)
        val mid = path.parameter(middle)
        val margin = size / maxOf(path.derivative(mid).length, tolerance.linear)
        val period = path.period ?: return openWindow(margin, handed, endsAt)
        val (start, end) = path.parameter(edge.startVertex.position) to path.parameter(edge.endVertex.position)
        val forward = wrapped(mid - start, 0.0, period) <= wrapped(end - start, 0.0, period)
        val endOf = { corner: Vertex ->
            val pts = endsAt[corner].orEmpty()
            if (pts.isNotEmpty()) path.parameter(pts.reduce(Vec3::plus) / pts.size.toDouble()) else path.parameter(corner.position)
        }
        val (from, to) = endOf(edge.startVertex) to endOf(edge.endVertex)
        val (atStart, atEnd) = listOf(edge.startVertex, edge.endVertex).map {
            if (it in handed || it in vanishing || it in endsAt) 0.0 else margin
        }
        val (low, high) = if (forward) from to to else to to from
        val (before, after) = if (forward) atStart to atEnd else atEnd to atStart
        return RollWindow.Periodic(path, low, before, wrapped(high - low, 0.0, period) + after, period)
    }

    private fun openWindow(margin: Double, handed: Set<Vertex>, endsAt: Map<Vertex, List<Vec3>>): RollWindow {
        val forward = path.parameter(edge.startVertex.position) <= path.parameter(edge.endVertex.position)
        val low = openLimit(if (forward) edge.startVertex else edge.endVertex, true, margin, handed, endsAt)
        val high = openLimit(if (forward) edge.endVertex else edge.startVertex, false, margin, handed, endsAt)
        return RollWindow.Open(path, low, high)
    }

    private fun openLimit(corner: Vertex, low: Boolean, margin: Double, handed: Set<Vertex>, endsAt: Map<Vertex, List<Vec3>>): Double {
        val pts = endsAt[corner].orEmpty()
        return when {
            pts.isNotEmpty() && corner in handed -> pts.map(path::parameter).average()
            pts.isNotEmpty() -> if (low) pts.minOf(path::parameter) else pts.maxOf(path::parameter)
            corner in handed || corner in vanishing -> path.parameter(corner.position)
            else -> path.parameter(corner.position) + if (low) -margin else margin
        }
    }

    private fun closedEdge(curve: Curve): Edge {
        val vertex = Vertex(curve.point(0.0))
        return Edge(curve, 0.0, checkNotNull(curve.period), vertex, vertex)
    }

    private val onFirst: Edge by lazy { closedEdge(firstContact) }
    private val onSecond: Edge by lazy { closedEdge(secondContact) }

    /** Whether a closed edge runs the way the blended edge does, judged where it passes the edge's middle. */
    private fun runsAlong(contact: Edge): Boolean = contact.curve.derivative(contact.parameterOf(middle)) dot travel > 0.0

    /** On a closed edge, the contact edge that replaces it on [face], used as the face used the edge. */
    fun closedContactUse(face: Face): Coedge? = when {
        face === first -> Coedge(onFirst, runsAlong(onFirst))
        face === second -> Coedge(onSecond, !runsAlong(onSecond))
        else -> null
    }

    /** On a closed edge, the blend's face: a band between its two contact edges. */
    val band: Face by lazy {
        Face(
            surface,
            convex,
            listOf(Loop(listOf(Coedge(onFirst, !runsAlong(onFirst)))), Loop(listOf(Coedge(onSecond, runsAlong(onSecond))))),
            FaceName(listOf(first.name.value, second.name.value).sorted().joinToString("|", "$name[", "]")),
        )
    }

    private companion object {
        const val REGION_IN_RADII = 3.0

        /** The most Newton's steps the ball's centre is carried onto the offsets in, and how near it then lies, in resolutions. */
        const val SETTLING_STEPS = 50
        const val SETTLED = 1e-3
    }
}

/**
 * Where balls centred along [path] touch [surface]: the path moved back onto it, in closed form where the path is a conic
 * on a plane, a circle square to a cylinder's axis or a line along one, and else each centre's nearest point.
 */
internal fun footOf(path: Curve, surface: Surface, tolerance: Tolerance): Curve {
    val shift = { at: Vec3 -> surface.point(surface.parameters(at)) - at }
    return when {
        surface is Plane && path is Circle -> path.copy(frame = path.frame.copy(origin = path.frame.origin + shift(path.frame.origin)))
        surface is Plane && path is Ellipse -> path.copy(frame = path.frame.copy(origin = path.frame.origin + shift(path.frame.origin)))
        surface is Cylinder && path is Circle && (surface.frame.z cross path.frame.z).length <= tolerance.angular ->
            path.copy(radius = surface.radius)
        surface is Cylinder && path is Ellipse -> aboutAxis(path, surface, tolerance) ?: ContactCurve(path, surface)
        path is Line && surface is BSplineSurface &&
            surface.sweepWay(Tolerance.DEFAULT)?.let { (it cross path.direction).length <= Tolerance.DEFAULT.angular } == true ->
            Line(path.origin + shift(path.origin), path.direction)
        path is Line &&
            (surface is Plane || (surface is Cylinder && (surface.frame.z cross path.direction).length <= tolerance.angular)) ->
            Line(path.origin + shift(path.origin), path.direction)
        else -> ContactCurve(path, surface)
    }
}

/**
 * [path], an ellipse on a cylinder about [cylinder]'s axis, as a slanted plane cuts one, moved out or in to [cylinder]
 * square to the axis: every point keeps its height along the axis and its turn about it, so the ellipse stays one, its
 * parts across the axis stretched or shrunk alike. Null where [path] does not lie on such a cylinder, or one of its axes
 * does not lie square to the cylinder's, which keeps the two square once stretched.
 */
private fun aboutAxis(path: Ellipse, cylinder: Cylinder, tolerance: Tolerance): Ellipse? {
    val axis = cylinder.frame.z
    val across = { v: Vec3 -> v - axis * (v dot axis) }
    val (major, minor) = path.frame.x * path.major to path.frame.y * path.minor
    val (wide, narrow) = across(major) to across(minor)
    val size = path.major + path.minor
    val onIt = across(path.frame.origin - cylinder.frame.origin).length <= tolerance.linear &&
        abs(wide dot narrow) <= tolerance.linear * size && abs(wide.length - narrow.length) <= tolerance.linear &&
        minOf(abs(major dot axis), abs(minor dot axis)) <= tolerance.linear
    if (!onIt) return null
    val scale = cylinder.radius / wide.length
    val (x, y) = (wide * scale + axis * (major dot axis)) to (narrow * scale + axis * (minor dot axis))
    return Ellipse(Frame(path.frame.origin, x.normalized(), y.normalized()), x.length, y.length)
}

/**
 * [path], a circle about [cone]'s axis, moved onto the cone: each centre's nearest point lies at its own turn about the
 * axis, so the contact is a circle about it too, exact where a contact followed centre by centre is divided as finely as
 * the path bends, however small a circle the centres run round. Null where the path is no circle about the axis, or its
 * nearest points lie across the axis from it.
 */
private fun aboutAxis(path: Circle, cone: Cone, tolerance: Tolerance): Circle? {
    val axis = cone.frame.z
    val centred = (axis cross path.frame.z).length <= tolerance.angular &&
        ((path.frame.origin - cone.frame.origin) cross axis).length <= tolerance.linear
    if (!centred) return null
    val foot = cone.point(cone.parameters(path.point(0.0)))
    val height = (foot - path.frame.origin) dot path.frame.z
    val radius = (foot - path.frame.origin) dot path.frame.x
    return Circle(path.frame.copy(origin = path.frame.origin + path.frame.z * height), radius).takeIf { radius > tolerance.linear }
}

/** The point a centre path was followed from, as a value: a meeting asked from it is not the one asked of its whole region. */
private data class FollowedFrom(val point: Vec3)

/** Edges asked whether they cross a rolling ball's tube ([RollingBall.requireRoom]): counted, never timed. */
internal object RollingBallWork {
    @Volatile
    var roomChecks: Long = 0L
        private set

    fun checked() {
        roomChecks++
    }
}

private sealed class RollWindow(protected val path: Curve) {
    abstract fun contains(point: Vec3): Boolean

    abstract fun tubeBox(reach: Double): Aabb?

    class Closed(path: Curve) : RollWindow(path) {
        override fun contains(point: Vec3): Boolean = true

        override fun tubeBox(reach: Double): Aabb? = when (val c = path) {
            is Circle -> circleBox(c).grown(reach)
            is Ellipse -> ellipseBox(c).grown(reach)
            is BSplineCurve -> Aabb.of(c.points).grown(reach)
            is IntersectionCurve -> c.period?.let { c.boxOver(0.0..it)?.grown(reach) }
            else -> null
        }
    }

    class Open(path: Curve, private val low: Double, private val high: Double) : RollWindow(path) {
        override fun contains(point: Vec3): Boolean = path.parameter(point) in low..high

        override fun tubeBox(reach: Double): Aabb? {
            if (low > high) return null
            return when (val c = path) {
                is Line -> Aabb.of(listOf(c.point(low), c.point(high))).grown(reach)
                is BSplineCurve -> if (low >= c.from && high <= c.to) Aabb.of(c.points).grown(reach) else null
                is IntersectionCurve -> c.boxOver(low..high)?.grown(reach)
                else -> null
            }
        }
    }

    class Periodic(
        path: Curve,
        private val low: Double,
        private val before: Double,
        private val span: Double,
        private val period: Double,
    ) : RollWindow(path) {
        override fun contains(point: Vec3): Boolean = wrapped(path.parameter(point) - low, -before, period) <= span

        override fun tubeBox(reach: Double): Aabb? = when (val c = path) {
            is Circle -> circleBox(c).grown(reach)
            is Ellipse -> ellipseBox(c).grown(reach)
            is IntersectionCurve -> c.boxOver((low - before)..(low + span))?.grown(reach)
            else -> null
        }
    }
}

private fun circleBox(circle: Circle): Aabb {
    val r = abs(circle.radius)
    val ex = Vec3(
        r * hypot(circle.frame.x.x, circle.frame.y.x),
        r * hypot(circle.frame.x.y, circle.frame.y.y),
        r * hypot(circle.frame.x.z, circle.frame.y.z),
    )
    return Aabb(circle.frame.origin - ex, circle.frame.origin + ex)
}

private fun ellipseBox(ellipse: Ellipse): Aabb {
    val ex = Vec3(
        hypot(ellipse.major * ellipse.frame.x.x, ellipse.minor * ellipse.frame.y.x),
        hypot(ellipse.major * ellipse.frame.x.y, ellipse.minor * ellipse.frame.y.y),
        hypot(ellipse.major * ellipse.frame.x.z, ellipse.minor * ellipse.frame.y.z),
    )
    return Aabb(ellipse.frame.origin - ex, ellipse.frame.origin + ex)
}
