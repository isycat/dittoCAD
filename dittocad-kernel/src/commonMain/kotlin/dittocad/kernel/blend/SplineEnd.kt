package dittocad.kernel.blend

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withFaces
import dittocad.kernel.topology.withLoops

// When a spline wedge folds past two straight seams, both contacts have already been split at the seams.
internal class SplineEnd(
    private val stock: Body,
    private val made: Body,
    private val edge: Edge,
    private val name: String,
    private val label: FaceName,
    private val fit: Tolerance,
) {
    fun trimmed(rolling: List<Face>, limits: List<Pair<Vertex, String>>): Body? {
        val source = stock.facesOn(edge)
        if (!source.extendedBy(rolling)) return null
        val round = made.faceCalled(label)?.takeIf { it.surface is BSplineSurface && it.loops.size == 1 } ?: return null
        return limits.firstNotNullOfOrNull { (end, role) ->
            outcomeOf { trimmed(round, end, FaceName("$name.$role")) }.orNull()
        }
    }

    private fun List<Face>.extendedBy(rolling: List<Face>): Boolean = size == 2 && rolling.any { it !in this } &&
        all { source ->
            rolling.any { face -> face === source || face.extendsSurfaceOf(source) }
        }

    private fun Face.extendsSurfaceOf(source: Face): Boolean =
        loops === source.loops && (surface as? BSplineSurface)?.ranOnFrom === source.surface

    private class Seam(val rim: Edge, val beyond: Face, val current: Face, val rail: Edge, val foot: Vertex, val pieces: List<Edge>) {
        fun restored(): Face = beyond.withLoops(
            beyond.loops.map { loop ->
                Loop(
                    loop.coedges.flatMap { old ->
                        if (old.edge !== rim) listOf(old) else walk(old.startVertex, pieces)
                    },
                )
            },
        )

        fun arrives(use: Coedge): Boolean = use.edge === rail && use.endVertex === foot
    }

    private fun trimmed(round: Face, end: Vertex, capName: FaceName): Body? {
        val cap = made.faceCalled(capName)?.takeIf { it.surface is Plane && it.cutterOnly() } ?: return null
        val seams = stock.facesOn(edge).mapNotNull { seam(it, end, round) }
        if (seams.size != 2 || seams.first().beyond === seams.last().beyond) return null
        return replacement(round, cap, seams, end)?.takeIf {
            !it.foldsCutter(stock, name) && it.keepsOtherPieces(stock, listOf(edge), fit) && BodyCheck.wholeSince(it, listOf(stock), fit)
        }
    }

    private fun Face.cutterOnly(): Boolean = origins.none { stock.faceCalled(it) != null } && loops.size == 1

    private fun seam(source: Face, end: Vertex, round: Face): Seam? {
        val rim = source.edges.singleOrNull { it !== edge && it.otherVertex(end) != null } ?: return null
        val beyond = stock.facesOn(rim).singleOrNull { it !== source } ?: return null
        return if (rim.curve is Line && beyond !in stock.facesOn(edge) && smoothAlong(rim, source, beyond, fit)) {
            contact(round, source)?.let { rail -> split(rim, beyond, rail, end) }
        } else {
            null
        }
    }

    private fun contact(round: Face, source: Face): Edge? = round.edges.singleOrNull { rail ->
        made.facesOn(rail).any { it !== round && source.name in it.origins && smoothAlong(rail, it, round, fit) }
    }

    private fun split(rim: Edge, beyond: Face, rail: Edge, end: Vertex): Seam? {
        val here = made.faceCalled(beyond.name) ?: return null
        val far = rim.otherVertex(end) ?: return null
        return listOf(rail.startVertex, rail.endVertex).singleOrNull { rim.distanceTo(it.position) <= fit.linear }?.let { foot ->
            val rest = here.edges.singleOrNull { it.otherVertex(foot) === far && it.curve is Line } ?: return@let null
            if (foot.position.distanceTo(end.position) <= fit.linear) return@let null
            if (made.facesOn(rest).none { it !== here && rail in it.edges }) return@let null
            val link = along(rim.curve, end, foot, rim.midpoint)
            Seam(rim, beyond, here, rail, foot, listOf(link, rest))
        }
    }

    private fun replacement(round: Face, cap: Face, seams: List<Seam>, end: Vertex): Body? {
        val loop = round.loops.single().coedges
        val at = loop.indexOfFirst { use -> seams.any { it.arrives(use) } }
        if (at < 0) return null
        val uses = loop.drop(at) + loop.take(at)
        val outgoing = uses.indexOfFirst { use -> seams.any { it.arrives(use.reversed()) } }
        if (outgoing < 2) return null
        return restored(uses.subList(1, outgoing), round, cap, seams)?.let { walls ->
            val (closed, arc) = section(round, cap, seams, end) ?: return@let null
            val across = Coedge(arc, arc.startVertex === uses.first().endVertex)
            val kept = round.withLoops(listOf(Loop(listOf(uses.first(), across) + uses.drop(outgoing))))
            made.withFaces(walls + mapOf(round to listOf(kept), cap to listOf(closed)))
        }
    }

    private fun restored(removed: List<Coedge>, round: Face, cap: Face, seams: List<Seam>): Map<Face, List<Face>>? {
        val walls = seams.associate { it.current to listOf(it.restored()) }
        val along = removed.mapNotNull { use -> made.facesOn(use.edge).singleOrNull { it !== round } }
        val side = along.singleOrNull { it !== cap && it !in walls } ?: return null
        if (along.size != removed.size || cap !in along || !isFoldedSide(side)) return null
        return wallsAtEnd(walls, seams, side, round, cap)
    }

    private fun wallsAtEnd(walls: Map<Face, List<Face>>, seams: List<Seam>, side: Face, round: Face, cap: Face): Map<Face, List<Face>>? {
        val changed = walls + (side to emptyList<Face>())
        val common = stock.facesBeside(seams.first().beyond).intersect(stock.facesBeside(seams.last().beyond))
        val neighbours = made.facesBeside(side).filter { it !== round && it !== cap && it !in walls }
        return changed + neighbours.associateWith { here ->
            listOf(common.singleOrNull { it.name == here.name } ?: return null)
        }
    }

    private fun isFoldedSide(side: Face): Boolean {
        if (side.name.value !in setOf("$name.first", "$name.second") || !side.cutterOnly()) return false
        val folds = made.cutterFolds(stock, name)
        return folds.isNotEmpty() && folds.all { it in side.edges }
    }

    private fun section(round: Face, cap: Face, seams: List<Seam>, end: Vertex): Pair<Face, Edge>? {
        val (a, b) = seams.map { it.foot }
        val plane = planeThrough(end, a, b) ?: return null
        val near = (a.position + b.position) / 2.0
        val box = Aabb.of(listOf(end.position, a.position, b.position))
        val curve = branchNear(plane, round.surface, near, box.grown(box.size.length)) ?: return null
        val arc = along(curve, a, b, near)
        val corners = listOf(end.position, a.position, b.position)
        return arc.takeIf { it.endGap <= fit.linear && it.insideTriangle(corners) }?.let {
            val loop = closedLoop(seams.map { it.pieces.first() } + arc, plane, true)
            Face(plane, true, listOf(loop), cap.name, cap.origins) to arc
        }
    }

    // A branch that leaves the triangle crosses a rim or goes past the chord on the other side.
    private fun Edge.insideTriangle(corners: List<Vec3>): Boolean {
        val (corner, one, other) = corners
        val normal = ((one - corner) cross (other - corner)).normalized()
        return (corners + corner).zipWithNext().all { (a, b) ->
            val inward = (normal cross (b - a)).normalized()
            curve.outermost(listOf(inward), start, end).all { ((curve.point(it) - a) dot inward) >= -fit.linear }
        }
    }

    private fun planeThrough(end: Vertex, a: Vertex, b: Vertex): Plane? {
        val x = (a.position - end.position).normalized()
        val y = (b.position - end.position).normalized()
        val normal = (x cross y).takeIf { it.length > fit.angular }?.normalized() ?: return null
        val heading = edge.awayFrom(end)
        val into = if ((normal dot heading) >= 0.0) normal else -normal
        val other = edge.otherVertex(end) ?: return null
        return Plane(Frame.fromZ(end.position, into)).takeIf {
            (into dot heading) > fit.angular && ((other.position - end.position) dot into) > fit.linear
        }
    }
}

// The two straight sides of this end are pieces of the part's own seams, each up to a contact with the round.
internal fun Face.endsAtBothRims(stock: Body, cut: Body, picked: Edge, fit: Tolerance): Boolean {
    if (surface !is Plane || loops.size != 1) return false
    val arc = edges.singleOrNull { it.curve is IntersectionCurve } ?: return false
    val links = edges - arc
    val corner = listOf(picked.startVertex, picked.endVertex).singleOrNull { at ->
        links.size == 2 && links.all { it.otherVertex(at) != null }
    }
    return corner != null && cut.facesOn(arc).any { round ->
        val curve = arc.curve as IntersectionCurve
        val onRound = round.surface is BSplineSurface && curve.first === surface && curve.second === round.surface
        onRound && RimContacts(stock, cut, picked, round, fit).atBoth(links, corner)
    }
}

private class RimContacts(
    private val stock: Body,
    private val cut: Body,
    private val picked: Edge,
    private val round: Face,
    private val fit: Tolerance,
) {
    fun atBoth(links: List<Edge>, corner: Vertex): Boolean {
        val sources = stock.facesOn(picked)
        if (sources.size != 2) return false
        return sources.all { source ->
            val rim = source.edges.singleOrNull { it !== picked && it.otherVertex(corner) != null } ?: return@all false
            val link = links.singleOrNull { it.curve === rim.curve && it.curve is Line } ?: return@all false
            restored(source, rim, link) && touches(source, link.otherVertex(corner))
        }
    }

    private fun restored(source: Face, rim: Edge, link: Edge): Boolean {
        val beyond = stock.facesOn(rim).singleOrNull { it !== source } ?: return false
        return cut.facesOn(link).any { it.surface === beyond.surface && it.name == beyond.name } && smoothAlong(rim, source, beyond, fit)
    }

    private fun touches(source: Face, foot: Vertex?): Boolean = foot != null && round.edges.any { rail ->
        rail.otherVertex(foot) != null && cut.facesOn(rail).any {
            it !== round && source.name in it.origins && smoothAlong(rail, it, round, fit)
        }
    }
}
