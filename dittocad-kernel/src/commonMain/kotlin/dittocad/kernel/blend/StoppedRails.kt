package dittocad.kernel.blend

import dittocad.kernel.construct.SurfaceMove
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

// Where a ball leaves the rim of its race the two flat ends turn with the contacts.
internal fun Body.shortWedge(edge: Edge, radius: Double, name: String, fit: Tolerance): Body? {
    val walls = facesOn(edge)
    if (walls.none { it.surface is Sphere } || walls.none { it.surface is Torus }) return null
    return stopsOf(edge, Section.Round(radius), name, fit)?.takeIf { it.short }?.wedge(name, fit)
}

internal class StoppedRails private constructor(
    private val moved: Map<Face, Face>,
    private val rails: Map<Edge, Edge>,
    override val railEnds: Map<Vertex, Vec3>,
) : SurfaceMove {
    val names = moved.keys.mapTo(LinkedHashSet()) { it.name }
    override val followOnly = true

    fun around(body: Body) = railEnds.keys.flatMapTo(LinkedHashSet()) { body.facesAt.getValue(it) }

    override fun surfaceOf(face: Face) = moved[face]?.surface ?: face.surface

    override fun distanceOf(face: Face): Double {
        val after = moved[face]?.surface as? Pipe ?: return 0.0
        return after.radius - (face.surface as Pipe).radius
    }

    override fun curveCarried(edge: Edge, a: Face, b: Face) = rails[edge]?.curve

    override fun smooth(edge: Edge, a: Face, b: Face, start: Vec3, end: Vec3) =
        rails[edge]?.curve ?: edge.curve.takeUnless { a in moved || b in moved }

    companion object {
        fun of(full: Body, band: Face, tool: Body): StoppedRails? {
            val faces = full.stoppedFaces(band) ?: return null
            val moved = faces.associateWith { was -> tool.moving(was) ?: return null }
            return matches(full, moved, tool)?.let { rails ->
                val ends = corners(rails) ?: return@let null
                val held = ends.all { (was, now) -> was.position == now.position || band.edges.any { it.otherVertex(was) != null } }
                StoppedRails(moved, rails, ends.mapValues { it.value.position }).takeIf { held }
            }
        }

        private fun Body.moving(was: Face): Face? = facesCalled(was.name).singleOrNull()?.takeIf {
            was.forward == it.forward && was.surface::class == it.surface::class
        }

        private fun corners(rails: Map<Edge, Edge>): Map<Vertex, Vertex>? {
            val ends = rails.keys.flatMap { listOf(it.startVertex, it.endVertex) }.distinct().associateWith { old ->
                val links = rails.filterKeys { it.otherVertex(old) != null }.values
                val first = links.first()
                val pair = listOf(first.startVertex, first.endVertex)
                pair.singleOrNull { end -> links.all { it.otherVertex(end) != null } } ?: return null
            }
            return ends.takeIf { ends.values.toSet().size == ends.size }
        }

        private fun Body.stoppedFaces(band: Face): List<Face>? {
            val pipe = band.surface as? Pipe ?: return null
            val contacts = band.edges.count { it.curve is ContactCurve }
            val stops = band.edges.count { it.curve is BSplineCurve }
            if (pipe.varies || band.forward || band.loops.size != 1) return null
            val whole = contacts == 2 && stops == 2 && band.edges.size == contacts + stops
            val ends = facesBeside(band).filter { it.surface is Plane }
            val capped = ends.all { it.loops.size == 1 && it.edges.size == contacts + 1 }
            return (ends + band).takeIf { whole && ends.size == stops && capped }
        }

        private fun Face.backs(wall: Face): Boolean {
            val first = surface
            val second = wall.surface
            val same = if (first is Sphere && second is Sphere) {
                first.frame.origin == second.frame.origin && first.radius == second.radius
            } else {
                first == second
            }
            return forward != wall.forward && same
        }

        // A wall can be split at the rim. Its surface still identifies which side of the tool it touches.
        private fun matches(full: Body, moved: Map<Face, Face>, tool: Body): Map<Edge, Edge>? {
            val edges = moved.keys.flatMap { it.edges }.distinct()
            val next = moved.values.flatMap { it.edges }.distinct()
            val pairs = edges.associateWith { edge ->
                val sides = full.facesOn(edge)
                next.singleOrNull { candidate ->
                    val others = tool.facesOn(candidate)
                    val matches = sides.all { side ->
                        val after = moved[side]
                        if (after != null) after in others else others.any { it.backs(side) }
                    }
                    matches && sides.size == 2 && candidate.curve::class == edge.curve::class
                } ?: return null
            }
            return pairs.takeIf { pairs.values.toSet().size == edges.size && next.size == edges.size }
        }
    }
}
