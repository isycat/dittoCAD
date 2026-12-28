package dittocad.kernel.construct

import dittocad.kernel.blend.along
import dittocad.kernel.blend.meet
import dittocad.kernel.blend.section
import dittocad.kernel.blend.segment
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.hermiteThrough
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

/** The normal offset of the cones between straight chamfers on leaning walls. */
internal class PointedWalls(private val body: Body, private val move: OffsetMove, private val fit: Tolerance) {
    private fun across(face: Face, edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }

    fun hollow(candidates: List<Face>, name: String): Body? {
        val triangle = 3
        val corner = candidates.firstOrNull { it.surface is BSplineSurface && it.edges.size == triangle } ?: return null
        return top(corner)?.let { around(it, name) }
    }

    private fun around(upper: Face, name: String): Body? {
        val cuts = upper.edges.mapNotNull { across(upper, it) }
        if (cuts.size != upper.edges.size) return null
        val points = cuts.flatMap { cut -> cut.edges.mapNotNull { across(cut, it) } }.distinct().filter { it.surface is BSplineSurface }
        if (points.size != cuts.size || cuts.any { it.surface !is Plane }) return null
        val inside = InnerRim(move, fit, name)
        return outcomeOf {
            if (points.all { add(it, upper, inside) }) inside.body(body) else null
        }.orNull()
    }

    private fun top(corner: Face): Face? {
        val rays = corner.edges.filter { it.curve is Line }
        val tip = rays.flatMap { listOf(it.startVertex, it.endVertex) }.groupBy { it }.values.singleOrNull { it.size == 2 }?.first()
            ?: return null
        val seam = body.edgesEnding(tip).singleOrNull { it !in rays } ?: return null
        val top = if (seam.startVertex === tip) seam.endVertex else seam.startVertex
        return body.facesAt[top].orEmpty().singleOrNull { it.surface is Plane && seam !in it.edges }
    }

    private fun add(face: Face, top: Face, rim: InnerRim): Boolean {
        val foot = face.edges.singleOrNull { it.curve !is Line } ?: return false
        val upright = across(face, foot) ?: return false
        val base = upright.edges.singleOrNull { it !== foot && it.curve !is Line } ?: return false
        val bottom = across(upright, base) ?: return false
        val thickness = -move.distanceOf(face)
        val cylinder = upright.forward && upright.surface is Cylinder && !move.closesUp(upright)
        val even = move.distanceOf(upright) == -thickness && thickness > 0.0
        if (!cylinder || !even || bottom.surface !is Plane) return false
        val ends = RimEnds(face, upright, top, bottom, base)
        val rays = ConeRays.of(face.surface as BSplineSurface, thickness)
        return rays != null && inset(ends, foot, rays, rim)
    }

    private fun inset(ends: RimEnds, foot: Edge, rays: ConeRays, rim: InnerRim): Boolean {
        val sides = ends.face.edges.filter { it !== foot }.mapNotNull { side(ends.face, ends.upright, it) }
        if (sides.size != 2 || ends.face.edges.size != sides.size + 1) return false
        val first = sides.singleOrNull { it.normal.distanceTo(rays.start) <= fit.angular }
        val last = sides.singleOrNull { it.normal.distanceTo(rays.end) <= fit.angular }
        return first != null && last != null && PointedInset(rays, ends, rim, fit).make(first, last)
    }

    private fun side(face: Face, upright: Face, edge: Edge): Contact? {
        val bevel = across(face, edge) ?: return null
        val at = listOf(edge.startVertex, edge.endVertex).singleOrNull { v ->
            body.edgesEnding(v).any { it in upright.edges && it.curve is Line }
        } ?: return null
        val down = body.edgesEnding(at).singleOrNull { it in upright.edges && it.curve is Line } ?: return null
        val wall = across(upright, down) ?: return null
        val ready = listOf(bevel, wall).all { it.surface is Plane && move.distanceOf(face) == move.distanceOf(it) }
        return if (ready) Contact(wall, bevel, bevel.normalAt(at.position), wall.normalAt(at.position)) else null
    }
}

private class RimEnds(val face: Face, val upright: Face, val top: Face, val floor: Face, val base: Edge)

private class Contact(val wall: Face, val bevel: Face, val normal: Vec3, val radial: Vec3)

private class PointedInset(private val rays: ConeRays, private val ends: RimEnds, private val rim: InnerRim, private val fit: Tolerance) {
    private val cylinder = rim.move.surfaceOf(ends.upright) as Cylinder
    private val origin = cylinder.frame.origin
    private val axis = cylinder.frame.z
    private val floor = flat(ends.floor)

    private fun flat(face: Face) = rim.move.surfaceOf(face) as Plane

    private fun onCylinder(u: Double) = rays.ray(u).cylinder(origin, axis, cylinder.radius)
        ?: fail(FailureKind.INVALID_RESULT, "the inward chamfer misses the upright", listOf(rays.tip))

    private fun onFloor(side: Contact): Vertex {
        val p = origin + side.radial * cylinder.radius
        return Vertex(p - axis * (floor.signedDistance(p) / (axis dot floor.frame.z)))
    }

    private inner class Side(val contact: Contact, val u: Double) {
        private val plane = flat(contact.wall)
        val bottom = onFloor(contact)
        val lower = Vertex(rays.ray(u).plane(plane).point)
        val upper = Vertex(rays.ray(u).upper().point)
        private val alongWall = axis cross contact.radial

        private fun past(at: Double) = (onCylinder(at).point - origin) dot alongWall

        val crosses = past(0.0) * past(1.0) < 0.0
        val stop by lazy { monotoneRoot(::past, 0.0, 1.0) }
        val join by lazy { Vertex(onCylinder(stop).point) }

        fun add(top: Vertex) {
            val sideEdge = if (stop > u) {
                arc(u, stop, lower, join) { rays.ray(it).plane(plane) }
            } else {
                arc(stop, u, join, lower) { rays.ray(it).plane(plane) }
            }
            rim.edge(ends.face, contact.wall, sideEdge)
            rim.edge(ends.upright, contact.wall, segment(bottom, join))
            rim.edge(ends.face, contact.bevel, segment(lower, upper))
            rim.lineEnd(ends.floor, contact.wall, bottom)
            rim.lineEnd(contact.wall, contact.bevel, lower)
            rim.lineEnd(contact.bevel, ends.top, top)
        }
    }

    fun make(one: Contact, other: Contact): Boolean {
        val a = Side(one, 0.0)
        val b = Side(other, 1.0)
        if (!a.crosses || !b.crosses || a.stop >= b.stop) return false
        val top = Vertex(meet(flat(one.bevel), flat(other.bevel), flat(ends.top)))
        val section = section(cylinder, floor, fit)
        val base = along(section, a.bottom, b.bottom, ends.base.midpoint)
        rim.skins[ends.face] = rays.skin()
        rim.edge(ends.floor, ends.upright, base)
        rim.edge(ends.upright, ends.face, arc(a.stop, b.stop, a.join, b.join, ::onCylinder))
        rim.edge(ends.face, one.bevel, arc(0.0, 1.0, a.upper, b.upper) { rays.ray(it).upper() })
        rim.edge(one.bevel, other.bevel, segment(b.upper, top))
        a.add(top)
        b.add(top)
        return true
    }

    private fun arc(from: Double, to: Double, start: Vertex, end: Vertex, trace: (Double) -> ConeRays.Trace): Edge {
        val curve = hermiteThrough({ trace(it).point }, { trace(it).rate }, from, to, fit.linear * AS_CUBIC)
        return Edge(curve, from, to, start, end)
    }
}
