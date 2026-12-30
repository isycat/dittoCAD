package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin

internal class SplitEnds(private val body: Body, private val edge: Edge, private val tolerance: Tolerance) {
    private val fit by lazy { tolerance.over(body) }

    fun cut(uses: List<Pair<Face, Coedge>>, distance: Double, name: String): RuledStop.Cut? {
        val faces = uses.map { it.first }
        val cone = faces.singleOrNull { it.surface is Cone } ?: return null
        val wall = faces.singleOrNull { it.surface is Plane } ?: return null
        return run(distance)?.let { span -> alignedEnds(cone, wall) { ChamferBand(edge, uses, distance, name, span) } }
    }

    private fun alignedEnds(cone: Face, wall: Face, band: () -> ChamferBand): RuledStop.Cut? {
        val ends = listOf(edge.startVertex, edge.endVertex)
        val tip = ends.singleOrNull { body.edgesEnding(it).size == CORNER_FACES } ?: return null
        val root = inner(ends.single { it !== tip }, cone, wall)
        val lip = outer(tip, cone, wall)
        if (root == null || lip == null || !aligned(cone.surface as Cone, wall, root, lip)) return null
        val cut = band()
        return outcomeOf { Ends(cone, wall, cut).joined(root, lip) }.orNull()
    }

    // A circular arc whose chord is the setback continues each end of the edge.
    private fun run(distance: Double): ClosedFloatingPointRange<Double>? {
        val circle = edge.curve as? Circle ?: return null
        if (edge.isClosed || distance >= 2.0 * circle.radius) return null
        val reach = 2.0 * asin(distance / (2.0 * circle.radius))
        val span = edge.start - reach..edge.end + reach
        return span.takeIf { it.endInclusive - it.start < PI }
    }

    private fun aligned(cone: Cone, wall: Face, root: Base, lip: Lip): Boolean {
        val tip = (lip.rim.face.surface as Cylinder).frame
        val axis = cone.frame.z
        val flat = (root.flat.surface as Plane).frame
        val upright = listOf(wall, root.side, lip.side).all { abs((it.surface as Plane).frame.z dot axis) <= fit.angular }
        return upright && (flat.z cross axis).length <= fit.angular && (tip.z cross axis).length <= fit.angular &&
            cone.frame.offAxis(tip.origin) <= fit.linear
    }

    private class Base(val at: Vertex, val flat: Face, val side: Face, val arc: Edge, val line: Edge)

    private fun inner(at: Vertex, cone: Face, wall: Face): Base? {
        val arc = other(at, edge, cone)?.takeIf { it.curve is Circle } ?: return null
        val line = other(at, edge, wall)?.takeIf { it.curve is Line } ?: return null
        val flat = opposite(arc, cone)?.takeIf { it.surface is Plane } ?: return null
        val side = opposite(line, wall)?.takeIf { it.surface is Plane } ?: return null
        val neighbor = other(at, arc, flat)?.let { opposite(it, flat) } ?: return null
        val across = other(at, line, side)?.let { opposite(it, side) } ?: return null
        if (neighbor !== across || neighbor.surface !is Cone || neighbor === cone) return null
        return Base(at, flat, side, arc, line)
    }

    private class Tip(val at: Vertex, val face: Face, val line: Edge, val gone: Edge)

    private class Lip(val rim: Tip, val side: Face, val far: Vertex, val arc: Edge, val upright: Edge)

    private fun outer(at: Vertex, cone: Face, wall: Face): Lip? {
        val gone = other(at, edge, cone)?.takeIf { it.curve is Circle } ?: return null
        val line = other(at, edge, wall)?.takeIf { it.curve is Line } ?: return null
        val tip = opposite(gone, cone)?.takeIf { it.surface is Cylinder && it in body.facesOn(line) } ?: return null
        val far = if (gone.startVertex === at) gone.endVertex else gone.startVertex
        return flank(Tip(at, tip, line, gone), far, cone)
    }

    private fun flank(rim: Tip, far: Vertex, cone: Face): Lip? {
        if (body.edgesEnding(far).size != CORNER_FACES) return null
        val arc = other(far, rim.gone, cone)?.takeIf { it.curve is Circle }
        val upright = other(far, rim.gone, rim.face)?.takeIf { it.curve is Line }
        if (arc == null || upright == null) return null
        val side = opposite(arc, cone)?.takeIf { it.surface is Plane && it in body.facesOn(upright) }
        return side?.let { Lip(rim, it, far, arc, upright) }
    }

    private fun other(at: Vertex, start: Edge, face: Face) = body.edgesEnding(at).singleOrNull { it !== start && face in body.facesOn(it) }

    private fun opposite(side: Edge, face: Face) = body.facesOn(side).singleOrNull { it !== face }

    private inner class Ends(val cone: Face, val wall: Face, val band: ChamferBand) {
        private val from = if (band.first === cone) 0.0 else 1.0
        private val to = 1.0 - from

        fun joined(root: Base, lip: Lip): RuledStop.Cut? {
            val lower = base(root) ?: return null
            val upper = tip(lip) ?: return null
            val joints = mapOf(root.at to lower, lip.rim.at to upper)
            val rails = band.railsBetween(joints, cone, wall, tolerance) ?: return null
            val moved = upper.contacts.getValue(edge to cone)
            val curve = ConeSection(cone.surface as Cone, lip.side.surface as Plane, tolerance)
            val arc = lip.arc
            val surviving = if (lip.far === arc.startVertex) curve.edge(moved, arc.endVertex) else curve.edge(arc.startVertex, moved)
            return surviving?.let { RuledStop.Cut(band, joints, rails, mapOf(arc to it)) }
        }

        private fun base(root: Base): Joint? {
            val (one, two) = split(root.at, root.flat, root.side) ?: return null
            if (!meets(root.arc, one.startVertex) || !meets(root.line, two.endVertex)) return null
            val corner = one.endVertex
            if (corner.position.distanceTo(root.at.position) <= tolerance.linear) return null
            val extension = segment(root.at, corner)
            return Joint(
                ends = mapOf(root.arc to one.startVertex, root.line to two.endVertex),
                contacts = mapOf((edge to cone) to one.startVertex, (edge to wall) to two.endVertex),
                links = mapOf(root.flat to listOf(one, extension), root.side to listOf(two, extension)),
                blendEnds = mapOf(edge to listOf(one, two)),
            )
        }

        private fun tip(lip: Lip): Joint? {
            val (one, two) = split(lip.rim.at, lip.side, lip.rim.face) ?: return null
            if (!meets(lip.rim.line, two.endVertex) || !meets(lip.upright, one.endVertex)) return null
            if (!meets(lip.arc, one.startVertex, fit)) return null
            return Joint(
                ends = mapOf(lip.rim.line to two.endVertex),
                contacts = mapOf((edge to cone) to one.startVertex, (edge to wall) to two.endVertex),
                links = mapOf(lip.rim.face to listOf(two)),
                blendEnds = mapOf(edge to listOf(one, two)),
                past = Past(
                    lip.far,
                    setOf(lip.rim.gone),
                    mapOf(lip.upright to one.endVertex, lip.arc to one.startVertex),
                    mapOf(lip.rim.face to listOf(two), lip.side to listOf(one)),
                ),
            )
        }

        private fun split(at: Vertex, first: Face, last: Face): Pair<Edge, Edge>? {
            val u = edge.curve.parameter(at.position)
            val across = SectionAcross(band.surface, last.surface, u, from, to)
            val off = OfNumber { first.surface.signedDistance(across.point(it)) }
            val a = off(0.0)
            val b = off(1.0)
            if (a * b >= 0.0) return null
            val cut = from + (to - from) * monotoneRoot(off, 0.0, 1.0, a, b)
            val left = SectionAcross(band.surface, first.surface, u, from, cut)
            val right = SectionAcross(band.surface, last.surface, u, cut, to)
            val middle = Vertex(right.point(0.0))
            if (middle.position.distanceTo(left.point(1.0)) > tolerance.linear) return null
            return Edge(left, 0.0, 1.0, Vertex(left.point(0.0)), middle) to Edge(right, 0.0, 1.0, middle, Vertex(right.point(1.0)))
        }

        private fun meets(side: Edge, at: Vertex, within: Tolerance = tolerance): Boolean {
            val p = at.position
            val onFaces = side.distanceTo(p) <= within.linear &&
                body.facesOn(side).all { abs(it.surface.signedDistance(p)) <= tolerance.linear }
            return onFaces && p.distanceTo(side.startVertex.position) > fit.linear && p.distanceTo(side.endVertex.position) > fit.linear
        }
    }
}
