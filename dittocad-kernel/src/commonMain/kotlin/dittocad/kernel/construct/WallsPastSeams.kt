package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.PLACE_ROUNDING
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.math.least
import dittocad.kernel.math.most
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FIT_MARGIN
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.anyFaceHoldingWhere
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.spanAlong
import kotlin.math.abs
import kotlin.math.hypot

/** Walls run on past the ends of inside seams: beside one the hollow of [source] lies behind all walls of one part or of the other. */
internal class WallsPastSeams(
    private val source: Body,
    private val wall: Double,
    private val fit: Tolerance,
    private val open: Set<FaceName>,
) {
    private class Seam(val edge: Edge, val sides: Pair<Face, Face>, val reach: Double) {
        val ends = listOf(edge.startVertex, edge.endVertex)
    }

    private class Corner(val ends: Set<Vertex>, val box: Aabb)

    private val at: Map<Vertex, List<Seam>> by lazy(LazyThreadSafetyMode.NONE) {
        source.faces.flatMap { face -> face.loops.flatMap(Loop::coedges).mapNotNull { seam(face, it) } }.distinctBy(Seam::edge)
            .flatMap { seam -> seam.ends.map { it to seam } }.groupBy({ it.first }, { it.second })
    }

    private val corners by lazy(LazyThreadSafetyMode.NONE) { corners() }

    var cornersRead = 0L
        private set

    private val byEnd by lazy(LazyThreadSafetyMode.NONE) {
        corners.withIndex().flatMap { item -> item.value.ends.map { it to item } }.toMap()
    }

    fun trim(start: Body): Body = corners.fold(start) { core, corner ->
        if (corner.ends.any { exposed(core, it, at.getValue(it)) }) trimmed(core, corner) else core
    }

    /** [clear] for each of [faces] in turn. A slab under a flat or B-spline face reaches no further than straight behind it. */
    fun clear(tool: Body, faces: List<Face>): Body =
        faces.filter { it.surface !is Plane && it.surface !is BSplineSurface }.fold(tool) { left, face -> clear(left, face) }

    /** [tool], what the wall under [face] cuts, without what lies behind every wall of the part across a seam that ends there. */
    private fun clear(tool: Body, face: Face): Body {
        val adjacent = face.edges.flatMap { listOfNotNull(byEnd[it.startVertex], byEnd[it.endVertex]) }
            .distinctBy { it.index }.sortedBy { it.index }.map { it.value }
        cornersRead += adjacent.size
        val near = adjacent.filter { it.box.overlaps(tool.bounds) && it.ends.none(::runsOnUnbounded) }
        return near.fold(tool) { left, corner -> cleared(left, corner, face) ?: left }
    }

    /** Whether an inside seam of a face whose wall is not told here ([bounds]) ends at [end] too: what the others leave can be its. */
    private fun runsOnUnbounded(end: Vertex): Boolean = source.edgesEnding(end).any { edge ->
        val faces = source.facesOn(edge)
        faces.size == 2 && faces.none { it.name in open } && !faces.all { bounds(it.surface) } && isInside(edge, faces)
    }

    private fun isInside(edge: Edge, faces: List<Face>): Boolean {
        val (face, other) = faces
        val use = face.loops.flatMap(Loop::coedges).first { it.edge === edge }
        return insideReach(face, other, use, wall, fit) != null
    }

    private fun cleared(tool: Body, corner: Corner, face: Face): Body? {
        val (one, other) = parts(corner.ends.flatMap(at::getValue).distinct()) ?: return null
        val across = if (face in one) other else one.takeIf { face in other }
        // A wall turned over its face's whole span juts out past the corner by up to its thickness.
        val box = corner.box.grown(wall)
        if (across == null || across.any { outside(tool, it) }) return null
        return cutBack(tool, box, across)
    }

    private fun cutBack(tool: Body, box: Aabb, across: Set<Face>): Body? {
        val (planes, curved) = across.partition { it.surface is Plane }
        val offsets = planes.map { side ->
            val plane = side.surface as Plane
            val normal = if (side.forward) plane.frame.z else -plane.frame.z
            (plane.frame.origin - normal * wall) to normal
        }
        val block = DeMorganShell.junctionBox(box, offsets, fit)?.takeUnless { clearOf(tool, it, box, curved) } ?: return null
        val limits = block.faces.filter { it.onBoundary(box) }
        val sides = limits.map(Face::surface).toSet()
        val core = curved.fold(block) { left, side ->
            behind(left, side, box) { sweep, solid ->
                val tolerance = fit.meeting(tool, solid)
                val boundary = SeamBoundary(tool, tolerance)
                (curved.size == 1 && limits.any { boundary.remains(it, solid) }) ||
                    SweepCover(tool, tolerance).holds(sweep)
            } ?: return null
        }
        return subtract(tool, core)?.takeIf { cut -> cut.facesMeeting(box, fit.linear).none { it.surface in sides } }
    }

    // The corner cut lies inside the clipped block and behind every curved wall.
    private fun clearOf(tool: Body, block: Body, box: Aabb, curved: List<Face>): Boolean {
        val margin = fit.meeting(tool, block).linear * FIT_MARGIN
        if (!block.bounds.overlaps(tool.bounds, margin)) return true
        val shared = block.bounds.intersection(tool.bounds.grown(margin))
        return curved.any { beyond(shared, box, it, margin) || outsideCylinder(tool, shared, it) }
    }

    // The nearest corner suggests a tangent plane. The whole tool must stay on its outer side.
    private fun outsideCylinder(tool: Body, shared: Aabb, side: Face): Boolean {
        val cylinder = side.surface as? Cylinder ?: return false
        val radius = cylinder.radius - wall
        if (!side.forward || radius <= fit.linear) return false
        val corner = tool.edgesMeeting(shared, fit.linear).asSequence()
            .flatMap { sequenceOf(it.startVertex.position, it.endVertex.position) }
            .minByOrNull(cylinder::signedDistance) ?: return false
        val inward = -cylinder.normal(cylinder.parameters(corner))
        val origin = cylinder.frame.origin
        val round = minOf(fit.linear, PLACE_ROUNDING * (corner.length + origin.length + cylinder.radius))
        val limit = (origin dot inward) - radius + round
        return !tool.anyFaceHoldingWhere({ reachesPlane(it, inward, limit) }) { face ->
            (face.spanAlong(inward)?.endInclusive ?: Double.POSITIVE_INFINITY) > limit
        }
    }

    private fun beyond(shared: Aabb, box: Aabb, side: Face, margin: Double): Boolean {
        val shape = side.surface
        if (shape !is Cylinder && shape !is Cone) return false
        // The signed distance is convex. Its tangent bounds it below and its largest corner value bounds it above.
        if (side.forward) {
            val centre = shared.center
            val distance = shape.signedDistance(centre) + wall
            val normal = shape.normal(shape.parameters(centre))
            return shared.corners.all { distance + ((it - centre) dot normal) > margin }
        }
        // The tube or frustum extends a wall thickness past the box in both axial directions.
        return wall > margin && shared.corners.all { box.contains(it) && shape.signedDistance(it) < wall - margin }
    }

    private fun Face.onBoundary(box: Aabb): Boolean = (0..2).any { axis ->
        bounds.most(axis) <= box.least(axis) + fit.linear || bounds.least(axis) >= box.most(axis) - fit.linear
    }

    // The part left is already inside the corner box, so each side needs just its own cut.
    private fun behind(left: Body, face: Face, box: Aabb, blocked: (SplineSweep, Body) -> Boolean): Body? {
        val shape = face.surface
        val solid = when (shape) {
            is Cylinder -> tube(shape, inward(face), box)
            is Cone -> frustum(shape, inward(face), box)
            is BSplineSurface -> past(face, box)?.let { sweep -> sweep.body().takeUnless { blocked(sweep, it) } }
            else -> null
        } ?: return null
        return if (!face.forward || shape is BSplineSurface) {
            subtract(left, solid)
        } else {
            Booleans.intersect(left, solid, fit).orNull()?.takeUnless { it.isEmpty }
        }
    }

    // A block behind every offset plane misses any wall wholly on the other side of even one.
    private fun outside(tool: Body, side: Face): Boolean {
        val plane = side.surface as? Plane ?: return false
        val normal = if (side.forward) plane.frame.z else -plane.frame.z
        val point = plane.frame.origin - normal * wall
        return tool.bounds.corners.all { ((it - point) dot normal) > fit.linear * FIT_MARGIN }
    }

    private fun corners(): List<Corner> {
        val seen = mutableSetOf<Vertex>()
        return at.keys.mapNotNull { end -> if (end in seen) null else corner(end).also { seen += it.ends } }
    }

    /** The seams' ends about [end] whose boxes, each as far as the walls there reach, meet along a seam. */
    private fun corner(end: Vertex): Corner {
        val boxes = linkedMapOf(end to near(end))
        val queue = ArrayDeque(boxes.keys)
        while (queue.isNotEmpty()) {
            val next = queue.removeFirst()
            val beside = at.getValue(next).flatMap(Seam::ends).filter { it !in boxes }.distinct().associateWith(::near)
                .filterValues { it.overlaps(boxes.getValue(next)) }
            boxes += beside
            queue += beside.keys
        }
        return Corner(boxes.keys, boxes.values.reduce(Aabb::union))
    }

    private fun near(end: Vertex): Aabb = Aabb.of(listOfNotNull(end.position, met(end))).grown(at.getValue(end).maxOf(Seam::reach))

    /** Where the three faces at [end] would meet moved in, were they flat; null where they are not three or two run on smoothly. */
    private fun met(end: Vertex): Vec3? {
        val (first, second) = at.getValue(end).first()
        val faces = source.edgesEnding(end).flatMap(source::facesOn).distinct()
        val third = faces.singleOrNull { it !== first && it !== second } ?: return null
        val (a, b, c) = listOf(first, second, third).map { it.normalAt(end.position) }
        val turn = a dot (b cross c)
        return if (abs(turn) <= fit.angular) null else end.position - ((b cross c) + (c cross a) + (a cross b)) * (wall / turn)
    }

    private fun seam(face: Face, use: Coedge): Seam? {
        val other = source.facesOn(use.edge).singleOrNull { it !== face } ?: return null
        if (use.edge.isClosed || listOf(face, other).any { it.name in open || !bounds(it.surface) }) return null
        return insideReach(face, other, use, wall, fit)?.let { Seam(use.edge, face to other, it) }
    }

    private fun bounds(surface: Surface) = surface is Plane || surface is Cylinder || surface is Cone || surface is BSplineSurface

    private fun exposed(core: Body, end: Vertex, seams: List<Seam>): Boolean {
        val near = Aabb(end.position, end.position).grown(seams.maxOf(Seam::reach))
        // A rim on its wall may lie as far off it as an edge may off its faces.
        return core.edgesMeeting(near, fit.linear).any { rim ->
            listOf(rim.startVertex.position, rim.endVertex.position, rim.midpoint).any { p ->
                near.contains(p) && tooNear(p, seams)
            }
        }
    }

    private fun trimmed(core: Body, corner: Corner): Body {
        val seams = corner.ends.flatMap(at::getValue).distinct()
        val (one, other) = parts(seams) ?: return core
        val block = DeMorganShell.junctionBox(corner.box, emptyList(), fit)
        val sides = block?.faces.orEmpty().map(Face::surface).toSet()
        val tools = block?.takeUnless { passes(core, corner.box, sides, one to other) }?.let { tools(one, other, it, corner.box) }.orEmpty()
        val made = tools.fold(core as Body?) { cut, tool -> cut?.let { subtract(it, tool) } }
        // The limits of the local construction must leave no face in the hollow.
        return made?.takeIf { cut -> cut.facesMeeting(corner.box, fit.linear).none { it.surface in sides } && sound(cut, core) } ?: core
    }

    private fun sound(cut: Body, core: Body) = cut === core || BodyCheck.wholeSince(cut, listOf(core), fit)

    /** Whether the hollow leaves [box] past a wall of [one] and a wall of [other], as where nothing fills their seam along its length. */
    private fun passes(core: Body, box: Aabb, sides: Set<Surface>, parts: Pair<Set<Face>, Set<Face>>): Boolean =
        core.edgesMeeting(box, fit.linear).any { rim ->
            sides.filterIsInstance<Plane>().any { side ->
                crossingsAlong(rim, side, fit).map(rim.curve::point).any { p ->
                    box.contains(p, fit.linear) && parts.toList().all { part -> part.any { liesPast(it, p) } }
                }
            }
        }

    private fun liesPast(face: Face, p: Vec3): Boolean = tellsDistance(face.surface, p) &&
        face.surface.signedDistance(p) * (if (face.forward) 1.0 else -1.0) > fit.linear * FIT_MARGIN - wall

    // A B-spline tells no distance past its borders.
    private fun tellsDistance(surface: Surface, p: Vec3): Boolean = surface !is BSplineSurface || surface.parameters(p).let { (u, v) ->
        u > surface.spanU.start && u < surface.spanU.endInclusive && v > surface.spanV.start && v < surface.spanV.endInclusive
    }

    private fun tooNear(p: Vec3, seams: List<Seam>) = seams.any { it.edge.distanceTo(p) < wall - fit.linear * FIT_MARGIN }

    /** What lies past a wall of [one] and a wall of [other] within [block], for each such two; null where one is not built. */
    private fun tools(one: Set<Face>, other: Set<Face>, block: Body, box: Aabb): List<Body>? {
        val pairs = one.flatMap { a -> outside(block, a, box)?.let { past -> other.map { outside(past, it, box) } } ?: listOf(null) }
        return pairs.filterNotNull().takeIf { it.size == pairs.size }
    }

    /** The faces on the two sides of [seams]; null where a face lies on both or the seams part. */
    private fun parts(seams: List<Seam>): Pair<Set<Face>, Set<Face>>? {
        val beside = seams.flatMap { (a, b) -> listOf(a to b, b to a) }.groupBy({ it.first }, { it.second })
        val first = mutableMapOf(seams.first().sides.first to true)
        val queue = ArrayDeque(first.keys)
        while (queue.isNotEmpty()) {
            val face = queue.removeFirst()
            val across = beside.getValue(face).filter { it !in first }
            first += across.associateWith { !first.getValue(face) }
            queue += across
        }
        val parted = first.size == beside.size && seams.all { (a, b) -> first.getValue(a) != first.getValue(b) }
        return if (parted) first.filterValues { it }.keys to first.filterValues { !it }.keys else null
    }

    private operator fun Seam.component1() = sides.first

    private operator fun Seam.component2() = sides.second

    /** The part of [block] that lies on the outer side of [face]'s surface moved in. */
    private fun outside(block: Body, face: Face, box: Aabb): Body? = when (val surface = face.surface) {
        is Plane -> block.abovePlane(face, wall, fit)
        is Cylinder -> beside(block, face, tube(surface, inward(face), box))
        is Cone -> beside(block, face, frustum(surface, inward(face), box))
        is BSplineSurface -> past(face, box)?.let { Booleans.intersect(block, it.body(), fit).orNull() }
        else -> null
    }

    private fun inward(face: Face) = if (face.forward) -wall else wall

    private fun beside(block: Body, face: Face, solid: Body?): Body? = when {
        solid == null -> null
        face.forward -> subtract(block, solid)
        else -> Booleans.intersect(block, solid, fit).orNull()
    }

    private fun tube(side: Cylinder, by: Double, box: Aabb): Body? {
        val axis = side.frame.z
        val heights = box.corners.map { (it - side.frame.origin) dot axis }
        val low = heights.min() - wall
        val frame = side.frame.copy(origin = side.frame.origin + axis * low)
        val round = (side.radius + by).takeIf { it > fit.linear }?.let(Profile::circle) ?: return null
        return Solids.extrude(round, frame, heights.max() + wall - low, "shell.run", fit).orNull()
    }

    private fun frustum(side: Cone, by: Double, box: Aabb): Body? {
        val heights = box.corners.map { (it - side.frame.origin) dot side.frame.z }
        val radius = side.radius + by * hypot(1.0, side.slope)
        val (low, high) = listOf(heights.min() - wall, heights.max() + wall).map { Vec2(radius + side.slope * it, it) }
        return if (minOf(low.x, high.x) > fit.linear) frustum(side, low, high, fit) else null
    }

    /** What lies past [face]'s surface moved in, that surface run on across [box]. */
    private fun past(face: Face, box: Aabb): SplineSweep? = floor(face, box)?.let { floor ->
        val normal = floor.normal(floor.parameters(box.center))
        SplineSweep(floor, (if (face.forward) normal else -normal) * box.size.length, face.forward, "shell.run")
    }

    private fun floor(face: Face, box: Aabb): BSplineSurface? =
        (face.surface as? BSplineSurface)?.let { fitOffsetSpline(it, inward(face), fit) }?.runOnPastBorders(box.size.length, fit)

    private fun subtract(target: Body, tool: Body): Body? = Booleans.subtract(target, tool, fit).orNull()?.takeUnless { it.isEmpty }
}

/** Whether some corner of [box] lies past [limit] along [out]: the corner farthest along it does. */
internal fun reachesPlane(box: Aabb, out: Vec3, limit: Double): Boolean {
    val x = if (out.x < 0) box.minX else box.maxX
    val y = if (out.y < 0) box.minY else box.maxY
    val z = if (out.z < 0) box.minZ else box.maxZ
    return x * out.x + y * out.y + z * out.z > limit
}
