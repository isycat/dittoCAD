package dittocad.kernel.construct

import dittocad.kernel.boolean.BooleanKind
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.CompoundTool
import dittocad.kernel.boolean.overlapping
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.reachable
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** The work a move made by adding or cutting a wedge did, counted and never timed. */
class WedgeWork private constructor(internal val recording: Boolean) {
    constructor() : this(recording = true)

    /** The faces looked at to find what the wedge replaces and what crosses it. */
    var faces: Int = 0
        internal set

    /** The Booleans run. */
    var booleans: Int = 0
        internal set

    /** The pairs of faces, one of each solid, whose boxes meet, over all the Booleans: the pairs a Boolean looks at. */
    var pairs: Long = 0
        internal set

    /**
     * Names of the solid's faces, and of what carries them on, that its Booleans keep apart: the pieces of a wall a
     * file writes in several faces on one surface ([wallPieces]).
     */
    internal var apart: Set<FaceName> = emptySet()

    /** [target] less [tool] with what the tool took of it ([Booleans.subtractSeeingTaken]): one Boolean, counted. */
    internal fun cutSeeingTaken(target: Body, tool: Body, tolerance: Tolerance): Pair<Body, List<Body>> {
        if (recording) {
            booleans++
            overlapScans++
            pairs += overlapping(target.faces, tool.faces, tolerance.linear, Face::extent, Face::extent).size
        }
        return Booleans.subtractSeeingTaken(target, tool, tolerance, apart).orFail()
    }

    /** A Boolean, counted. */
    internal fun boolean(kind: BooleanKind, target: Body, tool: Body, tolerance: Tolerance): Body {
        if (recording) {
            booleans++
            overlapScans++
            pairs += overlapping(target.faces, tool.faces, tolerance.linear, Face::extent, Face::extent).size
        }
        return Booleans.apply(kind, target, tool, tolerance, apart).orFail()
    }

    /** [target] less pairwise-disjoint [parts] in one Boolean, counted when it succeeds. */
    internal fun subtractCompound(target: Body, parts: List<Body>, tolerance: Tolerance): Outcome<Body> {
        val compound = CompoundTool(parts)
        val result = compound.subtractFrom(target, tolerance, apart)
        if (result is Outcome.Done && recording) {
            booleans++
            overlapScans++
            pairs += overlapping(target.faces, compound.body.faces, tolerance.linear, Face::extent, Face::extent).size
        }
        return result
    }

    internal companion object {
        @Volatile
        var overlapScans: Long = 0L

        fun unrecorded(): WedgeWork = WedgeWork(recording = false)
    }
}

/** How two faces meet along an edge they share: smoothly, in an outside corner of their body, or in an inside one. */
internal enum class Meeting { SMOOTH, OUTSIDE, INSIDE }

/** How [face] meets [other] along [coedge], one of its own. */
internal fun meetingOf(face: Face, coedge: Coedge, other: Face): Meeting {
    val edge = coedge.edge
    val middle = (edge.start + edge.end) / 2
    val at = edge.curve.point(middle)
    val (own, far) = face.normalAt(at) to other.normalAt(at)
    if (own.distanceTo(far) <= SMOOTH_ACROSS) return Meeting.SMOOTH
    // Into the face from the edge: the face lies on the left of its coedge, seen against its outward normal.
    val into = own cross (edge.curve.derivative(middle) * (if (coedge.forward) 1.0 else -1.0))
    return if ((far dot into) < 0.0) Meeting.OUTSIDE else Meeting.INSIDE
}

/** Each coedge of [face] with the face across it, where that is another face. */
internal fun acrossOf(face: Face, neighbours: Map<Edge, List<Face>>): List<Pair<Coedge, Face>> =
    face.loops.flatMap { it.coedges }.mapNotNull { coedge -> neighbours[coedge.edge]?.firstOrNull { it !== face }?.let { coedge to it } }

/**
 * One pocket, hole, slot or notch of a body that opens into faces a wedge replaces: [opening] are its faces that meet
 * those faces, each in an outside corner, and [faces] all of it, the faces reached from them through inside corners
 * and through edges where one runs smoothly into the next.
 */
class CrossingGroup internal constructor(val opening: List<Face>, val faces: List<Face>)

/**
 * What opens into the faces named [replaced] of [body], pocket by pocket: every face that meets one of them in an
 * outside corner, with the faces it runs on into through inside corners or smoothly, as a pocket's walls run into each
 * other, its rounded corners and its floor. The faces named [beside], which the replaced faces lie between, belong to
 * no pocket. A face that stands on a replaced face, meeting it in an inside corner, as a boss does, opens nothing and
 * is in no group.
 */
internal fun crossingGroups(body: Body, replaced: Set<FaceName>, beside: Set<FaceName>, work: WedgeWork? = null): List<CrossingGroup> {
    val neighbours = facesOfEdges(body)
    val apart = replaced + beside
    val opening = body.facesCalledAny(replaced).flatMap { face ->
        acrossOf(face, neighbours).filter { (coedge, other) -> other.name !in apart && meetingOf(face, coedge, other) == Meeting.OUTSIDE }
            .map { it.second }
    }.distinct()
    val seen = LinkedHashSet<Face>()
    return opening.mapNotNull { seed ->
        if (seed in seen) return@mapNotNull null
        val pocket = reachable(seed) { face ->
            acrossOf(face, neighbours).filter { (coedge, other) ->
                other.name !in apart && meetingOf(face, coedge, other) != Meeting.OUTSIDE
            }
                .map { it.second }
        }
        seen += pocket
        if (work?.recording == true) work.faces += pocket.size
        CrossingGroup(pocket.filter { it in opening }, pocket)
    }
}

/**
 * [body] with [wedge] added to it, less what crosses the wedge: the pockets, holes, slots and notches that open into
 * the faces named [replaced], which the wedge covers ([crossingGroups]), go on through it, each by its own faces
 * carried on ([openRegion]), and of what is then left of the wedge only the lumps that hold or lie on a point of a
 * replaced face are added. The wedge may lie on the replaced faces or reach under them into the body. [beside] names
 * the faces the replaced ones lie between, which the wedge's own sides carry on. The wedge's faces that lie on the
 * body's own must lie on those very surfaces ([onSurface]).
 */
internal fun addedLessCrossings(
    body: Body,
    wedge: Body,
    replaced: Set<FaceName>,
    beside: Set<FaceName>,
    tolerance: Tolerance = Tolerance.DEFAULT,
    work: WedgeWork = WedgeWork.unrecorded(),
): Body = keptLessCrossings(body, wedge, replaced, beside, tolerance, work).fold(body) { grown, lump ->
    work.boolean(BooleanKind.UNION, grown, lump, tolerance)
}

/**
 * What [addedLessCrossings] adds of [wedge], not yet added: the wedge less what crosses it, in lumps, each holding or
 * lying on a point of one of the faces named [replaced].
 */
internal fun keptLessCrossings(
    body: Body,
    wedge: Body,
    replaced: Set<FaceName>,
    beside: Set<FaceName>,
    tolerance: Tolerance = Tolerance.DEFAULT,
    work: WedgeWork = WedgeWork.unrecorded(),
): List<Body> {
    val left = lessCrossings(wedge, crossingGroups(body, replaced, beside, work), tolerance, work)
    return lumpsOn(left, body.facesCalledAny(replaced), tolerance)
}

/** The lumps of [solid] that hold or lie on a point of one of [covered]. */
internal fun lumpsOn(solid: Body, covered: List<Face>, tolerance: Tolerance): List<Body> {
    val within = covered.flatMap { it.interiorPoints().take(COVERED_POINTS) }
    return solid.shells.map(::Body).filter { lump -> within.any { lump.locate(it, tolerance) != Containment.OUTSIDE } }
}

/** [wedge] less what each of [groups] holds open within it ([openRegion]). */
internal fun lessCrossings(wedge: Body, groups: List<CrossingGroup>, tolerance: Tolerance, work: WedgeWork = WedgeWork.unrecorded()): Body {
    if (wedge.isEmpty || groups.isEmpty()) return wedge
    if (groups.size == 1) {
        val open = openRegion(groups.single(), wedge.bounds, tolerance, work)
        return if (open == null) wedge else work.boolean(BooleanKind.SUBTRACTION, wedge, open, tolerance)
    }
    val around = wedge.bounds
    val openings = groups.mapNotNull { group -> openRegion(group, around, tolerance, work)?.takeUnless { it.isEmpty } }
    return subtractOpenings(wedge, openings, tolerance, work)
}

/** How far [p] lies on the open side of [face]'s surface, the side its outward normal points to; less than nothing behind it. */
private fun openSide(face: Face, p: Vec3): Double = face.surface.signedDistance(p) * (if (face.forward) 1.0 else -1.0)

/**
 * What [group] holds open within [around], as a solid, or null where it holds none of it open. The pocket's faces are
 * taken wall by wall ([wallsOf]): the faces of one surface, or faces that run smoothly into each other within
 * [around], as a slot's side into its rounded end. Each wall has an open side, and the pocket goes on as the part of a
 * box about [around] on the open side of every wall. That is the pocket's own shape where each wall lies on the open
 * side of all the others; two slots that share a floor or an L-shaped pocket are refused by name. Flat faces,
 * cylinders and cones are carried on alone, and walls of flat faces and cylinders that run one way; others are
 * refused by name.
 */
internal fun openRegion(group: CrossingGroup, around: Aabb, tolerance: Tolerance, work: WedgeWork = WedgeWork.unrecorded()): Body? {
    val walls = wallsOf(group, around, tolerance)
    val flat = walls.filter { it.alone && it.face.surface is Plane }
    // Where the whole box lies behind one flat wall, the pocket holds none of it open.
    if (flat.any { wall -> around.corners.all { openSide(wall.face, it) <= tolerance.linear } }) return null
    val reach = around.size.length
    val grown = Aabb(around.min - Vec3(reach, reach, reach) * COVER, around.max + Vec3(reach, reach, reach) * COVER)
    val chains = walls.filterNot { it.alone }.associateWith { chainSide(it.faces, grown, tolerance) }
    requireOpenTogether(walls, chains, grown, tolerance)
    val cover = Solids.box(grown.size, COVER_NAME, Frame(grown.min, Vec3.X, Vec3.Y), tolerance).orFail()
    val curved = walls.filter { it.alone && it.face.surface !is Plane }.sortedBy { it.face.name }
    return (flat.sortedBy { it.face.name } + chains.keys + curved).fold(cover) { held, wall ->
        val corners = held.bounds.corners.takeUnless { held.isEmpty }
        val isFlat = wall.alone && wall.face.surface is Plane
        when {
            corners == null -> held
            isFlat && corners.all { openSide(wall.face, it) >= -tolerance.linear } -> held
            isFlat && corners.all { openSide(wall.face, it) <= tolerance.linear } -> Body.EMPTY
            else -> {
                val side = chains[wall] ?: sideOf(wall, held.bounds, tolerance)
                work.boolean(if (side.within) BooleanKind.INTERSECTION else BooleanKind.SUBTRACTION, held, side.solid, tolerance)
            }
        }
    }.takeUnless { it.isEmpty }
}

/** A wall of a pocket: [faces] of one surface, or several that run smoothly into each other. */
private class Wall(val faces: List<Face>, val alone: Boolean) {
    /** The face that stands for a wall of one surface. */
    val face: Face get() = faces.first()
}

/** An edge along which two faces of one pocket run smoothly into each other. */
private class Joint(val edge: Edge, val one: Face, val other: Face) {
    fun joins(face: Face) = face === one || face === other

    fun across(face: Face) = if (face === one) other else one
}

/**
 * The walls of [group] that bound it within [around]. Faces of one surface are one wall. Where one face runs smoothly
 * into the next along a straight edge, the plane through that edge square to both parts them: each bounds the pocket
 * on its own side. A face with all of [around] on the far side of such an edge bounds none of it, and is left out;
 * faces with [around] on both sides of the edge between them make one wall together.
 */
private fun wallsOf(group: CrossingGroup, around: Aabb, tolerance: Tolerance): List<Wall> {
    val joints = jointsOf(group.faces)
    val (seams, bends) = joints.partition { it.one.surface.coincidesWith(it.other.surface, tolerance, it.edge.midpoint) }
    // Which side of each bend the box lies on: the one face's, the other's, or both.
    val sides = bends.associateWith { sidesOf(it, around, tolerance) }
    val left = group.faces.filter { face ->
        bends.none { bend -> bend.joins(face) && sides.getValue(bend).let { it != null && it !== face } }
    }
    val live = bends.filter { sides.getValue(it) == null && it.one in left && it.other in left }
    val seen = LinkedHashSet<Face>()
    return left.mapNotNull { seed ->
        if (seed in seen) return@mapNotNull null
        val one = reachable(seed) { face -> seams.filter { it.joins(face) && it.across(face) in left }.map { it.across(face) } }
        val wall = reachable(seed) { face -> (seams + live).filter { it.joins(face) && it.across(face) in left }.map { it.across(face) } }
        seen += wall
        Wall(wall, alone = wall.size == one.size)
    }
}

/** The edges along which two of [faces] run smoothly into each other. */
private fun jointsOf(faces: List<Face>): List<Joint> {
    val users = faces.flatMap { face -> face.loops.flatMap { it.coedges }.map { it to face } }.groupBy { it.first.edge }
    return users.values.filter { it.size == 2 && it[0].second !== it[1].second }.mapNotNull { (one, other) ->
        Joint(one.first.edge, one.second, other.second).takeIf { meetingOf(one.second, one.first, other.second) == Meeting.SMOOTH }
    }
}

/** The face of [joint] on whose side of it all of [around] lies, or null where it lies on both or the edge is not straight. */
private fun sidesOf(joint: Joint, around: Aabb, tolerance: Tolerance): Face? {
    val line = joint.edge.curve as? Line ?: return null
    val at = joint.edge.midpoint
    val across = line.direction.normalized() cross joint.one.normalAt(at)
    // The way across the joint into the one face: a point of that face off the joint says which.
    val off = joint.one.edges.filter { it !== joint.edge }.flatMap { it.samples(EDGE_SAMPLES) }.map { (it - at) dot across }
        .maxByOrNull { abs(it) } ?: return null
    val toOne = if (off > 0.0) 1.0 else -1.0
    val reaches = around.corners.map { ((it - at) dot across) * toOne }
    return when {
        reaches.all { it >= -tolerance.linear } -> joint.one
        reaches.all { it <= tolerance.linear } -> joint.other
        else -> null
    }
}

/**
 * A pocket goes on as the part of space on the open side of all its walls only where each wall lies on the open side
 * of every other. Two slots that share a floor, or an L-shaped pocket, do not: their faces say so here, by name.
 */
private fun requireOpenTogether(walls: List<Wall>, chains: Map<Wall, Side>, within: Aabb, tolerance: Tolerance) {
    val points = walls.associateWith { wall ->
        wall.faces.flatMap { face -> face.edges.flatMap { it.samples(EDGE_SAMPLES) }.filter { within.contains(it) }.map { face to it } }
    }
    walls.forEach { wall ->
        val chain = chains[wall]
        val behind = points.filterKeys { it !== wall }.values.flatten().firstOrNull { (_, at) ->
            if (chain ==
                null
            ) {
                openSide(wall.face, at) < -tolerance.linear * BEHIND
            } else {
                chain.solid.locate(at, tolerance) == Containment.OUTSIDE
            }
        }
        if (behind != null) {
            val named = listOf(wall.faces.minOf(Face::name), behind.first.name)
            fail(
                FailureKind.UNSUPPORTED_GEOMETRY,
                "${named[0]} and ${named[1]} belong to one pocket that turns an outside corner between them: " +
                    "carrying such a pocket on through the faces that move is not built yet",
                at = listOf(behind.second),
                faces = named,
            )
        }
    }
}

/** One side of a wall as a solid: the open side is [solid] where [within], and all but it otherwise. */
private class Side(val solid: Body, val within: Boolean)

/** The side of [wall]'s surface its pocket lies open on, as a solid that reaches past [around] every other way. */
private fun sideOf(wall: Wall, around: Aabb, tolerance: Tolerance): Side = when (val surface = wall.face.surface) {
    is Plane -> Side(beyondPlane(wall.face, surface, around, tolerance), within = true)
    is Cylinder -> Side(withinCylinder(wall.faces, surface, around, tolerance), within = !wall.face.forward)
    is Cone -> Side(withinCone(wall.face, surface, around, tolerance), within = !wall.face.forward)
    else -> notCarried(wall.face, "is not flat, a cylinder or a cone")
}

private fun notCarried(face: Face, why: String): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "${face.name}, a face of a pocket that opens into the faces that move, $why: carrying it on through them is not built yet",
    at = listOf(face.bounds.center),
    faces = listOf(face.name),
)

/** A box standing on [face]'s plane on its open side, reaching past [around] along the plane and away from it. */
private fun beyondPlane(face: Face, plane: Plane, around: Aabb, tolerance: Tolerance): Body {
    val out = plane.frame.z * (if (face.forward) 1.0 else -1.0)
    val frame = Frame.fromZ(plane.frame.origin, out)
    val local = around.corners.map(frame::toLocal)
    val margin = around.size.length * SIDE_MARGIN
    val low = Vec2(local.minOf { it.x } - margin, local.minOf { it.y } - margin)
    val size = Vec3(local.maxOf { it.x } + margin - low.x, local.maxOf { it.y } + margin - low.y, local.maxOf { it.z } + margin)
    val origin = frame.origin + frame.x * low.x + frame.y * low.y
    return Solids.box(size, sideName(face), Frame(origin, frame.x, frame.y), tolerance).orFail().onSurface(plane, null, tolerance)
}

/**
 * The inside of the cylinder of [faces], a wall of one cylinder, as a solid reaching past [around] along its axis. A
 * wall a file writes in pieces, as a hole's in two halves, goes on in as many, parted where its seams run and each named
 * for its own piece: carried on, each half stays a face of its own (report 410).
 */
private fun withinCylinder(faces: List<Face>, cylinder: Cylinder, around: Aabb, tolerance: Tolerance): Body {
    val axis = cylinder.frame
    val heights = around.corners.map { (it - axis.origin) dot axis.z }
    val margin = around.size.length * SIDE_MARGIN
    val from = axis.origin + axis.z * (heights.min() - margin)
    val height = heights.max() - heights.min() + 2 * margin
    val frame = Frame(from, axis.x, axis.y)
    val angle = { p: Vec3 -> (p - axis.origin).let { atan2(it dot axis.y, it dot axis.x) } }
    val seams = faces.flatMap { it.edges }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        .filter { (it.curve as? Line)?.let { line -> (line.direction cross axis.z).length <= SAME_AXIS } ?: false }
        .map { angle(it.midpoint) }.sorted()
    if (faces.size < 2 || seams.size < 2) {
        return Solids.cylinder(
            cylinder.radius,
            height,
            sideName(faces.first()),
            frame,
            tolerance,
        ).orFail().onSurface(cylinder, null, tolerance)
    }
    val at = { a: Double -> Vec2(cylinder.radius * cos(a), cylinder.radius * sin(a)) }
    val arcs = (seams.drop(1) + (seams.first() + TWO_PI)).map { Segment.ArcTo(at(it), Vec2(0.0, 0.0), true) }
    val made = Solids.extrude(Profile(ProfileLoop.Path(at(seams.first()), arcs)), frame, height, "carried", tolerance).orFail()
    // Each piece is named for the face of the wall that turns the same way: the one whose middle lies nearest it.
    val middle = { face: Face ->
        face.edges.fold(Vec3.ZERO) { sum, edge ->
            sum +
                (edge.midpoint - axis.origin).let { it - axis.z * (it dot axis.z) }.normalized()
        }
    }
    val named = Body(
        made.faces.map { face ->
            if (face.surface !is Cylinder) {
                face
            } else {
                val way = middle(face)
                val own = faces.maxBy { middle(it).normalized() dot way.normalized() }
                Face(face.surface, face.forward, face.loops, FaceName(sideName(own)), setOf(own.name))
            }
        },
    )
    return named.onSurface(cylinder, null, tolerance)
}

/** The inside of [face]'s cone as a solid, on the face's side of its apex, reaching past [around] along its axis. */
private fun withinCone(face: Face, cone: Cone, around: Aabb, tolerance: Tolerance): Body {
    val radiusAt = { height: Double -> cone.radius + cone.slope * height }
    val heights = around.corners.map { (it - cone.frame.origin) dot cone.frame.z }
    val margin = around.size.length * SIDE_MARGIN
    val own = (face.edges.first().midpoint - cone.frame.origin) dot cone.frame.z
    val apex = if (cone.slope == 0.0) null else -cone.radius / cone.slope
    // The cone is taken on the side of its apex the face lies on, and no nearer the apex than the apex itself.
    val (low, high) = (heights.min() - margin to heights.max() + margin).let { (low, high) ->
        when {
            apex == null -> low to high
            own > apex -> maxOf(low, apex) to maxOf(high, apex + margin)
            else -> minOf(low, apex - margin) to minOf(high, apex)
        }
    }
    val corners = listOf(Vec2(0.0, low), Vec2(abs(radiusAt(low)), low), Vec2(abs(radiusAt(high)), high), Vec2(0.0, high))
    val apart = corners.filterIndexed { index, corner -> index == 0 || corner.distanceTo(corners[index - 1]) > tolerance.linear }
    return Solids.revolve(
        Profile.polygon(apart),
        Frame(cone.frame.origin, cone.frame.x, cone.frame.z),
        UPRIGHT,
        TWO_PI,
        sideName(face),
        tolerance,
    )
        .orFail().onSurface(cone, null, tolerance)
}

/**
 * The open side of a wall of several faces, [chain], each running smoothly into the next along a straight edge, all
 * those edges one way: flat faces along that way and cylinders about it, as a slot's sides and rounded ends or a
 * tooth gap's flanks and rounded root. Its outline, drawn square to that way, is each face's line or arc from one
 * joining edge to the next; an open one runs on straight past [around] from its two end faces, which must be flat,
 * and is closed far out on the open side. The outline is swept that way past [around].
 */
private fun chainSide(chain: List<Face>, around: Aabb, tolerance: Tolerance): Side {
    val joints = jointsOf(chain)
    val way = (joints.firstNotNullOfOrNull { it.edge.curve as? Line } ?: notCarried(chain.first(), "runs into its neighbour along a curve"))
        .direction.normalized()
    chain.forEach { face -> if (!runsAlong(face, joints.filter { it.joins(face) }, way)) notCarried(face, NOT_ONE_WAY) }
    val x = way.anyPerpendicular()
    val drawing = Frame(around.center, x, way cross x)
    val flat = { p: Vec3 -> drawing.toLocal(p).let { Vec2(it.x, it.y) } }
    val ends = chain.filter { face -> joints.count { it.joins(face) } == 1 }
    val ordered = ordered(chain, joints, ends.firstOrNull() ?: chain.first())
    val used = LinkedHashSet<Joint>()
    val pairs = if (ends.isEmpty()) ordered.indices.map { ordered[it] to ordered[(it + 1) % ordered.size] } else ordered.zipWithNext()
    val corners = pairs.map { (face, next) ->
        flat(joints.first { it !in used && it.joins(face) && it.joins(next) }.also { used += it }.edge.midpoint)
    }
    val path = if (ends.isEmpty()) {
        // A wall that closes on itself: from the edge where its last face runs into its first, all the way round.
        val before = { index: Int -> corners[(index + corners.size - 1) % corners.size] }
        ProfileLoop.Path(corners.last(), ordered.mapIndexed { index, face -> pieceOf(face, before(index), corners[index], flat) })
    } else {
        openOutline(ordered, corners, drawing, around.size.length * FAR)
    }
    val heights = around.corners.map { (it - drawing.origin) dot way }
    val margin = around.size.length * SIDE_MARGIN
    val base = Frame(drawing.origin + way * (heights.min() - margin), drawing.x, drawing.y)
    val name = "${chain.minOf(Face::name)}$SIDE_MARK"
    val swept = Solids.extrude(Profile(path), base, heights.max() - heights.min() + 2 * margin, name, tolerance).orFail()
    val solid = chain.fold(swept) { made, face -> made.onSurface(face.surface, null, tolerance) }
    // The outline holds the open side: a point just off the wall on that side lies within it.
    val probe = ordered.first().let { face ->
        val at = face.edges.first { edge -> joints.none { it.edge === edge } }.midpoint
        at + face.normalAt(at) * (tolerance.linear * PROBE)
    }
    if (solid.locate(probe, tolerance) !=
        Containment.INSIDE
    ) {
        notCarried(ordered.first(), "bounds a wall whose open side could not be drawn")
    }
    return Side(solid, within = true)
}

/** Whether [face] is a flat face along [way] or a cylinder about it, joined to at most two neighbours along edges that way. */
private fun runsAlong(face: Face, joints: List<Joint>, way: Vec3): Boolean {
    val runs = when (val surface = face.surface) {
        is Plane -> abs(surface.frame.z dot way) <= ALONG
        is Cylinder -> (surface.frame.z cross way).length <= ALONG
        else -> false
    }
    val straight = joints.all { joint ->
        (joint.edge.curve as? Line)?.let { (it.direction.normalized() cross way).length <= ALONG } ?: false
    }
    return runs && straight && joints.size <= 2
}

/**
 * The outline of an open wall's open side: from where its first face has run on [far], along each face to where the
 * last has run on as far, and closed beyond both on the side the wall opens to.
 */
private fun openOutline(ordered: List<Face>, corners: List<Vec2>, drawing: Frame, far: Double): ProfileLoop.Path {
    val flat = { p: Vec3 -> drawing.toLocal(p).let { Vec2(it.x, it.y) } }
    val (first, last) = ordered.first() to ordered.last()
    if (first.surface !is Plane ||
        last.surface !is Plane
    ) {
        notCarried(if (first.surface is Plane) last else first, "is a rounded end of an open wall")
    }
    val (from, to) = runOut(first, corners.first(), flat, far) to runOut(last, corners.last(), flat, far)
    val open = listOf(first, last).map { face ->
        face.normalAt(face.edges.first().midpoint).let { Vec2(it dot drawing.x, it dot drawing.y) }
    }
    val out = (from - corners.first()) * (1.0 / far) + (to - corners.last()) * (1.0 / far) + open[0] + open[1]
    val beyond = (from + to) * HALF + out * (far / out.length)
    val middle = ordered.drop(1).dropLast(1).mapIndexed { index, face -> pieceOf(face, corners[index], corners[index + 1], flat) }
    val pieces = listOf(Segment.LineTo(corners.first())) + middle + listOf(Segment.LineTo(to), Segment.LineTo(beyond), Segment.LineTo(from))
    return ProfileLoop.Path(from, pieces)
}

/** [chain] from [first] on, each face followed by the one it runs into. */
private fun ordered(chain: List<Face>, joints: List<Joint>, first: Face): List<Face> = generateSequence(listOf(first)) { walked ->
    joints.filter { it.joins(walked.last()) }.map { it.across(walked.last()) }.firstOrNull { it !in walked }?.let { walked + it }
}.last().also { check(it.size == chain.size) { "a wall's faces run into each other one after another" } }

/** The piece of an outline [face] makes from [from] to [to]: a line for a flat face, for a cylinder the arc the face lies on. */
private fun pieceOf(face: Face, from: Vec2, to: Vec2, flat: (Vec3) -> Vec2): Segment {
    val cylinder = face.surface as? Cylinder ?: return Segment.LineTo(to)
    val centre = flat(cylinder.frame.origin)
    val on = flat(face.interiorPoints().first())
    val angle = { p: Vec2 -> atan2(p.y - centre.y, p.x - centre.x) }
    val turn = { a: Double -> ((a - angle(from)) % TWO_PI + TWO_PI) % TWO_PI }
    return Segment.ArcTo(to, centre, counterclockwise = turn(angle(on)) < turn(angle(to)))
}

/** Where the flat end face [face] of an open wall has run on [far] from [corner], its joining edge, the way it lies from there. */
private fun runOut(face: Face, corner: Vec2, flat: (Vec3) -> Vec2, far: Double): Vec2 {
    val furthest = face.edges.flatMap { it.samples(EDGE_SAMPLES) }.map(flat).maxBy { it.distanceTo(corner) }
    return corner + (furthest - corner) * (far / furthest.distanceTo(corner))
}

private fun sideName(face: Face) = "${face.name}$SIDE_MARK"

/**
 * The names of [body]'s faces that share a surface with another face beside them, as a file writes a hole's wall in two
 * halves, and of the pieces that carry them on through a wedge: Booleans keep each apart from the others.
 */
internal fun wallPieces(body: Body, tolerance: Tolerance): Set<FaceName> {
    val pieces = body.facesOf.entries.filter { (edge, faces) ->
        faces.size == 2 && faces[0] !== faces[1] && faces[0].surface.coincidesWith(faces[1].surface, tolerance, edge.midpoint)
    }.flatMap { it.value }.distinct()
    return pieces.flatMapTo(LinkedHashSet()) { listOf(it.name, FaceName(sideName(it))) }
}

/**
 * This solid with each of its faces that lies on [surface] given that very surface, and [name] where one is given: a
 * Boolean then takes the face and the body's own on that surface for faces of one surface, whatever the last digits
 * of the numbers each was made from.
 */
internal fun Body.onSurface(surface: Surface, name: FaceName?, tolerance: Tolerance): Body = Body(
    faces.map { face ->
        val points = face.edges.flatMap { listOf(it.startVertex.position, it.midpoint) }
        val at = points.first()
        val normal = surface.normal(surface.parameters(at))
        val lies =
            points.all { abs(surface.signedDistance(it)) <= tolerance.linear } && abs(normal dot face.normalAt(at)) >= PARALLEL_NORMALS
        if (lies) Face(surface, (normal dot face.normalAt(at)) > 0.0, face.loops, name ?: face.name, face.origins) else face
    },
)

/** The axis a section turns about, drawn where x is the distance from it. */
internal val UPRIGHT = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))

/** How far apart two unit normals may be along an edge for its faces to run smoothly into each other. */
private const val SMOOTH_ACROSS = 1e-4

/** How near, as a cosine, two unit normals are where their surfaces are one. */
private const val PARALLEL_NORMALS = 1.0 - 1e-9

/** How far from square or parallel, as a sine or cosine, a wall's faces may lie to the way it runs. */
private const val ALONG = 1e-9

/** How far past what it holds a pocket's box reaches, and each side's solid past that, as shares of its size. */
private const val COVER = 0.25
private const val SIDE_MARGIN = 0.5

/** How near, as a sine, a seam between two pieces of a cylinder's wall runs along its axis. */
private const val SAME_AXIS = 1e-6

/** How far an open wall's outline runs on and is closed, in sizes of what it is to hold. */
private const val FAR = 64.0
private const val HALF = 0.5

/** How many tolerances behind another wall of its pocket a face's edge may stray. */
private const val BEHIND = 16.0

/** How many tolerances off a wall its open side is looked for. */
private const val PROBE = 64.0

/** At how many points of each replaced face a lump of the wedge is asked whether it holds it. */
private const val COVERED_POINTS = 4

/** Into how many steps each edge of a pocket's face is cut to see where it lies. */
private const val EDGE_SAMPLES = 16

private const val NOT_ONE_WAY = "runs smoothly into its neighbours but not as a flat face or a cylinder along one way with them"
internal const val COVER_NAME = "crossing.cover"
private const val SIDE_MARK = "~side"
