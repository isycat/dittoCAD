package dittocad.kernel.mesh

import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import kotlin.math.abs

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
    val alike = old.forward == face.forward && old.surface::class == face.surface::class && sameSizes(was, loops)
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

/**
 * [face]'s mesh as [old]'s laid on [face]'s surface point for point by the surfaces' parameters, where [face] is [old]'s
 * face reshaped a little on a surface of the same kind given by a formula: each of its loops, [loops], through [was]'s
 * points so laid, and each triangle so laid within [chordTolerance] of the surface, as a mesh made from nothing is held.
 * A face moved along a drafted wall widens the fillets round it as it goes (Wabeco's top: each slot's end round by
 * 0.05 tan 1° a step), so none is the one before it moved. It passes, as a carried mesh does; null where it is no such
 * reshaping, or a triangle so laid strays.
 */
internal fun reshaped(old: FaceMesh, was: List<List<Vec3>>, face: Face, loops: List<List<Vec3>>, chordTolerance: Double): FaceMesh? {
    val (from, to) = old.face.surface to face.surface
    val onto = { p: Vec3 -> to.point(from.parameters(p)) }
    val linear = Tolerance.DEFAULT.linear
    val laid = alike(old.face, face) && sameSizes(was, loops) &&
        was.indices.all { k -> was[k].indices.all { i -> onto(was[k][i]).distanceTo(loops[k][i]) <= linear } }
    val positions = old.positions.takeIf { laid }?.map(onto)?.takeIf { within(it, old.triangles, to, chordTolerance) } ?: return null
    return FaceMesh(face, positions, positions.map(face::normalAt), old.triangles, passing = true, laid = null)
}

// Whether [face] lies on a surface of [old]'s kind, given by a formula, facing as it does.
private fun alike(old: Face, face: Face) =
    !face.surface.isSearched && old.surface::class == face.surface::class && old.forward == face.forward

// Whether [was] and [loops] have as many loops, each of as many points.
private fun sameSizes(was: List<List<Vec3>>, loops: List<List<Vec3>>) =
    was.size == loops.size && was.indices.all { was[it].size == loops[it].size }

// Whether each triangle of [triangles] through [positions] lies within [tolerance] of [surface] at its middle and the
// middles of its sides, as refining a mesh made from nothing holds it.
private fun within(positions: List<Vec3>, triangles: MeshCorners, surface: Surface, tolerance: Double): Boolean {
    val strays = { p: Vec3 -> abs(surface.signedDistance(p)) > tolerance }
    for (t in triangles.indices step TRIANGLE_CORNERS) {
        val (a, b, c) = Triple(positions[triangles[t]], positions[triangles[t + 1]], positions[triangles[t + 2]])
        val middles = listOf((a + b + c) / TRIANGLE_CORNERS.toDouble(), (a + b) / 2.0, (b + c) / 2.0, (c + a) / 2.0)
        if (middles.any(strays)) return false
    }
    return true
}
