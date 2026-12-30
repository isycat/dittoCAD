package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.foldsOffset
import dittocad.kernel.geometry.sweepWay
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

internal class Recess(val rim: Loop, val floor: Face, val sides: Set<Face>, val depth: Double)

internal class BlindCuts(private val body: Body, private val fit: Tolerance, private val wall: Double) {
    private fun across(face: Face, edge: Edge) = body.facesOn(edge).singleOrNull { it !== face }

    private fun parallel(face: Face, normal: Vec3): Boolean {
        val plane = face.surface as? Plane ?: return false
        val other = face.normalAt(plane.frame.origin)
        return (normal dot other) > 0.0 && (normal cross other).length <= fit.angular
    }

    private fun square(face: Face, normal: Vec3): Boolean = when (val surface = face.surface) {
        is Plane -> abs(surface.frame.z dot normal) <= fit.angular
        is BSplineSurface -> surface.sweepWay(fit)?.let { (it cross normal).length <= fit.angular } == true
        else -> false
    }

    private fun side(face: Face, normal: Vec3, top: Edge): Face? {
        if (face.loops.size != 1 || !square(face, normal)) return null
        val ends = face.edges.filter { edge ->
            val direction = (edge.curve as? Line)?.direction
            direction == null || (direction cross normal).length > fit.angular
        }
        val floor = ends.singleOrNull { it !== top }?.let { across(face, it) }
        return floor?.takeIf { ends.size == 2 && parallel(it, normal) }
    }

    private fun walls(high: Face, rim: Loop, normal: Vec3): Map<Face, Face>? = rim.coedges.mapNotNull { use ->
        val owner = across(high, use.edge) ?: return@mapNotNull null
        side(owner, normal, use.edge)?.let { owner to it }
    }.toMap().takeIf { it.size == rim.coedges.size }

    fun of(high: Face, rim: Loop): Recess? {
        val plane = high.surface as? Plane ?: return null
        val normal = high.normalAt(plane.frame.origin)
        val sides = walls(high, rim, normal) ?: return null
        return sides.values.distinct().singleOrNull()?.let { floor ->
            val depth = (plane.frame.origin - (floor.surface as Plane).frame.origin) dot normal
            val cut = Recess(rim, floor, sides.keys, depth)
            cut.takeIf { depth > fit.linear && depth < wall - fit.linear && closed(high, cut) }
        }
    }

    private fun closed(high: Face, cut: Recess): Boolean = body.facesBeside(cut.floor) == cut.sides && cut.sides.all { face ->
        body.facesBeside(face).all { it === cut.floor || it === high || it in cut.sides }
    }

    fun stock(high: Face, cuts: List<Recess>): Body? {
        val removed = cuts.flatMap { it.sides + it.floor }.toSet()
        val rims = cuts.map { it.rim }.toSet()
        val remaining = high.loops.filterNot { it in rims }
        if (remaining.isEmpty()) return null
        val replaced = removed.associateWith { emptyList<Face>() } + (high to listOf(high.withLoops(remaining)))
        val stock = carriedBody(body, replaced, emptyList())
        return stock.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }
}

internal class RecessWalls(private val body: Body, private val wall: Double, private val asked: Tolerance) {
    private val fit = asked.over(body)
    private val reader = BlindCuts(body, fit, wall)

    fun opened(open: Set<FaceName>, staying: Set<FaceName>, failure: Failure, name: String): Body? {
        val slot = open.singleOrNull()?.let(body::faceCalled)
        return slot?.let { hollow(failure.faces, it, name) } ?: SeamShell(body, asked).opened(open, staying, wall, name, failure.at)
    }

    private fun hollow(failed: List<FaceName>, slot: Face, name: String): Body? {
        val crease = body.facesCalledAny(failed).singleOrNull() ?: return null
        if (!folds(crease) || slot.surface is Plane || body.shelledHeld.value.count != 1) return null
        return outcomeOf { base(crease)?.let { (cap, one) -> opened(cap, one, slot, name) } }.orNull()
    }

    private fun folds(face: Face): Boolean = (face.surface as? BSplineSurface)?.foldsOffset(if (face.forward) -wall else wall) == true

    private fun base(crease: Face): Pair<Face, Recess>? {
        val creaseEdges = crease.edges.toCollection(LinkedHashSet())
        return body.facesBeside(crease).firstNotNullOfOrNull { cap ->
            if (cap.surface !is Plane) return@firstNotNullOfOrNull null
            val rim = cap.loops.firstOrNull { loop -> loop.coedges.any { it.edge in creaseEdges } }
            rim?.let { reader.of(cap, it) }?.let { cap to it }
        }
    }

    // The undented stock defines the hollow. Only its end changes under equal-depth marks.
    private fun opened(cap: Face, one: Recess, slot: Face, name: String): Body? {
        val cuts = cap.loops.mapNotNull { reader.of(cap, it) }.filter { abs(it.depth - one.depth) <= fit.linear }
        val stock = reader.stock(cap, cuts) ?: return null
        if (cuts.isEmpty() || stock.faceCalled(slot.name) !== slot) return null
        val move = OffsetMove({ if (it.name == slot.name) wall else -wall }, fit, closing = true)
        val hollow = ShellChecks(wall, fit).hollow(stock, emptyList(), move, name)
        return tool(cap, cuts, hollow, name)?.let { mask ->
            val cavity = Booleans.subtract(hollow, mask, fit).orFail()
            val made = Booleans.subtract(body, cavity, fit).orFail()
            made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        }
    }

    private fun tool(cap: Face, cuts: List<Recess>, hollow: Body, name: String): Body? {
        val bore = cap.edges.singleOrNull { edge ->
            edge.isClosed && edge.curve is Circle && body.facesOn(edge).any { it.surface is Cylinder && !it.forward }
        } ?: return null
        val circle = inside(cap, bore, hollow, name) ?: return null
        val normal = -cap.normalAt(bore.midpoint)
        val center = (bore.curve as Circle).frame.origin
        val arm = cuts.first().rim.coedges.first().startVertex.position - center
        val radial = (arm - normal * (arm dot normal)).normalized()
        val frame = Frame(center, radial, normal cross radial)
        val disk = Traced.Round(Vec2(0.0, 0.0), circle.radius)
        val edges = cuts.flatMap { it.rim.coedges.map { use -> use.edge } }
        return StrokeEnvelope(frame, wall, fit).path(edges, disk)?.let { outline ->
            Solids.extrude(Profile(outline), frame, wall + cuts.first().depth, "$name.recess", fit).orFail()
        }
    }

    private fun inside(cap: Face, bore: Edge, hollow: Body, name: String): Circle? {
        val side = body.facesOn(bore).singleOrNull { it !== cap && !it.forward && it.surface is Cylinder } ?: return null
        val end = hollow.facesCalled(FaceName("$name.${cap.name.value}")).singleOrNull() ?: return null
        val behind = FaceName("$name.${side.name.value}")
        return end.edges.singleOrNull { edge ->
            edge.isClosed && edge.curve is Circle && hollow.facesOn(edge).any { it.name == behind && !it.forward }
        }?.let { edge -> (edge.curve as Circle).takeIf { supports(cap, bore.curve as Circle, it) } }
    }

    private fun supports(cap: Face, start: Circle, end: Circle): Boolean {
        val normal = cap.normalAt(start.frame.origin)
        val target = start.frame.origin - normal * wall
        val parallel = (start.frame.z cross normal).length <= fit.angular && (end.frame.z cross normal).length <= fit.angular
        return parallel && target.distanceTo(end.frame.origin) <= fit.linear && abs(end.radius - start.radius - wall) <= fit.linear
    }
}
