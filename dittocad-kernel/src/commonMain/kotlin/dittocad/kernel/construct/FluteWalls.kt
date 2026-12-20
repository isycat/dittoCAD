package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import kotlin.math.PI
import kotlin.math.abs

internal class FluteWalls(
    private val body: Body,
    private val asked: Tolerance,
    private val neighbours: (Face) -> Set<Face> = body::facesBeside,
) {
    private val openingEdges = 4

    fun hollow(opening: FaceName, wall: Double, name: String): Body? {
        val slot = body.facesCalled(opening).singleOrNull() ?: return null
        if (slot.surface !is Plane || slot.loops.size != 1 || slot.edges.size != openingEdges) return null
        val beside = neighbours(slot)
        val outside = beside.singleOrNull { it.forward && it.surface is Cylinder }
        val bore = beside.singleOrNull { !it.forward && it.surface is Cylinder }
        return if (outside == null || bore == null) {
            null
        } else {
            outcomeOf {
                val fit = asked.over(body)
                val grooves = Flutes(body, outside.surface as Cylinder, wall, fit, neighbours)
                grooves.offset(outside, slot, bore, name)?.let { hollowed(it, fit) }
            }.orNull()
        }
    }

    private fun hollowed(cut: Body, fit: Tolerance): Body? {
        val inside = cut.faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name, it.origins) }
        val made = carriedBody(body, emptyMap(), inside)
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }
}

private class Flutes(
    private val body: Body,
    private val shaft: Cylinder,
    private val wall: Double,
    private val fit: Tolerance,
    private val neighbours: (Face) -> Set<Face>,
) {
    private val axis = shaft.frame.z
    private val radius = shaft.radius - wall

    fun offset(at: Face, slot: Face, bore: Face, name: String): Body? {
        val bottom = slot.surface as Plane
        val flute = bore.surface as Cylinder
        val clear = shaft.frame.offAxis(flute.frame.origin) - flute.radius
        if (radius <= fit.linear || clear <= radius + fit.linear || (axis cross flute.frame.z).length > fit.angular) return null
        val sides = pieces(at).flatMap { cylinder -> cylinder.edges.filter(::axial).mapNotNull { flank(cylinder, it) } }.toMap()
        val floor = (bottom.frame.z cross axis).length <= fit.angular
        val clipped = if (floor) neighbours(slot).all { it === at || it === bore || it in sides } else slot in sides
        if (sides.isEmpty() || !clipped) return null
        val move = OffsetMove({ if (floor && it.name == slot.name) 0.0 else -wall }, fit, closing = true)
        val selected = if (body.shelledHeld.value.count == 1) body else Body(reachable(slot) { neighbours(it).toList() })
        return FlankStrips(selected, sides.values.toList()).closed()?.let { stock ->
            ShellChecks(wall, fit).hollow(stock, emptyList(), move, name)
        }
    }

    // The short arc stays on one side of the line of centres, so the nearer end bounds its distance.
    private fun scrap(piece: Face, tangent: Edge, roll: Cylinder): Edge? {
        val seam = piece.edges.singleOrNull { it !== tangent && axial(it) } ?: return null
        val beside = body.facesOn(seam).singleOrNull { it !== piece } ?: return null
        val smooth = !beside.forward && beside.surface is Cylinder && beside.surface.coincidesWith(roll, fit, seam.midpoint)
        val shift = seam.midpoint - piece.normalAtMiddleOf(seam) * wall
        val center = roll.frame.origin - shaft.frame.origin
        val across = axis cross center
        val ends = piece.loops.size == 1 && bounded(piece, tangent, seam)
        val short = smooth && ends && piece.edges.any { it.curve is Circle && it.end - it.start < PI }
        val along = (seam.midpoint - roll.frame.origin) dot across
        val end = (tangent.midpoint - roll.frame.origin) dot across
        return seam.takeIf { short && along * end > 0.0 && shaft.frame.offAxis(shift) > radius + fit.linear }
    }

    private fun pieces(at: Face) = reachable(at) { neighbours(it).filter(::onShaft) }

    private fun onShaft(face: Face): Boolean =
        face.forward && face.surface is Cylinder && face.surface.coincidesWith(shaft, fit, face.edges.first().midpoint)

    private fun axial(edge: Edge) = (edge.curve as? Line)?.let { (it.direction cross axis).length <= fit.angular } == true

    private fun flank(outer: Face, edge: Edge): Pair<Face, FlankStrip>? {
        val flat = body.facesOn(edge).singleOrNull { it !== outer && it.surface is Plane } ?: return null
        val tangent = flat.edges.singleOrNull { it !== edge && axial(it) } ?: return null
        return if (flat.loops.size == 1 && bounded(flat, edge, tangent)) strip(flat, edge, tangent) else null
    }

    private fun bounded(flat: Face, edge: Edge, tangent: Edge): Boolean {
        val ends = flat.edges.filterNot { it === edge || it === tangent }
        return ends.size == 2 && ends.all { end ->
            val side = body.facesOn(end).singleOrNull { it !== flat }
            side?.surface is Plane || side?.surface is Cone
        }
    }

    private fun strip(flat: Face, edge: Edge, tangent: Edge): Pair<Face, FlankStrip>? {
        val round = body.facesOn(tangent).singleOrNull { !it.forward && it.surface is Cylinder } ?: return null
        val roll = round.surface as Cylinder
        val distance = shaft.frame.offAxis(roll.frame.origin)
        val through = distance > radius && abs(distance - roll.radius - wall) < radius - fit.linear
        val parallel = (axis cross roll.frame.z).length <= fit.angular
        val smooth = smoothAlong(tangent, flat, round, fit)
        if (!through || !parallel || !smooth) return null
        if (!beyond(flat, tangent, edge)) return null
        val seam = scrap(round, tangent, roll)
        val lost = if (seam == null) listOf(flat) else listOf(flat, round)
        return flat to FlankStrip(lost, edge, seam ?: tangent)
    }

    // The shifted tangent line is outside the cylinder, and the rest of the flank lies farther out.
    private fun beyond(flat: Face, tangent: Edge, other: Edge): Boolean {
        val p = tangent.midpoint - flat.normalAtMiddleOf(tangent) * wall
        val d = p - shaft.frame.origin
        val radial = d - axis * (d dot axis)
        return radial.length > radius + fit.linear && (radial dot (other.midpoint - tangent.midpoint)) >= 0.0
    }
}
