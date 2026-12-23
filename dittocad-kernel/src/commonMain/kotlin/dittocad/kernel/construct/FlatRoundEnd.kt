package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.over
import dittocad.kernel.topology.reachable
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.tan

internal fun flatEndAcrossRim(body: Body, rounds: List<Round>, tolerance: Tolerance): Body? {
    val round = rounds.singleOrNull() ?: return null
    if (round.chain != setOf(round.face)) return null
    val seed = body.faceNamed(round.face) ?: return null
    return outcomeOf { FlatRoundEnd(body, tolerance.over(body)).removed(seed) }.orNull()
}

internal class FlatRoundEnd(
    private val body: Body,
    private val fit: Tolerance,
    private val incident: (Edge) -> List<Face> = body::facesOn,
) {
    fun removed(seed: Face): Body? {
        val axis = (seed.surface as? Cylinder)?.frame ?: return null
        return Strip(axis).removed(seed)
    }

    private inner class Strip(private val axis: Frame) {
        private fun coaxial(frame: Frame) = (frame.z cross axis.z).length <= fit.angular && axis.offAxis(frame.origin) <= fit.linear

        private fun around(edge: Edge) = (edge.curve as? Circle)?.let { coaxial(it.frame) } == true

        private fun across(face: Face, edge: Edge) = incident(edge).singleOrNull { it !== face }

        private fun turns(face: Face): Boolean = when (val surface = face.surface) {
            is Torus -> coaxial(surface.frame) && surface.major > surface.minor
            is Cone -> coaxial(surface.frame)
            else -> false
        }

        private fun square(face: Face): Boolean {
            val plane = face.surface as? Plane ?: return false
            return (plane.frame.z cross axis.z).length <= fit.angular
        }

        fun removed(seed: Face): Body? {
            val strip = reachable(seed) { face ->
                face.edges.filter(::around).mapNotNull { across(face, it) }.filter(::turns)
            }.toSet()
            if (strip.size == 1 || !strip.all { section(it, strip) }) return null
            val arcs = strip.flatMapTo(LinkedHashSet()) { it.edges.filter(::around) }
            val caps = arcs.flatMap(incident).filterNot { it in strip }
            val capped = caps.distinct().size == 2 && caps.size == 2 && caps.all(::square)
            return if (capped) projection(arcs.first())?.make(seed, strip, arcs) else null
        }

        private fun projection(first: Edge): Projection? {
            val sweep = first.end - first.start
            if (sweep <= fit.angular || sweep > PI + fit.angular) return null
            val radial = first.midpoint - (first.curve as Circle).frame.origin
            val out = (radial - axis.z * (radial dot axis.z)).normalized()
            return Projection(axis, out, sweep)
        }

        private fun section(face: Face, strip: Set<Face>): Boolean {
            val (arcs, rails) = face.edges.partition(::around)
            if (face.loops.size != 1 || arcs.size != 2 || rails.size != 2) return false
            val sides = rails.mapNotNull { across(face, it) }
            if (sides.distinct().size != 2 || sides.any { it in strip }) return false
            val supported = rails.zip(sides).all { (edge, wall) -> smoothAlong(edge, face, wall, fit) }
            return supported && when (val surface = face.surface) {
                is Torus -> paired(rails, sides, surface)
                else -> rails.all { it.curve is Line } && sides.all { it.surface is Plane }
            }
        }

        private fun paired(rails: List<Edge>, sides: List<Face>, turn: Torus): Boolean {
            val sweeps = rails.map { it.end - it.start }
            if (sweeps.any { it >= PI } || abs(sweeps.first() - sweeps.last()) > fit.angular) return false
            return rails.zip(sides).all { (rail, side) -> supported(rail, side, turn) }
        }

        private fun supported(rail: Edge, side: Face, turn: Torus): Boolean {
            val circle = rail.curve as? Circle ?: return false
            val wall = side.surface as? Cylinder ?: return false
            val same = abs(wall.radius - circle.radius) <= fit.linear && abs(turn.minor - circle.radius) <= fit.linear
            val along = (circle.frame.z cross wall.frame.z).length <= fit.angular && abs(circle.frame.z dot axis.z) <= fit.angular
            return same && along && wall.frame.offAxis(circle.frame.origin) <= fit.linear
        }
    }

    private inner class Projection(private val axis: Frame, private val out: Vec3, private val sweep: Double) {
        private val acrossEnd = axis.z cross out

        // At radius r the flat meets each wall r tan(sweep / 4) either side of the arc's midpoint.
        private val width = tan(sweep / 4.0)

        fun make(seed: Face, strip: Set<Face>, arcs: Set<Edge>): Body? {
            val tips = arcs.flatMap { mapped(it) ?: return null }.toMap()
            if (tips.size != 2 * arcs.size) return null
            val edges = strip.flatMapTo(LinkedHashSet()) { it.edges }
            return placed(edges, tips)?.let { joined(seed, strip, tips, it) }
        }

        private fun placed(edges: Set<Edge>, tips: Map<Vertex, Vertex>): Map<Edge, Edge>? {
            val seams = edges.mapNotNull { edge -> seam(edge, tips)?.let { edge to it } }.toMap()
            if (seams.size != edges.size) return null
            val ends = tips.keys.map { tip ->
                body.edgesEnding(tip).singleOrNull { it !in edges } ?: return null
            }.toSet()
            val extended = ends.mapNotNull { edge -> continued(edge, tips)?.let { edge to it } }.toMap()
            return if (extended.size == ends.size) seams + extended else null
        }

        private fun mapped(edge: Edge): List<Pair<Vertex, Vertex>>? {
            val circle = edge.curve as Circle
            if (edge.isClosed || abs(edge.end - edge.start - sweep) > fit.angular) return null
            val mid = circle.frame.origin + out * circle.radius
            if (mid.distanceTo(edge.midpoint) > fit.linear) return null
            return listOf(edge.startVertex, edge.endVertex).map { tip ->
                val side = if (((tip.position - mid) dot acrossEnd) > 0.0) acrossEnd else -acrossEnd
                tip to Vertex(mid + side * (circle.radius * width))
            }
        }

        private fun continued(edge: Edge, tips: Map<Vertex, Vertex>): Edge? {
            val line = edge.curve as? Line ?: return null
            if ((edge.startVertex in tips) == (edge.endVertex in tips)) return null
            val a = tips[edge.startVertex] ?: edge.startVertex
            val b = tips[edge.endVertex] ?: edge.endVertex
            val s = line.parameter(a.position)
            val t = line.parameter(b.position)
            val holds = line.point(s).distanceTo(a.position) <= fit.linear && line.point(t).distanceTo(b.position) <= fit.linear
            return if (holds && t > s) Edge(line, s, t, a, b) else null
        }

        private fun seam(edge: Edge, tips: Map<Vertex, Vertex>): Edge? {
            val a = tips[edge.startVertex] ?: return null
            val b = tips[edge.endVertex] ?: return null
            val d = b.position - a.position
            val arc = edge.curve as? Circle
            return when {
                d.length <= fit.linear -> null
                arc != null && abs(arc.frame.z dot axis.z) <= fit.angular -> ellipse(arc, a, b)
                else -> Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b)
            }
        }

        private fun ellipse(arc: Circle, a: Vertex, b: Vertex): Edge {
            val side = if (((a.position - axis.origin) dot acrossEnd) > 0.0) acrossEnd else -acrossEnd
            val along = out + side * width
            val centre = axis.origin + axis.z * ((arc.frame.origin - axis.origin) dot axis.z) + along * axis.offAxis(arc.frame.origin)
            val seam = Ellipse(Frame(centre, along.normalized(), axis.z), arc.radius * along.length, arc.radius)
            val s = seam.parameter(a.position)
            val t = seam.parameter(b.position)
            val span = wrapped(t - s, 0.0, seam.period)
            return if (span < PI) Edge(seam, s, s + span, a, b) else Edge(seam, t, t + seam.period - span, b, a)
        }

        private fun joined(seed: Face, strip: Set<Face>, tips: Map<Vertex, Vertex>, changed: Map<Edge, Edge>): Body? {
            val touched = changed.keys.flatMapTo(LinkedHashSet(), incident)
            val made = touched.associateWith { face ->
                val loops = face.loops.map { loop ->
                    val uses = loop.coedges.map { use ->
                        val edge = changed[use.edge]
                        if (edge == null) use else Coedge(edge, (tips[use.startVertex] ?: use.startVertex) === edge.startVertex)
                    }
                    Loop(uses)
                }
                listOf(if (face in strip) across(face, seed, loops) else face.withLoops(loops))
            }
            return carriedBody(body, made, emptyList()).takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
        }

        private fun across(face: Face, seed: Face, loops: List<Loop>): Face {
            val ends = face.edges.filter { edge -> (edge.curve as? Circle)?.let { abs(it.frame.z dot axis.z) > fit.angular } == true }
            val p = ends.first().midpoint
            val surface: Surface = when (val turn = face.surface) {
                is Torus -> Cylinder(Frame(turn.frame.origin + out * turn.major, out, -axis.z), turn.minor)
                else -> Plane(Frame.fromZ(p, acrossEnd cross (ends.last().midpoint - p)))
            }
            val forward = (surface.normal(surface.parameters(p)) dot face.normalAt(p)) > 0.0
            val name = if (face === seed) Wedges.endNameOf(seed.name) else face.name
            return Face(surface, forward, loops, name, face.origins + face.name)
        }
    }
}
