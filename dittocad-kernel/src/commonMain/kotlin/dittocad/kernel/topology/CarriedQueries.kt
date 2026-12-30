package dittocad.kernel.topology

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Transform

/** Whether any face whose [Face.holding] box meets [box] within [margin] satisfies [accept]. */
internal fun Body.anyFaceHoldingMeeting(box: Aabb, margin: Double, accept: (Face) -> Boolean = { true }): Boolean =
    holdLevelsHeld.value.anyMeeting(box, margin) { holds(it) && accept(it) }

/** The faces whose [Face.holding] box meets [box] within [margin], in the body's order. */
internal fun Body.facesHoldingMeeting(box: Aabb, margin: Double): List<Face> =
    holdLevelsHeld.value.meeting(box, margin) { holds(it) }.sortedWith(inBodyOrder)

/** The faces whose [Face.holding] box satisfies [near], in the body's order. */
internal fun Body.facesHoldingWhere(near: (Aabb) -> Boolean): List<Face> =
    holdLevelsHeld.value.where(near) { holds(it) }.sortedWith(inBodyOrder)

/** Sum of `2 - loops.size` over all faces: O(1) from the carried [Runs] tree, never reading [RunFaces]. */
internal val Body.eulerFaces: Int
    get() = (faces as? RunFaces)?.tree?.eulerFaces ?: faces.sumOf { 2 - it.loops.size }

/**
 * How many ways through this body there are, as through a ring or a holed cup: its shell count less half the Euler
 * count `V - E + sum(2 - L)`, read in O(1) from carried lookups and run summaries without walking faces or edges.
 */
internal fun Body.throughs(): Int {
    val euler = facesAt.size - facesOf.size + eulerFaces
    return shelledHeld.value.count - euler / 2
}

/** Whether any face whose [Face.holding] box satisfies [near] also satisfies [accept]. */
internal fun Body.anyFaceHoldingWhere(near: (Aabb) -> Boolean, accept: (Face) -> Boolean = { true }): Boolean =
    holdLevelsHeld.value.anyWhere(near) { holds(it) && accept(it) }

/** Visits pairs of faces from this body and [other] whose [Face.holding] boxes overlap under [into], stopping when [found] returns true. */
internal fun Body.forEachHoldingPair(other: Body, margin: Double, into: Transform?, found: (Face, Face) -> Boolean) {
    holdLevelsHeld.value.overlapping(other.holdLevelsHeld.value, margin, into, BoxTree.Room()) { a, b ->
        holds(a) && other.holds(b) && found(a, b)
    }
}
