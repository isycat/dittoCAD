package dittocad.kernel.construct

import dittocad.kernel.blend.closedLoop
import dittocad.kernel.blend.sectionNear
import dittocad.kernel.blend.walk
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Meeting
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.Touch
import dittocad.kernel.geometry.branchToward
import dittocad.kernel.geometry.offset
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.reachable
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sqrt

internal class RoundCrossings(
    private val thickness: Double,
    private val fit: Tolerance,
    private val open: Set<FaceName>,
    private val incident: (Edge) -> List<Face>,
) {
    fun joined(core: Body, groups: Collection<List<Face>>): Body =
        groups.asSequence().flatten().filter { it.forward }.fold(core) { current, taper ->
            outcomeOf { repair(current, taper) }.orNull() ?: current
        }

    private fun repair(core: Body, taper: Face): Body? {
        val cone = taper.surface as? Cone ?: return null
        val around = taper.loops.singleOrNull()?.coedges ?: return null
        val circles = around.count { it.edge.curve is Circle }
        if (circles !in 1..2) return null
        val mates = around.map { use -> incident(use.edge).singleOrNull { it !== taper && it.name !in open } ?: return null }
        return if (circles == 1) {
            SplineShoulder(core, thickness, fit, ::shifted).joined(taper, mates)
        } else {
            rounded(core, taper, cone, mates)
        }
    }

    private fun rounded(core: Body, taper: Face, cone: Cone, mates: List<Face>): Body? {
        val source = supports(mates, cone) ?: return null
        val inner = core.facesMeeting(taper.bounds, thickness + fit.linear)
            .singleOrNull { it.surface is Cone && shifted(taper, it) } ?: return null
        fun mate(other: Face) = core.facesBeside(inner).singleOrNull { shifted(other, it) }
        val sleeve = mate(source.round) ?: return null
        val cap = mate(source.top) ?: return null
        val fixed = Supports(inner, sleeve, cap)
        val patch = CrossedWalls(core, fixed, fit)
        return patch.rebuilt { face -> source.sides.any { shifted(it, face) } }
    }

    private class Source(val round: Face, val top: Face, val sides: List<Face>)

    private fun supports(mates: List<Face>, cone: Cone): Source? {
        val round = mates.singleOrNull { it.surface is Torus && !it.forward } ?: return null
        val top = mates.singleOrNull { axial(it, cone) } ?: return null
        val sides = mates - round - top
        val rolls = sides.filter { it.surface is Cylinder && !it.forward }
        val walls = sides.filter { it.surface is Plane }
        if (rolls.size != 2 || walls.size != 2 || sides.size != rolls.size + walls.size) return null
        return Source(round, top, sides)
    }

    private fun axial(face: Face, cone: Cone): Boolean {
        val plane = face.surface as? Plane ?: return false
        return (plane.frame.z cross cone.frame.z).length <= fit.angular
    }

    private fun shifted(source: Face, face: Face): Boolean {
        val target = source.surface.offset(if (source.forward) -thickness else thickness)
        return face.surface.coincidesWith(target, fit, face.edges.first().midpoint)
    }
}

private class Supports(val taper: Face, val round: Face, val cap: Face) {
    val cone = taper.surface as Cone
    val torus = round.surface as Torus
}

private class CrossedWalls(private val core: Body, private val fixed: Supports, private val fit: Tolerance) {
    private val cuts = CrossingEdges(fit)
    private val section = TaperSection(fixed.cone, fit)

    private fun other(face: Face, edge: Edge) = core.facesOn(edge).singleOrNull { it !== face }

    private fun rail(face: Face, mate: Face) = face.edges.singleOrNull { it.curve is Line && other(face, it) === mate }

    private fun baseEdge(torus: Face) = torus.edges.singleOrNull { edge ->
        val plane = other(torus, edge)?.surface as? Plane ?: return@singleOrNull false
        edge.curve is Circle && (plane.frame.z cross fixed.cone.frame.z).length <= fit.angular
    }

    private fun rim(neighbour: Face) = fixed.taper.edges.singleOrNull { it.curve is Circle && other(fixed.taper, it) === neighbour }

    fun rebuilt(matches: (Face) -> Boolean): Body? {
        if (fixed.taper.loops.size != 1 || fixed.round.loops.size != 1) return null
        val top = rim(fixed.cap) ?: return null
        val joint = rim(fixed.round) ?: return null
        val base = baseEdge(fixed.round) ?: return null
        val shelf = other(fixed.round, base) ?: return null
        val sides = listOf(base.startVertex, base.endVertex).map { vertex ->
            val end = support(vertex, shelf, matches) ?: return null
            side(end, vertex, joint.curve as Circle) ?: return null
        }
        return joined(top, joint, base, sides)
    }

    private fun joined(top: Edge, joint: Edge, base: Edge, sides: List<Side>): Body? {
        val cap = cuts.arc(top, sides.first().high, sides.last().high) ?: return null
        val (left, right) = sides
        val seam = cuts.arc(joint, left.low, right.low) ?: return null
        val across = listOf(left.upper, cap, right.upper)
        val roof = splice(fixed.cap, left.end.upper, across, right.upper.startVertex) ?: return null
        val wall = listOf(cap, seam) + sides.flatMap { it.wall }
        val ring = listOf(base, seam, left.mitre, right.mitre)
        val fronts = listOf(roof, panel(fixed.taper, wall), panel(fixed.round, ring))
        return assemble(fronts + sides.flatMap { it.trims })
    }

    private fun support(at: Vertex, shelf: Face, matches: (Face) -> Boolean): End? {
        val edge = core.edgesEnding(at).singleOrNull { it.curve is Line && shelf in core.facesOn(it) } ?: return null
        val roll = other(shelf, edge) ?: return null
        val cylinder = roll.surface as? Cylinder ?: return null
        if (abs(cylinder.radius - fixed.torus.minor) > fit.linear) return null
        if (!matches(roll)) return null
        val plane = core.facesBeside(roll).singleOrNull { it.surface is Plane && matches(it) } ?: return null
        if (fixed.taper in core.facesBeside(plane)) return null
        val upper = rail(plane, fixed.cap) ?: return null
        val lower = rail(plane, roll) ?: return null
        return End(plane, roll, upper, lower)
    }

    private class End(val plane: Face, val roll: Face, val upper: Edge, val lower: Edge)

    private class Side(val end: End, val upper: Edge, val wall: List<Edge>, val mitre: Edge, val trims: List<Trim>) {
        val high = upper.endVertex
        val low = mitre.endVertex
    }

    private fun side(end: End, foot: Vertex, circle: Circle): Side? {
        val high = section.at(end.upper.curve as Line, foot.position) ?: return null
        val point = section.at(end.lower.curve as Line, foot.position) ?: return null
        val cylinder = end.roll.surface as? Cylinder ?: return null
        val low = section.at(circle, cylinder, foot.position) ?: return null
        val upper = cuts.line(far(end.upper), high)
        val lower = cuts.line(far(end.lower), point)
        val side = cuts.section(fixed.taper, end.plane, high, point)
        val turn = cuts.section(fixed.taper, end.roll, point, low)
        val mitre = section.mitre(fixed.torus, cylinder, foot, low) ?: return null
        val wall = splice(end.plane, end.upper, listOf(upper, side, lower), lower.startVertex) ?: return null
        return splice(end.roll, end.lower, listOf(lower, turn, mitre), foot)?.let { roll ->
            Side(end, upper, listOf(side, turn), mitre, listOf(wall, roll))
        }
    }

    private fun far(edge: Edge) = listOf(edge.startVertex, edge.endVertex).maxBy { fixed.cone.frame.offAxis(it.position) }
    private class Trim(val before: Face, val after: Face) {
        val removed = before.edges - after.edges.toSet()
    }

    private fun panel(face: Face, edges: List<Edge>) = Trim(face, face.withLoops(listOf(closedLoop(edges, face.surface, face.forward))))

    private fun splice(face: Face, rail: Edge, path: List<Edge>, stop: Vertex): Trim? {
        val loop = face.loops.singleOrNull { rim -> rim.coedges.any { it.edge === rail } } ?: return null
        val from = path.first().startVertex
        val same = loop.coedges.single { it.edge === rail }.startVertex === from
        val rim = if (same) loop.coedges else loop.reversed().coedges
        val index = rim.indexOfFirst { it.edge === rail }
        val ordered = rim.drop(index) + rim.take(index)
        val keep = ordered.dropWhile { it.startVertex !== stop }
        if (keep.isEmpty()) return null
        val changed = Loop(walk(from, path) + keep)
        val next = if (same) changed else changed.reversed()
        return Trim(face, face.withLoops(face.loops.map { if (it === loop) next else it }))
    }

    private fun assemble(changes: List<Trim>): Body? {
        val replaced = changes.associate { it.before to listOf(it.after) }
        if (replaced.size != changes.size) return null
        val cut = changes.flatMapTo(linkedSetOf()) { it.removed }
        val region = fixed.taper.bounds.union(fixed.round.bounds).grown(fixed.torus.minor + fit.linear)
        val patch = reachable(fixed.taper) { face ->
            val edges = if (face in replaced) face.edges.filter { it in cut } else face.edges
            edges.flatMap(core::facesOn).filter { it in replaced || local(it, region) }
        }.toSet()
        val extras = patch - replaced.keys
        if (!replaced.keys.all { it in patch } || extras.none { it.surface is BSplineSurface }) return null
        val closed = extras.all { face ->
            face.edges.all { edge -> edge in cut || core.facesOn(edge).all { it in extras } }
        }
        return if (closed && cut.all { edge -> core.facesOn(edge).all { it in patch } }) {
            replace(replaced, extras)
        } else {
            null
        }
    }

    private fun replace(replaced: Map<Face, List<Face>>, extras: Set<Face>): Body? {
        val made = carriedBody(core, replaced + extras.associateWith { emptyList() }, emptyList())
        return made.takeIf { BodyCheck.soundSince(it, listOf(core), fit) }
    }

    private fun local(face: Face, region: Aabb): Boolean {
        if (face.loops.size != 1 || face.edges.any { it.isClosed }) return false
        return region.contains(face.bounds.min) && region.contains(face.bounds.max) && sideWall(face)
    }

    private fun sideWall(face: Face): Boolean {
        val axis = fixed.cone.frame.z
        return when (val surface = face.surface) {
            is BSplineSurface -> surface.degreeV == 1 && surface.net.first().size == 2
            is Plane -> abs(surface.frame.z dot axis) <= fit.angular
            is Torus -> surface.coincidesWith(fixed.torus, fit, face.edges.first().midpoint)
            is Cone -> abs(1.0 + surface.slope * fixed.cone.slope * (surface.frame.z dot axis)) <= fit.angular
            is Cylinder -> abs(surface.radius - fixed.torus.minor) <= fit.linear || abs(surface.radius - fixed.torus.major) <= fit.linear
            else -> false
        }
    }
}

internal class TaperSection(private val cone: Cone, private val fit: Tolerance) {
    private val axis = cone.frame.z

    fun at(rail: Line, side: Vec3): Vertex? {
        val centre = cone.frame.origin + axis * ((rail.origin - cone.frame.origin) dot axis)
        val radius = cone.radius + cone.slope * ((centre - cone.frame.origin) dot axis)
        return onCircle(centre, radius, rail, side)
    }

    fun at(arc: Circle, roll: Cylinder, side: Vec3): Vertex? {
        val centre = arc.frame.origin
        val direction = roll.frame.z
        val foot = roll.frame.origin + direction * ((centre - roll.frame.origin) dot direction)
        val height = (centre - foot) dot axis
        val radial = foot + axis * height - centre
        if (abs(height) >= roll.radius || radial.length <= fit.linear) return null
        val reach = sqrt(roll.radius * roll.radius - height * height)
        val start = centre + radial - radial.normalized() * reach
        return onCircle(centre, arc.radius, Line(start, direction), side)
    }

    fun mitre(torus: Torus, cylinder: Cylinder, foot: Vertex, low: Vertex): Edge? {
        val ends = listOf(foot.position, low.position)
        val box = Aabb.of(ends).grown(torus.minor)
        val touch = Touch(torus, cylinder, foot.position)
        val curve = branchToward(Meeting(torus, cylinder), touch, low.position - foot.position, box)
        val end = curve.parameter(low.position)
        if (end <= 0.0) return null
        return Edge(curve, 0.0, end, foot, low).takeIf { it.endGap <= fit.linear }
    }

    private fun onCircle(centre: Vec3, radius: Double, rail: Line, side: Vec3): Vertex? {
        if (radius <= fit.linear || abs(rail.direction dot axis) > fit.angular) return null
        val foot = rail.point(rail.parameter(centre))
        val along = (side - centre) dot rail.direction
        val distance = foot.distanceTo(centre)
        if (distance >= radius || abs(along) <= fit.linear) return null
        val reach = sqrt((radius - distance) * (radius + distance))
        return Vertex(foot + rail.direction * (sign(along) * reach))
    }
}

internal class CrossingEdges(private val fit: Tolerance) {
    fun section(a: Face, b: Face, p: Vertex, q: Vertex, tolerance: Tolerance = Tolerance.DEFAULT): Edge {
        val span = p.position.distanceTo(q.position)
        val ends = listOf(p.position, q.position)
        val curve = sectionNear(a.surface, b.surface, p.position, span, tolerance, ends, followed = true)
        val start = curve.parameter(p.position)
        val end = curve.parameter(q.position)
        val last = curve.period?.let { wrapped(end, start - it / 2, it) } ?: end
        return if (start < last) Edge(curve, start, last, p, q) else Edge(curve, last, start, q, p)
    }

    fun line(a: Vertex, b: Vertex): Edge {
        val delta = b.position - a.position
        return Edge(Line(a.position, delta.normalized()), 0.0, delta.length, a, b)
    }

    fun arc(guide: Edge, p: Vertex, q: Vertex): Edge? {
        val original = guide.curve as? Circle ?: return null
        val z = original.frame.z
        val shift = z * ((p.position - original.frame.origin) dot z)
        val origin = original.frame.origin + shift
        val circle = Circle(original.frame.copy(origin = origin), p.position.distanceTo(origin))
        val at = circle.parameter(guide.midpoint + shift)
        val a = wrapped(circle.parameter(p.position), at, circle.period)
        val b = wrapped(circle.parameter(q.position), at, circle.period)
        val edge = if (a < b) Edge(circle, b, a + circle.period, q, p) else Edge(circle, a, b + circle.period, p, q)
        return edge.takeIf { it.endGap <= fit.linear }
    }
}
