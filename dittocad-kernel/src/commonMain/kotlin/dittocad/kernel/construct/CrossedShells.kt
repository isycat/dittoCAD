package dittocad.kernel.construct

import dittocad.kernel.check.Rings
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName

/**
 * Why a move of [face] that could not be made is refused, where the body's surface crosses itself beside it: two faces
 * pass through each other along a ring inside both ([Rings]), closing a loop with the faces beside both, as a bottle's
 * neck bead written by too thick a shell does, and the face is one of them. A shell that passes through itself is no
 * sound solid (KX-07), so the move is refused naming the crossing, with the loop's faces and the ring lit. Only faces
 * within two of the moved one are asked. Null where none crosses so.
 */
internal fun Body.crossingRefusal(face: FaceName, tolerance: Tolerance): Failure? {
    val moved = faceNamed(face) ?: return null
    val across = facesOf
    val beside = { of: Face -> of.edges.flatMap { across[it].orEmpty() }.filter { it !== of }.toSet() }
    val near = beside(moved).let { first -> first + first.flatMap(beside) + moved }
    val ring = Rings(tolerance).of(this, near.sortedWith(inBodyOrder)) ?: return null
    val (a, b) = ring.faces
    val loop = listOf(a, b) + (beside(a) intersect beside(b))
    return Failure(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "the solid's surface crosses itself here: ${a.name.value} and ${b.name.value} pass through each other along a ring, " +
            "closing a loop with the faces between, so a face of that loop does not move",
        ring.at,
        loop.map { it.name },
    ).takeIf { moved in loop }
}
