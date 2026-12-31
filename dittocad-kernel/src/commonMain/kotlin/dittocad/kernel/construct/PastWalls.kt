package dittocad.kernel.construct

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SpanPatch
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.geometry.index
import dittocad.kernel.geometry.spanPatches
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Face
import kotlin.math.abs

@Suppress("ReturnCount")
internal fun stripWalls(body: Body, face: Face): List<Face>? {
    val loop = face.loops.singleOrNull() ?: return null
    val around = loop.coedges.map { use -> body.facesOn(use.edge).singleOrNull { it !== face } ?: return null }
    if (around.any { it.surface is BSplineSurface }) return null
    val walls = around.distinct().filter { it.forward && it.surface is Cylinder }
    if (walls.size != 2) return null
    val sides = around.indices.filter { around[it] !== around[(it + 1) % around.size] }.map(around::get)
    if (sides.size != 2 * walls.size || sides.distinct().size != sides.size) return null
    val opposite = (sides.indexOf(walls.first()) + walls.size) % sides.size
    if (sides[opposite] !== walls.last()) return null
    val runs = loop.coedges.indices.groupBy({ around[it] }, { loop.coedges[it] })
    return walls.takeIf { walls.all { wall -> convexSide(face, wall, runs.getValue(wall)) } }
}

private fun convexSide(face: Face, wall: Face, run: List<Coedge>): Boolean {
    // A split side can double back at the trim. Orient the whole side from cap to cap.
    val chord = run.fold(Vec3.ZERO) { sum, edge -> sum + (edge.endVertex.position - edge.startVertex.position) }
    return run.all { use ->
        val at = use.edge.midpoint
        ((face.normalAt(at) cross chord) dot wall.normalAt(at)) < 0.0
    }
}

internal class StripPull(walls: List<Face>, private val distance: Double, private val gap: Double) {
    private val cylinders = walls.map { it.surface as Cylinder }

    fun clears(patch: BSplineSurface): Boolean =
        patch.ranOnFrom == null && !patch.foldsOffset(distance) && patch.spanPatches().all(::outside)

    @Suppress("ReturnCount")
    private fun outside(piece: SpanPatch): Boolean {
        val net = piece.numerators
        val du = net.atMiddle[1][0]
        val dv = net.atMiddle[0][1]
        val cross = du cross dv
        if (cross.length == 0.0) return false
        val step = cross.normalized() * distance
        if (cylinders.none { ahead(it, net.middle, step) }) return false
        val spread = net.off(null)
        val u = spread[index(1, 0)]
        val v = spread[index(0, 1)]
        // The cross product varies by the two linear terms and the product of the derivative errors.
        val error = du.length * v + dv.length * u + u * v
        if (cylinders.any { clears(piece, it, cross, error) }) return true
        val (length, width) = piece.netLengths()
        if (maxOf(length, width) <= gap) return false
        val (first, second) = piece.halved(length >= width)
        return first.span != piece.span && second.span != piece.span && outside(first) && outside(second)
    }

    private fun ahead(wall: Cylinder, middle: Vec3, step: Vec3): Boolean {
        val lift = step dot wall.normal(wall.parameters(middle))
        return lift > 0.0 && wall.signedDistance(middle) + lift > gap
    }

    // One cylinder's tangent plane separates the entire offset span from the solid.
    private fun clears(piece: SpanPatch, wall: Cylinder, cross: Vec3, error: Double): Boolean {
        val net = piece.numerators
        val axis = wall.normal(wall.parameters(net.middle))
        val lift = (cross dot axis) * distance - error * abs(distance)
        val least = wall.signedDistance(net.middle) - net.off(axis)[index(0, 0)]
        return lift > 0.0 && least + lift / (cross.length + error) > gap
    }
}
