package dittocad.model.evaluation

import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.PartId

/**
 * The point of [edge] itself, of [body] among [bodies] of part [part], nearest [point], named by the two faces it parts
 * and how far along it is; null where it parts other than two faces or is not there. Where the edge picked is known it is
 * named so, not found again by a point: a point at a corner is as near every edge meeting there, which named another.
 */
fun edgePointOn(part: PartId, body: BodyId, edge: Edge, point: Vec3, bodies: Map<BodyId, Body>): Anchor.OnEdge? {
    val found = bodies[body] ?: return null
    val own = found.edges.firstOrNull { it == edge } ?: return null
    val faces = found.facesOn(own).map { linkTo(body, it.name) }.distinct().takeIf { it.size == PARTED } ?: return null
    val at = own.curve.point(own.parameterOf(point))
    return Anchor.OnEdge(part, faces, (own.parameterOf(point) - own.start) / (own.end - own.start), listOf(at.x, at.y, at.z))
}
