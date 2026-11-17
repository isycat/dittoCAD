package dittocad.kernel.construct

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate

/** How far off a moved face, in tolerances, a point beside it is asked whether it lies within the body. */
private const val CLEAR = 100.0

/** Of how many moved faces that is asked: those that went furthest. */
private const val PASSING = 3

/**
 * [moved], a body a move made, each face having [gone] so far along its normal, or not at all where null; refused as
 * one that [closes] faces up where a face the move took somewhere has passed through one it shares no edge with, as a
 * cup's floor pushed down through its bottom: no two edges of a face cross then, and every face is whole, yet beside
 * the face on its outward side lies the body. Told from a point of each of the few faces that went furthest: a face
 * whose point is still clear is not said to have passed, nor one no ray can tell of.
 */
internal fun notPassedThrough(moved: Body, gone: List<Double?>, tolerance: Tolerance, closes: String): Body {
    val off = tolerance.linear * CLEAR
    gone.indices.filter { gone[it] != null }.sortedByDescending { gone[it] }.take(PASSING).map(moved.faces::get).forEach { face ->
        val at = outcomeOf { face.interiorPoints().first() }.orNull()
        val beside = at?.let { outcomeOf { moved.locate(it + face.normalAt(it) * off, tolerance) }.orNull() }
        if (at != null && beside == Containment.INSIDE) {
            val said = "$closes: with its faces moved, ${face.name} has passed through another face of the body"
            fail(FailureKind.UNSUPPORTED_GEOMETRY, said, listOf(at), listOf(face.name))
        }
    }
    return moved
}
