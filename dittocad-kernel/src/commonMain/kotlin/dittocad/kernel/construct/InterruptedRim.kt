package dittocad.kernel.construct

import dittocad.kernel.blend.Section
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs
import kotlin.math.hypot

// Two pieces of one uninterrupted turning surface share a pair of generating lines.
class InterruptedRim private constructor(private val rim: RimStrips, private val moved: Body, private val distance: Double) {
    companion object {
        fun closed(before: Body, after: Body, picked: Face, distance: Double, fit: Tolerance): InterruptedRim? {
            val rim = RimStrips.of(before, picked, fit) ?: return null
            val cap = after.facesAnswering(rim.flat.name).singleOrNull() ?: return null
            return if (rim.closed(after, cap, distance)) InterruptedRim(rim, after, distance) else null
        }

        internal fun trim(body: Body, edges: List<Edge>, section: Section, name: String, fit: Tolerance): Body? {
            if (edges.size <= 1 || edges.any { it.curve !is Circle }) return null
            val face = body.facesOn(edges.first()).singleOrNull { it.surface is Cone } ?: return null
            return RimStrips.of(body, face, fit)?.takeIf { it.selected(edges) }?.cut(section, name)
        }
    }

    fun supports(body: Body, wall: FaceName) = wall == rim.parts.first().cylinder.name && body === moved

    fun rounded(body: Body, wall: FaceName, radius: Double, name: String): Body? =
        if (supports(body, wall)) rim.cut(Section.Round(radius), name, distance) else null
}

internal class RimStrip(
    val face: Face,
    val cylinder: Face,
    end: Pair<Face, Coedge>,
    val beside: Face,
    val seams: Set<Edge>,
    val profile: Map<Edge, Face>,
) {
    val flat = end.first
    val cap = end.second
    val circle = cap.edge.curve as Circle
    val radius = (cylinder.surface as Cylinder).radius

    // Walk the interrupted boundary in its original direction, starting just past the cap and its first seam.
    val contour: List<Coedge>
        get() {
            val uses = face.loops.single().coedges
            val start = uses.indexOf(cap) + 2
            return List(profile.size) { uses[(start + it) % uses.size] }
        }
}

internal class RimStrips private constructor(val source: Body, val parts: List<RimStrip>, val fit: Tolerance) {
    companion object {
        fun of(body: Body, face: Face, fit: Tolerance, adjacent: (Edge) -> List<Face> = body::facesOn): RimStrips? {
            val cone = face.surface as? Cone ?: return null
            if (abs(cone.slope) <= fit.angular) return null
            val reader = Reader(cone, fit, adjacent)
            return paired(body, fit, reader, face)
        }

        private fun paired(body: Body, fit: Tolerance, reader: Reader, face: Face): RimStrips? {
            val first = reader.strip(face) ?: return null
            return reader.strip(first.beside)?.takeIf { other ->
                other.beside === face && other.flat === first.flat && other.seams == first.seams && other.radius == first.radius
            }?.let { RimStrips(body, listOf(first, it), fit) }
        }
    }

    private class Reader(val cone: Cone, val fit: Tolerance, val adjacent: (Edge) -> List<Face>) {
        fun strip(face: Face): RimStrip? {
            if (!face.forward || face.loops.size != 1) return null
            val raised = face.edges.associateWith { edge -> adjacent(edge).singleOrNull { it !== face } ?: return null }
            val cap = face.loops.single().coedges.singleOrNull { it.edge.curve is Circle && raised[it.edge]?.surface is Plane }
            return cap?.let { strip(face, raised, it) }
        }

        private fun strip(face: Face, raised: Map<Edge, Face>, cap: Coedge): RimStrip? {
            val ends = raised.filterValues { it.surface is Cone }
            if (ends.size != 2 || ends.keys.any { it.curve !is Line }) return null
            val beside = ends.values.distinct().singleOrNull() ?: return null
            val profile = raised - cap.edge - ends.keys
            val flat = raised.getValue(cap.edge)
            return ring(profile)?.let { RimStrip(face, it, flat to cap, beside, ends.keys, profile) }?.takeIf(::consistent)
        }

        private fun consistent(strip: RimStrip): Boolean {
            val plane = strip.flat.surface as Plane
            return (plane.frame.z cross cone.frame.z).length <= fit.angular &&
                cone.frame.offAxis(strip.circle.frame.origin) <= fit.linear &&
                strip.beside.surface.coincidesWith(cone, fit, strip.cap.edge.midpoint) &&
                strip.contour.all { it.edge in strip.profile }
        }

        private fun ring(profile: Map<Edge, Face>): Face? {
            val owner = profile.filterKeys { it.curve is Circle }.values.distinct().singleOrNull() ?: return null
            val wall = owner.surface as? Cylinder ?: return null
            val axial = (cone.frame.z cross wall.frame.z).length <= fit.angular
            return owner.takeIf { it.forward && axial && cone.frame.offAxis(wall.frame.origin) <= fit.linear }
        }
    }

    val flat = parts.first().flat
    val cone = parts.first().face.surface as Cone

    fun selected(edges: List<Edge>): Boolean {
        val first = parts.first()
        return edges.toSet() == first.profile.filterValues { it === first.cylinder }.keys
    }

    fun closed(after: Body, cap: Face, distance: Double): Boolean {
        val strip = parts.first()
        val travel = (strip.radius - strip.circle.radius) / hypot(1.0, cone.slope)
        if (!distance.isFinite() || distance + fit.linear < travel) return false
        if (cap.surface !is Plane || !cap.surface.coincidesWith(flat.surface, fit, strip.cap.edge.midpoint)) return false
        val gone = parts.all { after.facesAnswering(it.face.name).isEmpty() }
        return gone || parts.all { detached(it, after, distance) }
    }

    // When the offset survives beyond the cap its former meeting with the shaft is still gone.
    private fun detached(strip: RimStrip, after: Body, distance: Double): Boolean {
        val retained = after.facesAnswering(strip.face.name).singleOrNull() ?: return false
        val offset = cone.copy(radius = cone.radius + distance * hypot(1.0, cone.slope))
        val at = strip.cap.edge.midpoint
        val lifted = at + strip.face.normalAt(at) * distance
        return offset.coincidesWith(retained.surface, fit, lifted) &&
            after.facesBeside(retained).none { strip.cylinder.name in it.origins }
    }

    fun cut(section: Section, name: String, distance: Double? = null): Body? {
        val uniform = when (section) {
            is Section.Round -> !section.varies
            is Section.Flat -> section.even && distance == null
        }
        if (!uniform || section.size <= fit.linear || !section.size.isFinite()) return null
        if (parts.first().radius - section.size <= section.size) return null
        return outcomeOf { TurnedStrip(this, section, name, distance).make() }.orNull()
    }
}
