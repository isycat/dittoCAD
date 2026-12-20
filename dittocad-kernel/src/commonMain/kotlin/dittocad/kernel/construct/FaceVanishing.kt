package dittocad.kernel.construct

import dittocad.kernel.boolean.BoundaryChanges
import dittocad.kernel.boolean.Simplifier
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.bending
import dittocad.kernel.geometry.isFlat
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.over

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
        val picked = body.faceNamed(face)?.takeIf { narrows(body, it, worked) && !patched(body, it, worked) && plain(it) } ?: return null
        val deleted = Heals.deleteFaces(body, setOf(face), tolerance).orNull() ?: return null
        // Faces the delete ran on till they meet on one surface are one face again, as the face they were before it.
        val changes = BoundaryChanges(body)
        val healed = Body(Simplifier(worked).run(deleted.faces, changes))
        val out = added(body, changes.edges, picked, worked)
        val beyond = out.isNotEmpty() && out.max() in worked.linear..distance + worked.linear
        return healed.takeIf { beyond && healed.properties.volume > body.properties.volume }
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
