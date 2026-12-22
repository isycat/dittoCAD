package dittocad.kernel.construct

import dittocad.kernel.boolean.Arrangement
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.cutTilesIn
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import kotlin.math.abs

internal class OpeningPrisms(
    private val body: Body,
    private val open: Set<FaceName>,
    private val thickness: Double,
    private val fit: Tolerance,
) {
    fun extended(wall: Face, name: String, nearby: (Aabb, Double) -> List<Face> = body::facesMeeting): Body? {
        val rim = mouth(wall) ?: return null
        val (frame, profile) = Prisms.outline(wall, fit).orNull() ?: return null
        val path = profile.outer as? ProfileLoop.Path ?: return null
        val corner = ledge(wall, rim, name, nearby)
        val strip = rim.strip(path, frame, thickness)
        return when {
            strip == null || (corner == null && abs(rim.out dot frame.z) <= fit.angular) -> null
            !clear(wall, rim.opening, Prisms.of(frame, Profile.polygon(strip), -thickness, "$name.extra", fit).orNull(), nearby) -> null
            corner != null -> corner
            else -> Prisms.of(frame, rim.extended(path, strip), -thickness, name, fit).orNull()
        }
    }

    private fun clear(wall: Face, opening: Face, added: Body?, nearby: (Aabb, Double) -> List<Face>): Boolean {
        if (added == null) return false
        val near = nearby(added.extent, Booleans.reachOf(body, added, fit)).filter { it !== wall && it !== opening }
        return outcomeOf { outside(added, near) }.orNull() == true
    }

    private class Ledge(val floor: Face, val frame: Frame, val length: Double, val height: Double, val ends: List<Face>)

    private fun ledge(wall: Face, mouth: Mouth, name: String, nearby: (Aabb, Double) -> List<Face>): Body? {
        val uses = wall.loops.single().coedges
        val top = uses[mouth.index]
        val bottom = uses.singleOrNull { use ->
            use !== top && use.startVertex !== top.endVertex && use.endVertex !== top.startVertex
        } ?: return null
        val sides = uses.filter { it !== top && it !== bottom }
        if (sides.size != 2 || uses.any { it.edge.curve !is Line }) return null
        return rectangle(wall, top, bottom, sides)?.let { corner ->
            section(corner, mouth.out)?.let { shape -> tool(wall, corner, shape, name, nearby) }
        }
    }

    private fun tool(wall: Face, corner: Ledge, shape: List<Vec2>, name: String, nearby: (Aabb, Double) -> List<Face>): Body? {
        val frame = corner.frame
        val points = shape.drop(3).map { frame.toWorld(Vec3(it.x, it.y, 0.0)) } + frame.origin + (frame.origin + frame.y * thickness)
        val bounds = Aabb.of(points + points.map { it + frame.z * corner.length })
        val clear = nearby(bounds, fit.linear).all { it === wall || it === corner.floor || it in corner.ends }
        return if (clear) Prisms.of(frame, Profile.polygon(shape), corner.length, name, fit).orNull() else null
    }

    private fun rectangle(wall: Face, top: Coedge, bottom: Coedge, sides: List<Coedge>): Ledge? {
        val base = bottom.startVertex.position
        val along = bottom.endVertex.position - base
        val height = top.endVertex.position - base
        val rectangle = height.length > fit.linear && along.length > fit.linear && abs(along dot height.normalized()) <= fit.linear &&
            (top.startVertex.position - bottom.endVertex.position).distanceTo(height) <= fit.linear
        if (!rectangle) return null
        val floor = body.facesOn(bottom.edge).singleOrNull { it !== wall && it.name !in open && it.surface is Plane } ?: return null
        val axes = Frame.fromZ(base, along, height)
        val frame = if ((axes.y dot wall.normalAtMiddleOf(bottom.edge)) < 0.0) axes else Frame(base, axes.x, -axes.y)
        val ends = sides.mapNotNull { side -> endPlane(side, wall, floor, frame) }.distinct()
        return if (ends.size == 2) Ledge(floor, frame, along dot frame.z, height.length, ends) else null
    }

    private fun endPlane(side: Coedge, wall: Face, floor: Face, frame: Frame): Face? {
        val end = body.facesOn(side.edge).singleOrNull { it !== wall && it.surface is Plane }
        return end?.takeIf { (it.normalAtMiddleOf(side.edge) cross frame.z).length <= fit.angular && it in body.facesBeside(floor) }
    }

    private fun section(corner: Ledge, opening: Vec3): List<Vec2>? {
        val frame = corner.frame
        val out = corner.floor.normalAt(frame.origin)
        val sine = out dot frame.x
        val cosine = -(out dot frame.y)
        val rise = opening dot frame.x
        if (sine <= fit.angular || abs(out dot frame.z) > fit.angular || rise <= fit.angular) return null
        val reach = corner.height + thickness / rise
        // At the join both plane normals measure the same inward distance.
        val join = if (cosine > 0) -thickness * sine / (1.0 + cosine) else -thickness * (1.0 - cosine) / sine
        return listOf(
            Vec2(0.0, 0.0),
            Vec2(reach, 0.0),
            Vec2(reach, thickness),
            Vec2(join, thickness),
            Vec2(-thickness * sine, thickness * cosine),
        )
    }

    private fun mouth(wall: Face): Mouth? {
        if (open.isEmpty() || wall.surface !is Plane || thickness <= fit.linear) return null
        val loop = wall.loops.singleOrNull() ?: return null
        val index = loop.coedges.indices.singleOrNull { at ->
            val edge = loop.coedges[at].edge
            edge.curve is Line && body.facesOn(edge).any { it.name in open && it.surface is Plane }
        } ?: return null
        val edge = loop.coedges[index].edge
        val opening = body.facesOn(edge).singleOrNull { it !== wall } ?: return null
        val out = opening.normalAtMiddleOf(edge)
        // The shifted edge falls within the resolution of the opening plane.
        val rise = -thickness * (wall.normalAtMiddleOf(edge) dot out)
        return if (abs(rise) <= fit.linear) Mouth(opening, index, out) else null
    }

    // With no boundary inside the strip, its connected interior is all on the same side of the solid.
    private fun outside(strip: Body, near: List<Face>): Boolean {
        if (body.locate(strip.bounds.center, fit) != Containment.OUTSIDE) return false
        if (near.isEmpty()) return true
        val local = cutTilesIn(Body(near))
        val cuts = Arrangement(local, strip, fit)
        return cuts.looseEnds().isEmpty() && local.faces.all { face ->
            val pieces = cuts.split(face)
            pieces.isNotEmpty() && pieces.all { part ->
                val sides = part.interiorPoints().map { strip.locate(it, fit) }
                Containment.OUTSIDE in sides && Containment.INSIDE !in sides
            }
        }
    }

    private class Mouth(val opening: Face, val index: Int, val out: Vec3) {
        fun strip(path: ProfileLoop.Path, frame: Frame, thickness: Double): List<Vec2>? {
            val (a, segment) = path.pieces[index]
            val b = segment.end
            val v = b - a
            val across = Vec2(v.y, -v.x)
            val rise = (frame.x * across.x + frame.y * across.y) dot out
            if (rise <= 0.0) return null
            val extra = across * (thickness / rise)
            return listOf(a, a + extra, b + extra, b)
        }

        fun extended(path: ProfileLoop.Path, strip: List<Vec2>): Profile {
            val across = strip.drop(1).map { Segment.LineTo(it) }
            val pieces = path.segments.take(index) + across + path.segments.drop(index + 1)
            return Profile(path.copy(segments = pieces))
        }
    }
}
