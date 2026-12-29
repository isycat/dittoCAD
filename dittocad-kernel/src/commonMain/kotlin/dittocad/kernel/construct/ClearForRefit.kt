package dittocad.kernel.construct

import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.BoxTree
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.anyFaceMeeting
import dittocad.kernel.topology.box
import dittocad.kernel.topology.holds

// A wall can pass all the way through a hollow without crossing an edge in the result.
internal fun clearForRefit(from: Body, result: Body, tolerance: Tolerance): Boolean {
    val moved = result.descent?.added?.toList() ?: return false
    if (moved.isEmpty()) return false
    val swept = moved.map { face ->
        val was = from.facesCalled(face.name).singleOrNull() ?: return false
        was.box.union(face.box)
    }
    val tree = BoxTree(swept)
    return moved.indices.all { i ->
        val near = result.facesBeside(moved[i])
        !from.anyFaceMeeting(swept[i], tolerance.linear) { other -> result.holds(other) && other !in near } &&
            tree.overlapping(swept[i], tolerance.linear).none { it > i && moved[it] !in near }
    }
}
