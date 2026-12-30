package dittocad.kernel.blend

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.extendedTo
import dittocad.kernel.geometry.sideAlongU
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
import dittocad.kernel.topology.facesMeeting
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.localUses
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sqrt

internal fun curvedRim(body: Body, edges: List<Edge>, radius: Double, name: String, fit: Tolerance): CurvedRim? = outcomeOf {
    val first = edges.firstOrNull() ?: return@outcomeOf null
    if (edges.any { it.curve !is BSplineCurve || it.isClosed }) return@outcomeOf null
    val top = body.facesOn(first).singleOrNull { it.surface is Plane } ?: return@outcomeOf null
    val side = body.facesOn(first).singleOrNull { it.surface is BSplineSurface } ?: return@outcomeOf null
    val post = body.edgesEnding(first.startVertex).singleOrNull { it.curve is Line && side in body.facesOn(it) }
        ?: return@outcomeOf null
    val depth = post.startVertex.position.distanceTo(post.endVertex.position)
    if (depth <= fit.linear || depth >= radius - fit.linear) return@outcomeOf null
    RimBuilder(body, top, depth, radius, fit).cutter(edges, name)
}.orNull()

private class RimBuilder(
    private val body: Body,
    private val top: Face,
    private val depth: Double,
    private val radius: Double,
    private val fit: Tolerance,
) {
    private val down = -top.normalAt((top.surface as Plane).frame.origin)
    private val reach = sqrt(depth * (2 * radius - depth))

    private class End(val land: Vertex, val floor: Vertex, val foot: Vertex, val arc: Edge, val out: Vec3) {
        val post = segment(land, floor)
        val leg = segment(land, foot)
    }

    private class Piece(val edge: Edge, val rim: Edge, val wall: Face, val patch: Face)

    private class Roll(val profile: BSplineCurve, val sheet: BSplineSurface)

    // A tangent chain has exactly one next use of the same flat face at each internal post.
    private fun chain(edges: List<Edge>): List<Coedge>? {
        val uses = edges.map { edge -> body.localUses(edge).singleOrNull { it.first === top }?.second ?: return null }
        val byStart = uses.associateBy { it.startVertex }
        val ends = uses.map { it.endVertex }.toSet()
        val first = uses.singleOrNull { it.startVertex !in ends } ?: return null
        if (byStart.size != uses.size || ends.size != uses.size) return null
        return generateSequence(first) { byStart[it.endVertex] }.toList().takeIf { it.size == uses.size }
    }

    private val extrusion = ExtrudedProfile(down, depth, fit)

    private fun convex(use: Coedge, wall: Face, curve: BSplineCurve): Boolean {
        val edge = use.edge
        val tangent = curve.derivative(curve.from).normalized() * if (use.forward) 1.0 else -1.0
        val normal = wall.normalAt(edge.startVertex.position)
        val plane = top.surface as Plane
        return curve.degree == 2 && curve.weights == null && (normal - (down cross tangent)).length <= fit.angular &&
            curve.points.all { abs(plane.signedDistance(it)) <= fit.linear }
    }

    private fun extended(curve: BSplineCurve, vertex: Vertex, start: Boolean): BSplineCurve {
        val stop = body.edgesEnding(vertex).singleOrNull { it.curve is Line && top in body.facesOn(it) } ?: return curve
        val length = stop.startVertex.position.distanceTo(stop.endVertex.position)
        if (length >= reach) return curve
        val t = if (start) curve.from else curve.to
        // Carry the end quadratic by the length of the adjacent land along its tangent.
        val step = length / curve.derivative(t).length
        return curve.extendedTo(if (start) t - step else t + step)
    }

    private fun roll(use: Coedge, start: Boolean, finish: Boolean): Roll? {
        val edge = use.edge
        val wall = body.facesOn(edge).single { it !== top }
        val curve = (edge.curve as BSplineCurve).between(edge.start, edge.end)
        val shape = wall.surface as? BSplineSurface ?: return null
        if (!convex(use, wall, curve) || !extrusion.matches(shape, curve)) return null
        val points = if (use.forward) curve.points else curve.points.asReversed()
        val knots = if (use.forward) curve.knots else curve.knots.asReversed().map { curve.from + curve.to - it }
        val raw = BSplineCurve(curve.degree, knots, points)
        val left = if (start) extended(raw, use.startVertex, true) else raw
        val profile = if (finish) extended(left, use.endVertex, false) else left
        return QuadraticRound(down, radius, depth, -1.0, fit).surface(profile)?.let { Roll(profile, it) }
    }

    private fun end(roll: Roll, start: Boolean): End {
        val curve = roll.profile
        val u = if (start) curve.from else curve.to
        val out = curve.derivative(u).normalized() * if (start) -1.0 else 1.0
        val foot = Vertex((if (start) roll.sheet.net.first() else roll.sheet.net.last()).first())
        val land = Vertex(curve.point(u))
        val floor = Vertex(land.position + down * depth)
        val radial = (foot.position - land.position).normalized()
        val circle = Circle(Frame(foot.position + down * radius, -down, -radial), radius)
        val arc = Edge(circle, 0.0, asin(reach / radius), foot, floor)
        return End(land, floor, foot, arc, out)
    }

    private fun piece(roll: Roll, a: End, b: End, label: String): Piece {
        val sheet = roll.sheet
        val profile = roll.profile
        val edge = Edge(profile, profile.from, profile.to, a.land, b.land)
        val across = sheet.sideAlongU(true)
        val rim = Edge(across, across.from, across.to, a.foot, b.foot)
        val back = sheet.sideAlongU(false)
        val low = Edge(back, back.from, back.to, a.floor, b.floor)
        val net = profile.points.map { listOf(it, it + down * depth) }
        val ruled = BSplineSurface(profile.degree, 1, profile.knots, listOf(0.0, 0.0, 1.0, 1.0), net)
        val around = closedLoop(listOf(edge, low, a.post, b.post), ruled, false)
        val wall = Face(ruled, false, listOf(around), FaceName("$label.back"))
        val trim = closedLoop(listOf(rim, low, a.arc, b.arc), sheet, true)
        val patch = Face(sheet, true, listOf(trim), FaceName(label))
        return Piece(edge, rim, wall, patch)
    }

    private fun cap(end: End, name: String): Face {
        val plane = Plane(Frame.fromZ(end.land.position, end.out))
        val loop = closedLoop(listOf(end.leg, end.post, end.arc), plane, true)
        return Face(plane, true, listOf(loop), FaceName(name))
    }

    private fun tool(uses: List<Coedge>, labels: List<String>, name: String, base: Face): CurvedRim? {
        val rolls = uses.mapIndexed { i, use -> roll(use, i == 0, i == uses.lastIndex) ?: return null }
        val stops = rolls.map { end(it, true) } + end(rolls.last(), false)
        val pieces = rolls.mapIndexed { i, r -> piece(r, stops[i], stops[i + 1], labels[i]) }
        val outline = pieces.map { Coedge(it.edge, true) } + Coedge(stops.last().leg, true) +
            pieces.asReversed().map { Coedge(it.rim, false) } + Coedge(stops.first().leg, false)
        val plane = Plane(Frame.fromZ(stops.first().land.position, -down))
        val floor = Face(plane, true, listOf(Loop(outline)), FaceName("$name.land"))
        val caps = listOf(cap(stops.first(), "$name.start"), cap(stops.last(), "$name.end"))
        val tool = Body(pieces.flatMap { listOf(it.wall, it.patch) } + caps + floor)
        val walls = uses.map { use -> body.facesOn(use.edge).single { it !== top } }
        val ends = listOf(uses.first().startVertex, uses.last().endVertex)
        val limits = caps.mapIndexed { i, cap ->
            val start = i == 0
            val v = ends[i]
            val end = if (start) stops.first() else stops.last()
            val wall = if (start) walls.first() else walls.last()
            val beyond = end.land.position.distanceTo(v.position) > fit.linear
            val stop = if (beyond) stopAt(wall, v) ?: return null else null
            CurvedRim.Limit(cap.name, stop)
        }
        return CurvedRim(tool, labels, listOf(top.name, base.name), walls.toSet(), limits, floor.name)
    }

    private fun stopAt(wall: Face, v: Vertex): FaceName? {
        val edge = post(wall, v) ?: return null
        return body.facesOn(edge).singleOrNull { it !== wall }?.name
    }

    private fun post(wall: Face, v: Vertex): Edge? {
        val line = wall.edges.singleOrNull { it.curve is Line && (it.startVertex === v || it.endVertex === v) } ?: return null
        val point = if (line.startVertex === v) line.endVertex else line.startVertex
        return line.takeIf { point.position.distanceTo(v.position + down * depth) <= fit.linear }
    }

    private fun bottom(use: Coedge): Face? {
        val edge = use.edge
        val wall = body.facesOn(edge).singleOrNull { it !== top && it.surface is BSplineSurface } ?: return null
        val rails = listOf(use.startVertex, use.endVertex).map { post(wall, it) ?: return null }
        return wall.edges.singleOrNull { it !== edge && it !in rails }?.let { crown ->
            body.facesOn(crown).singleOrNull { it !== wall && it.surface is Plane }
        }
    }

    private fun continuous(a: Coedge, b: Coedge): Boolean {
        val end = a.edge.curve.derivative(if (a.forward) a.edge.end else a.edge.start).normalized()
        val start = b.edge.curve.derivative(if (b.forward) b.edge.start else b.edge.end).normalized()
        val next = if (a.forward == b.forward) start else -start
        return (end - next).length <= fit.angular
    }

    fun cutter(edges: List<Edge>, name: String): CurvedRim? {
        val uses = chain(edges) ?: return null
        val floor = uses.map { bottom(it) ?: return null }.distinct().singleOrNull() ?: return null
        val labels = uses.map { use ->
            body.facesOn(use.edge).map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        }
        return if ((floor.normalAt(edges.first().midpoint) + down).length <= fit.angular && uses.zipWithNext(::continuous).all { it }) {
            tool(uses, labels, name, floor)
        } else {
            null
        }
    }
}

internal class CurvedRim(
    val tool: Body,
    private val labels: List<String>,
    private val supports: List<FaceName>,
    private val walls: Set<Face>,
    private val limits: List<Limit>,
    private val land: FaceName,
) {
    internal class Limit(val cap: FaceName, val stop: FaceName?)

    private fun contacts(cut: Body, patch: Face): Set<FaceName> =
        patch.edges.flatMap { cut.facesOn(it) }.filter { it !== patch }.flatMap { it.origins }.toSet()

    private fun join(cut: Body, index: Int): Set<FaceName>? {
        val label = labels[index]
        if (cut.faceNamed(FaceName("$label.back")) != null) return null
        val patch = cut.facesAnswering(FaceName(label)).singleOrNull() ?: return null
        val adjacent = contacts(cut, patch)
        return adjacent.takeIf { it.containsAll(supports) && (index == 0 || FaceName(labels[index - 1]) in it) }
    }

    private fun complete(cut: Body, nearby: List<Face>): Boolean {
        val joins = labels.indices.map { join(cut, it) ?: return false }
        val touched = joins.flatten().toSet() + limits.flatMapIndexed { i, limit ->
            val adjacent = if (i == 0) joins.first() else joins.last()
            val cap = cut.faceNamed(limit.cap)
            if (limit.stop != null && (cap != null || limit.stop !in adjacent)) return false
            if (cap == null) emptySet() else contacts(cut, cap)
        }
        return cut.faceNamed(land) == null && nearby.all { face ->
            face in walls || cut.holds(face) || (face.name in touched && cut.faceNamed(face.name) != null)
        }
    }

    fun subtract(body: Body, fit: Tolerance, near: (Aabb) -> List<Face> = { body.facesMeeting(it, fit.linear) }): Body? = outcomeOf {
        if (BodyCheck.findings(tool, fit).isNotEmpty()) return@outcomeOf null
        val nearby = near(tool.bounds)
        val cut = Booleans.subtract(body, tool, fit).orNull() ?: return@outcomeOf null
        cut.takeIf {
            complete(it, nearby) && BodyCheck.wholeSince(it, listOf(body), fit) && !CarriedCut.hasNewShallowAngle(body, it)
        }
    }.orNull()
}
