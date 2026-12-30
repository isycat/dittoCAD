package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.geometry.curvatureBound
import dittocad.kernel.geometry.followedOver
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.isFlat
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Corners on the curves two of their faces touch along, under a move ([Resurfacing]). Two faces that meet smoothly lie
 * within the resolution of each other a long way off the curve they touch along, and steps towards where they meet a
 * third slide along it; two pieces of one surface give no hold there at all. The curve itself places such a corner
 * exactly: as it is where both faces stay, carried where both are carried whole, offset where an offset moves both.
 */
internal class TouchingCorners(
    private val move: SurfaceMove,
    private val tolerance: Tolerance,
    private val surfaces: Map<Face, Surface>,
    private val stays: (Face) -> Boolean,
    private val facesOf: Map<Edge, List<Face>>,
    private val edgesAt: Map<Vertex, List<Edge>>,
) : Seams {
    /** The corners where a round made anew runs out over an edge. */
    val runOut = RunOutCorners(move, tolerance, surfaces, stays, facesOf, edgesAt)

    private val crossings = LinkedHashSet<Vec3>()

    fun retained(corner: Vertex, three: List<Face>, at: Vec3): Vec3? {
        val pipe = three.singleOrNull { !stays(it) }?.let(surfaces::getValue) as? Pipe ?: return null
        val fixed = three.filter(stays)
        val edge = edgesAt.getValue(corner).singleOrNull { facesOf.getValue(it).containsAll(fixed) } ?: return null
        return retainedCrossing(edge, corner, pipe, at)?.takeIf { holds(three, it) }?.also(crossings::add)
    }

    // Only the chosen split carries its endpoints through the next rebuild.
    fun splitEnds(made: Set<Edge>): Set<Vertex> = if (crossings.isEmpty()) {
        emptySet()
    } else {
        made.filter { it.startVertex.position in crossings || it.endVertex.position in crossings }
            .flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
    }

    fun stillMeets(vertex: Vertex, faces: List<Face>) =
        faces.size == CORNER && holds(faces, vertex.position) && onCurves(vertex, vertex.position)

    private fun holds(faces: List<Face>, at: Vec3) = surfaces.hold(faces, at, tolerance)

    /**
     * Where the one face of [three] round [vertex] that moves crosses the edge there between the two that stay: their
     * surfaces have not moved, so the corner stays on the curve they meet along ([crossingAlong]). Asked before any
     * search from the corner, which may settle on the far side of a round that runs out tangent there, off its face.
     * Two that stay and meet smoothly, as two bands of one twisted side, run on along the edge's curve past the corner,
     * where the third may cross it once moved: the edge has no other way on, the two only touching there. Null where not
     * exactly one of them moves, or no edge at the corner lies between the other two.
     */
    fun onStayingEdge(vertex: Vertex, three: List<Face>): Vec3? {
        val (staying, moving) = three.partition(stays)
        val moved = moving.singleOrNull()?.let(surfaces::getValue)?.takeIf { staying.size == 2 } ?: return null
        val edge = edgesAt.getValue(vertex).singleOrNull { facesOf.getValue(it).containsAll(staying) } ?: return null
        val holds = { at: Vec3 -> three.all { abs(surfaces.getValue(it).signedDistance(at)) <= tolerance.linear } }
        val runOn = {
            crossingOn(edge.curve, moved, vertex.position, STEPS)
                ?.takeIf { at -> holds(at) && smoothAlong(edge, staying[0], staying[1], tolerance) }
        }
        return crossingAlong(edge, moved, vertex.position)?.let { within -> slidTo(within, edge.curve, moved, vertex.position, runOn) }
            ?: runOn()
    }

    /**
     * Where the one face of [three] round [vertex] that moves crosses the curve the two that stay touch along, where no
     * edge at the corner lies between those two yet, as when the corner splits, and the corner's [fourth] face, which
     * stays, meets each of them smoothly there: one of those two edges' curves runs on where the two touch, and the
     * corner is where the moved face crosses it on all three. A drive dog's pin pushed in split its foot's corner where
     * the rim's cone runs smoothly into its bottom round, a torus, and into a B-spline written for the round's piece
     * under the pin: the cone and the B-spline meet nowhere yet, and steps towards where the two and the pin's wall
     * meet slid up the cone, along which the B-spline runs on past its border. Null where any of that is not so.
     */
    fun besideFourth(vertex: Vertex, three: List<Face>, fourth: Face): Vec3? {
        val (staying, moving) = three.partition(stays)
        val moved = moving.singleOrNull()?.let(surfaces::getValue)?.takeIf { staying.size == 2 && stays(fourth) } ?: return null
        val at = edgesAt.getValue(vertex)
        if (at.any { facesOf.getValue(it).containsAll(staying) }) return null
        val smooth = at.filter { edge ->
            val pair = facesOf.getValue(edge)
            pair.size == 2 && fourth in pair && pair.any(staying::contains) && smoothAlong(edge, pair[0], pair[1], tolerance)
        }
        val holds = { p: Vec3 -> three.all { abs(surfaces.getValue(it).signedDistance(p)) <= tolerance.linear } }
        // Steps along a curve that closes may settle on its far crossing: the near one either way is taken over it.
        return smooth.flatMap { edge ->
            val stepped = tried { crossingOn(edge.curve, moved, vertex.position, STEPS) } ?: return@flatMap emptyList()
            crossingsEitherWay(edge.curve, moved, vertex.position, stepped.distanceTo(vertex.position) + tolerance.linear) + stepped
        }.filter(holds).minByOrNull { it.distanceTo(vertex.position) }
    }

    /**
     * Where a corner at [from] slides along [line] to, [within] or [runOn]: about as far as one step from it along the
     * line says. A crossing within the edge further off than one on its run-on is none it slides to: past a B-spline's
     * border its run-on may turn across the edge, as a twisted bar's side moved does across the seam between two bands
     * of the side beside it.
     */
    private fun slidTo(within: Vec3, line: Curve, moved: Surface, from: Vec3, runOn: () -> Vec3?): Vec3 {
        val step = tried { crossingOn(line, moved, from, 1) } ?: return within
        return tried(runOn)?.takeIf { it.distanceTo(step) < within.distanceTo(step) } ?: within
    }

    /**
     * Where the middle face of [three] round [vertex], the one that moves, crosses the curve the other two meet along,
     * where no edge at the corner lies between those two yet, as when the corner splits: both stay, so the corner stays
     * on that curve. Where the curve runs level with the middle face at the corner, as a round along a hole's lip does
     * where a countersink ends on the face the round runs out on, steps from the corner find no way, and the face
     * crosses the curve on either side of it: the corner is the crossing on the middle face's side, where its edges at
     * the corner go. Null where the middle face does not move or the others do, or the curve is not found within [region].
     */
    fun onStayingMeeting(vertex: Vertex, three: List<Face>, region: Aabb): Vec3? {
        val (first, middle, last) = three
        val sides = listOf(first, last).mapNotNull { other ->
            edgesAt.getValue(vertex).singleOrNull { facesOf.getValue(it).containsAll(listOf(middle, other)) }
        }
        val alone = !stays(middle) && stays(first) && stays(last) && sides.size == 2
        val curve = (if (alone) meetingThrough(first.surface, last.surface, vertex.position, region) else null) ?: return null
        val inward = sides.fold(Vec3.ZERO) { sum, edge -> sum + leavingAt(edge, vertex) }
        val holds = { at: Vec3 -> three.all { abs(surfaces.getValue(it).signedDistance(at)) <= tolerance.linear } }
        val found = crossingsEitherWay(curve, surfaces.getValue(middle), vertex.position, region.size.length).filter(holds)
        return found.singleOrNull()
            ?: found.filter { (it - vertex.position) dot inward > 0.0 }.minByOrNull { it.distanceTo(vertex.position) }
    }

    /**
     * The curve [a] and [b] meet along through [at], within [region]: in closed form where they have one, as a plane
     * touching a cylinder along a line, else traced from [at]. A curve two surfaces only touch along is followed step
     * by step only where nothing else gives it, each step proven short of a turn the touch hides.
     */
    private fun meetingThrough(a: Surface, b: Surface, at: Vec3, region: Aabb): Curve? {
        val met = (
            if (a.splineBase == null &&
                b.splineBase == null
            ) {
                intersect(a, b, tolerance, region)
            } else {
                null
            }
            ) as? SurfaceIntersection.Curves
        val off = { curve: Curve -> curve.point(curve.parameter(at)).distanceTo(at) }
        // Two that only touch along a curve hold a point within the tolerance of both a long way off it, as the square
        // root of the tolerance times their bend: a corner on both lies beside the curve, and that curve is the one.
        val closed = met?.curves?.filter { it in met.touching || off(it) <= tolerance.linear }?.minByOrNull(off)
        return closed ?: cornerBranch(a, b, at, region, tolerance)
    }

    /**
     * Where [vertex], a corner of [faces], goes on such a curve: where a face of the corner crosses it at an angle, or,
     * where the faces lie on no more than two surfaces between them, as four pieces of a tube's straight and bend, where
     * two of the curves cross; under an offset, else on the curve two that meet smoothly touch along once offset alike
     * ([onOffsetCurves]). Null where no such curve ends at the corner, or the point found is not on every face's moved
     * surface.
     */
    fun corner(vertex: Vertex, faces: List<Face>): Vec3? {
        val section = (move as? ShiftMove)?.sectionAt(vertex)?.takeIf { p ->
            faces.all { abs(surfaces.getValue(it).signedDistance(p)) <= tolerance.linear } && onCurves(vertex, p)
        }
        (section ?: onRemadeRail(vertex, faces) ?: onRailAmongWalls(vertex, faces) ?: onTouchingSeam(vertex, faces))?.let { return it }
        val holds = { at: Vec3 -> faces.all { abs(surfaces.getValue(it).signedDistance(at)) <= tolerance.linear } }
        val seams = fewSurfaces(faces, vertex.position)
        val lines = curves(vertex, faces, offsets = seams)
        if (seams) {
            val start = vertex.position + faces.first().normalAt(vertex.position) * move.distanceOf(faces.first())
            lines.indices.flatMap { i -> (i + 1 until lines.size).map { lines[i].second to lines[it].second } }
                .firstNotNullOfOrNull { (one, other) -> crossingOf(one, other, start, tolerance)?.takeIf(holds) }?.let { return it }
        }
        return crossed(vertex, faces, lines) ?: (if (seams) null else onOffsetCurves(vertex, faces)) ?: onRailAcross(vertex, faces)
    }

    /**
     * The corner of a closed edge alone between two [faces] whose moved surfaces touch along it, as a shaft's wall moved
     * out onto the circle of a groove's tube: the point on the curve they touch along nearest where the corner was.
     * Steps towards where the two meet stop anywhere in the band about that curve where they lie within the tolerance of
     * each other, far wider than the tolerance, and the edge's curve then misses its own corner. The corner of such an
     * edge only marks where the closed curve starts, so any point on the curve serves. Null where the two have no such
     * curve in closed form.
     */
    private fun onTouchingSeam(vertex: Vertex, faces: List<Face>): Vec3? {
        val p = vertex.position
        if (faces.size != 2 || edgesAt.getValue(vertex).any { !it.isClosed }) return null
        val moved = surfaces.getValue(faces[0]) to surfaces.getValue(faces[1])
        val met = if (moved.first.followedOver || moved.second.followedOver) {
            null
        } else {
            val crossedBefore = (faces[0].normalAt(p) cross faces[1].normalAt(p)).length > CROSSING
            val near = if (crossedBefore) meetingSteps(listOf(moved.first, moved.second), p, ALONG_SAMPLES) else Vec3.ZERO
            if (crossedBefore && crossesTransversely(moved.first, moved.second, near, tolerance)) {
                null
            } else {
                intersect(moved.first, moved.second, tolerance) as? SurfaceIntersection.Curves
            }
        } ?: return null
        val touched = met.curves.filter { touchesAlong(it, moved, p, tolerance) }
        return touched.map { it.point(it.parameter(p)) }.minByOrNull { it.distanceTo(p) }
    }

    /**
     * Where [faces] meet for a flip ([EdgeFlips]), unmoved from [unmoved] and moved from [moved], each by [steps] from
     * there, the moved one first on the line two of them that meet smoothly touch along ([onOffsetPair]). Faces that come
     * to meet only once moved, as two eased bands either side of a corner whose chamfers' walls move in past them, have
     * no meeting unmoved: the corner stands where they meet moved, and is found there again.
     */
    fun flipMeeting(faces: List<Face>, unmoved: Vec3, moved: Vec3, steps: (List<Surface>, Vec3) -> Vec3): Pair<Vec3, Vec3> {
        val after = onOffsetPair(faces, moved) ?: steps(faces.map(surfaces::getValue), moved)
        return (tried { steps(faces.map { it.surface }, unmoved) } ?: after) to after
    }

    /**
     * Where [vertex], a corner of [faces], goes under an offset on the curve two of them that meet smoothly there touch
     * along once both are offset alike, where a third crosses it at an angle: an eased band and the chamfer it runs
     * into, moved in, still touch along their shared line carried along its normal, and steps towards where they meet a
     * third slide along that line and stop off it by more than the corner's edges reach. Null under any other move, or
     * where no such curve ends at the corner or the point found is not on every face's moved surface.
     */
    private fun onOffsetCurves(vertex: Vertex, faces: List<Face>): Vec3? =
        if (move is OffsetMove) crossed(vertex, faces, curves(vertex, faces, offsets = true)) else null

    /**
     * Where [three] faces meet near [near] under an offset, two of them meeting smoothly along an edge of the body: both
     * offset alike, they touch along that edge's curve carried along its normal, where the third crosses it at an angle.
     * Steps towards where all three meet stall beside such a line, and may stop on the point another two of them meet
     * at, as two eased bands either side of where two chamfers come together. Null under any other move, or where no
     * two of them meet smoothly along an edge, or the point found is not on every face's moved surface.
     */
    private fun onOffsetPair(three: List<Face>, near: Vec3): Vec3? {
        if (move !is OffsetMove) return null
        val lines = facesOf.entries.mapNotNull { (edge, faces) ->
            val (a, b) = faces.takeIf { it.size == 2 && it[0] !== it[1] && it.all(three::contains) } ?: return@mapNotNull null
            if (!smoothAlong(edge, a, b, tolerance)) return@mapNotNull null
            tried { move.smooth(edge, a, b, near, near) }?.let { edge to it }
        }
        val holds = { at: Vec3 -> three.all { abs(surfaces.getValue(it).signedDistance(at)) <= tolerance.linear } }
        return lines.sortedBy { (edge, _) ->
            edge.curve.point(edge.curve.parameter(near)).distanceTo(near)
        }.firstNotNullOfOrNull { (edge, curve) ->
            val other = three.single { it !in facesOf.getValue(edge) }
            val surface = surfaces.getValue(other)
            crossingOn(curve, surface, near, STEPS)?.takeIf { at -> holds(at) && crosses(curve, surface, at) }
        }
    }

    private fun isRailJunction(changed: List<Face>, kept: List<Face>, rim: Circle?): Boolean {
        if (kept.size != 2 || changed.any { surfaces.getValue(it) !is Pipe }) return false
        return if (changed.size == 1) rim != null else kept.all { it.surface is Plane }
    }

    private fun onRim(rim: Circle?, at: Vec3): Boolean = rim == null || rim.point(rim.parameter(at)).distanceTo(at) <= tolerance.linear

    // A rail of a resized pipe crosses the other wall or the plane of the fixed rim.
    private fun onRemadeRail(vertex: Vertex, faces: List<Face>): Vec3? {
        if (move !is ShiftMove || faces.size !in CORNER..(CORNER + 1)) return null
        val (kept, changed) = faces.partition(stays)
        val incident = edgesAt.getValue(vertex)
        val fixed = incident.singleOrNull { edge -> facesOf.getValue(edge).all(stays) }?.curve as? Circle
        if (!isRailJunction(changed, kept, fixed)) return null
        val holds = { at: Vec3 ->
            faces.all { abs(surfaces.getValue(it).signedDistance(at)) <= tolerance.linear } && onCurves(vertex, at)
        }
        return incident.firstNotNullOfOrNull { edge ->
            val pair = facesOf.getValue(edge)
            val wall = pair.singleOrNull(stays) ?: return@firstNotNullOfOrNull null
            val pipe = pair.singleOrNull { it in changed } ?: return@firstNotNullOfOrNull null
            if (!smoothAlong(edge, wall, pipe, tolerance)) return@firstNotNullOfOrNull null
            val other = kept.single { it !== wall }
            val plane = fixed?.let { Plane(it.frame) } ?: other.surface as? Plane ?: return@firstNotNullOfOrNull null
            val p = vertex.position
            val line = tried { move.smooth(edge, wall, pipe, p, p) } ?: return@firstNotNullOfOrNull null
            tried { crossingOn(line, plane, p, STEPS) }?.takeIf { at ->
                onRim(fixed, at) && holds(at)
            }
        }
    }

    /**
     * Where [vertex], a corner of a round made anew and three walls that stay, goes along the rail the round touches one
     * of them along: where another of them crosses it from the side it did. The walls may all share the line they meet
     * on, as where a groove runs out to nothing, and steps towards where all four meet slide off it. Null where no such
     * crossing lies on all four.
     */
    private fun onRailAmongWalls(vertex: Vertex, faces: List<Face>): Vec3? {
        val round = faces.singleOrNull { !stays(it) }?.takeIf { move is ShiftMove && faces.size == CORNER + 1 } ?: return null
        if (surfaces.getValue(round) !is Pipe) return null
        val p = vertex.position
        return edgesAt.getValue(vertex).firstNotNullOfOrNull { edge ->
            val wall = facesOf.getValue(edge).takeIf { round in it }?.singleOrNull(stays) ?: return@firstNotNullOfOrNull null
            if (!smoothAlong(edge, wall, round, tolerance)) return@firstNotNullOfOrNull null
            val rail = tried { move.smooth(edge, wall, round, p, p) } ?: return@firstNotNullOfOrNull null
            val was = edge.curve.derivative(edge.curve.parameter(p))
            (faces - wall - round).firstNotNullOfOrNull { other ->
                val side = was dot other.surface.gradient(p)
                // The rail may cross the wall twice close by, and the nearer crossing hides the other.
                val crossings = { from: Vec3 -> crossingsEitherWay(rail, other.surface, from, round.bounds.size.length) }
                crossings(p).flatMap { listOf(it) + crossings(it) }.filter { at ->
                    val runs = rail.derivative(rail.parameter(at)).let { if ((it dot was) < 0.0) it * -1.0 else it }
                    (runs dot other.surface.gradient(at)) * side > 0.0 && holds(faces, at) && onCurves(vertex, at)
                }.minByOrNull { it.distanceTo(p) }
            }
        }
    }

    /** The line [round], made anew, touches [wall], which stays, along at [edge]. */
    private class Rail(val edge: Edge, val wall: Face, val round: Face, val curve: Curve)

    /**
     * Where [vertex], a corner of three [faces], goes where one of them is a round made anew that still touches a wall
     * of the corner along its rail and no longer runs smoothly into the third, as one piece of a run of fillets made
     * smaller beside a piece that keeps its radius: the rail made anew runs on to where the third face crosses it, or,
     * where the third is a round made anew on the same wall, to where the two rails cross on it. Null where the corner
     * is no such one or the point is not on all three.
     */
    private fun onRailAcross(vertex: Vertex, faces: List<Face>): Vec3? {
        val shift = (move as? ShiftMove)?.takeIf { it.resizing } ?: return null
        if (faces.size != CORNER) return null
        val incident = edgesAt.getValue(vertex).mapNotNull { edge ->
            facesOf.getValue(edge).filter { it in faces }.takeIf { it.size == 2 && it[0] !== it[1] }?.let { edge to it }
        }
        // Only at a joint: an edge of the corner two rounds made anew ran smoothly into each other along.
        val joint = incident.firstOrNull { (edge, pair) ->
            pair.all { shift.madeOf(it) != null } && smoothAlong(edge, pair[0], pair[1], tolerance)
        } ?: return null
        val wall = faces.singleOrNull { it !in joint.second }?.takeIf(stays) ?: return null
        val p = vertex.position
        val rails = incident.mapNotNull { (edge, pair) ->
            val round = pair.singleOrNull { it !== wall }?.takeIf { wall in pair && shift.madeOf(it) != null } ?: return@mapNotNull null
            if (!smoothAlong(edge, wall, round, tolerance)) return@mapNotNull null
            tried { move.smooth(edge, wall, round, p, p) }?.let { Rail(edge, wall, round, it) }
        }
        return rails.firstNotNullOfOrNull { rail ->
            val third = faces.single { it !== rail.wall && it !== rail.round }
            val beside = rails.firstOrNull { it.round === third }
            val at = if (beside != null) railsCrossing(rail, beside, p) else across(rail, third, vertex)
            at?.takeIf { holds(faces, it) }
        }
    }

    /**
     * Where two rails on one wall cross nearest [near]. The round whose rail has left its edge the less keeps its shape,
     * and the corner slides along that edge: its rail is followed over the edge's span, where the other's, made anew, runs
     * on to it. Carried on past its end the first may cross the other again within the other's old span, where no corner is.
     */
    private fun railsCrossing(one: Rail, other: Rail, near: Vec3): Vec3? {
        val left = { rail: Rail ->
            listOf(rail.edge.startVertex, rail.edge.endVertex).maxOf { end ->
                rail.curve.point(rail.curve.parameter(end.position)).distanceTo(end.position)
            }
        }
        val (kept, anew) = if (left(one) <= left(other)) one to other else other to one
        return crossingsAlong(kept, anew).minByOrNull { it.distanceTo(near) }
    }

    /**
     * Where [third]'s moved surface crosses [rail] at an angle, going out from [vertex] past the end its edge had there;
     * [vertex] itself where it already stands on that crossing.
     */
    private fun across(rail: Rail, third: Face, vertex: Vertex): Vec3? {
        val surface = surfaces.getValue(third)
        val stands = rail.curve.point(rail.curve.parameter(vertex.position))
        if (abs(surface.signedDistance(stands)) <= tolerance.linear && crosses(rail.curve, surface, stands)) return stands
        // The rail leaves the corner level with the third face, where steps along it run away: its side is followed out.
        val from = rail.curve.parameter(vertex.position)
        val leaves = rail.curve.derivative(from)
        val onward = -(leaves dot leavingAt(rail.edge, vertex)).sign * third.bounds.size.length / leaves.length
        return tried { firstCrossing(rail.curve, from, from + onward, surface) }?.takeIf { crosses(rail.curve, surface, it) }
    }

    /** Where [followed], over the span of its edge, passes from one side of [fixed] to the other on the wall both lie on. */
    private fun crossingsAlong(followed: Rail, fixed: Rail): List<Vec3> {
        val wall = surfaces.getValue(followed.wall)
        val side = { t: Double ->
            val on = followed.curve.point(t)
            val foot = fixed.curve.parameter(on)
            (on - fixed.curve.point(foot)) dot (wall.gradient(on) cross fixed.curve.derivative(foot))
        }
        val from = followed.curve.parameter(followed.edge.startVertex.position)
        // Round a closed rail the edge's span is the way through its middle.
        val to = followed.curve.parameter(followed.edge.endVertex.position).let { end ->
            val round = followed.curve.period ?: return@let end
            val (middle, last) = listOf(followed.curve.parameter(followed.edge.midpoint), end).map { from + (it - from).mod(round) }
            if (middle > last) last - round else last
        }
        val stations = (0..EDGE_STATIONS).map { from + (to - from) * it / EDGE_STATIONS }
        return stations.zipWithNext().filter { (a, b) -> side(a) * side(b) < 0.0 }
            .map { (a, b) -> followed.curve.point(halved(a, b, side)) }
    }

    /** Where a face of [faces] not on one of [lines]' edges crosses that line at an angle, the way it did, on every face's moved surface. */
    private fun crossed(vertex: Vertex, faces: List<Face>, lines: List<Pair<Edge, Curve>>): Vec3? {
        val holds = { at: Vec3 -> faces.all { abs(surfaces.getValue(it).signedDistance(at)) <= tolerance.linear } }
        return lines.firstNotNullOfOrNull { (edge, curve) ->
            val near = curve.point(if (vertex === edge.startVertex) edge.start else edge.end)
            faces.filter { it !in facesOf.getValue(edge) }.firstNotNullOfOrNull { other ->
                val surface = surfaces.getValue(other)
                crossingOn(curve, surface, near, STEPS)?.takeIf { at -> holds(at) && crosses(curve, surface, at) }
                    ?.let { crossingAsBefore(curve, other.surface to near, surface, it, other.bounds.size.length) }?.takeIf(holds)
            }
        }
    }

    /**
     * Refuses [at] for [vertex] where an edge there closes up with the face at both its ends coming through between its
     * two ([EdgeMerges.mergeable]), though that face runs smoothly into one of them: steps then settle for a point beside
     * the curve the two touch along and within the resolution of both, where the moved face meets one of them alone.
     */
    fun keepsOnCurve(vertex: Vertex, at: Vec3, facesAt: Map<Vertex, List<Face>>, meeting: (Vertex) -> Vec3) {
        val closesUp = edgesAt[vertex].orEmpty().any { edge ->
            EdgeMerges.mergeable(edge, facesOf, facesAt) && !onCurves(vertex, at) &&
                (if (edge.startVertex === vertex) edge.endVertex else edge.startVertex).let { other ->
                    outcomeOf { meeting(other) }.orNull()?.let { onCurves(other, it) } != true
                }
        }
        val names = facesAt.getValue(vertex).map { it.name }
        if (closesUp) fail(FailureKind.UNSUPPORTED_GEOMETRY, UNMET_CORNER, listOf(vertex.position), names)
    }

    /**
     * Whether [at], where the four faces of [vertex] were found to meet, lies on the curve each two of them that meet
     * smoothly touch along, carried whole or both staying, pieces of one surface aside: a point the four meet at only
     * within the resolution, off such a curve, is no corner of them. Two curves that ran as one and part under the move,
     * as two rounds' along a flat face between them, part the corner in two. A file's B-spline faces are held to it too:
     * two bands of a twisted bar, offset together, lie within a loose file's resolution of each other far along the
     * band beside their seam, and the corner is where the seam, offset, reaches the faces across. A file's corner that
     * lay off such a curve may lie as far off it once both are carried, and no further.
     */
    fun onCurves(vertex: Vertex, at: Vec3): Boolean = edgesAt[vertex].orEmpty().all { edge ->
        val (a, b) = facesOf.getValue(edge).let { it.first() to it.last() }
        // Two pieces of one surface touch nowhere in particular: the seam between them goes where their corners do, a
        // line between them on a flat one. Two pieces of a curved one that both stay keep the seam where it lies, which
        // no line between its new corners would run on, as two pieces of a disk's round either side of a pin's foot.
        val pieces = { coincident(a, b, tolerance) }
        val curve = when {
            a === b || !smoothAlong(edge, a, b, tolerance) -> null
            stays(a) && stays(b) && !(a.surface.isFlat(tolerance) && pieces()) -> (move as? ShiftMove)?.sectionOn(edge) ?: edge.curve
            pieces() -> null
            followsEnd(vertex, at, edge, a, b) -> return@all true
            else -> move.curveCarried(edge, a, b)
                ?: move.curveGone(edge, a, b).let { gone -> if (gone != null) gone.curve else tried { move.smooth(edge, a, b, at, at) } }
        }
        val off = curve?.let { it.point(it.parameter(at)).distanceTo(at) }
        off == null || off <= tolerance.linear + edge.curve.let { it.point(it.parameter(vertex.position)).distanceTo(vertex.position) }
    }

    // The common normal carries the endpoint itself, without fitting the rest of the offset curve.
    private fun followsEnd(vertex: Vertex, at: Vec3, edge: Edge, a: Face, b: Face): Boolean {
        if (move !is OffsetMove || !move.closing || edge.startVertex === edge.endVertex) return false
        if (edge.curve !is BSplineCurve && a.surface !is BSplineSurface) return false
        if (a.surface is Plane || b.surface is Plane) return false
        val distance = move.distanceOf(a)
        if (distance == 0.0 || distance != move.distanceOf(b)) return false
        val end = edge.curve.point(if (edge.startVertex === vertex) edge.start else edge.end)
        if (end.distanceTo(vertex.position) > tolerance.linear) return false
        return tried {
            (end + a.normalAt(end) * distance).distanceTo(at) <= tolerance.linear &&
                (end + b.normalAt(end) * distance).distanceTo(at) <= tolerance.linear
        } == true
    }

    override fun section(piece: Face, plane: Plane, near: Vec3): Curve? {
        val surface = surfaces.getValue(piece)
        val reach = abs(move.distanceOf(piece)) + tolerance.linear
        val cut = intersect(plane, surface, tolerance, piece.bounds.grown(reach)) as? SurfaceIntersection.Curves ?: return null
        return cut.curves.map { it to it.point(it.parameter(near)).distanceTo(near) }
            .filter { (_, off) -> off <= reach }.minByOrNull { it.second }?.first
    }

    /**
     * Where the middle face of [three] crosses [seam], walking along it from [corner] into the middle face, between its
     * two edges there, the first crossing; at the corner itself where it lies on all three moved surfaces. A seam
     * across a round turns back over the round's far side, where the middle face crosses it again as near: only the
     * crossing on the round's own side is the corner.
     */
    override fun crossing(seam: Curve, three: List<Face>, fourth: Face, corner: Vertex): Pair<Vec3, Boolean>? {
        val (first, middle, last) = three
        val moved = three.map(surfaces::getValue)
        val on = { at: Vec3 -> moved.all { abs(it.signedDistance(at)) <= tolerance.linear } }
        val from = seam.parameter(corner.position)
        val found = corner.position.takeIf(on) ?: run {
            val ends = listOf(first, last).map { side ->
                edgesAt.getValue(corner).firstOrNull { facesOf.getValue(it).containsAll(listOf(side, middle)) } ?: return null
            }
            // Into the middle face, between its two edges at the corner.
            val into = ends.map { leavingAt(it, corner) }.let { (one, other) -> one + other }
            val way = seam.derivative(from).normalized() dot into
            val span = seam.period?.let { it / 2 } ?: first.bounds.size.length
            val surface = surfaces.getValue(middle)
            val forward = firstCrossing(seam, from, from + span, surface)
            val back = firstCrossing(seam, from, from - span, surface)
            when {
                way > CROSSING -> forward
                way < -CROSSING -> back
                else -> listOfNotNull(forward, back).minByOrNull { it.distanceTo(corner.position) }
            }?.takeIf(on)
        } ?: return null
        val outside = surfaces.getValue(fourth).signedDistance(found) * if (move.forwardOf(fourth)) 1.0 else -1.0
        return found to (outside <= tolerance.linear)
    }

    /** Whether [faces] lie on no more than two surfaces at [at] between them: too few to place a corner by themselves. */
    private fun fewSurfaces(faces: List<Face>, at: Vec3): Boolean = faces.map { it.surface }.fold(emptyList<Surface>()) { kinds, surface ->
        if (kinds.any { it.coincidesWith(surface, tolerance, at) }) kinds else kinds + surface
    }.size <= 2

    /**
     * The edges at [vertex] between two of [faces] that meet smoothly, each with the curve where the two then touch,
     * exactly: as it is where both stay, carried where both are carried whole, and, with [offsets], offset where an offset
     * moves both. A file's B-spline faces are left to the steps, whose evaluation is not spent on a corner that may not
     * need it.
     */
    private fun curves(vertex: Vertex, faces: List<Face>, offsets: Boolean): List<Pair<Edge, Curve>> {
        if (faces.size < CORNER || faces.any { it.surface.splineBase != null }) return emptyList()
        return edgesAt[vertex].orEmpty().mapNotNull { edge ->
            val (a, b) = facesOf.getValue(edge).let { it.first() to it.last() }
            val beside = a !== b && a in faces && b in faces && smoothAlong(edge, a, b, tolerance)
            val curve = when {
                !beside -> null
                stays(a) && stays(b) -> edge.curve
                offsets && move is OffsetMove -> tried { move.smooth(edge, a, b, vertex.position, vertex.position) }
                else -> move.curveCarried(edge, a, b)
            }
            curve?.let { edge to it }
        }
    }

    internal companion object {

        /** How many steps a crossing is sought in. */
        const val STEPS = 12

        /** The faces at a plain corner. */
        const val CORNER = 3
    }
}

/** How far from touching, as a sine, a surface or a curve must cross a curve to place a corner on it. */
private const val CROSSING = 0.1

/** Whether [surface] crosses [curve] at [at] at an angle, not touching it there: a sine of more than [CROSSING]. */
internal fun crosses(curve: Curve, surface: Surface, at: Vec3): Boolean =
    abs(surface.gradient(at).normalized() dot curve.derivative(curve.parameter(at)).normalized()) > CROSSING

/** How many times a point is carried from one curve to the other to find where they cross. */
private const val CROSSING_STEPS = 12

/**
 * Where curves [one] and [other] cross nearest [start], by Newton's steps and then projecting from each onto the other in turn: null
 * where they run along each other there, or pass apart.
 */
internal fun crossingOf(one: Curve, other: Curve, start: Vec3, tolerance: Tolerance): Vec3? {
    val (u, v) = one.derivative(one.parameter(start)).normalized() to other.derivative(other.parameter(start)).normalized()
    if ((u cross v).length <= CROSSING) return null
    val at = (0 until CROSSING_STEPS).fold(curvesCrossing(one, other, start)) { q, _ ->
        one.point(one.parameter(other.point(other.parameter(q))))
    }
    return at.takeIf { it.isFinite && other.point(other.parameter(it)).distanceTo(it) <= tolerance.linear }
}

/**
 * Where [other] crosses [line] nearest [near], by [steps] Newton steps along the line. Along a line [other] all but
 * runs along the steps run away, and no corner lies where they end: none then.
 */
internal fun crossingOn(line: Curve, other: Surface, near: Vec3, steps: Int): Vec3? {
    val at = (0 until steps).fold(line.parameter(near)) { t, _ ->
        val on = line.point(t)
        val slope = if (on.isFinite) other.gradient(on) dot line.derivative(t) else 0.0
        if (slope == 0.0) t else t - other.signedDistance(on) / slope
    }
    return line.point(at).takeIf { it.isFinite }
}

/**
 * Where [surface] crosses [edge] within its span, nearest [near]: found where the surface's side turns between points
 * along the edge, then by halving. Steps along the curve stall where it runs level with the surface, as a round's foot
 * does where the round runs out tangent to a wall; the side alone does not. Null where the edge holds no crossing.
 */
internal fun crossingAlong(edge: Edge, surface: Surface, near: Vec3): Vec3? =
    crossings(edge.curve, edge.start, edge.end, surface).minByOrNull { it.distanceTo(near) }

/** The first place [surface] crosses [curve] going from [from] to [to], found as [crossingAlong] finds one; null where it does not. */
internal fun firstCrossing(curve: Curve, from: Double, to: Double, surface: Surface): Vec3? =
    crossings(curve, from, to, surface).firstOrNull()

/** Where [surface] crosses [curve] between [from] and [to], in order from [from]. */
internal fun crossings(curve: Curve, from: Double, to: Double, surface: Surface): List<Vec3> {
    val side = { t: Double -> surface.signedDistance(curve.point(t)) }
    val stations = (0..EDGE_STATIONS).map { from + (to - from) * it / EDGE_STATIONS }
    return stations.zipWithNext().filter { (a, b) -> side(a) * side(b) <= 0.0 }.map { (a, b) -> curve.point(halved(a, b, side)) }
}

/** Where [side] turns between [from] and [to], where it has opposite signs, by halving the span [HALVINGS] times. */
private fun halved(from: Double, to: Double, side: (Double) -> Double): Double = (0 until HALVINGS).fold(from to to) { (a, b), _ ->
    val middle = (a + b) / 2
    if (side(a) * side(middle) <= 0.0) a to middle else middle to b
}.let { (a, b) -> (a + b) / 2 }

/** How many pieces an edge is cut into to find where a surface crosses it, and how often a crossing's piece is halved. */
private const val EDGE_STATIONS = 32
private const val HALVINGS = 60

/**
 * [edge]'s own curve, a file's B-spline between two faces that stay on the surfaces [faces], its ends carried to [ends], where a move has shifted its corners a little along where its faces meet: as an edge that runs into a face
 * pulled does, where a search of the two surfaces for all they share is refused, as where they touch at a point. A
 * clamped B-spline ends at its end control points; each is carried as far as its end, the shift less towards the middle
 * of its polygon, so the curve keeps to the surfaces but where a corner shifted, and there as near as the shift is
 * short. Null for any other curve, or where the curve so carried lies off either surface by more than [tolerance].
 */
internal fun carriedAlong(edge: Edge, faces: Pair<Surface, Surface>, ends: Pair<Vec3, Vec3>, tolerance: Tolerance): Curve? {
    val (first, second) = faces
    val (start, end) = ends
    val own = edge.curve as? BSplineCurve ?: return null
    if (edge.isClosed || edge.start != own.knots.first() || edge.end != own.knots.last()) return null
    val (from, to) = own.points.first() to own.points.last()
    val last = own.points.lastIndex.toDouble()
    val carried = own.copy(
        points = own.points.mapIndexed { index, p -> p + (start - from) * (1.0 - index / last) + (end - to) * (index / last) },
    )
    val samples = (0..ALONG_SAMPLES).map { carried.point(own.knots.first() + (own.knots.last() - own.knots.first()) * it / ALONG_SAMPLES) }
    return carried.takeIf {
        samples.all { p -> abs(first.signedDistance(p)) <= tolerance.linear && abs(second.signedDistance(p)) <= tolerance.linear }
    }
}

/** How many points along a file's curve carried to its moved corners are asked to lie on both its faces. */
private const val ALONG_SAMPLES = 32

/**
 * Whether [curve] is where [offsets] touch, at its point nearest [at]: on both, their normals one line. There the two
 * lie within the tolerance of each other over a band about the curve far wider than the tolerance, and a point that
 * steps placed on both anywhere in that band is on their meeting as much as any other.
 */
internal fun touchesAlong(curve: Curve, offsets: Pair<Surface, Surface>, at: Vec3, tolerance: Tolerance): Boolean {
    val point = curve.point(curve.parameter(at))
    val both = listOf(offsets.first, offsets.second)
    if (both.any { abs(it.signedDistance(point)) > tolerance.linear }) return false
    val normals = both.map { it.gradient(point) }
    if (normals.any { it.length == 0.0 }) return false
    return (normals[0].normalized() cross normals[1].normalized()).length <= tolerance.angular
}

// The two stationary sheets must meet through the corner itself. A definite difference in bends leaves no branch there.
internal fun cornerBranch(a: Surface, b: Surface, at: Vec3, region: Aabb, tolerance: Tolerance): Curve? {
    val isolated = (a is BSplineSurface || b is BSplineSurface) &&
        abs(a.signedDistance(at)) <= tolerance.linear && abs(b.signedDistance(at)) <= tolerance.linear &&
        (a.gradient(at) cross b.gradient(at)).length <= tolerance.angular &&
        tried { Touch(a, b, at).directions.isEmpty() } == true
    return if (isolated) null else branchNear(a, b, at, region)
}

private fun crossesTransversely(a: Surface, b: Surface, at: Vec3, tolerance: Tolerance): Boolean {
    if (!at.isFinite || abs(a.signedDistance(at)) > tolerance.linear || abs(b.signedDistance(at)) > tolerance.linear) return false
    val ga = a.gradient(at)
    val gb = b.gradient(at)
    val validA = ga.isFinite && ga.length > 0.0
    val validB = gb.isFinite && gb.length > 0.0
    if (!validA || !validB) return false
    val sine = (ga.normalized() cross gb.normalized()).length
    val bend = a.curvatureBound(at, tolerance.linear) + b.curvatureBound(at, tolerance.linear)
    val band = if (bend.isFinite()) 2.0 * sqrt(bend * tolerance.linear) else Double.POSITIVE_INFINITY
    return sine > maxOf(CROSSING, band)
}
