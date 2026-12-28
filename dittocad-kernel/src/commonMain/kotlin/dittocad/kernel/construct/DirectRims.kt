package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedRims
import dittocad.kernel.topology.withRim
import dittocad.kernel.topology.RimChanges as ChangedLoops

// Each closed section of a cylinder between normal planes moves on its plane by the same radial offset.
internal fun moveRims(body: Body, wall: Face, distance: Double, tolerance: Tolerance, going: () -> Boolean): Body? {
    val cylinder = wall.surface as? Cylinder ?: return null
    val radius = movedRadius(wall, cylinder, distance, tolerance) ?: return null
    if (body.fit > minOf(tolerance.linear, Tolerance.DEFAULT.linear)) return null
    val sections = wall.loops.map { loop ->
        whileWanted(going)
        body.section(wall, loop, cylinder, radius) ?: return null
    }
    whileWanted(going)
    return sections.takeUnless { it.first().cap === it.last().cap }?.let {
        movedWall(body, wall, cylinder.copy(radius = radius), it, tolerance)
    }
}

private fun movedRadius(wall: Face, cylinder: Cylinder, distance: Double, tolerance: Tolerance): Double? {
    if (wall.loops.size != 2) return null
    val radius = cylinder.radius + if (wall.forward) distance else -distance
    return radius.takeIf { it.isFinite() && it > tolerance.linear && it != cylinder.radius }
}

private fun movedWall(body: Body, wall: Face, cylinder: Cylinder, sections: List<Section>, tolerance: Tolerance): Body? {
    val next = Face(cylinder, wall.forward, sections.map { it.loop }, wall.name, wall.origins)
    val before = sections.associate { it.made to it.cap } + (next to wall)
    val changed = sections.associate { it.made to listOf(it.index) } + (next to next.loops.indices.toList())
    val replaced = before.entries.associate { (now, was) -> was to listOf(now) }
    val moved = carriedRims(body, replaced, ChangedLoops(before, changed))
    return moved.takeIf { BodyCheck.checkedRims(body, it, tolerance) }?.also {
        MoveWork.surfacesRead += before.size
        MoveWork.begun++
        MoveWork.built++
    }
}

private class Section(val cap: Face, val made: Face, val index: Int, val loop: Loop)

private fun Body.section(wall: Face, loop: Loop, cylinder: Cylinder, radius: Double): Section? {
    val use = loop.coedges.singleOrNull() ?: return null
    val circle = use.edge.curve as? Circle ?: return null
    val cap = capAcross(wall, use.edge, cylinder, circle) ?: return null
    val old = use.edge
    MoveWork.edgesRead++
    if (!old.isClosed || old.end - old.start != circle.period || circle.radius != cylinder.radius) return null
    val curve = circle.copy(radius = radius)
    val corner = Vertex(curve.point(old.start))
    val edge = Edge(curve, old.start, old.end, corner, corner)
    return cap.withRim(old, edge)?.let { (made, index) ->
        Section(cap, made, index, Loop(listOf(Coedge(edge, use.forward))))
    }
}

private fun Body.capAcross(wall: Face, old: Edge, cylinder: Cylinder, circle: Circle): Face? {
    val pair = usesOf[old] ?: return null
    if (pair.size != 2 || pair.first().second.forward == pair.last().second.forward) return null
    val cap = facesOn(old).singleOrNull { it !== wall } ?: return null
    val plane = cap.surface as? Plane ?: return null
    val axis = cylinder.frame.z
    MoveWork.cornersRead++
    return cap.takeIf {
        val normal = plane.frame.z == axis || plane.frame.z == -axis
        circle.frame.z == axis && normal && facesAt[old.startVertex]?.size == 2
    }
}
