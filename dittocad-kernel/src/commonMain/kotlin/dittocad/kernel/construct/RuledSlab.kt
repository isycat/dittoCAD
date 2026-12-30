package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.anyOverlapping
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.meeting
import dittocad.kernel.topology.touches
import kotlin.concurrent.Volatile

internal class RuledSlab(val solid: Body, val back: BSplineSurface) {
    // A patch clear of the cut survives outside the stock for a union, inside it for a subtraction.
    fun leavesBack(stock: Body, piece: Body, out: Boolean, fit: Tolerance): Boolean = outcomeOf {
        val wide = fit.copy(linear = Booleans.reachOf(stock, piece, fit))
        val worked = fit.meeting(stock, piece)
        val want = if (out) Containment.OUTSIDE else Containment.INSIDE
        piece.holdTree.anyOverlapping(back.hull, wide.linear) { i ->
            val face = piece.faces[i]
            face.surface === back && face.interiorPoints().any { p ->
                RuledSlabWork.points++
                face.locate(p, wide) == Containment.INSIDE && !stock.touches(p, wide) && stock.locate(p, worked) == want
            }
        } && !canJoin(stock, wide) && !canJoin(piece, wide, exceptBack = true)
    }.orNull() == true

    // A coincident face might carry the patch on a different surface after simplification.
    private fun canJoin(body: Body, fit: Tolerance, exceptBack: Boolean = false): Boolean =
        body.holdTree.anyOverlapping(back.hull, fit.linear) { i ->
            val other = body.faces[i].surface
            other is BSplineSurface && (!exceptBack || other !== back) && back.coincidesWith(other, fit, back.hull.center)
        }
}

internal object RuledSlabWork {
    @Volatile
    var points = 0L
}
