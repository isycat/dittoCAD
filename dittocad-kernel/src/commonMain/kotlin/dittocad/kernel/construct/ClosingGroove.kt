package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.whileWanted
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.meetingThrough
import dittocad.kernel.geometry.ruled
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.outwardSample
import dittocad.kernel.topology.over
import dittocad.kernel.topology.withLoops

internal fun Body.closedGroove(face: FaceName, distance: Double, tolerance: Tolerance, unsupported: Boolean, going: () -> Boolean): Body? {
    if (!unsupported || distance <= tolerance.linear) return null
    val picked = faceCalled(face)?.takeIf { it.surface is BSplineSurface } ?: return null
    whileWanted(going)
    return ClosingGroove(this, tolerance).moved(picked, distance)
}

internal class ClosingGroove(
    private val body: Body,
    asked: Tolerance,
    private val nearby: (Aabb, Double) -> List<Face> = body::facesMeeting,
    private val neighbours: (Edge) -> List<Face> = body::facesOn,
) {
    private val fit = asked.over(body)

    fun moved(picked: Face, distance: Double): Body? {
        if (distance <= fit.linear || !strip(picked)) return null
        val sides = beside(picked)
        val floor = sides.singleOrNull(::strip) ?: return null
        val walls = sides - floor
        val other = opposite(picked, floor, walls) ?: return null
        val removed = setOf(picked, floor, other)
        return supports(walls, removed)?.let { (a, b) -> outcomeOf { closed(removed, picked, distance, a, b) }.orNull() }
    }

    private fun supports(walls: List<Face>, removed: Set<Face>): Pair<Opening, Opening>? {
        val shaft = walls.singleOrNull { it.forward && it.surface is Cylinder } ?: return null
        val taper = walls.singleOrNull { it.forward && it.surface is Cone } ?: return null
        val spent = removed.flatMapTo(mutableSetOf()) { it.edges }
        val a = opening(shaft, spent) ?: return null
        return opening(taper, spent)?.let { a to it }
    }

    private fun strip(face: Face) = face.loops.size == 1 && (face.surface as? BSplineSurface)?.ruled == true

    private fun beside(face: Face) = face.edges.flatMap(neighbours).distinct() - face

    private fun opposite(picked: Face, floor: Face, walls: List<Face>): Face? {
        if (walls.size != 2) return null
        val next = beside(floor) - picked
        val other = next.singleOrNull(::strip) ?: return null
        return other.takeIf { (next - other).all { it in walls } && (beside(other) - floor).all { it in walls } }
    }

    private fun closed(removed: Set<Face>, picked: Face, distance: Double, a: Opening, b: Opening): Body? {
        val link = join(a, b) ?: return null
        // The two added patches and the backs of the groove walls enclose the material to add.
        val inside = removed.map { Face(it.surface, !it.forward, it.loops.map(Loop::reversed), it.name) }
        val gap = Body(inside + a.cap(link) + b.cap(link.reversed()))
        val local = removed + a.face + b.face
        if (nearby(gap.extent, fit.linear).any { it !in local }) return null
        if (!clear(picked, distance, local) || !covered(gap, picked, distance)) return null
        val changes = removed.associateWith { emptyList<Face>() } + a.joined(link) + b.joined(link.reversed())
        val made = carriedBody(body, changes, emptyList())
        return made.takeIf { BodyCheck.soundSince(it, listOf(body), fit) }
    }

    private fun covered(gap: Body, picked: Face, distance: Double): Boolean {
        if (gap.facesCalled(picked.name).size != 1) return false
        if (gap.outwardSample(gap.faces, fit)?.second != true) return false
        val open = gap.faces.mapTo(mutableSetOf()) { it.name } - picked.name
        return WallCover(gap, distance - fit.linear, open, fit).fills == true
    }

    private fun clear(picked: Face, distance: Double, local: Set<Face>): Boolean {
        val start = picked.extent
        val others = nearby(start.grown(distance), fit.linear).filterNot { it in local }
        if (others.isEmpty()) return true
        val sheet = picked.surface as BSplineSurface
        if (sheet.weights != null || picked.rim.past > fit.linear) return false
        val normals = StripNormals(sheet, picked.forward, fit)
        val axes = listOf(Vec3.X, Vec3.Y, Vec3.Z)
        val away = axes.flatMap { listOf(it, -it) }.filter(normals::toward)
        return others.all { face ->
            away.any { axis -> face.extent.reachAlong(Vec3.ZERO, axis) + start.reachAlong(Vec3.ZERO, -axis) < -fit.linear }
        }
    }

    private class StripNormals(sheet: BSplineSurface, forward: Boolean, private val fit: Tolerance) {
        private val alongU = sheet.degreeU == 1 && sheet.net.size == 2
        private val degree = if (alongU) sheet.degreeV else sheet.degreeU
        private val rows = if (alongU) sheet.net else listOf(sheet.net.map { it.first() }, sheet.net.map { it.last() })
        private val natural = alongU == forward

        fun toward(axis: Vec3): Boolean {
            val side = if (natural) axis else -axis
            return (degree until rows.first().size).all { alongSpan(it, side) }
        }

        // Each partial is a nonnegative sum of the control differences active in the same knot span.
        private fun alongSpan(k: Int, side: Vec3): Boolean = (k - degree..k).all { i ->
            val across = rows.last()[i] - rows.first()[i]
            (k - degree until k).all { j ->
                rows.all { row ->
                    val along = row[j + 1] - row[j]
                    ((across cross along) dot side) > fit.angular * across.length * along.length
                }
            }
        }
    }

    private fun opening(face: Face, spent: Set<Edge>): Opening? {
        val loop = face.loops.singleOrNull { ring -> ring.coedges.any { it.edge in spent } } ?: return null
        val uses = loop.coedges
        val at = uses.indices.singleOrNull { uses[it].edge in spent && uses[(it + uses.lastIndex) % uses.size].edge !in spent }
            ?: return null
        val ordered = uses.drop(at) + uses.take(at)
        val cut = ordered.takeWhile { it.edge in spent }
        return Opening(face, loop, cut, ordered.drop(cut.size))
    }

    private class Opening(val face: Face, private val loop: Loop, val cut: List<Coedge>, val kept: List<Coedge>) {
        val start = cut.first().startVertex
        val end = cut.last().endVertex

        fun cap(link: Coedge): Face {
            val rim = Loop(listOf(link) + cut.asReversed().map(Coedge::reversed))
            return Face(face.surface, face.forward, listOf(rim), face.name)
        }

        fun joined(link: Coedge): Pair<Face, List<Face>> {
            val rim = Loop(listOf(link) + kept)
            return face to listOf(face.withLoops(face.loops.map { if (it === loop) rim else it }))
        }
    }

    private fun join(a: Opening, b: Opening): Coedge? {
        if (a.start !== b.end || a.end !== b.start || a.start === a.end) return null
        if (a.kept.first().edge !== b.kept.last().edge || a.kept.last().edge !== b.kept.first().edge) return null
        val through = listOf(a.start.position, a.end.position)
        val region = (a.cut + b.cut).map { it.edge.bounds }.reduce { left, right -> left.union(right) }.grown(fit.linear)
        val meeting = meetingThrough(a.face.surface, b.face.surface, fit, region, through) as? SurfaceIntersection.Curves ?: return null
        return meeting.curves.mapNotNull { seam(a, b, it) }.singleOrNull()
    }

    private fun seam(a: Opening, b: Opening, curve: Curve): Coedge? {
        val p = a.start.position
        val direction = a.face.normalAt(p) cross b.face.normalAt(p)
        if (direction.length <= fit.angular) return null
        val forward = (curve.derivative(curve.parameter(p)) dot direction) > 0.0
        val (from, to) = if (forward) a.start to a.end else a.end to a.start
        val start = curve.parameter(from.position)
        val raw = curve.parameter(to.position)
        val end = curve.period?.let { wrapped(raw, start, it) } ?: raw
        val fits = curve.point(start).distanceTo(from.position) <= fit.linear && curve.point(end).distanceTo(to.position) <= fit.linear
        return if (fits && end > start) Coedge(Edge(curve, start, end, from, to), forward) else null
    }
}
