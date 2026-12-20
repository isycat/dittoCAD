package dittocad.kernel.blend

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs

// A fill beside a tapered wall can reach across both the upright and the flat ledge above it.
internal class StepStop(private val body: Body, private val edge: Edge, private val tolerance: Tolerance) {
    fun cut(distance: Double, name: String): RuledStop.Cut? {
        if (edge.curve !is Line || edge.isClosed) return null
        val faces = body.facesOn(edge)
        val wall = faces.singleOrNull { it.surface is Cone } ?: return null
        val flank = faces.singleOrNull { it.surface is BSplineSurface }
        return flank?.let { Foot(wall, it).cut(distance, name) }
    }

    private class Turn(val at: Vertex, val face: Face, val across: Edge, val side: Edge)

    private class Step(val first: Turn, val middle: Turn, val last: Turn)

    private inner class Foot(val wall: Face, val flank: Face) {
        private fun turn(at: Vertex, before: Face): Turn? {
            val edges = body.edgesEnding(at)
            if (edges.size != CORNER_FACES) return null
            val face = body.facesAt[at].orEmpty().singleOrNull { it !== before && it !== flank } ?: return null
            fun common(other: Face) = edges.singleOrNull { face in body.facesOn(it) && other in body.facesOn(it) }
            val across = common(before)?.takeIf { it.curve is Circle }
            return across?.let { arc -> common(flank)?.let { Turn(at, face, arc, it) } }
        }

        private fun next(point: Turn): Turn? {
            if (point.side.isClosed) return null
            val other = if (point.at === point.side.startVertex) point.side.endVertex else point.side.startVertex
            return turn(other, point.face)
        }

        private fun step(at: Vertex): Step? {
            val first = turn(at, wall)?.takeIf { it.face.surface is Cylinder } ?: return null
            val middle = next(first)?.takeIf { it.face.surface is Plane } ?: return null
            return next(middle)?.takeIf { it.face.surface is Cone }?.let { Step(first, middle, it) }?.takeIf(::aligned)
        }

        private fun aligned(step: Step): Boolean {
            val cone = wall.surface as Cone
            val axis = cone.frame
            val flat = (step.middle.face.surface as Plane).frame
            val upright = (step.first.face.surface as Cylinder).frame
            val upper = (step.last.face.surface as Cone).frame
            fun parallel(frame: Frame) = (axis.z cross frame.z).length <= tolerance.angular
            fun coaxial(frame: Frame) = parallel(frame) && axis.offAxis(frame.origin) <= tolerance.linear
            return parallel(flat) && coaxial(upright) && coaxial(upper) &&
                abs(cone.signedDistance(step.last.at.position)) <= tolerance.linear
        }

        fun cut(distance: Double, name: String): RuledStop.Cut? {
            val ends = listOf(edge.startVertex, edge.endVertex)
            val step = ends.mapNotNull(::step).singleOrNull() ?: return null
            val patch = flank.surface as BSplineSurface
            val uv = ends.map { patch.parameters(it.position) }
            val support = patch.continued(uv.map { it.x }, uv.map { it.y }, distance) ?: return null
            val band = ChamferBand(edge, body.usesOf[edge].orEmpty(), distance, name, null, flank to support)
            return if (band.convex) null else End(band, step).cut()
        }

        private inner class End(val band: ChamferBand, val step: Step) {
            private val near = band.surface.first.parameter(step.first.at.position)
            private val from = if (band.first === wall) 0.0 else 1.0
            private val to = 1.0 - from

            private fun section(point: Turn, a: Double, b: Double) = SectionAcross(band.surface, point.face.surface, near, a, b)

            // From the wall the cut follows the cylinder, doubles back across the plane and climbs the far cone.
            fun cut(): RuledStop.Cut? {
                val across = section(step.middle, from, to)
                val cylinder = step.first.face.surface
                val off = OfNumber { t -> cylinder.signedDistance(across.point(t)) }
                val left = off(0.0)
                val right = off(1.0)
                if (left >= -tolerance.linear || right <= tolerance.linear) return null
                val split = from + (to - from) * monotoneRoot(off, 0.0, 1.0, left, right)
                return pieces(section(step.first, from, split), section(step.middle, split, from), section(step.last, from, to))
            }

            private fun pieces(upright: SectionAcross, ledge: SectionAcross, upper: SectionAcross): RuledStop.Cut? {
                val start = Vertex(upright.point(0.0))
                val middle = Vertex(upright.point(1.0))
                val turn = Vertex(ledge.point(1.0))
                val finish = Vertex(upper.point(1.0))
                if (!fits(start, middle, turn, finish)) return null
                val head = Edge(upright, 0.0, 1.0, start, middle)
                val flat = Edge(ledge, 0.0, 1.0, middle, turn)
                val tail = Edge(upper, 0.0, 1.0, turn, finish)
                if (maxOf(flat.endGap, tail.endGap) > tolerance.linear) return null
                return joined(head, flat, tail)
            }

            private fun fits(start: Vertex, middle: Vertex, turn: Vertex, finish: Vertex): Boolean {
                fun inside(edge: Edge, at: Vec3): Boolean {
                    val t = edge.parameterOf(at)
                    return t > edge.start && t < edge.end
                }
                val patch = flank.surface
                val end = finish.position
                val begins = inside(step.first.across, start.position) && inside(step.middle.across, middle.position)
                val ends = inside(step.last.side, end) && patch.point(patch.parameters(end)).distanceTo(end) <= tolerance.linear
                return begins && ends && pastLast(turn.position)
            }

            private fun pastLast(end: Vec3): Boolean {
                val tip = step.last.at
                val arc = step.last.across
                val circle = arc.curve as Circle
                val out = if (tip === arc.startVertex) -circle.derivative(arc.start) else circle.derivative(arc.end)
                return ((end - tip.position) dot out.normalized()) > tolerance.linear &&
                    circle.point(circle.parameter(end)).distanceTo(end) <= tolerance.linear
            }

            private fun joined(head: Edge, flat: Edge, tail: Edge): RuledStop.Cut {
                val first = step.first
                val middle = step.middle
                val last = step.last
                val past = Past(
                    middle.at,
                    setOf(first.side, middle.side),
                    mapOf(middle.across to flat.startVertex),
                    mapOf(first.face to listOf(head), middle.face to listOf(flat)),
                )
                val start = Joint(
                    ends = mapOf(first.across to head.startVertex),
                    contacts = mapOf((edge to wall) to head.startVertex, (edge to flank) to tail.endVertex),
                    links = mapOf(first.face to listOf(head)),
                    blendEnds = mapOf(edge to listOf(head, flat, tail)),
                    past = past,
                )
                val finish = Joint(
                    ends = mapOf(last.across to tail.startVertex, last.side to tail.endVertex),
                    contacts = emptyMap(),
                    links = mapOf(middle.face to listOf(flat), last.face to listOf(tail)),
                    blendEnds = emptyMap(),
                )
                return RuledStop.Cut(band, mapOf(first.at to start, last.at to finish), emptyMap())
            }
        }
    }
}
