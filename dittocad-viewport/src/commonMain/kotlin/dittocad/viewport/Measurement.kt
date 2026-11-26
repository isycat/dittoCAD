package dittocad.viewport

import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate

/** The nearest face a ray meets on exact geometry, independent of how the face is meshed. */
fun pickExact(scene: Scene, ray: Ray, tolerance: Tolerance = Tolerance.DEFAULT): FaceKey? {
    val line = Line(ray.origin, ray.direction)
    // The bodies after the scene's own are met where they stand, the ray gone back there ([Scene.afterSeen]).
    val back = scene.afterSeen?.inverse()
    val afterLine = back?.let { Line(it.point(ray.origin), it.direction(ray.direction)) } ?: line
    return scene.bodies.withIndex().flatMap { (at, body) ->
        val along = if (scene.isAfter(at)) afterLine else line
        val reach = along.origin.distanceTo(body.body.bounds.center) + body.body.bounds.size.length
        body.body.faces.mapNotNull { face -> nearestHit(face, along, reach, tolerance)?.let { it to FaceKey(body.id, face) } }
    }.minByOrNull { it.first }?.second
}

/** How far along [line] it first meets [face], or null if it misses. */
private fun nearestHit(face: Face, line: Line, reach: Double, tolerance: Tolerance): Double? =
    curveSurfaceContact(line, 0.0, reach, face.surface, tolerance).parameters
        .filter { t -> face.locate(line.point(t), tolerance) != Containment.OUTSIDE }
        .minOrNull()

/**
 * The least distance between two bodies, measured between their display meshes: within the meshes' chord tolerance
 * of the exact distance, and labelled as such. Returns the distance and the two nearest points, from [a] to [b].
 */
fun meshClearance(a: BodyMesh, b: BodyMesh): Triple<Double, Vec3, Vec3> {
    val forward = nearestPair(a, b)
    val backward = nearestPair(b, a)
    return if (forward.first <= backward.first) forward else Triple(backward.first, backward.third, backward.second)
}

/** The vertex of [from] nearest any triangle of [to], with the point it is nearest. */
private fun nearestPair(from: BodyMesh, to: BodyMesh): Triple<Double, Vec3, Vec3> = nearestPair(from.faces, to.faces)

private fun nearestPair(from: List<FaceMesh>, to: List<FaceMesh>): Triple<Double, Vec3, Vec3> {
    val triangles = to.flatMap { face ->
        (face.triangles.indices step 3).map { t ->
            Triple(face.positions[face.triangles[t]], face.positions[face.triangles[t + 1]], face.positions[face.triangles[t + 2]])
        }
    }
    return from.asSequence().flatMap { it.positions }.map { point ->
        val closest = triangles.map { (a, b, c) -> closestOnTriangle(point, a, b, c) }.minBy { it.distanceTo(point) }
        Triple(point.distanceTo(closest), point, closest)
    }.minBy { it.first }
}

/** The point of triangle (a, b, c) nearest [p]: its projection onto the plane when that falls inside, else the nearest edge point. */
internal fun closestOnTriangle(p: Vec3, a: Vec3, b: Vec3, c: Vec3): Vec3 {
    val normal = (b - a) cross (c - a)
    val area = normal dot normal
    if (area > 0.0) {
        val projected = p - normal * (((p - a) dot normal) / area)
        val inside = listOf(a to b, b to c, c to a).all { (from, to) -> ((to - from) cross (projected - from)) dot normal >= 0.0 }
        if (inside) return projected
    }
    return listOf(closestOnSegment(p, a, b), closestOnSegment(p, b, c), closestOnSegment(p, c, a)).minBy { it.distanceTo(p) }
}

internal fun closestOnSegment(p: Vec3, a: Vec3, b: Vec3): Vec3 {
    val along = b - a
    val length = along dot along
    if (length == 0.0) return a
    return a + along * (((p - a) dot along) / length).coerceIn(0.0, 1.0)
}

/**
 * The least distance between two faces, from a point of [a] to a point of [b]. With [exact] it is found on the faces'
 * exact geometry: from the nearest pair of their display meshes, points are moved in turn to the nearest point of each
 * face's surface, edges or corners until they settle, both on their faces, no farther apart than the meshes allow.
 * Without, no such pair settled and it is the meshes' distance, within their chord tolerance of the exact one.
 */
data class Nearest(val distance: Double, val from: Vec3, val to: Vec3, val exact: Boolean)

/** The [Nearest] points of the faces [a] and [b] meshes, which are within [meshTolerance] of them. */
fun nearestOf(a: FaceMesh, b: FaceMesh, meshTolerance: Double, tolerance: Tolerance = Tolerance.DEFAULT): Nearest {
    val forward = nearestPair(listOf(a), listOf(b))
    val backward = nearestPair(listOf(b), listOf(a))
    val (meshed, from, to) = if (forward.first <= backward.first) forward else Triple(backward.first, backward.third, backward.second)
    val settled = placesOn(a.face, from).flatMap { onA -> placesOn(b.face, to).mapNotNull { onB -> settle(onA, onB, from) } }
        .filter { (p, q) -> on(a.face, p, tolerance) && on(b.face, q, tolerance) && p.distanceTo(q) <= meshed + 2 * meshTolerance }
        .minByOrNull { (p, q) -> p.distanceTo(q) }
    return settled?.let { (p, q) -> Nearest(p.distanceTo(q), p, q, exact = true) } ?: Nearest(meshed, from, to, exact = false)
}

/**
 * Where on [face] a nearest point near [near] may lie, each as the nearest point of it to a point: inside, on its
 * surface; on its boundary, on one of its two edges nearest [near]; at a corner, its corner nearest [near].
 */
internal fun placesOn(face: Face, near: Vec3): List<(Vec3) -> Vec3> {
    val surface = face.surface
    val edges = face.edges.distinct().sortedBy { footOn(it)(near).distanceTo(near) }.take(EDGES_TRIED).map(::footOn)
    val corner = face.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }.minByOrNull { it.distanceTo(near) }
    return listOf<(Vec3) -> Vec3>({ surface.point(surface.parameters(it)) }) + edges + listOfNotNull(corner?.let { c -> { _: Vec3 -> c } })
}

private fun footOn(edge: Edge): (Vec3) -> Vec3 = { edge.curve.point(edge.curve.parameter(it)) }

/** The pair [onA] and [onB] settle on, each the nearest point to the other, from [start]; null where they do not settle. */
internal fun settle(onA: (Vec3) -> Vec3, onB: (Vec3) -> Vec3, start: Vec3): Pair<Vec3, Vec3>? {
    var p = onA(start)
    var q = onB(p)
    repeat(SETTLE_STEPS) {
        val nextP = onA(q)
        val nextQ = onB(nextP)
        val moved = nextP.distanceTo(p) + nextQ.distanceTo(q)
        p = nextP
        q = nextQ
        if (moved <= SETTLED) return p to q
    }
    return null
}

/** Whether [point] lies on [face]: on its surface and not outside its bounds. */
internal fun on(face: Face, point: Vec3, tolerance: Tolerance): Boolean =
    kotlin.math.abs(face.surface.signedDistance(point)) <= tolerance.linear && face.locate(point, tolerance) != Containment.OUTSIDE

// A face's two nearest edges are tried, enough for a corner where two meet; points moved less than this, in
// millimetres, in a step have settled, which alternating nearest points do in a few steps where they are not tangent.
private const val EDGES_TRIED = 2
private const val SETTLED = 1e-11
private const val SETTLE_STEPS = 200
