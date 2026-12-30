package dittocad.kernel.boolean

import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.closings
import dittocad.kernel.geometry.gradient
import dittocad.kernel.geometry.runsOnPast
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * Cuts each intersection curve of [host] into pieces between the stops where either face's boundary meets it,
 * and describes those stops when a failure explains why a face was not cut.
 */
internal class ArrangementSections(private val host: Arrangement) {
    private val boundaries = LinkedHashMap<Face, List<Edge>>()
    private val boundaryByVertex = LinkedHashMap<Face, Map<Vertex, List<Edge>>>()

    fun curveSaid(curve: Curve, face: Face, other: Face, crossings: List<Vec3>): CurveSaid {
        val stops = stopsOn(curve, face, other, crossings)
            ?: return CurveSaid("a closed curve with no stop", null, listOf(curve.point(0.0)))
        val middles = stops.zipWithNext { (from, _), (to, _) -> curve.point((from + to) / 2) }
        val lying = stops.zipWithNext { (_, start), (_, end) -> start to end }.zip(middles) { (start, end), middle ->
            val within = sectionFit(curve, start, end, face, other)
            val a = lies(lying(face, middle, start, end, within))
            val b = lies(lying(other, middle, start, end, within))
            "$a ${face.name} and $b ${other.name}"
        }
        val between = lying.distinct().takeIf { it.isNotEmpty() }?.joinToString(prefix = ", between them ").orEmpty()
        val passed = stopCandidates(curve, face, other, crossings).map { it.position }
            .map { curve.point(curve.parameter(it)).distanceTo(it) }.filter { it > host.tolerance.linear }.minOrNull()
        val count = stops.size - if (curve.period == null) 0 else 1
        return CurveSaid("a curve with $count stops$between${endsSaid(curve, face, other, host.tolerance)}", passed, middles)
    }

    /**
     * The pieces of [curve] inside both faces, between the points where either face's boundary meets it. A closed curve
     * that meets neither face's boundary is cut whole or not at all.
     */
    fun section(curve: Curve, face: Face, other: Face, crossings: List<Vec3>): List<Cut> {
        whileWanted(host.going)
        stillWanted()
        return stopsOn(curve, face, other, crossings)?.zipWithNext()?.flatMap { (from, to) ->
            whileWanted(host.going)
            stillWanted()
            span(curve, from, to, face, other)
        } ?: closedSection(curve, face, other)
    }

    /**
     * Where [curve] stops, in its order: at the points where either face's boundary meets it, a closed curve's first
     * given again a turn on, and null for a closed curve with none. Only those within both faces' bounds count: a piece
     * through one beyond them is outside a face all along, so leaving it out changes nothing.
     */
    private fun stopsOn(curve: Curve, face: Face, other: Face, crossings: List<Vec3>): List<Pair<Double, Vertex>>? {
        // Where an end stops beside more than one vertex, the nearest takes it.
        val passed = stopCandidates(curve, face, other, crossings).flatMap {
            whileWanted(host.going)
            stopsAt(curve, it, face, other)
        }
            .groupBy(Stop::t).map { (_, alike) -> alike.minBy(Stop::off) }.sortedBy { it.t }
        val stops = oncePerPlace(curve, passed)
            .onEach {
                if (it.off > host.tolerance.linear) {
                    host.stoppedOff[it.vertex] = maxOf(host.stoppedOff[it.vertex] ?: 0.0, it.off)
                }
                val splineGap = host.own.linear < host.tolerance.linear &&
                    it.off > host.own.linear &&
                    face.openSpline &&
                    other.openSpline
                if (it.off > maxOf(host.fit, GAP) || splineGap) host.stoppedLooser += it.vertex
                if (curve is Line && it.off > host.own.linear && it.off <= host.tolerance.linear) {
                    host.corners.stop(face, other, it.vertex, host.standing[it.vertex])
                }
            }
            .map { it.t to it.vertex }
        val period = curve.period
        return when {
            period == null -> stops
            stops.isEmpty() -> null
            else -> stops + (stops.first().first + period to stops.first().second)
        }
    }

    /** Where [curve] may stop: the vertices of both faces within the bounds they share, the [crossings], and points a surface closes to. */
    private fun stopCandidates(curve: Curve, face: Face, other: Face, crossings: List<Vec3>): List<Vertex> {
        val shared = face.extent.intersection(other.extent)
        // A file's loose vertex lies as far outside the faces' boxes as off their surfaces.
        val beyondFace = host.corners[face]
        val beyondOther = host.corners[other]
        val near = (host.verticesOf(face).inBox(shared, 1.0) + host.verticesOf(other).inBox(shared, 1.0)).filter {
            ArrangementWork.stopVertices++
            it !in beyondFace && it !in beyondOther && shared.contains(it.position, host.reachOf(it))
        }
        // A curve through a point a surface closes to, as two lines of a cone through its apex, leaves a face holding it
        // there with no edge to say so: it stops there too.
        val closing = (face.surface.closings() + other.surface.closings()).map { it.point }
            .filter {
                shared.contains(it, host.tolerance.linear) &&
                    curve.point(curve.parameter(it)).distanceTo(it) <= host.tolerance.linear
            }
        return (near + (crossings + closing).map(host.vertices::at)).distinct()
    }

    private fun heldAt(vertex: Vertex): Double = maxOf(host.tolerance.linear, host.loose[vertex] ?: 0.0)

    /**
     * How far off [vertex] [curve] may pass it and stop there: as [heldAt], or as far as the crossing of an edge there
     * may slide along it, where the curve comes by that edge within that slide: the crossing lies on the edge's course,
     * as near as the edge lies off its faces, and only a curve through it is stopped at it. One a millimetre beside
     * the edge all along, as where the far side of a flange level with the edge meets the face, passes it by. Only a
     * slide further than [heldAt] may hold the curve further, and the furthest that comes by holds it: they are asked
     * furthest first, and none after the first that comes by. Every slide asked, each in turns of nearest points along
     * two curves, was a seventh of a collision search among a printhead's parts.
     */
    private fun heldFrom(vertex: Vertex, curve: Curve, near: Vec3): Double {
        val held = heldAt(vertex)
        return host.crossedShallowly[vertex].orEmpty().filter { it.along > held }.sortedByDescending { it.along }
            .firstOrNull { slide ->
                val reach = host.strays[slide.edge]?.let { maxOf(LOOSEST_FIT, it * TANGENT_REACH) } ?: host.tolerance.linear
                slide.comesBy(curve, near, vertex, reach)
            }?.along ?: held
    }

    /**
     * Where [curve], where [face] and [other] meet, passes [vertex]: both ends of a branch that leaves a touching point and
     * comes back to it, else the nearest point.
     */
    private fun stopsAt(curve: Curve, vertex: Vertex, face: Face, other: Face): List<Stop> {
        val ends = endsAt(curve, vertex, host.tolerance.linear)
        if (ends.isNotEmpty() || passesBy(curve, vertex, face, other)) return ends
        val t = curve.parameter(vertex.position)
        val near = curve.point(t)
        val off = near.distanceTo(vertex.position)
        val exact = host.own.linear < host.tolerance.linear && face.openSpline && other.openSpline
        val from = heldAt(vertex).takeIf { off <= it || exact } ?: heldFrom(vertex, curve, near)
        if (off > heldAt(vertex) && off <= from &&
            host.splineRims.shallowEnd(curve, face, other, vertex.position) { host.canonical[it] === vertex }
        ) {
            return emptyList()
        }
        val reached = off <= from || onBoth(face, other, vertex, from, near)
        val onItsFaces = off <= host.tolerance.linear || onTheirSurfaces(vertex, from, face, other)
        return if (reached && onItsFaces) listOf(Stop(t, vertex, off)) + endsBack(curve, vertex, t, face to other) else emptyList()
    }

    /** The other places beside [vertex], passed at [t], where [curve] ends as it comes back to it. */
    private fun endsBack(curve: Curve, vertex: Vertex, t: Double, faces: Pair<Face, Face>): List<Stop> {
        val heldTo = { end: Vec3 -> if (end.distanceTo(vertex.position) <= host.reachOf(vertex)) heldFrom(vertex, curve, end) else 0.0 }
        val past = { end: Vec3 ->
            faces.toList().any { it.locate(end, host.tolerance) == Containment.OUTSIDE } ||
                (end.distanceTo(vertex.position) <= host.tolerance.linear && host.caps.sheet(faces.first, faces.second) != null)
        }
        return endsBeside(curve, vertex.position, t, heldTo, past).map { (end, off) -> Stop(end, vertex, off) }
    }

    /**
     * Whether a traced [curve] has nothing to do with [vertex]. A piece's curve that runs on past its surface's crease,
     * beside the point the surface closes to, comes by a vertex out there that is none of its own. A vertex further off
     * either surface than the curve may pass it is passed by too, and the curve is not followed to it: a blend cutter's
     * ruled lid round a corner, carried on past its rulings' reach towards the corner's axis, narrows to a point there
     * that Newton's steps do not settle near, and its curve with a floor round was lost there.
     */
    private fun passesBy(curve: Curve, vertex: Vertex, face: Face, other: Face): Boolean {
        if (curve !is IntersectionCurve) return false
        val held = host.reachOf(vertex)
        val limit = held * PASSED_BY
        return curve.runsOnPast(vertex.position, held) || host.offOf(vertex, face) > limit || host.offOf(vertex, other) > limit
    }

    /**
     * Whether [vertex], which a curve where [face] and [other] meet passes further off than the tolerance, lies on both
     * their surfaces: as far off one as it is [held], where it lies on the face's boundary, else as far as a file's
     * corner stands off its own edges ([Arrangement.standing]) or the tolerance. A thread's loose seam crossing a cowling's
     * side 19 microns above the cowling's bottom crosses it on the side and not on the bottom: the curve where the bottom
     * meets the thread passes that crossing 13 to 40 microns off and does not stop there.
     */
    private fun onTheirSurfaces(vertex: Vertex, held: Double, face: Face, other: Face): Boolean {
        val stand = maxOf(host.tolerance.linear, host.standing[vertex] ?: 0.0)
        val allowFace = if (vertex in host.verticesOf(face).set) held else stand
        val allowOther = if (vertex in host.verticesOf(other).set) held else stand
        return host.offOf(vertex, face) <= allowFace && host.offOf(vertex, other) <= allowOther
    }

    private fun onBoth(face: Face, other: Face, vertex: Vertex, held: Double, near: Vec3): Boolean =
        onBothFaces(face to other, vertex, held, near, host::offOf)

    private fun closedSection(curve: Curve, face: Face, other: Face): List<Cut> =
        closedSectionCuts(curve, face to other, host.tolerance, host.vertices, host.registry)

    private fun lying(face: Face, middle: Vec3, start: Vertex, end: Vertex, within: Tolerance): Containment =
        lyingInFace(face, middle, start to end, within, boundaryAt(face, start))

    private fun boundaryOf(face: Face): List<Edge> = boundaries.getOrPut(face) {
        face.edges.flatMap { edge -> host.pieces.getValue(edge).map(Coedge::edge) }
    }

    private fun boundaryAt(face: Face, vertex: Vertex): List<Edge> =
        boundaryByVertex.getOrPut(face) { edgesIndexedByVertex(boundaryOf(face)) }[vertex].orEmpty()

    private fun sectionFit(curve: Curve, start: Vertex, end: Vertex, face: Face, other: Face): Tolerance {
        if (host.own.linear >= host.tolerance.linear || start === end) return host.tolerance
        if (host.passages.between(face, other, start, end)) return host.own
        val along = host.splineRims.joins(start to end, face, other, ::boundaryOf) || (
            (curve is Line || curve is Ellipse) &&
                (host.registry.crossesRim(face, start, end) || host.registry.crossesRim(other, start, end))
            )
        val exact = along && listOf(start, end).all { curve.point(curve.parameter(it.position)).distanceTo(it.position) <= host.own.linear }
        return if (exact) host.own else host.tolerance
    }

    private fun misses(line: Line, stop: Pair<Double, Vertex>): Boolean =
        line.point(stop.first).distanceTo(stop.second.position) > host.own.linear

    private fun span(curve: Curve, from: Pair<Double, Vertex>, to: Pair<Double, Vertex>, face: Face, other: Face): List<Cut> {
        val (t0, v0) = from
        val (t1, v1) = to
        val midpoint = curve.point((t0 + t1) / 2)
        val within = sectionFit(curve, v0, v1, face, other)
        val inFace = lying(face, midpoint, v0, v1, within)
        val inOther = lying(other, midpoint, v0, v1, within)
        if (inFace == Containment.OUTSIDE || inOther == Containment.OUTSIDE) return emptyList()
        if (curve is IntersectionCurve && host.splineRims.followsTrim(curve, t0..t1, face, other)) return emptyList()
        val chord = if (curve is Line && (misses(curve, from) || misses(curve, to))) {
            cylinderChord(v0, v1, face to other, host.own.linear)
        } else {
            null
        }
        val edge = chord?.let { host.registry.obtain(it, 0.0, v0.position.distanceTo(v1.position), v0, v1, within = within) }
            ?: host.registry.obtain(curve, t0, t1, v0, v1, within = within)
        return listOfNotNull(
            Cut(face, edge, other.name).takeIf { inFace == Containment.INSIDE },
            Cut(other, edge, face.name).takeIf { inOther == Containment.INSIDE },
        )
    }
}

private fun onBothFaces(faces: Pair<Face, Face>, vertex: Vertex, held: Double, near: Vec3, offOf: (Vertex, Face) -> Double): Boolean {
    val (face, other) = faces
    val off = near.distanceTo(vertex.position)
    if (off > 2 * held || offOf(vertex, face) > held || offOf(vertex, other) > held) return false
    val sine = (face.surface.gradient(near).normalized() cross other.surface.gradient(near).normalized()).length
    return off * sine <= held
}

private fun lyingInFace(face: Face, middle: Vec3, ends: Pair<Vertex, Vertex>, within: Tolerance, atStart: List<Edge>): Containment {
    val (start, end) = ends
    val where = face.locate(middle, within)
    val along = where == Containment.BOUNDARY && atStart.any {
        val sameWay = it.startVertex === start && it.endVertex === end
        val flipped = it.startVertex === end && it.endVertex === start
        (sameWay || flipped) && it.distanceTo(middle) <= within.linear
    }
    return when {
        where != Containment.BOUNDARY || along -> where
        face.holds(middle, within) -> Containment.INSIDE
        else -> Containment.OUTSIDE
    }
}

private fun edgesIndexedByVertex(edges: List<Edge>): Map<Vertex, MutableList<Edge>> =
    LinkedHashMap<Vertex, MutableList<Edge>>().also { by ->
        edges.forEach { edge ->
            by.getOrPut(edge.startVertex) { ArrayList(2) } += edge
            if (edge.endVertex !== edge.startVertex) by.getOrPut(edge.endVertex) { ArrayList(2) } += edge
        }
    }

private fun closedSectionCuts(
    curve: Curve,
    faces: Pair<Face, Face>,
    tolerance: Tolerance,
    vertices: VertexTable,
    registry: EdgeRegistry,
): List<Cut> {
    val (face, other) = faces
    stillWanted()
    val probe = curve.point(0.0)
    if (face.locate(probe, tolerance) != Containment.INSIDE) return emptyList()
    stillWanted()
    if (other.locate(probe, tolerance) != Containment.INSIDE) return emptyList()
    val vertex = vertices.at(probe)
    val edge = registry.obtain(curve, 0.0, checkNotNull(curve.period), vertex, vertex)
    return listOf(Cut(face, edge, other.name), Cut(other, edge, face.name))
}

// For nearly coaxial cylinders the cut can drift along the rims. Bound the full chord by its radial extrema.
private fun cylinderChord(start: Vertex, end: Vertex, walls: Pair<Face, Face>, within: Double): Line? {
    val first = walls.first.surface as? Cylinder ?: return null
    val second = walls.second.surface as? Cylinder ?: return null
    val direction = end.position - start.position
    if (direction.length <= within) return null
    val line = Line(start.position, direction.normalized())
    return line.takeIf { listOf(first, second).all { wall -> onWall(line, direction.length, wall, within) } }
}

private fun onWall(line: Line, length: Double, wall: Cylinder, within: Double): Boolean {
    val axis = wall.frame.z
    val across = line.direction cross axis
    val radial = (line.origin - wall.frame.origin) cross axis
    val distance = across dot across
    val nearest = if (distance == 0.0) 0.0 else (-(radial dot across) / distance).coerceIn(0.0, length)
    return listOf(0.0, nearest, length).all { abs(wall.signedDistance(line.point(it))) <= within }
}

/** Where a curve stops: at its parameter [t], at [vertex], which lies [off] the curve. */
private class Stop(val t: Double, val vertex: Vertex, val off: Double)

/**
 * [stops] in the curve's order, one for each place on it: two whose points on the curve lie no further apart than
 * either vertex lies off it are one place, which the vertex nearer the curve stops it at. A file's loose vertex is
 * reached as far off as its edge strays, and one a few microns along an edge from where the curve crosses it is
 * reached at the crossing too; a piece of the curve between the two would end that far from where it runs.
 */
private fun oncePerPlace(curve: Curve, stops: List<Stop>): List<Stop> = stops.fold(emptyList()) { kept, stop ->
    val last = kept.lastOrNull()
    when {
        last == null || last.vertex == stop.vertex -> kept + stop
        curve.point(last.t).distanceTo(curve.point(stop.t)) > maxOf(last.off, stop.off) -> kept + stop
        stop.off < last.off -> kept.dropLast(1) + stop
        else -> kept
    }
}

/** Where the two ends of a traced [curve] that does not close lie in [face] and in [other]. */
private fun endsSaid(curve: Curve, face: Face, other: Face, tolerance: Tolerance): String {
    val ends = (curve as? IntersectionCurve)?.takeIf { it.period == null }?.let { listOf(it.knots.first(), it.knots.last()) }.orEmpty()
        .map(curve::point)
    if (ends.isEmpty()) return ""
    return listOf(face, other).joinToString(prefix = ", its ends ") { at ->
        "${ends.joinToString(" and ") { lies(at.locate(it, tolerance)) }} ${at.name}"
    }
}

/**
 * Where an open traced [curve] that leaves [at] at [t] ends beside it again, by the end's parameter and how far off it
 * lies: an end the curve comes back to from further off, carried on [past] a face's border, no further off than the curve may
 * pass the point and stop there ([held]). A spring's wire seated on a screw's shank dips into the shank along the line
 * it touches on, and the curve where the two meet leaves the wire's end corner, crosses its seam and comes back to end a
 * few microns from the corner, past the wire's end, whose edge only touches the shank: stopped only where it left, its
 * last piece cut nothing.
 */
private fun endsBeside(curve: Curve, at: Vec3, t: Double, held: (Vec3) -> Double, past: (Vec3) -> Boolean): List<Pair<Double, Double>> {
    val traced = (curve as? IntersectionCurve)?.takeIf { it.period == null } ?: return emptyList()
    // The trace's own knots and points are read, as found: a point asked between them is settled anew.
    val points = traced.trace.points
    val knots = traced.knots.take(points.size)
    return listOf(0, points.lastIndex).filter { knots[it] != t }.mapNotNull { end ->
        val point = points[end]
        val off = point.distanceTo(at)
        val span = minOf(t, knots[end])..maxOf(t, knots[end])
        // A curve that runs on from the point to end beside it comes no further from it on the way than its end.
        val left = { points.indices.any { knots[it] in span && points[it].distanceTo(at) > off } }
        (knots[end] to off).takeIf { past(point) && left() && off <= held(point) }
    }
}

private fun lies(where: Containment): String = when (where) {
    Containment.INSIDE -> "inside"
    Containment.BOUNDARY -> "on the edge of"
    Containment.OUTSIDE -> "outside"
}

private fun endsAt(curve: Curve, vertex: Vertex, within: Double): List<Stop> {
    fun reaches(t: Double) = curve.point(t).distanceTo(vertex.position) <= within
    val ends = when (curve) {
        is TouchingBranch -> listOf(0.0, curve.span).filter(::reaches)
        is BSplineCurve -> listOf(curve.from, curve.to).takeIf { it.all(::reaches) }.orEmpty()
        else -> emptyList()
    }
    return ends.map { Stop(it, vertex, 0.0) }
}
