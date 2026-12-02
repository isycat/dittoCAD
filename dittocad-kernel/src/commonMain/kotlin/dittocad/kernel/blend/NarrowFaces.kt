package dittocad.kernel.blend

import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face

/**
 * The faces of [body] that fillets of [radius] on two of [edges], one along either side, leave nothing of: flat strips
 * between two straight concave edges, each between planes, whose contacts on the strip pass each other, as the narrow
 * root between two of a rack's teeth. A ball that large rests on the faces beyond both edges, clear of the strip.
 */
internal fun narrowFaces(body: Body, edges: List<Edge>, radius: Double, tolerance: Tolerance): Set<Face> {
    val sweeps = edges.filter { it.curve is Line }.mapNotNull { edge ->
        val uses = body.usesOf[edge].orEmpty().takeIf { uses -> uses.size == 2 && uses.all { it.first.surface is Plane } }
        val forward = uses?.singleOrNull { it.second.forward }?.first
        val backward = uses?.singleOrNull { !it.second.forward }?.first
        if (forward == null || backward == null) return@mapNotNull null
        tried { Sweep(edge, forward, backward, Section.Round(radius), tolerance) }?.takeUnless { it.convex }
    }
    return sweeps.flatMap { sweep -> listOf(sweep.forward, sweep.backward).map { it to sweep } }
        .groupBy({ it.first }, { it.second })
        .filter { (face, along) -> along.size == 2 && passing(face, along[0], along[1], tolerance) }
        .keys
}

/** Whether the contacts on [face] of [a] and [b], blends of its edges on either side of it, pass each other. */
private fun passing(face: Face, a: Sweep, b: Sweep, tolerance: Tolerance): Boolean {
    if ((a.direction cross b.direction).length > tolerance.angular) return false
    val width = (b.edge.startVertex.position - a.edge.startVertex.position) dot a.into(face)
    return width > 0.0 && a.setbackOn(face) + b.setbackOn(face) > width + tolerance.linear
}

/** The two faces beyond [face], each across one of the two of [edges] along it. */
internal fun beside(body: Body, face: Face, edges: List<Edge>): List<Face> =
    edges.filter { edge -> face in body.facesOn(edge) }.flatMap { edge -> body.facesOn(edge).filter { it !== face } }
