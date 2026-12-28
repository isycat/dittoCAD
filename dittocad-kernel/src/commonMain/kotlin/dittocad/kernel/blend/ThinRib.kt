package dittocad.kernel.blend

import dittocad.kernel.construct.Rounds
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.numbers.Message
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Fillets of [radius] on the outside edges [picked] along a rib, a flat top between two parallel walls: two that together
 * are wider than the top would cross in a ridge below it, and are refused. One edge alone is not held to the top's width.
 */
internal class ThinRib(
    private val body: Body,
    private val picked: List<Edge>,
    private val radius: Double,
    private val tolerance: Tolerance,
) {
    /** The wall of a rib with outward [normal], [taken] of the top already gone to a fillet there, [chosen] where one is asked for now. */
    private class Wall(val normal: Vec3, val taken: Double, val chosen: Boolean)

    private val asked = picked.toSet()

    fun requireRoom() {
        for (edge in picked.filter { it.curve is Line }) {
            for (top in body.facesOn(edge).filter { it.surface is Plane }) requireRoom(edge, top)
        }
    }

    // A rib's two sides run along the same boundary. Separate rims of a hollow wall may meet in a ridge.
    private fun opposite(edge: Edge, top: Face): Sequence<Edge> {
        val nearby = top.loopTree.where { it.contains(edge.startVertex.position) && it.contains(edge.endVertex.position) }
        return nearby.asSequence().map(top.loops::get)
            .filter { loop -> loop.coedges.any { it.edge === edge } }
            .flatMap { loop -> loop.coedges.asSequence().map { it.edge } }
            .filter { it !== edge && faces(edge, it) }
    }

    private fun requireRoom(edge: Edge, top: Face) {
        val up = top.normalAt(edge.midpoint)
        val near = wall(edge, top) ?: return
        for (other in opposite(edge, top)) {
            val across = across(edge, other)
            val far = wall(other, top).takeIf { across dot near.normal < -tolerance.linear }
            if (far != null && (far.normal + near.normal).length <= tolerance.angular) {
                val taking = setback(near.normal, up) + if (far.chosen) setback(far.normal, up) else 0.0
                val room = across.length
                if (radius * taking > room + tolerance.linear) refuse(edge, top, room + far.taken, room / taking)
            }
        }
    }

    /** The way square to [edge] from it to [other], which runs along it. */
    private fun across(edge: Edge, other: Edge): Vec3 {
        val off = other.startVertex.position - edge.startVertex.position
        val along = (edge.curve as Line).direction.normalized()
        return off - along * (off dot along)
    }

    private fun refuse(edge: Edge, top: Face, width: Double, largest: Double): Nothing = fail(
        FailureKind.INVALID_INPUT,
        fitting(width)?.let { Message.say("the two fillets do not fit across the rib between them, {} wide", it) }
            ?: Message.of("the two fillets do not fit across the rib between them"),
        listOf(edge.midpoint),
        listOf(top.name),
        fix = fitting(largest)?.let { Message.say("use a radius of {} or less", it) } ?: Message.of("use a smaller radius"),
    )

    /** Whether [other] runs along [edge], beside some of its length. */
    private fun faces(edge: Edge, other: Edge): Boolean {
        val along = (edge.curve as Line).direction.normalized()
        val line = other.curve as? Line ?: return false
        if ((line.direction.normalized() cross along).length > tolerance.angular) return false
        val (one, two) = listOf(edge, other).map { listOf(it.startVertex.position dot along, it.endVertex.position dot along) }
        return min(one.max(), two.max()) - max(one.min(), two.min()) > tolerance.linear
    }

    /** The flat wall beside [top] at [edge]: across the edge itself where it is asked for, else across a fillet standing there. */
    private fun wall(edge: Edge, top: Face): Wall? {
        val beside = body.facesOn(edge).singleOrNull { it !== top } ?: return null
        if (edge in asked) {
            val stands = beside.surface is Plane && convexAlong(edge, listOf(top, beside))
            return if (stands) Wall(beside.normalAt(edge.midpoint), 0.0, true) else null
        }
        val round = Rounds.roundOf(body, beside.name, tolerance)?.takeIf { it.arc.convex } ?: return null
        val sides: List<FaceName> = (round.sides.first + round.sides.second).filter { it != top.name }
        val flat = sides.mapNotNull(body::faceCalled).firstOrNull { it.surface is Plane } ?: return null
        val normal = flat.normalAt(edge.midpoint)
        return Wall(normal, round.radius * setback(normal, top.normalAt(edge.midpoint)), false)
    }

    /** How far from their edge a ball of radius 1 touches two faces of outward normals [a] and [b]: by half the turn between them. */
    private fun setback(a: Vec3, b: Vec3): Double = (a dot b).let { sqrt((1.0 - it) / (1.0 + it)) }
}
