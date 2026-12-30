package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.unionSeeingAdded
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.creasesSince
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.contactWith
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal class CarriedWalls(private val given: Body, private val edges: List<Edge>, private val size: Double, private val fit: Tolerance) {
    val round: PlainWalls by lazy { PlainWalls(given, edges, size, fit) }
    val flat: PlainWalls? by lazy { PlainWalls(given, edges, size, fit, flat = true).takeIf { it.count > round.count } }
}

/**
 * Chamfers one edge (or a tangent chain of edges) by building the exact chamfer wedge carried past its free ends and
 * applying a Boolean subtraction (convex) or union (concave), mirroring [CarriedCut] for [Section.Flat].
 * Handles straight edges (between planes and/or parallel cylinders), circular edges (between coaxial planes,
 * cylinders, and cones, both closed and partial arcs), and general smooth curves.
 */
internal object CarriedChamfer {
    /**
     * The chamfer of [edges]; [flatly], a curved one may be cut by one flat bevel where none that follows it comes of it, and
     * [stopping], it ends flat wherever its edge runs on into one not picked ([ChamferAsk.splits]), where all of its width
     * lies on the solid's skin and it leaves no more shallow creases than there were, or else goes on past it ([crossed]).
     */
    fun of(
        given: Body,
        edges: List<Edge>,
        section: Section.Flat,
        name: String,
        asked: Tolerance,
        flatly: Boolean = true,
        stopping: Boolean = false,
        walls: CarriedWalls? = null,
    ): Body? {
        if (edges.isEmpty()) return null
        val fit = asked.over(given)
        val size = max(section.distance, section.second)
        val ends = edges.filterNot(Edge::isClosed).flatMap { listOf(it.startVertex, it.endVertex) }
        val joints = ends.filterTo(LinkedHashSet()) { vertex -> ends.count { it === vertex } > 1 }
        val stopsFallback = {
            edges.singleOrNull()?.takeIf { stopping }
                ?.let { crossed(given, it, section, name, asked) ?: narrowedBeside(given, it, section, name, asked) }
        }
        if (stopping && !ChamferAsk(given, edges, joints, section, name, fit, flatly, stopping = true).stopsAnew) {
            return stopsFallback()
        }
        val cached = walls ?: CarriedWalls(given, edges, size, fit)
        val made = { plain: PlainWalls ->
            cut(given, plain) { body -> ChamferAsk(body, edges, joints, section, name, fit, flatly, stopping) }
        }
        return cached.round.cut(made) ?: cached.flat?.cut(made) ?: stopsFallback()
    }

    private fun cut(given: Body, walls: PlainWalls, asking: (Body) -> ChamferAsk): Body? {
        val ask = asking(walls.round)
        if (ask.stopping && !ask.stopsAnew) return null
        val clean = { made: Body? -> made?.let(walls::written)?.takeIf { ask.isClean(it, given) } }
        return outcomeOf { clean(ask.cutEach()) }.orNull() ?: ask.left.firstNotNullOfOrNull { cut -> outcomeOf { clean(cut()) }.orNull() }
    }

    private fun ChamferAsk.cutEach(): Body? {
        val contexts = edges.map { edge ->
            val faces = body.facesOn(edge).takeIf { it.size == 2 } ?: return null
            CarriedChamferContext(this, edge, faces).takeIf { !stopping || it.liesOnTheSkin() } ?: return null
        }
        return contexts.fold(body as Body?) { current, context -> current?.let(context::applyTo) }
    }

    private fun ChamferAsk.isClean(made: Body, before: Body): Boolean {
        val added = made.facesSince(before)
        return added.none(::isWall) && added.any(::isBevel) && BodyCheck.wholeSince(made, listOf(before, body).distinct(), fit) &&
            (!stopping || made.creasesSince(before).size <= before.creasesSince(made).size)
    }

    /**
     * The chamfer of a hole's rim where a flat face cuts the hole aslant, [edge] being one round of it that runs on smoothly
     * into edges not picked at both ends: it narrows to nothing beside each. Null for any other edge.
     */
    fun aslantRim(body: Body, edge: Edge, section: Section.Flat, name: String, asked: Tolerance): Body? {
        if (edge.isClosed || edge.curve is Line || edge.curve is Circle) return null
        val faces = body.facesOn(edge).takeIf { it.size == 2 } ?: return null
        if (faces.none { it.surface is Plane } || faces.none { it.surface is Cylinder && !it.forward }) return null
        val fit = asked.over(body)
        val ask = ChamferAsk(body, listOf(edge), emptySet(), section, name, fit)
        return outcomeOf {
            CarriedChamferContext(ask, edge, faces).takeIf { it.convex }?.let { ChamferCurveSweep(it).runOutAtBothEnds(body) }
        }.orNull()?.takeIf { made -> made.facesSince(body).none(ask::isWall) }
    }

    /** The chamfer of an inside [edge] that narrows to a point past both its ends, between the rounds there ([NarrowedEnds]); null for any other edge. */
    fun narrowing(body: Body, edge: Edge, section: Section.Flat, name: String, asked: Tolerance): Body? {
        val faces = body.facesOn(edge).takeIf { it.size == 2 } ?: return null
        val fit = asked.over(body)
        val ask = ChamferAsk(body, listOf(edge), emptySet(), section, name, fit)
        val ctx = CarriedChamferContext(ask, edge, faces).takeIf(NarrowedEnds::suits) ?: return null
        return outcomeOf { NarrowedEnds(ctx, ChamferCurveSweep(ctx)).applyTo(body) }.orNull()
            ?.takeIf { made -> made.facesSince(body).none(ask::isWall) && BodyCheck.findingsSince(made, listOf(body), fit).isEmpty() }
    }

    /** The chamfer of [edges], a smooth run, that ends flush in a flat face its faces run on into ([FlushEnd]); null for any others. */
    fun flush(body: Body, edges: List<Edge>, section: Section.Flat, name: String, asked: Tolerance): Body? {
        val run = edges.takeIf { all -> all.none { it.isClosed || body.facesOn(it).size != 2 } }?.let(::inOrder) ?: return null
        val joints = run.zipWithNext { a, b -> listOf(b.startVertex, b.endVertex).first { it === a.startVertex || it === a.endVertex } }
        return outcomeOf { FlushEnd(body, ChamferAsk(body, run, joints.toSet(), section, name, asked.over(body))).made(run) }.orNull()
    }

    /** The chamfer of an outside [edge] in a round tighter than it is wide, trimmed where it crosses itself ([CrossedBevel]); null for any other. */
    private fun crossed(body: Body, edge: Edge, section: Section.Flat, name: String, asked: Tolerance): Body? {
        val faces = body.facesOn(edge).takeIf { it.size == 2 } ?: return null
        val ask = ChamferAsk(body, listOf(edge), emptySet(), section, name, asked.over(body))
        return outcomeOf { CrossedBevel.made(CarriedChamferContext(ask, edge, faces)) }.orNull()
    }

    /** The chamfer of an outside [edge] that narrows to nothing beside those it runs on into ([NarrowingBeside]); null for any other. */
    private fun narrowedBeside(body: Body, edge: Edge, section: Section.Flat, name: String, asked: Tolerance): Body? {
        val faces = body.facesOn(edge).takeIf { it.size == 2 } ?: return null
        val ask = ChamferAsk(body, listOf(edge), emptySet(), section, name, asked.over(body))
        val ctx = CarriedChamferContext(ask, edge, faces)
        return ctx.turnedBackLast { outcomeOf { ChamferCurveSweep(ctx).narrowedBeside(body) }.orNull() }
            ?.takeIf { made -> ask.isClean(made, body) && made.creasesSince(body).size <= body.creasesSince(made).size }
    }

    /** [edges] one after another from an end of the one run they make; null where they make none. */
    private fun inOrder(edges: List<Edge>): List<Edge>? {
        val ends = edges.flatMap { listOf(it.startVertex, it.endVertex) }
        var at = ends.firstOrNull { vertex -> ends.count { it === vertex } == 1 } ?: return null
        val left = edges.toMutableList()
        return edges.map {
            val next = left.singleOrNull { it.startVertex === at || it.endVertex === at } ?: return null
            left -= next
            at = if (next.startVertex === at) next.endVertex else next.startVertex
            next
        }
    }

    /** The chamfer of [edge] where it goes on past a kink at an end of it to a wall ([KinkedEnds]); null for any other edge, and for one [RuledStop] ends there exactly. */
    fun pastKinks(body: Body, edge: Edge, section: Section.Flat, name: String, asked: Tolerance): Body? {
        val faces = body.facesOn(edge).takeIf { it.size == 2 } ?: return null
        val ask = ChamferAsk(body, listOf(edge), emptySet(), section, name, asked.over(body))
        val ctx = CarriedChamferContext(ask, edge, faces)
        val exact = { RuledStop(body, edge, asked).cut(body.usesOf.getValue(edge), section.distance, name) != null }
        return outcomeOf { if (ctx.kinkedEnds.isEmpty || exact()) null else ChamferCurveSweep(ctx).pastKinks(body) }.orNull()
    }
}

internal class ChamferAsk(
    val body: Body,
    val edges: List<Edge>,
    val joints: Set<Vertex>,
    val section: Section.Flat,
    val name: String,
    val fit: Tolerance,
    val flatly: Boolean = true,
    val stopping: Boolean = false,
) {
    /** What is made by taking off, or adding, one lump of a wedge alone, for the lumps too near another of theirs to part by a box. */
    val left = ArrayList<() -> Body?>()

    /** Leaves [lump] of a wedge cut from [on], or added to it where not [convex], for when no wedge makes the chamfer of the one edge. */
    fun leave(on: Body, lump: Body, convex: Boolean): Body? {
        if (edges.size == 1) left += { (if (convex) Booleans.subtract(on, lump, fit) else Booleans.union(on, lump, fit)).orNull() }
        return null
    }

    /**
     * Whether [face], of what is made, is a wall of a wedge left standing: any face of one but its bevel, which every wedge
     * names [BEVELS]. An end or a side that lies in a face of the body is that face, and answers to its name too.
     */
    fun isWall(face: Face): Boolean = face.origins.all { origin ->
        origin.value.startsWith("$name.chamfer.") && BEVELS.none { origin.value.startsWith("$name.chamfer.$it") }
    } && splits.none { (at, way) -> endsAcross(face, at.position, way) }

    /** Whether [face], of what is made, is a wedge's bevel: a chamfer that keeps none took, or filled, all there was beside its edge. */
    fun isBevel(face: Face): Boolean = face.origins.any { origin -> BEVELS.any { origin.value.startsWith("$name.chamfer.$it") } }

    /** Whether [face] lies across an edge at [at], where it runs along [way]. */
    private fun endsAcross(face: Face, at: Vec3, way: Vec3): Boolean = face.edges.all { edge ->
        listOf(edge.startVertex, edge.endVertex).all { abs((it.position - at) dot way) <= max(fit.linear, body.fit) }
    }

    /**
     * The ends where the rest of a picked edge, drawn in pieces, goes on unpicked along the same two surfaces, each with the
     * way the edge leaves it: the chamfer stops there, on a flat face square to the edge. Where it is [stopping] so are the
     * ends where the edge runs on smoothly into any other.
     */
    val splits: Map<Vertex, Vec3> by lazy {
        edges.filterNot(Edge::isClosed).flatMap { edge ->
            listOf(edge.startVertex, edge.endVertex)
                .filter { it !in joints && goesOn(edge, it) }
                .map { it to edge.awayFrom(it) }
        }.toMap()
    }

    private fun goesOn(edge: Edge, end: Vertex): Boolean = isPieced(edge, end) || (stopping && onwardFrom(edge, end) != null)

    private fun isPieced(edge: Edge, end: Vertex): Boolean = body.restOf(edge, end, max(section.distance, section.second), fit) != null

    /** Whether it stops at an end it would go on past if it were not [stopping]: without one it is made, or not, just the same. */
    val stopsAnew: Boolean get() = splits.keys.any { end ->
        edges.none { edge -> (edge.startVertex === end || edge.endVertex === end) && isPieced(edge, end) }
    }

    /** The edge [from] runs on into smoothly at [end], as nearly as the body holds its edges. */
    fun onwardFrom(from: Edge, end: Vertex): Edge? = max(section.distance, section.second).let { size ->
        body.continuation(from, end, max(smoothWithin(size, fit), body.fit / size))
    }

    /**
     * The unit normal of the plane two picked edges that run smoothly on into each other at [joint] both end their wedges
     * on: square to the way they run, halving the turn between them where a file's two curves meet as a little apart as
     * it holds its edges ([Body.fit]), the section turning by no more across the chamfer's width. Null where they do
     * not meet there as two, or turn by more: a corner, where each wedge ends on its own section.
     */
    fun across(joint: Vertex): Vec3? = edges.filter { it.startVertex === joint || it.endVertex === joint }
        .takeIf { it.size == 2 }
        ?.map { it.awayFrom(joint) }
        ?.takeIf { (one, other) -> (one + other).length * max(section.distance, section.second) <= max(fit.linear, body.fit) }
        ?.let { (one, other) -> (one - other).normalized() }

    /**
     * The unit normal of the flat face the chamfer stops on at [end], one of its [splits], where the straight edges the body
     * has there leave [end] square to the picked one only as nearly as the body holds its edges: along them, so that the
     * face ends on them and not beside them. Null where none does, and the face is square to the picked edge.
     */
    fun stopAlong(end: Vertex): Vec3? = splits[end]?.let { way ->
        val borders = bordersAcross(end, way)
        val leaning = borders.firstOrNull { abs(it dot way) > fit.angular } ?: return@let null
        val other = borders.maxBy { (it cross leaning).length }.takeIf { (it cross leaning).length > fit.angular }
        val normal = (leaning cross (other ?: (way cross leaning))).normalized()
        if ((normal dot way) < 0.0) -normal else normal
    }

    /** The ways the straight edges leave [end] that are square to [way] as nearly as the body holds its edges. */
    private fun bordersAcross(end: Vertex, way: Vec3): List<Vec3> = body.edgesAt[end].orEmpty()
        .filter { it.curve is Line }
        .map { it.awayFrom(end) }
        .filter { abs(it dot way) * max(section.distance, section.second) <= max(fit.linear, body.fit) }

    private companion object {
        /** A swept wedge's bevel, whole or in the two halves of a ring, and the first side of a wedge extruded or revolved. */
        val BEVELS = listOf("face", "side0")
    }
}

/** The unit tangent of this edge where it leaves [end], one of its vertices. */
internal fun Edge.awayFrom(end: Vertex): Vec3 {
    val ahead = if (end === startVertex) 1.0 else -1.0
    val forward = if (end === startVertex) start else this.end
    return curve.derivative(forward).normalized() * (ahead * (if (this.end >= start) 1.0 else -1.0))
}

internal class CarriedChamferContext(val ask: ChamferAsk, val edge: Edge, faces: List<Face>) {
    val body: Body get() = ask.body
    val joints: Set<Vertex> get() = ask.joints
    val section: Section.Flat get() = ask.section
    val name: String get() = ask.name
    val fit: Tolerance get() = ask.fit

    val first: Face
    val second: Face
    val d1: Double
    val d2: Double
    val convex: Boolean
    val size: Double = max(section.distance, section.second)
    val setback: Setback = Setback(fit)
    private val own: Set<FaceName>
    private val half = 0.5
    private val two = 2.0
    private val quarter = 0.25
    private val gapShare = 0.4

    init {
        val useA = faces[0].loops.flatMap(Loop::coedges).first { it.edge === edge }
        first = if (useA.forward) faces[0] else faces[1]
        second = if (useA.forward) faces[1] else faces[0]
        own = setOf(first.name, second.name)
        val alongFirst = first.name in section.along || section.along.isEmpty()
        d1 = if (alongFirst) section.distance else section.second
        d2 = if (alongFirst) section.second else section.distance
        val mid = edge.midpoint
        val travel = edge.curve.derivative((edge.start + edge.end) * half).normalized()
        val intoFirst = (first.normalAt(mid) cross travel).normalized()
        convex = (intoFirst dot second.normalAt(mid)) < 0.0
    }

    /** The edge not picked that this one runs on into smoothly at [end], one of its vertices, if it does. */
    fun nextFrom(end: Vertex): Edge? = if (end in joints) null else onwardFrom(edge, end)

    /** The edge [from] runs on into smoothly at [end], as nearly as the body holds its edges. */
    fun onwardFrom(from: Edge, end: Vertex): Edge? = ask.onwardFrom(from, end)

    /** Whether this edge runs on smoothly into one not picked at either of its ends ([nextFrom]). */
    val runsOnAtAnEnd: Boolean get() = nextFrom(edge.startVertex) != null || nextFrom(edge.endVertex) != null

    /** The faces each of the two beside the edge runs on into smoothly at the ends the chamfer stops flat at. */
    val onward: Map<Face, List<Face>> by lazy {
        val stops = listOf(edge.startVertex, edge.endVertex).filter { ask.stopping && it in ask.splits }
        val beside = stops.mapNotNull { ask.onwardFrom(edge, it) }.map(body::facesOn)
        val both = listOf(first, second)
        both.associateWith { face -> beside.filter { face !in it }.flatMap { it - both }.distinct() }
    }

    /** Whether the rest of this edge goes on past one of its ends ([ChamferAsk.splits]). */
    val isPartOfAnEdge: Boolean get() = !edge.isClosed && (edge.startVertex in ask.splits || edge.endVertex in ask.splits)

    /** Whether the wedge may be carried on past [end]: no other picked edge meets this one there, and the edge does not go on unpicked. */
    fun isFree(end: Vertex): Boolean = end !in joints && !stopsAt(end)

    /** Whether the wedge stops at [end] on a flat face of its own: the edge goes on unpicked, and no wall there cuts the wedge off. */
    fun stopsAt(end: Vertex): Boolean =
        end in ask.splits && walls.none { abs(it.surface.signedDistance(end.position)) <= max(fit.linear, body.fit) }

    /** Whether the wedge stops along an edge of the body not quite square to this one ([ChamferAsk.stopAlong]), as only a swept one can. */
    private val stopsAslant: Boolean get() = listOf(edge.startVertex, edge.endVertex).any { ask.stopAlong(it) != null }

    /** The ribs' noses the chamfer ends on ([RibNoses]). */
    val noses: RibNoses = RibNoses(this)

    /** The ends past which the face beside the edge falls away ([FallenEnds]). */
    val fallenEnds: FallenEnds = FallenEnds(this)

    val walls: List<Face> by lazy { bounding { it is Plane } + noses.walls }

    /** As [walls], the round faces an outside edge's wedge stops at, as a groove's floor beside a side lower than the chamfer. */
    val roundWalls: List<Face> by lazy { if (convex) hollows else emptyList() }

    /** The round faces that turn off from the two beside the edge near it, as a hollow does beside a foot. */
    val hollows: List<Face> by lazy { bounding(kind = WholeRound::stands) }

    /** [walls] and those that bound an outside edge's wedge anywhere along the faces beside it, for a wedge that runs straight. */
    val farWalls: List<Face> by lazy { if (convex) bounding(Double.POSITIVE_INFINITY) { it is Plane } else walls }

    private fun bounding(within: Double = two * size, kind: (Surface) -> Boolean): List<Face> = listOf(first, second).flatMap { face ->
        face.edges.filter { it !== edge && (!convex || within.isInfinite() || it.comesBy(edge, within)) }.flatMap { between ->
            body.facesOn(between).filter { other ->
                other.name !in own && kind(other.surface) && turnsToBound(face, other, between) &&
                    (convex || (other.surface as? Plane)?.let { besideMiddle(it, between) } != false)
            }
        }
    }.distinct().filter { wall ->
        val ahead = { p: Vec3 ->
            (wall.surface.signedDistance(p) * (if (wall.forward) 1.0 else -1.0)) * (if (convex) 1.0 else -1.0)
        }
        listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { ahead(it) >= -max(fit.linear, body.fit) }
    }

    /**
     * Whether [wall], met along [between], bounds what is added along an inside edge: one that runs beside the edge does
     * where it is there at the edge's middle, and one only beside its end, as a notch's side, does not.
     */
    private fun besideMiddle(wall: Plane, between: Edge): Boolean {
        val travel = edge.curve.derivative((edge.start + edge.end) * half).normalized()
        if (abs(wall.frame.z dot travel) > fit.angular) return true
        val ends = listOf(between.startVertex, between.endVertex).map { (it.position - edge.midpoint) dot travel }
        return ends.min() <= fit.linear && ends.max() >= -fit.linear
    }

    /** Whether [other] turns off from [face] along [between] so as to bound the wedge: up off it beside an outside edge, down beside an inside one. */
    private fun turnsToBound(face: Face, other: Face, between: Edge): Boolean {
        val use = face.loops.flatMap(Loop::coedges).firstOrNull { it.edge === between } ?: return !convex
        val at = between.midpoint
        val runs = between.curve.derivative((between.start + between.end) * half).normalized() * (if (use.forward) 1.0 else -1.0)
        return ((face.normalAt(at) cross runs) dot other.normalAt(at)) * (if (convex) 1.0 else -1.0) > fit.angular
    }

    /**
     * Outside wedges whose rails turn back are held back while every other way is tried ([turnBack]); only where none of
     * them makes the chamfer are all ways tried again with those wedges cut.
     */
    var turnBack: TurnBack = TurnBack.CUT

    /** Whether [RuledWedge] held back an outside wedge whose rails turn back since [turnBack] was last set. */
    var turnedBackHeld: Boolean = false

    fun applyTo(on: Body): Body? = turnedBackLast { everyWay(on) }

    private fun everyWay(on: Body): Body? {
        val sweep = ChamferCurveSweep(this)
        val flatBevel = { if (ask.flatly) sweep.applyPlanarBevel(on, edge.curve) else null }
        val runOutFirst = convex && joints.isNotEmpty() && runsOnAtAnEnd
        val primary = when (val curve = edge.curve) {
            is Line -> applyLine(on, sweep, curve, runOutFirst)
            is Circle -> sweep.runOutOfRun(on, curve)
                ?: extrudedOrRevolved(on)
                ?: sweep.applyGeneralCurve(on, curve, runOutTried = runOutFirst)
                ?: flatBevel()
            else -> sweep.applyGeneralCurve(on, curve) ?: flatBevel()
        }
        return primary ?: outcomeOf { RolledChamfer(this, sweep).applyTo(on) }.orNull() ?: sweep.goneStraightOn(on, edge.curve)
            ?: sweep.endedAtRims(on, edge.curve) ?: PassedSides(this).applyTo(on)
    }

    private fun applyLine(on: Body, sweep: ChamferCurveSweep, curve: Line, runOutFirst: Boolean): Body? {
        sweep.runOutOfRun(on, curve)?.let { return it }
        val analytic = if (stopsAslant) null else ChamferAnalytic(this)
        return analytic?.applyLine(on, curve)
            ?: sweep.applyGeneralCurve(on, curve, runOutTried = runOutFirst)
            ?: sweep.applyPlanarBevel(on, curve, skipStoppedFull = analytic?.triedStoppedPlanarLine == true)
    }

    /** The chamfer cut in one piece, whose ends are square to the edge; null where it [stopsAslant] or the edge is no line or circle. */
    private fun extrudedOrRevolved(on: Body): Body? = when (val curve = edge.curve.takeUnless { stopsAslant }) {
        is Line -> ChamferAnalytic(this).applyLine(on, curve)
        is Circle -> ChamferAnalytic(this).applyCircle(on, curve)
        else -> null
    }

    /** The curved faces the chamfer ends on ([CurvedEnds]). */
    val curvedEnds: CurvedEnds = CurvedEnds(this)

    /** The ends the chamfer goes on past beside the next edge ([KinkedEnds]). */
    val kinkedEnds: KinkedEnds = KinkedEnds(this)

    fun ended(tool: Body, at: List<Face> = walls): Body = at.fold(roundWalls.fold(curvedEnds.kept(tool), ::outside)) { left, wall ->
        if (isClearOf(left, wall)) return@fold left
        val plane = wall.surface as? Plane ?: return@fold outside(left, wall)
        val outward = outOf(plane, wall)
        val box = left.bounds
        val reach = box.size.length + (box.center - plane.frame.origin).length
        val frame = Frame.fromZ(plane.frame.origin, outward)
        val corner = plane.frame.origin - (frame.x + frame.y) * reach - frame.z * (two * reach)
        val span = two * reach
        val past = Solids.box(Vec3(span, span, span), "$name.past", Frame(corner, frame.x, frame.y), fit).orFail()
        Booleans.subtract(left, past, fit).orFail()
    }

    /** [tool] kept off the body's side of [wall]. */
    private fun outside(tool: Body, wall: Face): Body {
        val whole = WholeRound.solid(wall.surface, tool, "$name.past", fit)
        return (if (wall.forward == convex) Booleans.subtract(tool, whole, fit) else Booleans.intersect(tool, whole, fit)).orFail()
    }

    /** Whether [made] keeps no wall of this wedge; not asked beside a picked edge it runs on into, whose own wedge takes its end off. */
    fun leavesNoWall(made: Body): Boolean = joints.isNotEmpty() || made.facesSince(body).none(ask::isWall)

    /** Those of [lumps] the wedge takes off, or adds, at the edge. */
    fun atEdge(lumps: List<Body>): List<Body> {
        val near = lumps.filter { it.bounds.contains(edge.midpoint, max(fit.linear, body.fit)) }
        return if (near.size < 2) near else near.filter { it.runsThrough(edge.midpoint, max(fit.linear, body.fit)) }.ifEmpty { near }
    }

    fun cut(on: Body, tool: Body): Pair<Body, List<Body>> = if (convex) {
        val (made, taken) = Booleans.subtractSeeingTaken(on, tool, fit).orFail()
        made to taken.ifEmpty { Booleans.intersect(on, tool, fit).orFail().shells.map { Body(it) } }
    } else {
        unionSeeingAdded(on, tool, fit).orFail()
    }

    fun isolatedCut(on: Body, tool: Body, mine: List<Body>, lumps: List<Body>): Body? {
        val target = mine.singleOrNull() ?: return null
        val margin =
            isolationMargin(target, lumps.filter { it !== target }) ?: return ask.leave(on, target, convex)
        val clipBox = target.bounds.grown(margin)
        val sizeVec = Vec3(clipBox.maxX - clipBox.minX, clipBox.maxY - clipBox.minY, clipBox.maxZ - clipBox.minZ)
        val clipFrame = Frame(Vec3(clipBox.minX, clipBox.minY, clipBox.minZ), Vec3.X, Vec3.Y)
        val clipped = Solids.box(sizeVec, "$name.iso", clipFrame, fit).orNull()
            ?.let { Booleans.intersect(tool, it, fit).orNull() }
            ?: return null
        val (made, taken) = outcomeOf { cut(on, clipped) }.orNull() ?: return null
        return made.takeIf { taken.isNotEmpty() && allAtEdge(taken) }
    }

    private fun isolationMargin(target: Body, others: List<Body>): Double? {
        val tb = target.bounds
        val gap = others.minOfOrNull { other ->
            val ob = other.bounds
            maxOf(
                maxOf(tb.minX - ob.maxX, ob.minX - tb.maxX, 0.0),
                maxOf(tb.minY - ob.maxY, ob.minY - tb.maxY, 0.0),
                maxOf(tb.minZ - ob.maxZ, ob.minZ - tb.maxZ, 0.0),
            )
        } ?: return null
        return min(size * quarter, gap * gapShare).takeIf { it > fit.linear * two }
    }
}

/** Whether [tool] keeps clear of all it would be [ended][CarriedChamferContext.ended] at, and so is left as it is. */
internal fun CarriedChamferContext.isClear(tool: Body, at: List<Face> = walls): Boolean =
    curvedEnds.isEmpty && roundWalls.isEmpty() && at.all { isClearOf(tool, it) }

/** The way off the flat [wall], lying in [plane], towards the wedge. */
private fun CarriedChamferContext.outOf(plane: Plane, wall: Face): Vec3 = plane.frame.z * (if (wall.forward == convex) 1.0 else -1.0)

/** Whether [wall] is flat and the box round [tool] lies all on the wedge's side of it. */
private fun CarriedChamferContext.isClearOf(tool: Body, wall: Face): Boolean {
    val plane = wall.surface as? Plane ?: return false
    val outward = outOf(plane, wall)
    val box = tool.bounds
    val across = abs(outward.x) * box.size.x + abs(outward.y) * box.size.y + abs(outward.z) * box.size.z
    return ((box.center - plane.frame.origin) dot outward) - across / 2 > fit.linear
}

/** Whether all [lumps] are ones the wedge takes off, or adds, at the edge ([CarriedChamferContext.atEdge]). */
internal fun CarriedChamferContext.allAtEdge(lumps: List<Body>): Boolean = atEdge(lumps).size == lumps.size

/** Whether this edge comes nearer [other] than [within] somewhere, read at points all along each. */
private fun Edge.comesBy(other: Edge, within: Double): Boolean = bounds.overlaps(other.bounds, within) &&
    listOf(this to other, other to this).any { (one, by) ->
        one.sampled().any { by.curve.point(by.curve.parameter(it)).distanceTo(it) < within }
    }

/** Whether an edge of this body runs through [p]: the box round one beside it can hold it too. */
private fun Body.runsThrough(p: Vec3, within: Double): Boolean =
    edges.any { it.bounds.contains(p, within) && it.curve.point(it.curve.parameter(p)).distanceTo(p) <= within }

/** The edge that goes on from [edge] at [end] along the same two surfaces: the rest of an edge drawn in pieces. */
internal fun Body.restOf(edge: Edge, end: Vertex, size: Double, fit: Tolerance): Edge? =
    continuation(edge, end, smoothWithin(size, fit))?.takeIf { next ->
        facesOn(edge).all { next.contactWith(it.surface, fit).liesOnSurface }
    }

/** Whether one of [edges] is a piece of an edge whose next piece is not among them. */
internal fun goesOnUnpicked(body: Body, edges: List<Edge>, size: Double, tolerance: Tolerance): Boolean {
    val fit = tolerance.over(body)
    return edges.filterNot(Edge::isClosed).any { edge ->
        listOf(edge.startVertex, edge.endVertex).any { end -> body.restOf(edge, end, size, fit)?.let { it !in edges } == true }
    }
}

/** When [CarriedChamferContext] cuts an outside wedge whose rails turn back: at once, or after every other way failed. */
internal enum class TurnBack { CUT, LAST }

/** What [way] makes with wedges whose rails turn back held back, else, where one was, what it makes with them cut. */
internal fun <T : Any> CarriedChamferContext.turnedBackLast(way: () -> T?): T? {
    val was = turnBack
    turnBack = TurnBack.LAST
    turnedBackHeld = false
    val first = try {
        way()
    } finally {
        turnBack = was
    }
    if (first != null || !turnedBackHeld) return first
    ChamferSweepWork.turnedBackRetries++
    return way()
}
