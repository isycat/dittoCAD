package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.interiorPoints
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import kotlin.math.abs

internal class RoundOpening(
    private val body: Body,
    private val wall: Double,
    private val tolerance: Tolerance,
    private val neighbours: (Face) -> Set<Face> = body::facesBeside,
) {
    fun opened(open: Set<FaceName>, name: String): Body? {
        val slot = open.singleOrNull()?.let { body.facesCalled(it).singleOrNull() } ?: return null
        if (!suitable(slot)) return null
        return outcomeOf { through(slot, name) }.orNull()
    }

    class Passage(val core: Body, val tool: Body, val opens: (Body) -> Boolean)

    // A convex end folds into its cap while the concave end keeps its tangency circle.
    fun betweenEnds(slot: Face, name: String, hollow: () -> Body?): Passage? {
        val side = slot.surface as? Cylinder ?: return null
        if (!slot.forward || slot.loops.size != 1) return null
        if (side.radius <= wall + tolerance.linear) return null
        val ends = ends(slot, side) ?: return CurvedShoulders(wall, tolerance)
            .opening(slot, side, body::facesOn, name, hollow)
            ?.let { cut -> Passage(cut.core, cut.tool) { opens(it, cut.floor, slot, tolerance) } }
        val core = hollow() ?: return null
        val floor = core.facesMeeting(slot.bounds, wall + tolerance.linear).singleOrNull { face ->
            face.forward && face.surface is Cylinder && ends.match(face)
        } ?: return null
        val tool = opening(floor, slot, name, tolerance) ?: return null
        return Passage(core, tool) { opens(it, floor, slot, tolerance) }
    }

    private inner class Ends(val first: Edge, val last: Edge, val inset: Vec3) {
        fun match(face: Face) = follows(face, first, inset) && follows(face, last, Vec3.ZERO)
    }

    private fun ends(slot: Face, side: Cylinder): Ends? {
        val around = neighbours(slot)
        val (rounds, planes) = around.partition { it.surface is Torus }
        val flat = planes.size == 2 && planes.all { it.surface is Plane }
        if (!flat || around.size != slot.edges.size || rounds.size != 2) return null
        val roll = rounds.singleOrNull { it.forward } ?: return null
        val cove = rounds.single { !it.forward }
        val shift = wall - (roll.surface as Torus).minor
        return if (shift <= tolerance.linear) null else inset(slot, side, roll, cove, shift)
    }

    private fun inset(slot: Face, side: Cylinder, roll: Face, cove: Face, shift: Double): Ends? {
        val first = contact(slot, side, roll) ?: return null
        val last = contact(slot, side, cove) ?: return null
        val along = (last.midpoint - first.midpoint) dot side.frame.z
        val inset = side.frame.z * if (along > 0) shift else -shift
        return Ends(first, last, inset).takeIf { abs(along) > shift + tolerance.linear }
    }

    private fun contact(slot: Face, side: Cylinder, end: Face): Edge? {
        val edge = slot.edges.singleOrNull { it in end.edges } ?: return null
        val arc = edge.curve as? Circle ?: return null
        val round = end.surface as Torus
        val centred = listOf(arc.frame, round.frame).all {
            (it.z cross side.frame.z).length <= tolerance.angular && side.frame.offAxis(it.origin) <= tolerance.linear
        }
        val point = edge.midpoint
        val smooth = slot.normalAt(point).distanceTo(end.normalAt(point)) <= tolerance.angular
        return edge.takeIf { centred && smooth && arc.frame.origin.distanceTo(round.frame.origin) <= tolerance.linear }
    }

    private fun follows(floor: Face, rim: Edge, inset: Vec3): Boolean {
        val start = rim.curve as Circle
        val target = start.frame.origin + inset
        val at = rim.midpoint + inset - (rim.midpoint - start.frame.origin).normalized() * wall
        return floor.edges.any { edge ->
            val arc = edge.curve as? Circle ?: return@any false
            val span = abs((edge.end - edge.start) - (rim.end - rim.start))
            span <= tolerance.angular && arc.frame.origin.distanceTo(target) <= tolerance.linear &&
                edge.midpoint.distanceTo(at) <= tolerance.linear
        }
    }

    private fun suitable(slot: Face): Boolean {
        if (slot.surface is Plane) return neighbours(slot).any { it.surface is BSplineSurface }
        if (slot.loops.size != 1) return false
        if (slot.surface !is Cylinder || !slot.forward) return false
        val rim = neighbours(slot)
        val ends = rim.filter { it.forward && it.surface is Torus }
        val sides = rim.filter { it.surface is Plane }
        val closed = ends.all { (it.surface as Torus).minor < wall }
        return slot.edges.size == ends.size + sides.size && ends.size == 2 && sides.size == 2 && closed
    }

    private fun through(slot: Face, name: String): Body? {
        val faces = reachable(slot) { neighbours(it).toList() }.toSet()
        val part = Body(faces.toList())
        val fit = if (slot.loops.size > 1) DeMorganShell.workTolerance(part, tolerance) else tolerance.over(part)
        if (body.facesMeeting(part.bounds, fit.linear).any { it !in faces }) return null
        val resolution = if (slot.loops.size > 1) fit else tolerance
        val move = OffsetMove({ -wall }, resolution, true)
        val folds = FoldedRounds(part, wall, faces, move, fit)
        val reduced = (if (slot.loops.size > 1) folds.underOpening(slot) else folds.reduced()) ?: return null
        val core = ShellChecks(wall, resolution).hollow(reduced, emptyList(), RoundContacts(move, fit), name)
        val made = if (BodyCheck.findings(core, fit).isEmpty()) cut(part, slot, core, name, fit) else null
        return made?.let { folds.restored(it, name) }
    }

    private fun cut(part: Body, slot: Face, core: Body, name: String, fit: Tolerance): Body? {
        val floor = core.faceNamed(FaceName("$name.${slot.name.value}")) ?: return null
        val hole = when (slot.surface) {
            is Plane -> lifted(floor, core, slot, name, fit)
            else -> opening(floor, slot, name, fit)
        } ?: return null
        val walls = core.faces.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name, it.origins) }
        val stock = carriedBody(part, emptyMap(), walls)
        return if (BodyCheck.soundSince(stock, listOf(part), fit)) {
            joined(part, stock, hole, fit)?.takeIf { opens(it, floor, slot, fit) }
        } else {
            null
        }
    }

    private fun opens(made: Body, floor: Face, slot: Face, fit: Tolerance): Boolean = floor.interiorPoints().any { from ->
        val to = from + floor.normalAt(from) * wall
        val reaches = abs(slot.surface.signedDistance(to)) <= fit.linear && slot.locate(to, fit) == Containment.INSIDE
        reaches && made.locate(from, fit) == Containment.OUTSIDE && made.locate(to, fit) == Containment.OUTSIDE
    }

    private fun lifted(floor: Face, core: Body, slot: Face, name: String, fit: Tolerance): Body? {
        val plane = floor.surface as? Plane ?: return null
        if (floor.edges.isEmpty()) return null
        val point = plane.frame.origin
        val normal = floor.normalAt(point)
        val parallel = (slot.normalAt(point) - normal).length <= fit.angular
        val reaches = abs(slot.surface.signedDistance(point + normal * wall)) <= fit.linear
        return when {
            !parallel || !reaches -> null
            floor.loops.size == 1 -> LiftedWall(floor, core, slot, name, fit).tool()
            else -> BoredOpening(body, core, slot, wall, fit).tool(floor, name)
        }
    }

    private fun opening(floor: Face, slot: Face, name: String, fit: Tolerance): Body? {
        val bore = floor.surface as? Cylinder ?: return null
        val outer = slot.surface as Cylinder
        val radius = abs(outer.radius - bore.radius - wall) <= fit.linear
        val aligned = (outer.frame.z cross bore.frame.z).length <= fit.angular
        val centered = ((outer.frame.origin - bore.frame.origin) cross outer.frame.z).length <= fit.linear
        return if (radius && aligned && centered) RoundSector(wall, fit).way(floor, "$name.slot") else null
    }

    private fun joined(part: Body, stock: Body, hole: Body, fit: Tolerance): Body? {
        val made = Booleans.subtract(stock, hole, fit).orFail()
        val valid = !made.isEmpty && BodyCheck.soundSince(made, listOf(part), fit)
        if (!valid || made.fit > maxOf(part.fit, fit.linear)) return null
        val left = made.faces.toSet()
        val before = part.faces.toSet()
        val replaced = (before - left).associateWith { emptyList<Face>() }
        return carriedBody(body, replaced, (left - before).toList()).takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }
}

internal class RoundSector(private val wall: Double, private val fit: Tolerance) {
    fun way(floor: Face, name: String): Body? {
        val tube = floor.surface as? Cylinder ?: return null
        val arcs = floor.edges.filter { it.curve is Circle }
        val lines = floor.edges.filter { it.curve is Line }
        val plain = floor.forward && floor.edges.size == arcs.size + lines.size && floor.loops.size == 1
        if (!plain || arcs.size != 2 || lines.size != 2) return null
        val axis = tube.frame.z
        val ends = arcs.map { it.curve as Circle }
        val square = ends.all {
            val close = ((it.frame.origin - tube.frame.origin) cross axis).length <= fit.linear
            close && (it.frame.z cross axis).length <= fit.angular && abs(it.radius - tube.radius) <= fit.linear
        }
        val straight = lines.all { ((it.endVertex.position - it.startVertex.position) cross axis).length <= fit.linear }
        val angles = arcs.map { it.end - it.start }
        val matching = abs(angles.first() - angles.last()) <= fit.angular
        return if (square && straight && matching) sector(floor, tube, name) else null
    }

    private fun sector(floor: Face, tube: Cylinder, name: String): Body {
        val axis = tube.frame.z
        val edge = floor.edges.first { it.curve is Circle }
        val orbit = edge.curve as Circle
        val zero = if ((orbit.frame.z dot axis) > 0) edge.startVertex else edge.endVertex
        val ray = (zero.position - orbit.frame.origin).normalized()
        val levels = floor.edges.map { (it.midpoint - tube.frame.origin) dot axis }
        val span = levels.max() - levels.min()
        val frame = Frame(tube.frame.origin + axis * levels.min(), ray, axis)
        val r = tube.radius
        val b = r + wall
        val profile = Profile.polygon(listOf(Vec2(r, 0.0), Vec2(b, 0.0), Vec2(b, span), Vec2(r, span)))
        val along = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        return Solids.revolve(profile, frame, along, edge.end - edge.start, name, fit).orFail()
    }
}
