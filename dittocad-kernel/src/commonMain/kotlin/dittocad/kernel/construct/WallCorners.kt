package dittocad.kernel.construct

import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.edgesMeeting
import dittocad.kernel.topology.reachable

internal class WallCorners(private val thickness: Double, private val fit: Tolerance) {
    fun filled(wall: Body, corners: Collection<Vertex>, beside: (Face) -> Set<Face> = wall::facesBeside): Body {
        val gone = mutableSetOf<Face>()
        for (corner in corners) {
            val p = corner.position
            val seeds = wall.edgesMeeting(Aabb(p, p), fit.linear).filter {
                it.startVertex.position.distanceTo(p) <= fit.linear || it.endVertex.position.distanceTo(p) <= fit.linear
            }
            for (seed in seeds.flatMap(wall::facesOn).distinct()) {
                if (seed !in gone) gone.addAll(enclosed(seed, p, beside))
            }
        }
        return if (gone.isEmpty()) wall else carriedBody(wall, gone.associateWith { emptyList() }, emptyList())
    }

    // The ends of adjacent edge fills can enclose a void entirely inside the wall at their common corner.
    private fun enclosed(seed: Face, p: Vec3, beside: (Face) -> Set<Face>): List<Face> {
        fun inside(face: Face) = face.extent.corners.all { it.distanceTo(p) < thickness - fit.linear }
        if (!inside(seed)) return emptyList()
        val piece = reachable(seed) { if (inside(it)) beside(it).toList() else emptyList() }
        return if (piece.all(::inside) && MassProperties.of(Body(piece)).volume < 0.0) piece else emptyList()
    }
}
