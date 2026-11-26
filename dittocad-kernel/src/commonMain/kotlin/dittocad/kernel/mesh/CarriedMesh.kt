package dittocad.kernel.mesh

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face

/**
 * [face]'s mesh as [old]'s carried along one way, where [face] is the face [old] meshed moved along it unturned: its
 * surface that one moved so, and each of its loops, [loops], through [was]'s points moved so, point for point. A drag
 * that moves a face carries the fillets round it with it, and each step meshed every one of them again from nothing
 * (Wabeco's top: nine of them, two thirds of what a step's meshes made). The triangles are [old]'s and its points
 * moved, those of its loops within a rounding of the edges' own, as a mesh made from nothing has them; it passes, as a
 * patch does, and is made again from nothing once the drag is over. Null where [face] is no such move of [old]'s.
 */
internal fun carried(old: FaceMesh, was: List<List<Vec3>>, face: Face, loops: List<List<Vec3>>): FaceMesh? {
    val way = wayOf(old.face, was, face, loops) ?: return null
    return FaceMesh(face, old.positions.map { it + way }, old.normals, old.triangles, passing = true, laid = null)
}

// The way [face], bounded by [loops], is [old], bounded by [was], moved unturned; null where it is no such move.
private fun wayOf(old: Face, was: List<List<Vec3>>, face: Face, loops: List<List<Vec3>>): Vec3? {
    val alike = old.forward == face.forward && old.surface::class == face.surface::class &&
        was.size == loops.size && was.indices.all { was[it].size == loops[it].size }
    val at = loops.firstOrNull()?.firstOrNull()
    if (!alike || at == null) return null
    val way = at - was[0][0]
    val linear = Tolerance.DEFAULT.linear
    val bounded = was.indices.all { k -> was[k].indices.all { i -> (was[k][i] + way).distanceTo(loops[k][i]) <= linear } }
    if (!bounded) return null
    val moved = old.surface.transformed(Transform.translation(way))
    // The same point set may face the other way: the normals kept are then the wrong side's.
    val held = moved.coincidesWith(face.surface, Tolerance.DEFAULT, at) &&
        (moved.normal(moved.parameters(at)) dot face.surface.normal(face.surface.parameters(at))) > 0.0
    return way.takeIf { held }
}
