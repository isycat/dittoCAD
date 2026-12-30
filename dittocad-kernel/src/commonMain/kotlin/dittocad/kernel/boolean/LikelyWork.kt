package dittocad.kernel.boolean

import dittocad.kernel.geometry.splineBase
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.forEachHoldingPair

/**
 * How much work intersecting [one], placed by [oneAt], with [other], placed by [otherAt], is likely to ask, read before
 * any of it is done: each pair of their faces whose boxes meet, weighed by the pieces between knots of each face's
 * surface, one for an analytic one, multiplied. An order to do work in, never a result. The two bodies' face trees,
 * each kept in its own frame, are walked together ([dittocad.kernel.math.BoxTree.overlapping]): the work grows with the
 * pairs met, never with the faces of either.
 */
fun likelyWork(one: Body, oneAt: Transform, other: Body, otherAt: Transform): Long {
    val into = otherAt.inverse() after oneAt
    var work = 0L
    one.forEachHoldingPair(other, 0.0, into) { a, b ->
        if (into.placed(a.extent).overlaps(b.extent, 0.0)) {
            work += piecesOf(a).toLong() * piecesOf(b)
        }
        false
    }
    return work
}

/** How many pieces between knots the face's surface has, one where it is analytic. */
private fun piecesOf(face: Face): Int = face.surface.splineBase?.let { (it.breaksU.size - 1) * (it.breaksV.size - 1) } ?: 1
