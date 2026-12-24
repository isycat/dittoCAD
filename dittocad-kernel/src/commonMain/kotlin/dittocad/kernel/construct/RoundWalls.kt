package dittocad.kernel.construct

import dittocad.kernel.blend.WholeRound
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.math.sign

/**
 * The round walls a flat [face] of [body] meets at an angle, leaning over what it sweeps moved [distance] along its
 * normal: run on as they lie, they end its sweep before its own outline does.
 */
internal class RoundWalls(private val body: Body, private val face: Face, private val distance: Double, private val fit: Tolerance) {
    /** [slab], what the face sweeps straight along its normal, less what of it lies past those walls; null where there are none. */
    fun trimmed(slab: Body): Body? = face.edges.mapNotNull { edge -> past(edge, slab) }.takeIf { it.isNotEmpty() }
        ?.fold(slab) { left, past -> Booleans.subtract(left, past, fit).orFail() }
        ?.takeUnless { it.isEmpty }

    /**
     * What lies past the wall beside [edge], as far beside the edge as the face goes; null where the wall does not lean over
     * the sweep. A face pulled out leans under a wall it falls off to, one pushed in goes down under one that stands on it.
     */
    private fun past(edge: Edge, slab: Body): Body? {
        val wall = body.facesOn(edge).singleOrNull { it !== face } ?: return null
        val round = wall.surface as? Cylinder ?: return null
        val at = edge.midpoint
        val use = face.loops.flatMap { it.coedges }.first { it.edge === edge }
        val along = (use.endVertex.position - use.startVertex.position).normalized()
        val out = (along cross face.normalAt(at)).normalized()
        val way = sign(distance)
        val (off, over) = (wall.normalAt(at) dot out) * way to (wall.normalAt(at) dot face.normalAt(at))
        if (minOf(off, over) <= fit.angular || smoothAlong(edge, face, wall, fit)) return null
        val within = wall.forward == (distance < 0.0)
        val span = (round.radius + abs(distance)) * 2
        val size = Vec3(edge.startVertex.position.distanceTo(edge.endVertex.position) + span, span * 2, span * 2)
        val across = out cross along
        val centre = round.frame.origin + round.frame.z * ((at - round.frame.origin) dot round.frame.z)
        val corner = centre - along * (size.x / 2) - across * span - out * (if (within) span else 0.0)
        val block = Solids.box(size, "past", Frame(corner, along, across), fit).orFail()
        val whole = WholeRound.solid(round, slab, "past", fit)
        return (if (within) Booleans.intersect(block, whole, fit) else Booleans.subtract(block, whole, fit)).orFail()
    }
}
