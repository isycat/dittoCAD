package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex

// The cut crosses the end wall and then its neighbour. Both sections follow the same rulings.
internal class SplineStop(private val body: Body, private val edge: Edge, private val tolerance: Tolerance) {
    fun cut(distance: Double, name: String): RuledStop.Cut? {
        val path = edge.curve as? BSplineCurve ?: return null
        if (edge.isClosed || path.weights != null) return null
        val faces = body.facesOn(edge)
        val flank = faces.singleOrNull { it.surface is BSplineSurface }
        val base = faces.singleOrNull { it.surface is Plane || it.surface is Cone }
        return if (flank != null && base != null) Side(flank, base).cut(path, distance, name) else null
    }

    private inner class Side(val flank: Face, val base: Face) {
        fun cut(path: BSplineCurve, distance: Double, name: String): RuledStop.Cut? {
            val ends = listOf(edge.startVertex, edge.endVertex)
            val band = continued(path, distance, name, ends) ?: return null
            val stopped = ends.mapNotNull { at ->
                val cap = corner(at, flank, base) ?: return@mapNotNull null
                val far = cap.second.otherEnd(at) ?: return@mapNotNull null
                val next = corner(far, cap.face, base) ?: return@mapNotNull null
                outcomeOf { Cut(band, at, cap, far, next).made() }.orNull()?.let { at to it }
            }
            return stopped.singleOrNull()?.let { RuledStop.Cut(band, mapOf(it), emptyMap()) }
        }

        private fun continued(path: BSplineCurve, distance: Double, name: String, ends: List<Vertex>): ChamferBand? {
            val patch = flank.surface as BSplineSurface
            val uv = ends.map { patch.parameters(it.position) }
            val wider = patch.continued(uv.map { it.x }, uv.map { it.y }, distance) ?: return null
            val low = minOf(path.from, edge.start - distance / path.derivative(edge.start).length)
            val high = maxOf(path.to, edge.end + distance / path.derivative(edge.end).length)
            if (!low.isFinite() || !high.isFinite()) return null
            return ChamferBand(edge, body.usesOf[edge].orEmpty(), distance, name, low..high, flank to wider)
        }

        private inner class Cut(val band: ChamferBand, val at: Vertex, val cap: Corner, val far: Vertex, val next: Corner) {
            private val near = band.surface.first.parameter(at.position)
            private val start = if (flank === band.first) 0.0 else 1.0
            private val finish = 1.0 - start
            private val across = section(cap.face, start, finish)

            private fun section(face: Face, from: Double, to: Double) = SectionAcross(band.surface, face.surface, near, from, to)

            fun made(): Joint? {
                val rim = cap.second
                if (rim.curve !is Circle && rim.curve !is Line) return null
                val entry = across.point(0.0)
                val exit = across.point(1.0)
                val past = (exit - far.position) dot outward(rim, far)
                if (past <= tolerance.linear || !inside(cap.first, entry, flank, cap.face)) return null
                return split()?.let { join(Vertex(entry), it) }
            }

            private fun split(): Double? {
                val side = next.face.surface
                val offset = OfNumber { fraction -> side.signedDistance(across.point(fraction)) }
                val a = offset(0.0)
                val b = offset(1.0)
                if (a * b >= 0.0) return null
                val t = monotoneRoot(offset, 0.0, 1.0, a, b)
                return start + t * (finish - start)
            }

            private fun join(entry: Vertex, split: Double): Joint? {
                val head = section(cap.face, start, split)
                val tail = section(next.face, split, finish)
                val kink = Vertex(head.point(1.0))
                val exit = Vertex(tail.point(1.0))
                val meets = kink.position.distanceTo(tail.point(0.0)) <= tolerance.linear
                if (!meets || !inside(next.first, kink.position, cap.face, next.face)) return null
                if (!inside(next.second, exit.position, base, next.face)) return null
                val first = Edge(head, 0.0, 1.0, entry, kink)
                val second = Edge(tail, 0.0, 1.0, kink, exit)
                val links = mapOf(cap.face to listOf(first), next.face to listOf(second))
                return Joint(
                    ends = mapOf(cap.first to entry),
                    contacts = mapOf((edge to flank) to entry, (edge to base) to exit),
                    links = mapOf(cap.face to listOf(first)),
                    blendEnds = mapOf(edge to listOf(first, second)),
                    past = Past(far, setOf(cap.second), mapOf(next.first to kink, next.second to exit), links),
                )
            }
        }
    }

    private class Corner(val face: Face, val first: Edge, val second: Edge)

    private fun corner(at: Vertex, left: Face, right: Face): Corner? {
        val edges = body.edgesEnding(at)
        if (edges.size != CORNER_FACES) return null
        val third = body.facesAt[at].orEmpty().singleOrNull { it !== left && it !== right } ?: return null
        fun common(face: Face) = edges.singleOrNull { third in body.facesOn(it) && face in body.facesOn(it) }
        return common(left)?.let { first -> common(right)?.let { Corner(third, first, it) } }
    }

    private fun Edge.otherEnd(at: Vertex) = when {
        isClosed -> null
        at === startVertex -> endVertex
        at === endVertex -> startVertex
        else -> null
    }

    private fun outward(rim: Edge, far: Vertex): Vec3 =
        if (far === rim.startVertex) -rim.curve.derivative(rim.start).normalized() else rim.curve.derivative(rim.end).normalized()

    private fun inside(side: Edge, point: Vec3, left: Face, right: Face): Boolean {
        val t = side.parameterOf(point)
        fun on(face: Face) = face.surface.point(face.surface.parameters(point)).distanceTo(point) <= tolerance.linear
        return t > side.start && t < side.end && on(left) && on(right)
    }
}
