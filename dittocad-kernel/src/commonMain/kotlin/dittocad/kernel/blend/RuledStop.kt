package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.NormalFoot
import dittocad.kernel.geometry.OfNumber
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.SectionAcross
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.over
import kotlin.math.PI
import kotlin.math.abs

// One rail stops on the plane while the other passes its entire edge and stops on the cylinder beyond it.
internal class RuledStop(private val body: Body, private val edge: Edge, private val tolerance: Tolerance) {
    class Cut(val band: ChamferBand, val joints: Map<Vertex, Joint>, val rails: Map<Face, Edge>, val kept: Map<Edge, Edge> = emptyMap())

    private val fit by lazy { tolerance.over(body) }

    fun cut(uses: List<Pair<Face, Coedge>>, distance: Double, name: String): Cut? {
        val faces = uses.map { it.first }
        val cone = faces.singleOrNull { it.surface is Cone } ?: return null
        val wall = faces.singleOrNull { it.surface is Cylinder } ?: return null
        return layout(cone, wall)?.let { span ->
            outcomeOf { span.finish(ChamferBand(edge, uses, distance, name, span.run)) }.orNull()
        }
    }

    private fun layout(cone: Face, wall: Face): Span? {
        val axis = (cone.surface as Cone).frame
        val bent = (wall.surface as Cylinder).frame
        if (!parallel(axis, bent) || axis.offAxis(bent.origin) <= fit.linear) return null
        val ends = listOf(edge.startVertex, edge.endVertex).mapNotNull { corner(it, cone, wall) }
        val flat = ends.singleOrNull { it.face.surface is Plane }
        val tip = ends.singleOrNull { it.face.surface is Cylinder }
        if (flat == null || tip == null) return null
        return flat.side.otherEnd(flat.at)?.let { corner(it, flat.face, wall) }?.let { root ->
            span(axis, flat, tip, root)?.let { Span(cone, wall, flat, tip, root, it) }
        }
    }

    private class End(val at: Vertex, val face: Face, val rim: Edge, val side: Edge)

    private fun corner(at: Vertex, top: Face, wall: Face): End? {
        val sides = body.edgesEnding(at)
        if (sides.size != CORNER_FACES) return null
        val third = body.facesAt[at].orEmpty().singleOrNull { it !== top && it !== wall } ?: return null
        fun common(face: Face) = sides.singleOrNull { third in body.facesOn(it) && face in body.facesOn(it) }
        val rim = common(top)?.takeIf { it.curve is Circle }
        return rim?.let { arc -> common(wall)?.let { End(at, third, arc, it) } }
    }

    private fun Edge.otherEnd(at: Vertex) = when {
        at === startVertex && at !== endVertex -> endVertex
        at === endVertex && at !== startVertex -> startVertex
        else -> null
    }

    private fun parallel(axis: Frame, frame: Frame) = (axis.z cross frame.z).length <= fit.angular

    private fun coaxial(axis: Frame, frame: Frame) = parallel(axis, frame) && axis.offAxis(frame.origin) <= fit.linear

    private fun span(axis: Frame, flat: End, tip: End, root: End): ClosedFloatingPointRange<Double>? {
        val circle = edge.curve as? Circle ?: return null
        val inside = root.face.surface as? Cylinder ?: return null
        val outside = tip.face.surface as? Cylinder ?: return null
        if (flat.side.curve !is Circle || root.side.curve !is Line || tip.side.curve !is Line) return null
        val square = parallel(axis, (flat.face.surface as Plane).frame)
        if (!square || !coaxial(axis, inside.frame) || !coaxial(axis, outside.frame)) return null
        val r = axis.offAxis(flat.at.position)
        if (r <= inside.radius + fit.linear || r >= outside.radius - fit.linear) return null
        val near = (edge.start + edge.end) / 2
        val past = wrapped(circle.parameter(root.at.position), near - PI, TWO_PI)
        val run = minOf(past, edge.start)..maxOf(past, edge.end)
        return run.takeIf { it.endInclusive - it.start < PI }
    }

    private inner class Span(
        val cone: Face,
        val wall: Face,
        val flat: End,
        val tip: End,
        val root: End,
        val run: ClosedFloatingPointRange<Double>,
    ) {
        fun finish(band: ChamferBand): Cut? {
            val from = if (band.first === cone) 0.0 else 1.0
            val to = 1.0 - from
            val tipCap = cap(band, tip, from, to)
            if (!joins(tip, tipCap.startVertex, tipCap.endVertex)) return null
            val joint = split(band, from, to) ?: return null
            val joints = mapOf(flat.at to joint, tip.at to single(tipCap))
            return band.railsBetween(joints, cone, wall, fit)?.let { Cut(band, joints, it) }
        }

        private fun cap(band: ChamferBand, end: End, a: Double, b: Double): Edge {
            val across = section(band, end, a, b)
            return Edge(across, 0.0, 1.0, Vertex(across.point(0.0)), Vertex(across.point(1.0)))
        }

        private fun section(band: ChamferBand, end: End, a: Double, b: Double) =
            SectionAcross(band.surface, end.face.surface, edge.curve.parameter(end.at.position), a, b)

        private fun joins(end: End, a: Vertex, b: Vertex) = meets(end.rim, a) && meets(end.side, b)

        private fun meets(side: Edge, at: Vertex) = side.distanceTo(at.position) <= fit.linear &&
            at.position.distanceTo(side.startVertex.position) > fit.linear && at.position.distanceTo(side.endVertex.position) > fit.linear

        private fun single(cap: Edge) = Joint(
            ends = mapOf(tip.rim to cap.startVertex, tip.side to cap.endVertex),
            contacts = mapOf((edge to cone) to cap.startVertex, (edge to wall) to cap.endVertex),
            links = mapOf(tip.face to listOf(cap)),
            blendEnds = mapOf(edge to listOf(cap)),
        )

        private fun split(band: ChamferBand, from: Double, to: Double): Joint? {
            val onRoot = section(band, root, from, to)
            val height = OfNumber { flat.face.surface.signedDistance(onRoot.point(it)) }
            if (height(0.0) * height(1.0) >= 0.0) return null
            val cut = from + (to - from) * monotoneRoot(height, 0.0, 1.0)
            return join(section(band, flat, from, cut), section(band, root, cut, to))
        }

        private fun join(first: SectionAcross, last: SectionAcross): Joint? {
            val middle = Vertex(last.point(0.0))
            if (middle.position.distanceTo(first.point(1.0)) > fit.linear || !extendsRim(middle)) return null
            val a = Vertex(first.point(0.0))
            val b = Vertex(last.point(1.0))
            if (!meets(flat.rim, a) || !meets(root.side, b)) return null
            return double(Edge(first, 0.0, 1.0, a, middle), Edge(last, 0.0, 1.0, middle, b))
        }

        private fun extendsRim(at: Vertex): Boolean {
            val rim = root.rim
            val angle = if (rim.startVertex === root.at) rim.start else rim.end
            val step = wrapped(rim.curve.parameter(at.position) - angle, -PI, TWO_PI)
            val forward = if (rim.startVertex === root.at) step < 0.0 else step > 0.0
            return forward && rim.end - rim.start + abs(step) < TWO_PI &&
                rim.curve.point(angle + step).distanceTo(at.position) <= fit.linear
        }

        private fun double(one: Edge, two: Edge) = Joint(
            ends = mapOf(flat.rim to one.startVertex),
            contacts = mapOf((edge to cone) to one.startVertex, (edge to wall) to two.endVertex),
            links = mapOf(flat.face to listOf(one)),
            blendEnds = mapOf(edge to listOf(one, two)),
            past = Past(
                root.at,
                setOf(flat.side),
                mapOf(root.side to two.endVertex, root.rim to one.endVertex),
                mapOf(flat.face to listOf(one), root.face to listOf(two)),
            ),
        )
    }
}

internal fun ChamferBand.railsBetween(joints: Map<Vertex, Joint>, cone: Face, wall: Face, fit: Tolerance): Map<Face, Edge>? {
    return listOf(cone, wall).associateWith { face ->
        val foot = contactOn(face) as NormalFoot
        val ends = listOf(edge.startVertex, edge.endVertex).map { joints.getValue(it).contacts.getValue(edge to face) }
        foot.rail(ends.first(), ends.last(), fit) ?: return null
    }
}

// The unused half of the source circle need not lie on either support.
private fun NormalFoot.rail(a: Vertex, b: Vertex, fit: Tolerance): Edge? {
    val from = held(parameter(a.position))
    val to = held(parameter(b.position))
    if (from >= to || to - from >= PI) return null
    if (point(from).distanceTo(a.position) > fit.linear || point(to).distanceTo(b.position) > fit.linear) return null
    return Edge(this, from, to, a, b)
}
