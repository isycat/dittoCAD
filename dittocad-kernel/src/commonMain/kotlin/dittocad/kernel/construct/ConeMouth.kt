package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.over
import dittocad.kernel.topology.parameterArea
import dittocad.kernel.topology.reachable
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs

internal class ConeMouth(
    private val body: Body,
    private val wall: Double,
    private val tolerance: Tolerance,
    private val neighbours: (Face) -> Set<Face> = body::facesBeside,
) {
    fun opened(open: Set<FaceName>, name: String): Body? {
        val slot = open.singleOrNull()?.let { body.facesCalled(it).singleOrNull() } ?: return null
        val simple = slot.forward && slot.loops.singleOrNull()?.coedges?.size == 4
        if (!simple || slot.surface !is Cone) return null
        return outcomeOf { through(slot, name) }.orNull()
    }

    private fun through(slot: Face, name: String): Body? {
        val rim = neighbours(slot)
        val sides = rim.filter { it.surface is BSplineSurface }
        val turns = rim.filter { it.surface is Cylinder }
        if (sides.size != 2 || turns.size != 2 || sides.any { !neighbours(it).containsAll(turns) }) return null
        val faces = reachable(slot) { neighbours(it).toList() }.toSet()
        val part = Body(faces.toList())
        val fit = tolerance.over(part)
        val guide = PortRounds(OffsetMove({ -wall }, tolerance, true), part, fit)
        val apart = body.facesMeeting(part.bounds, fit.linear).all { it in faces }
        if (!apart || sides.any { guide.roll(it) == null }) return null
        val core = ShellChecks(wall, tolerance).hollow(part, emptyList(), guide, name)
        // The new contacts have to meet at the part's own accuracy, without the margin for comparing two bodies.
        val strict = tolerance.copy(linear = part.fit.coerceIn(tolerance.linear, fit.linear))
        val opening = ConeOpening(slot, name, strict.linear)
        return opening.make(part, core, guide)?.join(body, part, strict)
    }
}

private class PortFaces(private val changes: Map<Face, List<Face>>, private val added: List<Face>) {
    fun join(body: Body, part: Body, fit: Tolerance): Body? {
        val made = carriedBody(part, changes, added)
        if (made.fit > fit.linear || BodyCheck.findings(made, fit).isNotEmpty()) return null
        return carriedBody(body, changes, added).takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }
}

private class PortBorder(val outside: Coedge, val face: Face, val inside: Coedge, val back: Face) {
    val radius get() = (back.surface as Cylinder).radius

    fun followedBy(wall: PortBorder) = outside.endVertex === wall.outside.startVertex && inside.endVertex === wall.inside.startVertex
}

private class ConeOpening(private val slot: Face, private val name: String, private val fit: Double) {
    private val cone = slot.surface as Cone

    fun make(part: Body, core: Body, guide: PortRounds): PortFaces? {
        val floor = core.faceNamed(behind(slot)) ?: return null
        val rim = ordered(part, core, floor) ?: return null
        val walls = core.faces.filter { it !== floor }.map {
            Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name, it.origins)
        }
        return cut(rim, guide, walls)
    }

    private fun behind(face: Face) = FaceName("$name.${face.name.value}")

    private fun ordered(part: Body, core: Body, floor: Face): List<PortBorder>? {
        val inside = floor.loops.singleOrNull()?.coedges?.takeIf { it.size == 4 } ?: return null
        fun border(outer: Coedge): PortBorder? {
            val side = part.facesOn(outer.edge).singleOrNull { it !== slot } ?: return null
            val back = core.faceNamed(behind(side)) ?: return null
            return inside.singleOrNull { use -> back.loops.any { loop -> loop.coedges.any { it.edge == use.edge } } }
                ?.let { PortBorder(outer, side, it, back) }
        }
        val borders = slot.loops.single().coedges.mapNotNull(::border)
        val turns = borders.filter { it.back.surface is Cylinder }
        if (borders.size != inside.size || turns.size != 2 || !turns.all(::short)) return null
        val first = borders.indexOf(turns.minBy { it.radius })
        val ordered = borders.drop(first) + borders.take(first)
        val joined = ordered.indices.all { ordered[it].followedBy(ordered[(it + 1) % ordered.size]) }
        val middle = ordered[2]
        val offset = !ordered.first().back.forward && middle.back.forward
        return ordered.takeIf { joined && offset && middle in turns && it.first().radius + fit < middle.radius }
    }

    private fun short(border: PortBorder): Boolean = listOf(border.outside, border.inside).all {
        val edge = it.edge
        edge.curve is Circle && edge.end - edge.start < PI && !edge.isClosed
    }

    private fun cut(rim: List<PortBorder>, guide: PortRounds, walls: List<Face>): PortFaces? {
        val left = strip(rim[1], guide, true)
        val right = strip(rim[3], guide, false)
        if (left == null || right == null) return null
        val lower = ring(left.low, right.low, rim.first().radius)
        val upper = ring(left.high, right.high, rim[2].radius)
        if (lower == null || upper == null) return null
        val ends = listOf(
            Loop(listOf(rim.first().outside, left.first, lower, right.first.reversed())),
            Loop(listOf(rim[2].outside, right.last.reversed(), upper.reversed(), left.last)),
        )
        val patches = ends.mapIndexed { i, loop ->
            Face(cone, slot.forward, listOf(loop), if (i == 0) slot.name else FaceName("$name.rim"), slot.origins)
        }
        val changes = mapOf(slot to patches, left.changed(), right.changed())
        val turns = listOf(
            collar(rim.first(), listOf(lower.reversed(), left.lower, rim.first().inside.reversed(), right.lower.reversed())),
            collar(rim[2], listOf(upper, right.upper, rim[2].inside.reversed(), left.upper.reversed())),
        )
        return PortFaces(changes, walls + turns + left.bend(name) + right.bend(name))
    }

    private fun collar(border: PortBorder, uses: List<Coedge>): Face {
        val back = border.back
        return Face(back.surface, !back.forward, listOf(Loop(uses)), FaceName("${back.name.value}.turn"), back.origins)
    }

    private fun strip(side: PortBorder, guide: PortRounds, rising: Boolean): PortStrip? {
        val chart = guide.roll(side.face)?.band() ?: return null
        val edge = side.outside.edge
        if (edge.isClosed || edge.extremes(cone.frame.z).isNotEmpty()) return null
        fun split(i: Int) = edge.passing(chart.contact(i), fit)?.takeIf { it > edge.start && it < edge.end }
        val a = split(0)
        val b = split(1)
        val forward = side.outside.forward == rising
        return when {
            a == null || b == null || a == b -> null
            (a < b) != forward -> null
            else -> PortStrip(side, chart, a, b, rising)
        }
    }

    private fun ring(a: Vertex, b: Vertex, radius: Double): Coedge? {
        val axis = cone.frame.z
        val origin = cone.frame.origin + axis * ((radius - cone.radius) / cone.slope)
        val x = (a.position - origin).let { (it - axis * (it dot axis)).normalized() }
        val y = axis cross x
        val direction = y dot (b.position - origin)
        if (abs(direction) <= fit) return null
        val arc = Circle(Frame(origin, x, if (direction > 0) y else -y), radius)
        val angle = arc.parameter(b.position)
        return if (angle > 0.0 && angle < PI) Coedge(Edge(arc, 0.0, angle, a, b), true) else null
    }
}

private class PortStrip(private val side: PortBorder, private val chart: ConicBand, a: Double, b: Double, private val rising: Boolean) {
    private val edge = side.outside.edge
    private val along = if (rising) side.outside else side.outside.reversed()
    private val inner = if (rising) side.inside else side.inside.reversed()
    val low = Vertex(edge.curve.point(a))
    val high = Vertex(edge.curve.point(b))
    val first = piece(along.startVertex, along.startParameter, low, a)
    private val middle = piece(low, a, high, b)
    val last = piece(high, b, along.endVertex, along.endParameter)
    val lower = Coedge(chart.link(low, inner.startVertex, 0), true)
    val upper = Coedge(chart.link(high, inner.endVertex, 1), true)

    private fun piece(p: Vertex, start: Double, q: Vertex, end: Double): Coedge = if (along.forward) {
        Coedge(Edge(edge.curve, start, end, p, q), true)
    } else {
        Coedge(Edge(edge.curve, end, start, q, p), false)
    }

    fun changed(): Pair<Face, List<Face>> {
        val split = Loop(listOf(first, middle, last))
        val uses = if (rising) split.reversed().coedges else split.coedges
        val loops = side.face.loops.map { loop -> Loop(loop.coedges.flatMap { if (it.edge === edge) uses else listOf(it) }) }
        return side.face to listOf(side.face.withLoops(loops))
    }

    fun bend(name: String): Face {
        val strip = Loop(listOf(middle, upper, inner.reversed(), lower.reversed()))
        val loops = listOf(if (rising) strip else strip.reversed())
        val id = FaceName("$name.${side.face.name.value}.bend")
        val face = Face(chart.surface, true, loops, id, side.face.origins)
        return if (face.parameterArea() > 0.0) face else Face(face.surface, false, loops, id, face.origins)
    }
}
