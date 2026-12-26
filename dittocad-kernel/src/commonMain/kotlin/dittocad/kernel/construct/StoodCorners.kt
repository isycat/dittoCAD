package dittocad.kernel.construct

import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

/**
 * The corners faces of [body] that close, [shut], had with the faces round them. Three of those faces that keep their
 * surfaces ([moved]) meet there still, so the corner they have once the face between them is gone is known and not
 * searched for: where they only touch, as a chamfer's cone, the end it stands on and the flat that just touches their
 * circle do, steps towards where they meet stop anywhere along that way, or find nothing.
 */
internal class StoodCorners(body: Body, shut: Set<Face>, private val moved: (Face) -> Surface, private val tolerance: Tolerance) {
    private val metAt: List<Pair<Vec3, Set<FaceName>>> by lazy {
        shut.flatMap { it.edges }.flatMapTo(LinkedHashSet()) { listOf(it.startVertex, it.endVertex) }
            .map { corner -> corner.position to body.facesAt.getValue(corner).mapTo(LinkedHashSet()) { it.name } }
    }

    /** The corner [three] had, the nearest to [near] of several; null where they had none. */
    fun of(three: List<Face>, near: Vec3): Vec3? {
        val names = three.map { it.name }
        return metAt.filter { (at, met) -> met.containsAll(names) && three.all { abs(moved(it).signedDistance(at)) <= tolerance.linear } }
            .map { it.first }
            .minByOrNull { it.distanceTo(near) }
    }

    /** Whether [three] faces at [corner] had a corner of their own. */
    fun had(corner: Vertex, three: List<Face>): Boolean = of(three, corner.position) != null
}
