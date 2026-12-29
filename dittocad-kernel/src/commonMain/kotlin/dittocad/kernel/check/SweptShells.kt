package dittocad.kernel.check

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Aabb
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.box
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.outwardSample
import dittocad.kernel.topology.reachable

// A kept face witnesses which way a shell faces, but cannot tell whether another shell still holds it.
internal fun Body.shellsSweptBy(face: Face, otherEnd: Aabb, tolerance: Tolerance): List<Face> {
    val shells = shelledHeld.value
    if (shells.count <= 1) return emptyList()
    val own = shells.shellOf(face)
    val near = facesMeeting(face.box.union(otherEnd), tolerance.linear)
    CheckWork.sweptFaces += near.size
    return near.filter { shells.shellOf(it) != own }.distinctBy(shells::shellOf)
}

internal fun Body.inwardShell(face: Face, tolerance: Tolerance): Boolean {
    val shell = reachable(face) { it.edges.flatMap(facesOf::getValue) }
    CheckWork.shells++
    val lump = Body(shell)
    return lump.outwardSample(shell, tolerance)?.let { !it.second } ?: (lump.properties.volume < 0.0)
}
