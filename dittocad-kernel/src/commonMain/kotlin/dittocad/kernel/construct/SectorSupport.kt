package dittocad.kernel.construct

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.walk
import dittocad.kernel.check.closedUp
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.ContactCurve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Ruled
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.offset
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import kotlin.math.abs

// Keep the original contact faces by reference while the sharp arc replaces the conical strip.
class SectorSupport private constructor(
    private val selected: Face,
    private val span: ChamferSector.Span,
    private val previous: Map<Face, Face>,
    private val tolerance: Tolerance,
) {
    companion object {
        fun of(before: Body, after: Body, picked: Face, tolerance: Tolerance): SectorSupport? {
            val old = ChamferSector(before, tolerance).span(picked) ?: return null
            val faces = old.sides + old.flat + old.tip
            val changes = faces.associate { side ->
                val now = after.faceCalled(side.face.name)?.takeIf { it.surface === side.face.surface } ?: return null
                side.face to now
            }
            return continued(after, old, changes, tolerance)?.let {
                SectorSupport(picked, it, changes.entries.associate { (a, b) -> b to a }, tolerance)
            }
        }

        private fun continued(after: Body, old: ChamferSector.Span, changes: Map<Face, Face>, fit: Tolerance): ChamferSector.Span? {
            val flat = changes.getValue(old.flat.face)
            val tip = changes.getValue(old.tip.face)
            val sharp = tip.edges.singleOrNull { flat in after.facesOn(it) } ?: return null
            val circle = sharp.curve as? Circle ?: return null
            val sides = old.sides.map { SectorSide(changes.getValue(it.face), it.edge) }
            val same = abs(circle.radius - old.radius) <= fit.linear && circle.frame.origin.distanceTo(old.frame.origin) <= fit.linear
            return if (same) ChamferSector.Span(SectorSide(flat, sharp), SectorSide(tip, sharp), sides) else null
        }
    }

    fun supports(body: Body, wall: FaceName): Boolean {
        val known = wall == span.tip.face.name || span.sides.any { it.face.name == wall }
        return known && previous.keys.all { body.faceCalled(it.name) === it }
    }

    fun rounded(body: Body, wall: FaceName, radius: Double, name: String): Body? {
        if (radius <= tolerance.linear || !supports(body, wall)) return null
        return outcomeOf {
            if (wall == span.tip.face.name) {
                ChamferSector(body, tolerance).rounded(span, selected, radius, name)
            } else {
                // Rolled on a solid that holds the faces put back too, so whether it closes is asked of the one it is made of.
                span.sides.singleOrNull { it.face.name == wall }?.let { flank(body, it.edge, radius, name) }?.closedUp(body)
            }
        }.orNull()
    }

    private fun flank(body: Body, edge: Edge, radius: Double, name: String): Body? {
        val original = carriedBody(body, previous.mapValues { listOf(it.value) }, listOf(selected))
        val rolled = Blends.fillet(original, listOf(edge), radius, name, tolerance).orNull() ?: return null
        return rolled.faceCalled(selected.name)?.let { CoveredFlank(SectorEdges(rolled, tolerance), it).rebuild(radius) }
    }
}

private class CoveredFlank(private val edges: SectorEdges, private val face: Face) {
    private class Ends(val flat: SectorSide, val tip: SectorSide, val opposite: SectorSide, val contact: SectorSide)

    private class Cut(val f: Edge, val t: Edge, val arc: Edge)

    fun rebuild(radius: Double): Body? {
        val cone = face.surface as? Cone ?: return null
        val sides = edges.around(face) ?: return null
        return ends(cone, sides)?.let { build(it, cone, radius) }
    }

    private fun ends(cone: Cone, sides: List<SectorSide>): Ends? {
        val flat = sides.singleOrNull { edges.cap(it, cone) } ?: return null
        val tip = sides.singleOrNull { edges.coaxial(it.face, cone) } ?: return null
        val others = sides.filter { it !== flat && it !== tip }
        val contact = others.singleOrNull { it.face.surface is Pipe }
        val opposite = others.singleOrNull { it !== contact && edges.axial(it.face, cone) }
        return if (others.size == 2 && contact != null && opposite != null) Ends(flat, tip, opposite, contact) else null
    }

    private fun build(ends: Ends, cone: Cone, radius: Double): Body? {
        val curve = ends.contact.edge.curve as? ContactCurve ?: return null
        val corner = edges.corner(ends.flat, ends.tip, ends.opposite) ?: return null
        val pipe = ends.contact.face.surface as Pipe
        // At the sharp rim the normal distance to the cone is constant all the way around.
        val travel = cone.signedDistance(corner.point.position) / pipe.radius
        val valid = travel > 0.0 && travel < 1.0 && abs(pipe.radius - radius) <= edges.fine
        return if (valid) {
            val offset = ContactCurve(curve.spine, cone.offset(pipe.radius))
            val sheet = Ruled(curve, offset, ends.contact.edge.start..ends.contact.edge.end)
            cut(ends, sheet, corner.point, travel)?.let { join(ends, sheet, corner, it) }
        } else {
            null
        }
    }

    private fun cut(ends: Ends, sheet: Ruled, v: Vertex, travel: Double): Cut? {
        val contact = ends.contact.edge
        val a = edges.shared(ends.flat.edge, contact) ?: return null
        val b = edges.shared(ends.tip.edge, contact) ?: return null
        val alongFlat = SectionAcross(sheet, ends.flat.face.surface, contact.curve.parameter(a.position), 0.0, travel)
        val alongTip = SectionAcross(sheet, ends.tip.face.surface, contact.curve.parameter(b.position), 0.0, travel)
        val x = Vertex(alongFlat.point(1.0))
        val rim = Circle((ends.flat.edge.curve as Circle).frame, (ends.tip.face.surface as Cylinder).radius)
        return edges.borders.between(rim, x, v)?.takeIf { x.position.distanceTo(alongTip.point(1.0)) <= edges.fine }?.let {
            Cut(Edge(alongFlat, 0.0, 1.0, a, x), Edge(alongTip, 0.0, 1.0, b, x), it.edge)
        }
    }

    private fun join(ends: Ends, sheet: Ruled, corner: SectorCorner, cut: Cut): Body? {
        val gone = (face.edges + corner.side.upper + corner.side.lower).toSet()
        val cap = edges.change(ends.flat.face, gone, listOf(corner.top, cut.arc, cut.f)) ?: return null
        val tip = edges.change(ends.tip.face, gone, listOf(corner.bottom, cut.arc, cut.t)) ?: return null
        return edges.change(ends.opposite.face, gone, listOf(corner.top, corner.bottom))?.let { opposite ->
            val use = face.loops.single().coedges.single { it.edge === ends.contact.edge }
            val loop = Loop(listOf(use) + walk(use.endVertex, listOf(cut.f, cut.t)))
            val join = Face(sheet, use.forward, listOf(loop), face.name, face.origins)
            val changes = mapOf(face to join, ends.flat.face to cap, ends.tip.face to tip, ends.opposite.face to opposite)
            edges.built(changes.mapValues { listOf(it.value) }, emptyList())
        }
    }
}
