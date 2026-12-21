package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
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
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

// When the entire crest lies within the setback, the opposite flank stops the bevel before its second contact.
internal class NarrowCrest(
    private val body: Body,
    private val edge: Edge,
    private val tolerance: Tolerance,
    private val ending: (Vertex) -> List<Edge> = body::edgesEnding,
) {
    fun made(section: Section.Flat, name: String): Body? {
        if (!section.even || edge.curve !is Line || edge.isClosed) return null
        val faces = body.facesOn(edge)
        val wall = faces.singleOrNull { it.surface is Cone && it.forward } ?: return null
        val flank = faces.singleOrNull { it.surface is BSplineSurface }
        return flank?.let { shape(wall, it)?.make(section.distance, name) }
    }

    private fun shape(wall: Face, flank: Face): Strip? {
        val loop = wall.loops.singleOrNull()?.coedges ?: return null
        val other = loop.singleOrNull { it.edge !== edge && it.edge.curve is Line }?.edge ?: return null
        val back = body.facesOn(other).singleOrNull { it.surface is BSplineSurface && it !== flank }
        return back?.let { Strip(wall, flank, it, other) }
    }

    private class End(val at: Vertex, val far: Vertex, val rim: Edge, val cap: Face, val first: Edge, val last: Edge) {
        val width = at.position.distanceTo(far.position)
        val circle = rim.curve as Circle
    }

    private inner class Strip(val wall: Face, val flank: Face, val back: Face, val other: Edge) {
        private val cone = wall.surface as Cone
        private val frame = cone.frame

        fun make(distance: Double, name: String): Body? {
            val a = end(edge.startVertex) ?: return null
            val b = end(edge.endVertex) ?: return null
            if (!fits(a, b, distance)) return null
            val band = ChamferBand(edge, body.usesOf[edge].orEmpty(), distance, name)
            return if (band.convex && body.faceCalled(band.faceName) == null) Cut(band).make(a, b) else null
        }

        private fun end(at: Vertex): End? {
            val rim = ending(at).singleOrNull { wall in body.facesOn(it) && it.curve is Circle } ?: return null
            val far = rim.other(at)
            if (far !== other.startVertex && far !== other.endVertex) return null
            val cap = body.facesOn(rim).singleOrNull { it !== wall && (it.surface is Cone || it.surface is Plane) }
            return cap?.let { corner(at, far, rim, it) }
        }

        private fun corner(at: Vertex, far: Vertex, rim: Edge, cap: Face): End? {
            fun side(vertex: Vertex, face: Face) = ending(vertex).singleOrNull { face in body.facesOn(it) && cap in body.facesOn(it) }
            val first = side(at, flank) ?: return null
            return side(far, back)?.let { End(at, far, rim, cap, first, it) }
        }

        private fun fits(a: End, b: End, distance: Double): Boolean {
            if (a.cap === b.cap || a.far === b.far) return false
            val edges = setOf(edge, other, a.rim, b.rim)
            if (wall.edges.size != edges.size || wall.edges.toSet() != edges) return false
            return level(a) && level(b) && narrow(a, b, distance)
        }

        private fun level(end: End): Boolean = (end.circle.frame.z cross frame.z).length <= tolerance.angular &&
            frame.offAxis(end.circle.frame.origin) <= tolerance.linear &&
            end.rim.end - end.rim.start < PI &&
            end.rim.endGap <= tolerance.linear

        private fun radial(vertex: Vertex): Vec3 {
            val point = vertex.position - frame.origin
            return (point - frame.z * (frame.z dot point)).normalized()
        }

        // The chord gap is convex in height. Returning both chords to the cone adds at most the sum of their sags.
        private fun narrow(a: End, b: End, distance: Double): Boolean {
            val cosine = minOf(radial(a.far) dot radial(b.far), radial(a.at) dot radial(b.at))
            if (cosine <= 0.0) return false
            val sag = maxOf(a.circle.radius, b.circle.radius) * (1.0 - sqrt((1.0 + cosine.coerceAtMost(1.0)) / 2.0))
            return maxOf(a.width, b.width) + 2.0 * sag + tolerance.linear < distance
        }

        private inner class Cut(private val band: ChamferBand) {
            private val start = if (band.first === flank) 0.0 else 1.0
            private val foot = band.contactOn(flank)
            private val surface = band.surface

            fun make(a: End, b: End): Body? {
                val first = clip(a) ?: return null
                val last = clip(b) ?: return null
                val rail = along(foot, first.left, last.left, edge.midpoint)
                val u = first.right.position
                val v = last.right.position
                val path = sectionNear(surface, back.surface, u, u.distanceTo(v), tolerance, listOf(u, v), followed = true)
                val opposite = along(path, first.right, last.right, other.midpoint)
                return if (maxOf(rail.endGap, opposite.endGap) <= tolerance.linear) join(first, last, rail, opposite) else null
            }

            private fun clip(end: End): Clipped? {
                val near = foot.parameter(end.at.position)
                val across = SectionAcross(surface, end.cap.surface, near, start, 1.0 - start)
                val outward = if (back.forward) 1.0 else -1.0
                val off = OfNumber { outward * back.surface.signedDistance(across.point(it)) }
                val a = off(0.0)
                val b = off(1.0)
                if (!(a < 0.0 && b > 0.0)) return null
                val t = monotoneRoot(off, 0.0, 1.0, a, b)
                val left = Vertex(across.point(0.0))
                val right = Vertex(across.point(t))
                val front = trace(end.cap, flank, end.first, end.at, left)
                val behind = front?.let { trace(end.cap, back, end.last, end.far, right) }
                return if (front != null && behind != null) Clipped(end, Edge(across, 0.0, t, left, right), front, behind) else null
            }

            private fun join(a: Clipped, b: Clipped, rail: Edge, opposite: Edge): Body? {
                val front = a.front() + b.front() + (edge to Piece(edge.startVertex, rail, a.left))
                val behind = a.behind() + b.behind() + (other to Piece(a.end.far, opposite, a.right))
                val changed = mapOf(
                    flank to rebuilt(flank, front),
                    back to rebuilt(back, behind),
                    wall to emptyList(),
                    a.end.cap to a.cap(),
                    b.end.cap to b.cap(),
                )
                val loop = Loop(listOf(rail.use(a.left), b.section.use(b.left), opposite.use(b.right), a.section.use(a.right)))
                val loops = listOf(if (band.first === flank) loop.reversed() else loop)
                val face = Face(surface, band.forward, loops, band.faceName)
                return carriedBody(body, changed, listOf(face)).takeIf { BodyCheck.soundSince(it, listOf(body), tolerance) }
            }
        }
    }

    private fun trace(cap: Face, side: Face, old: Edge, tip: Vertex, to: Vertex): Edge? {
        val a = to.position
        val at = old.parameterOf(a)
        val patch = side.surface
        val gap = patch.point(patch.parameters(a)).distanceTo(a)
        if (at <= old.start || at >= old.end || gap > tolerance.linear) return null
        val keep = old.other(tip)
        val b = keep.position
        val curve = if (old.curve is Line) old.curve else sectionNear(cap.surface, patch, a, a.distanceTo(b), tolerance, listOf(a, b), true)
        val result = along(curve, to, keep, old.midpoint)
        val inherited = maxOf(abs(cap.surface.signedDistance(b)), patch.point(patch.parameters(b)).distanceTo(b))
        return result.takeIf { it.endGap <= inherited + tolerance.linear && follows(old, it, keep) }
    }

    private fun follows(before: Edge, after: Edge, old: Vertex): Boolean {
        fun away(edge: Edge) = if (edge.startVertex === old) edge.curve.derivative(edge.start) else -edge.curve.derivative(edge.end)
        return (away(before) dot away(after)) > 0.0
    }

    private inner class Clipped(val end: End, val section: Edge, val front: Edge, val back: Edge) {
        val left = section.startVertex
        val right = section.endVertex

        fun front() = mapOf(end.first to Piece(end.at, front, left))

        fun behind() = mapOf(end.last to Piece(end.far, back, right))

        fun cap() = rebuilt(end.cap, front() + behind() + (end.rim to Piece(end.at, section, left)))
    }

    private fun Edge.other(at: Vertex) = if (at === startVertex) endVertex else startVertex

    private class Piece(val from: Vertex, val edge: Edge, val start: Vertex)

    private fun Edge.use(at: Vertex) = Coedge(this, at === startVertex)

    private fun rebuilt(face: Face, pieces: Map<Edge, Piece>): List<Face> {
        val loops = face.loops.map { loop ->
            Loop(
                loop.coedges.map { old ->
                    val piece = pieces[old.edge]
                    if (piece == null) {
                        old
                    } else {
                        val use = piece.edge.use(piece.start)
                        if (old.startVertex === piece.from) use else use.reversed()
                    }
                },
            )
        }
        return listOf(face.withLoops(loops))
    }
}
