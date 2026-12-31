package dittocad.kernel.construct

import dittocad.kernel.boolean.BoundaryChanges
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.bending
import dittocad.kernel.geometry.isFlat
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.over
import kotlin.math.max
import kotlin.math.sqrt

/**
 * A face pulled out past where the faces round it meet: it no longer bounds the solid, which ends where those faces
 * meet, as a groove's round floor pulled out past its radius closes the groove. The solid is the one the face's delete
 * makes ([Heals]) where all that the delete adds lies between the face and where the pull takes it.
 */
internal object FaceVanishing {
    /**
     * [body] with [face] pulled out [distance], where the pull takes it past every point its delete adds and the face is
     * [plain]; null elsewhere.
     */
    fun moved(body: Body, face: FaceName, distance: Double, tolerance: Tolerance, plain: (Face) -> Boolean): Body? {
        if (distance <= 0.0) return null
        val worked = tolerance.over(body)
        val picked = body.faceNamed(face)?.takeIf {
            canVanish(body, it, distance, worked) && !patched(body, it, worked) && plain(it)
        } ?: return null
        return healed(body, picked, distance, tolerance, worked)
    }

    @Suppress("ReturnCount")
    fun strip(body: Body, picked: Face, distance: Double, tolerance: Tolerance): Body? {
        val surface = picked.surface as? BSplineSurface ?: return null
        val worked = tolerance.over(body)
        if (distance <= worked.linear) return null
        val walls = stripWalls(body, picked) ?: return null
        val pull = StripPull(walls, if (picked.forward) distance else -distance, worked.linear)
        if (!pull.clears(surface)) return null
        if (Rounds.roundOf(body, picked.name, worked) != null || ChamferMoves.isolatedOf(body, picked.name, tolerance) != null) return null
        val made = healed(body, picked, distance, tolerance, worked) ?: return null
        val left = made.faceNamed(walls.first().name) ?: return null
        val right = made.faceNamed(walls.last().name) ?: return null
        return made.takeIf { left.edges.any { edge -> right in made.facesOn(edge) && body.facesOn(edge).isEmpty() } }
    }

    private fun healed(body: Body, picked: Face, distance: Double, tolerance: Tolerance, worked: Tolerance): Body? {
        val face = picked.name
        val deleted = withRoundTries { it.deleted(body, face, tolerance) } ?: return null
        // Faces the delete ran on till they meet on one surface are one face again, as the face they were before it.
        val changes = BoundaryChanges(body)
        val simplified = Simplifier(worked).run(deleted.faces, changes)
        val healed = if (simplified.size == deleted.faces.size && simplified.indices.all { simplified[it] === deleted.faces[it] }) {
            deleted
        } else {
            Body(simplified)
        }
        val out = added(body, changes.edges, picked, worked)
        val beyond = out.isNotEmpty() && out.max() in worked.linear..distance + worked.linear
        return healed.takeIf { beyond && MassProperties.taken(healed, body, picked.bounds) > 0.0 }
    }

    /**
     * Whether pulled out [picked] narrows anywhere, as it must to close: it bends round toward where it goes, as a
     * groove's floor does, or some face beside it leans over it where they meet. A flat face whose neighbours all stand
     * square to it or lean away only widens however far it goes, and its delete is never asked.
     */
    private fun narrows(body: Body, picked: Face, tolerance: Tolerance): Boolean {
        val middle = picked.edges.first().midpoint
        val outward = if (picked.forward) 1.0 else -1.0
        if (picked.surface.bending(middle).sharpest * outward < -tolerance.angular) return true
        return picked.edges.any { edge ->
            val own = picked.normalAtMiddleOf(edge)
            body.facesOf[edge].orEmpty().any { it !== picked && it.normalAtMiddleOf(edge) dot own > tolerance.angular }
        }
    }

    /**
     * Whether [picked] or a face beside it is a file's curved patch: run on past its edges it bends only as the patch's
     * own spans happen to, and the faces round it would close elsewhere than where another program closes them. A flat
     * patch runs on as its plane does.
     */
    private fun patched(body: Body, picked: Face, tolerance: Tolerance): Boolean =
        (body.facesBeside(picked) + picked).any { it.surface is BSplineSurface && !it.surface.isFlat(tolerance) }

    private fun canVanish(body: Body, picked: Face, distance: Double, tolerance: Tolerance): Boolean =
        narrows(body, picked, tolerance) && canCloseWithin(body, picked, distance, tolerance)

    /**
     * Whether [picked] is not geometrically proven to stay open past [distance]: rejects convex planar faces whose
     * neighbour half-spaces still enclose an interior point at [distance], flat tips short of a bounding cone's apex,
     * and concave cylinders or spheres with non-leaning planar walls whose radius exceeds [distance].
     */
    private fun canCloseWithin(body: Body, picked: Face, distance: Double, tolerance: Tolerance): Boolean {
        val reach = distance + tolerance.linear * 2.0
        return when (val surface = picked.surface) {
            is Plane -> planarCanClose(body, picked, surface, reach, tolerance)
            is Cylinder ->
                picked.forward || distance >= surface.radius - tolerance.linear * 2.0 ||
                    hasLeaningCylinderNeighbour(body, picked, surface, tolerance)
            is Sphere ->
                picked.forward || distance >= surface.radius - tolerance.linear * 2.0 ||
                    hasLeaningSphereNeighbour(body, picked, surface, tolerance)
            else -> true
        }
    }

    private class OffsetPlane(val plane: Plane, val normal: Vec3, val reach: Double, val tolerance: Tolerance)

    private fun planarCanClose(body: Body, picked: Face, plane: Plane, reach: Double, tolerance: Tolerance): Boolean {
        val loop = picked.loops.singleOrNull() ?: return true
        val normal = picked.normalAt(picked.edges.first().midpoint)
        val beside = loop.coedges.mapNotNull { co -> body.facesOn(co.edge).singleOrNull { it !== picked }?.let { co to it } }
        val offset = OffsetPlane(plane, normal, reach, tolerance)
        return when {
            beside.size != loop.coedges.size -> true
            beside.all { it.second.surface is Cone } -> coneTipCanClose(picked, beside.map { it.second }, offset)
            else -> convexPlanarWalls(beside, normal, tolerance)?.let { !hasInteriorPointAt(picked, it, offset) } ?: true
        }
    }

    private fun coneTipCanClose(picked: Face, walls: List<Face>, offset: OffsetPlane): Boolean {
        val first = walls.first()
        val cone = first.surface as Cone
        val sameConvexCone = first.forward && walls.all { it.forward && it.surface == cone }
        val point = picked.interiorPoints().firstOrNull()?.takeIf { sameConvexCone }?.let { it + offset.normal * offset.reach }
            ?: return true
        val radiusAt = cone.radius + ((point - cone.frame.origin) dot cone.frame.z) * cone.slope
        return radiusAt <= offset.tolerance.linear || cone.signedDistance(point) >= -offset.tolerance.linear
    }

    private fun convexPlanarWalls(beside: List<Pair<Coedge, Face>>, normal: Vec3, tolerance: Tolerance): List<Pair<Vec3, Vec3>>? =
        beside.mapNotNull { (co, wall) -> convexPlanarWall(co, wall, normal, tolerance) }.takeIf { it.size == beside.size }

    private fun convexPlanarWall(co: Coedge, wall: Face, normal: Vec3, tolerance: Tolerance): Pair<Vec3, Vec3>? {
        if (wall.surface !is Plane) return null
        val delta = co.endVertex.position - co.startVertex.position
        if (delta.length <= tolerance.linear) return null
        val mid = co.edge.midpoint
        val wallNormal = wall.normalAt(mid)
        return (mid to wallNormal).takeIf { (wallNormal dot (normal cross delta.normalized())) <= tolerance.angular }
    }

    private fun hasInteriorPointAt(picked: Face, walls: List<Pair<Vec3, Vec3>>, offset: OffsetPlane): Boolean {
        val tol = offset.tolerance.linear
        val insideAll = { p: Vec3 -> walls.all { (q, wn) -> ((p - q) dot wn) < -tol } }
        val seed = picked.interiorPoints().firstOrNull()
        if (seed != null && insideAll(seed + offset.normal * offset.reach)) return true
        val origin = offset.plane.frame.origin + offset.normal * offset.reach
        val u = offset.plane.frame.x
        val v = offset.plane.frame.y
        val clipped = walls.fold(initialClipSquare(picked, walls, offset, origin)) { poly, (q, wn) ->
            clipPolygon(poly, Vec2(wn dot u, wn dot v), ((origin - q) dot wn) + tol)
        }
        val minVerts = 3
        if (clipped.size < minVerts) return false
        val centroid = clipped.fold(Vec2(0.0, 0.0)) { acc, p -> Vec2(acc.x + p.x, acc.y + p.y) }
        val inv = 1.0 / clipped.size
        return insideAll(origin + u * (centroid.x * inv) + v * (centroid.y * inv))
    }

    private fun initialClipSquare(picked: Face, walls: List<Pair<Vec3, Vec3>>, offset: OffsetPlane, origin: Vec3): List<Vec2> {
        val u = offset.plane.frame.x
        val v = offset.plane.frame.y
        val verts = picked.edges.flatMap { listOf(it.startVertex.position, it.endVertex.position) }
        val xs = verts.map { (it - origin) dot u }
        val ys = verts.map { (it - origin) dot v }
        val floor = offset.tolerance.angular * offset.tolerance.angular
        val outwardTan = walls.maxOfOrNull { (_, wn) ->
            val c = wn dot offset.normal
            if (c < 0.0) (-c) / sqrt(max(1.0 - c * c, floor)) else 0.0
        } ?: 0.0
        val pad = picked.bounds.size.length + offset.reach * (outwardTan + 1.0)
        val x0 = xs.min() - pad
        val x1 = xs.max() + pad
        val y0 = ys.min() - pad
        val y1 = ys.max() + pad
        return listOf(Vec2(x0, y0), Vec2(x1, y0), Vec2(x1, y1), Vec2(x0, y1))
    }

    private fun clipPolygon(poly: List<Vec2>, normal2: Vec2, offset: Double): List<Vec2> {
        if (poly.isEmpty()) return emptyList()
        val eval = { p: Vec2 -> p.x * normal2.x + p.y * normal2.y + offset }
        val out = ArrayList<Vec2>(poly.size + 1)
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            val da = eval(a)
            val db = eval(b)
            if (da <= 0.0) out += a
            if ((da <= 0.0) != (db <= 0.0)) {
                val t = da / (da - db)
                out += Vec2(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
            }
        }
        return out
    }

    private fun hasLeaningCylinderNeighbour(body: Body, picked: Face, cylinder: Cylinder, tolerance: Tolerance): Boolean =
        picked.edges.any { edge ->
            val wall = body.facesOn(edge).singleOrNull { it !== picked }
            val plane = wall?.surface as? Plane
            when {
                wall == null || plane == null -> true
                edge.curve is Line -> (wall.normalAtMiddleOf(edge) dot picked.normalAtMiddleOf(edge)) > tolerance.angular
                else -> (plane.frame.z cross cylinder.frame.z).length > tolerance.angular
            }
        }

    private fun hasLeaningSphereNeighbour(body: Body, picked: Face, sphere: Sphere, tolerance: Tolerance): Boolean =
        picked.edges.any { edge ->
            val wall = body.facesOn(edge).singleOrNull { it !== picked }
            val mid = edge.midpoint
            wall == null || wall.surface !is Plane ||
                (wall.normalAt(mid) dot (sphere.frame.origin - mid)) > tolerance.angular * sphere.radius
        }

    /**
     * How far out of [picked] each point lies that [edges] hold on the boundary and [body] did not: the corners that
     * [body] had not, and the middles of its edges that are no edge of [body].
     */
    internal fun added(
        body: Body,
        edges: Set<Edge>,
        picked: Face,
        tolerance: Tolerance,
        meeting: (Aabb, Double) -> List<Edge> = body::edgesMeeting,
    ): List<Double> {
        val gap = tolerance.linear
        val vertices = edges.flatMapTo(linkedSetOf()) { listOf(it.startVertex, it.endVertex) }
        val corners = vertices.filter { body.edgesEnding(it).isEmpty() }.map { it.position }.filter { p ->
            meeting(Aabb(p, p), gap + body.fit).none { edge ->
                edge.startVertex.position.distanceTo(p) <= gap || edge.endVertex.position.distanceTo(p) <= gap
            }
        }
        val middles = edges.map { it.midpoint }.filter { p ->
            meeting(Aabb(p, p), gap).none { it.midpoint.distanceTo(p) <= gap }
        }
        val outward = if (picked.forward) 1.0 else -1.0
        return (corners + middles).map { outward * picked.surface.signedDistance(it) }
    }
}
