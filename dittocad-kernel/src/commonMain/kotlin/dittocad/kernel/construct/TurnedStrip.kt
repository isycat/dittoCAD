package dittocad.kernel.construct

import dittocad.kernel.blend.Section
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.hypot
import kotlin.math.sqrt

// Intersect the turning surface with the unchanged axial walls, keeping the old contour order.
internal class TurnedStrip(private val rim: RimStrips, section: Section, private val name: String, private val distance: Double?) {
    private val closed = distance != null
    private val source = rim.source
    private val parts = rim.parts
    private val fit = rim.fit
    private val borders = RoundBorders(fit)
    private val axis = if (rim.cone.slope > 0) rim.cone.frame.z else -rim.cone.frame.z
    private val origin = parts.first().circle.frame.origin
    private val frame = Frame.fromZ(origin, axis)
    private val outside = parts.first().radius
    private val start = parts.first().circle.radius
    private val slope = abs(rim.cone.slope)
    private val bevel = section is Section.Flat
    private val size = section.size
    private val major = outside - size
    private val across = size / hypot(1.0, slope)
    private val touch = if (bevel) outside - across * slope else major + across
    private val drop = (touch - start) / slope
    private val level = if (bevel) (outside - start) / slope + size else drop + across * slope
    private val lip = if (closed) touch + drop / slope else start
    private val equator = frame.copy(origin = origin + axis * level)
    private val rate = (outside - touch) / (level - drop)
    private val belt = if (bevel) Cone(equator, outside, rate) else Torus(equator, major, size)
    private val front = if (closed) Cone(frame, lip, -1.0 / slope) else rim.cone

    private class Stop(val next: Vertex, val change: Pair<Edge, Edge>?)
    private class End(val upper: Vertex, val middle: Vertex, val line: Edge, val turn: Edge)

    private fun radial(p: Vec3): Vec3 {
        val off = p - origin
        return off - axis * (off dot axis)
    }

    private fun clear(edge: Edge, wall: Face): Boolean = when (val surface = wall.surface) {
        is Cylinder -> (surface.frame.z cross axis).length <= fit.angular &&
            (edge.curve is Circle || frame.offAxis(surface.frame.origin) - surface.radius > touch + fit.linear)
        is Plane -> abs(surface.frame.z dot axis) <= fit.angular && chord(edge) > touch + fit.linear
        else -> false
    }

    private fun chord(edge: Edge): Double {
        val p = radial(edge.startVertex.position)
        val v = radial(edge.endVertex.position) - p
        val run = v dot v
        return if (run == 0.0) p.length else (p - v * ((p dot v) / run).coerceIn(0.0, 1.0)).length
    }

    private fun onBelt(point: Vec3): Vec3? {
        val offset = radial(point)
        val r = offset.length
        if (r <= touch + fit.linear || r > outside + fit.linear) return null
        val run = r - major
        val height = when {
            outside - r <= fit.linear -> level
            bevel -> level + (r - outside) / rate
            else -> level - sqrt((size - run) * (size + run))
        }
        return origin + offset + axis * height
    }

    private fun projected(point: Vertex): Stop? {
        val next = onBelt(point.position)?.let(::Vertex) ?: return null
        val line = source.edgesEnding(point).singleOrNull { edge ->
            val curve = edge.curve as? Line
            curve != null && (curve.direction cross axis).length <= fit.angular
        }
        return if (line != null) shortened(line, point, next) else seam(point, next)
    }

    private fun seam(point: Vertex, next: Vertex): Stop? {
        val wall = source.facesAt[point].orEmpty().singleOrNull { owner -> parts.none { it.face === owner } }
        return wall?.let { Stop(next, null) }
    }

    private fun shortened(line: Edge, point: Vertex, next: Vertex): Stop? {
        val far = if (line.startVertex === point) line.endVertex else line.startVertex
        if (((far.position - next.position) dot axis) <= fit.linear) return null
        val a = if (line.startVertex === point) next else line.startVertex
        val b = if (line.endVertex === point) next else line.endVertex
        return borders.between(line.curve, a, b, line)?.let { Stop(next, line to it.edge) }
    }

    private fun elevated(edge: Edge, wall: Face, stops: Map<Vertex, Stop>): Edge? {
        val a = stops.getValue(edge.startVertex).next
        val b = stops.getValue(edge.endVertex).next
        val circle = edge.curve as? Circle
        if (circle != null) {
            val rimCircle = Circle(circle.frame.copy(origin = equator.origin), outside)
            return Edge(rimCircle, edge.start, edge.end, a, b)
        }
        val curve = borders.crossing(belt, wall.surface, a, b) ?: return null
        return borders.between(curve, a, b)?.let { branch(it.edge, edge) }
    }

    // On a closed torus section two arcs join the same ends. Only one contains the old wall point lifted to the lower sheet.
    private fun branch(cut: Edge, old: Edge): Edge? {
        val curve = cut.curve
        val period = curve.period ?: return cut
        val through = onBelt(old.midpoint) ?: return null
        val at = wrapped(curve.parameter(through) - cut.start, 0.0, period)
        return if (at <= cut.end - cut.start) {
            cut
        } else {
            Edge(curve, cut.end, cut.start + period, cut.endVertex, cut.startVertex)
        }
    }

    fun make(): Body? {
        // The entire contact circle must reach the cap along its old bevel normals.
        if (drop <= fit.linear || (distance != null && distance + fit.linear < drop * hypot(1.0, slope) / slope)) return null
        val profile = parts.first().profile + parts.last().profile
        if (profile.any { !clear(it.key, it.value) }) return null
        val points = profile.keys.flatMap { listOf(it.startVertex, it.endVertex) }.distinct()
        val stops = points.associateWith { projected(it) ?: return null }
        return lifted(profile, stops)
    }

    private fun lifted(profile: Map<Edge, Face>, stops: Map<Vertex, Stop>): Body? {
        val lifted = profile.mapValues { (edge, wall) -> elevated(edge, wall, stops) ?: return null }
        val ends = parts.first().seams.associate { seam ->
            val upper = listOf(seam.startVertex, seam.endVertex).single { it !in stops }
            val lower = if (upper === seam.startVertex) seam.endVertex else seam.startVertex
            upper to end(upper, stops.getValue(lower).next)
        }
        val changes = stops.values.mapNotNull { it.change }.toMap() + lifted
        val sides = profile.values.distinct().associateWith { listOf(replaced(it, changes, stops)) }
        val caps = parts.associate { it.cap.edge to cap(it.cap.edge, ends) }
        val kept = if (closed) sides + (rim.flat to listOf(replaced(rim.flat, caps, emptyMap()))) else sides
        val cut = parts.associate { it.face to (pieces(it, ends, caps, lifted, stops) ?: return null) }
        val built = carriedBody(source, kept + cut, emptyList())
        return built.takeIf { BodyCheck.soundSince(it, listOf(source), fit) }
    }

    private fun changed(old: Coedge, changes: Map<Edge, Edge>, stops: Map<Vertex, Stop>): Coedge {
        val edge = changes[old.edge] ?: return old
        val from = stops[old.startVertex]?.next ?: old.startVertex
        return Coedge(edge, if (old.edge.curve is Circle) old.forward else edge.startVertex === from)
    }

    private fun replaced(face: Face, changes: Map<Edge, Edge>, stops: Map<Vertex, Stop>) = face.withLoops(
        face.loops.map { loop -> Loop(loop.coedges.map { changed(it, changes, stops) }) },
    )

    private fun end(at: Vertex, tip: Vertex): End {
        val unit = radial(at.position).normalized()
        val upper = if (closed) Vertex(origin + unit * lip) else at
        val middle = Vertex(origin + unit * touch + axis * drop)
        val run = middle.position - upper.position
        val line = Edge(Line(upper.position, run.normalized()), 0.0, run.length, upper, middle)
        val turn = if (bevel) {
            val link = tip.position - middle.position
            Edge(Line(middle.position, link.normalized()), 0.0, link.length, middle, tip)
        } else {
            val circle = Circle(Frame(equator.origin + unit * major, unit, axis), size)
            Edge(circle, -atan(slope), 0.0, middle, tip)
        }
        return End(upper, middle, line, turn)
    }

    private fun cap(edge: Edge, ends: Map<Vertex, End>): Edge {
        if (!closed) return edge
        val circle = Circle((edge.curve as Circle).frame, lip)
        return Edge(circle, edge.start, edge.end, ends.getValue(edge.startVertex).upper, ends.getValue(edge.endVertex).upper)
    }

    private fun pieces(
        part: RimStrip,
        ends: Map<Vertex, End>,
        caps: Map<Edge, Edge>,
        lifted: Map<Edge, Edge>,
        stops: Map<Vertex, Stop>,
    ): List<Face>? {
        val label = FaceName(listOf(part.face.name.value, part.cylinder.name.value).sorted().joinToString("|", "$name[", "]"))
        if (source.facesCalled(label).isNotEmpty()) return null
        val edge = part.cap.edge
        val circle = Circle(part.circle.frame.copy(origin = origin + axis * drop), touch)
        val arc = Edge(circle, edge.start, edge.end, ends.getValue(edge.startVertex).middle, ends.getValue(edge.endVertex).middle)
        val rail = Coedge(arc, part.cap.forward)
        val a = ends.getValue(part.cap.startVertex)
        val b = ends.getValue(part.cap.endVertex)
        val top = Coedge(caps.getValue(edge), part.cap.forward)
        val coneLoop = Loop(listOf(top, Coedge(b.line, true), rail.reversed(), Coedge(a.line, false)))
        val patch = Face(front, true, listOf(coneLoop), part.face.name, part.face.origins)
        val profile = part.contour.map { changed(it, lifted, stops) }
        val beltLoop = Loop(listOf(rail, Coedge(b.turn, true)) + profile + Coedge(a.turn, false))
        return listOf(patch, Face(belt, true, listOf(beltLoop), label))
    }
}
