package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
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
import dittocad.kernel.topology.over
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Chamfers one edge (or a tangent chain of edges) by building the exact chamfer wedge carried past its free ends and
 * applying a Boolean subtraction (convex) or union (concave), mirroring [CarriedCut] for [Section.Flat].
 * Handles straight edges (between planes and/or parallel cylinders), circular edges (between coaxial planes,
 * cylinders, and cones, both closed and partial arcs), and general smooth curves.
 */
internal object CarriedChamfer {
    fun of(body: Body, edges: List<Edge>, section: Section.Flat, name: String, asked: Tolerance): Body? {
        if (edges.isEmpty()) return null
        val fit = asked.over(body)
        val ends = edges.filterNot(Edge::isClosed).flatMap { listOf(it.startVertex, it.endVertex) }
        val joints = ends.filterTo(LinkedHashSet()) { vertex -> ends.count { it === vertex } > 1 }
        val ask = ChamferAsk(body, edges, joints, section, name, fit)
        return outcomeOf {
            var current = body
            for (edge in edges) {
                val faces = body.facesOn(edge).takeIf { it.size == 2 } ?: return@outcomeOf null
                current = CarriedChamferContext(ask, edge, faces).applyTo(current) ?: return@outcomeOf null
            }
            current.takeIf { made -> made.faces.none(ask::isWall) && BodyCheck.findingsSince(made, listOf(body), fit).isEmpty() }
        }.orNull()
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
        }.orNull()?.takeIf { made -> made.faces.none(ask::isWall) }
    }
}

internal class ChamferAsk(
    val body: Body,
    private val edges: List<Edge>,
    val joints: Set<Vertex>,
    val section: Section.Flat,
    val name: String,
    val fit: Tolerance,
) {
    /**
     * Whether [face], of what is made, is a wall of a wedge left standing: any face of one but its bevel, which every wedge
     * names [BEVELS]. An end or a side that lies in a face of the body is that face, and answers to its name too.
     */
    fun isWall(face: Face): Boolean = face.origins.all { origin ->
        origin.value.startsWith("$name.chamfer.") && BEVELS.none { origin.value.startsWith("$name.chamfer.$it") }
    } && splits.none { (at, way) -> endsAcross(face, at.position, way) }

    /** Whether [face] lies across an edge at [at], where it runs along [way]. */
    private fun endsAcross(face: Face, at: Vec3, way: Vec3): Boolean = face.edges.all { edge ->
        listOf(edge.startVertex, edge.endVertex).all { abs((it.position - at) dot way) <= max(fit.linear, body.fit) }
    }

    /**
     * The ends where the rest of a picked edge, drawn in pieces, goes on unpicked along the same two surfaces, each with the
     * way the edge leaves it: the chamfer stops there, on a flat face square to the edge.
     */
    val splits: Map<Vertex, Vec3> by lazy {
        edges.filterNot(Edge::isClosed).flatMap { edge ->
            listOf(edge.startVertex, edge.endVertex).filter { it !in joints && goesOn(edge, it) }.map { it to edge.awayFrom(it) }
        }.toMap()
    }

    private fun goesOn(edge: Edge, end: Vertex): Boolean =
        body.continuation(edge, end, smoothWithin(max(section.distance, section.second), fit))?.let { next ->
            body.facesOn(edge).all { next.contactWith(it.surface, fit).liesOnSurface }
        } == true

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

    /** The unit tangent of this edge where it leaves [end], one of its vertices. */
    private fun Edge.awayFrom(end: Vertex): Vec3 {
        val ahead = if (end === startVertex) 1.0 else -1.0
        val forward = if (end === startVertex) start else this.end
        return curve.derivative(forward).normalized() * (ahead * (if (this.end >= start) 1.0 else -1.0))
    }

    private companion object {
        /** A swept wedge's bevel, whole or in the two halves of a ring, and the first side of a wedge extruded or revolved. */
        val BEVELS = listOf("face", "side0")
    }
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
    fun nextFrom(end: Vertex): Edge? = if (end in joints) null else body.continuation(edge, end, smoothWithin(size, fit))

    /** Whether the rest of this edge goes on past one of its ends ([ChamferAsk.splits]). */
    val isPartOfAnEdge: Boolean get() = !edge.isClosed && (edge.startVertex in ask.splits || edge.endVertex in ask.splits)

    /** Whether the wedge may be carried on past [end]: no other picked edge meets this one there, and the edge does not go on unpicked. */
    fun isFree(end: Vertex): Boolean = end !in joints && !stopsAt(end)

    /** Whether the wedge stops at [end] on a flat face of its own: the edge goes on unpicked, and no wall there cuts the wedge off. */
    fun stopsAt(end: Vertex): Boolean =
        end in ask.splits && walls.none { abs(it.surface.signedDistance(end.position)) <= max(fit.linear, body.fit) }

    val walls: List<Face> by lazy {
        listOf(first, second).flatMap { face ->
            face.edges.filter { it !== edge }.flatMap { between ->
                body.facesOn(between).filter { other ->
                    other.name !in own && other.surface is Plane && rises(face, other, between) == convex &&
                        (convex || besideMiddle(other.surface as Plane, between))
                }
            }
        }.distinct().filter { wall ->
            val ahead = { p: Vec3 ->
                (wall.surface.signedDistance(p) * (if (wall.forward) 1.0 else -1.0)) * (if (convex) 1.0 else -1.0)
            }
            listOf(edge.startVertex.position, edge.midpoint, edge.endVertex.position).all { ahead(it) >= -fit.linear }
        }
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

    private fun rises(face: Face, other: Face, between: Edge): Boolean {
        val use = face.loops.flatMap(Loop::coedges).firstOrNull { it.edge === between } ?: return false
        val at = between.midpoint
        val runs = between.curve.derivative((between.start + between.end) * half).normalized() * (if (use.forward) 1.0 else -1.0)
        return ((face.normalAt(at) cross runs) dot other.normalAt(at)) > fit.angular
    }

    fun applyTo(on: Body): Body? {
        val analytic = ChamferAnalytic(this)
        val sweep = ChamferCurveSweep(this)
        return when (val curve = edge.curve) {
            is Line -> analytic.applyLine(on, curve) ?: sweep.applyGeneralCurve(on, curve) ?: sweep.applyPlanarBevel(on, curve)
            is Circle -> analytic.applyCircle(on, curve) ?: sweep.applyGeneralCurve(on, curve) ?: sweep.applyPlanarBevel(on, curve)
            else -> sweep.applyGeneralCurve(on, curve) ?: sweep.applyPlanarBevel(on, curve)
        } ?: RolledChamfer(this, sweep).applyTo(on)
    }

    /** The curved faces the chamfer ends on ([CurvedEnds]). */
    val curvedEnds: CurvedEnds = CurvedEnds(this)

    fun ended(tool: Body): Body = walls.fold(curvedEnds.kept(tool)) { left, wall ->
        val plane = wall.surface as Plane
        val outward = plane.frame.z * (if (wall.forward == convex) 1.0 else -1.0)
        val box = left.bounds
        val halfBox = box.size * half
        val minDot = ((box.center - plane.frame.origin) dot outward) -
            (abs(outward.x) * halfBox.x + abs(outward.y) * halfBox.y + abs(outward.z) * halfBox.z)
        if (minDot > fit.linear) return@fold left
        val reach = box.size.length + (box.center - plane.frame.origin).length
        val frame = Frame.fromZ(plane.frame.origin, outward)
        val corner = plane.frame.origin - (frame.x + frame.y) * reach - frame.z * (two * reach)
        val span = two * reach
        val past = Solids.box(Vec3(span, span, span), "$name.past", Frame(corner, frame.x, frame.y), fit).orFail()
        Booleans.subtract(left, past, fit).orFail()
    }

    /** Whether [made] keeps no wall of this wedge; not asked beside a picked edge it runs on into, whose own wedge takes its end off. */
    fun leavesNoWall(made: Body): Boolean = joints.isNotEmpty() || made.faces.none(ask::isWall)

    fun holdsEdge(lump: Body): Boolean = lump.bounds.contains(edge.midpoint, max(fit.linear, body.fit))

    fun cut(on: Body, tool: Body): Pair<Body, List<Body>> = if (convex) {
        val (made, taken) = Booleans.subtractSeeingTaken(on, tool, fit).orFail()
        made to taken.ifEmpty { Booleans.intersect(on, tool, fit).orFail().shells.map { Body(it) } }
    } else {
        Booleans.union(on, tool, fit).orFail() to Booleans.subtract(tool, on, fit).orFail().shells.map { Body(it) }
    }

    fun isolatedCut(on: Body, tool: Body, mine: List<Body>, lumps: List<Body>): Body? {
        val target = mine.singleOrNull() ?: return null
        val margin = isolationMargin(target, lumps.filter { it !== target }) ?: return null
        val clipBox = target.bounds.grown(margin)
        val sizeVec = Vec3(clipBox.maxX - clipBox.minX, clipBox.maxY - clipBox.minY, clipBox.maxZ - clipBox.minZ)
        val clipFrame = Frame(Vec3(clipBox.minX, clipBox.minY, clipBox.minZ), Vec3.X, Vec3.Y)
        val clipped = Solids.box(sizeVec, "$name.iso", clipFrame, fit).orNull()
            ?.let { Booleans.intersect(tool, it, fit).orNull() }
            ?: return null
        val (made, taken) = outcomeOf { cut(on, clipped) }.orNull() ?: return null
        return made.takeIf { taken.isNotEmpty() && taken.all(::holdsEdge) }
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
