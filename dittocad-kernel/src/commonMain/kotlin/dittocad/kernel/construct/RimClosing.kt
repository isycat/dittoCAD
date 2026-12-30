package dittocad.kernel.construct

import dittocad.kernel.check.BodyCheck
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.between
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.joinedEnds
import dittocad.kernel.geometry.runOnTo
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
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.holds
import dittocad.kernel.topology.withLoops

/** [body] closed round the ball rolled along [roll]: its [rim]'s faces trimmed or run on to it, those round the foot taken from [below]. */
internal class RimClosing(
    private val body: Body,
    private val rim: RimOver,
    private val below: Body,
    private val roll: RimRoll,
    private val tolerance: Tolerance,
) {
    private val borders = RoundBorders(tolerance)
    private val runs = EdgeRuns(body, tolerance)
    private val thin = below.faceCalled(rim.fillet.name) ?: unmet()

    /** The edges made in place of the body's own, and those added to each face. */
    private val anew = LinkedHashMap<Edge, List<Edge>>()
    private val added = LinkedHashMap<Face, MutableList<Edge>>()

    /** Each edge a file's round runs on to, no looser on it than the edge the file ended it in ([Body.looseness]). */
    private val carried = LinkedHashMap<Edge, Double>()

    /** The body closed, where nothing is wrong with it that was not before. */
    fun sound(): Body? = closed().takeIf { BodyCheck.newFindings(it, listOf(body), tolerance, carried = carried).isEmpty() }

    private fun closed(): Body {
        val foot = foot()
        val rolled = roll.paths.indices.map(::rolled)
        val rounds = rim.sides.associate { it.round to it.round.withSurface(if (it.arc == null) roll.met else smoothOn(it)) }
        roll.crossed.forEachIndexed { i, edge -> anew[edge] = parted(edge, roll.stations[i + 1].top) }
        rim.sides.zip(listOf(roll.stations.first(), roll.stations.last())).forEach { (side, station) -> rail(side, station) }
        val changed = rounds.mapValues { (old, face) -> face.withLoops(trimmed(old, null).loops) } +
            roll.paths.zip(rolled) { path, piece -> path.top to trimmed(path.top, piece.over) } +
            rim.sides.associate { it.wall to walled(it.wall, foot) } +
            (rim.fillet to upright(foot))
        val replaced = LinkedHashMap<Face, List<Face>>().apply {
            put(rim.round, emptyList())
            changed.forEach { (old, now) -> if (old !== rim.round) put(old, listOf(now)) }
        }
        val extraFoot = applyFootReplacements(replaced, foot)
        return carriedBody(body, replaced, extraFoot + rolled.map { it.face })
    }

    private fun applyFootReplacements(replaced: MutableMap<Face, List<Face>>, foot: Map<FaceName, Face>): List<Face> {
        val extra = ArrayList<Face>()
        for ((name, replacement) in foot) {
            val present = body.facesCalled(name).filter { it !== rim.round }
            if (present.isEmpty()) {
                extra += replacement
                continue
            }
            for (old in present) if (old !in replaced) replaced[old] = listOf(replacement)
        }
        return extra
    }

    private fun unmet(): Nothing = rimUnmet(rim.fillet)

    private fun Face.withSurface(surface: Surface) = Face(surface, forward, loops, name, origins)

    /** The faces the resize below made anew round the fillet's foot. */
    private fun foot(): Map<FaceName, Face> {
        val made = { face: Face ->
            face.edges.mapNotNull { below.across(it, face) }.filter { !body.holds(it) && it.edges.none(::onCut) }
        }
        return generateSequence(made(thin).toSet()) { known -> (known + known.flatMap(made)).takeIf { it.size > known.size } }.last()
            .associateBy { it.name }
    }

    private fun onCut(edge: Edge): Boolean = below.facesOn(edge).any { it.name.value.startsWith(CUT) }

    /** One [face] of the round, and how the face it rolls [over] runs along it. */
    private class Rolled(val face: Face, val over: Coedge)

    private fun rolled(i: Int): Rolled {
        val (path, from, to) = Triple(roll.paths[i], roll.stations[i], roll.stations[i + 1])
        val top = edge(path.onTop, from.top, to.top)
        // Material lies on the left of an edge seen from outside, away from the fillet's axis.
        val left = path.top.normalAt(top.midpoint) cross (to.top.position - from.top.position)
        val over = Coedge(top, (top.startVertex === from.top) == roll.outside(top.midpoint + left, top.midpoint))
        val under = add(edge(path.onThin, from.thin, to.thin), rim.fillet)
        val runsOut = i == roll.paths.lastIndex && rim.last.arc == null
        val closing = if (runsOut) runOut(path, to) else listOf(section(i + 1))
        val loop = runs.joined(listOf(over.reversed()), (closing + section(i) + under).toMutableList()) ?: unmet()
        val name = if (i == 0) rim.round.name else FaceName("${rim.round.name.value}~${path.top.name.value}")
        return Rolled(Face(path.surface, true, listOf(loop), name, setOf(rim.round.name)), over)
    }

    private val sections = LinkedHashMap<Int, Edge>()

    /** The arc the ball touches along at the station [i], shared by the rounds either side of it. */
    private fun section(i: Int): Edge = sections.getOrPut(i) { roll.stations[i].let { edge(it.circle, it.top, it.thin) } }

    /** The edges the round over [path] ends in where it runs out into the last wall and the round of its rim. */
    private fun runOut(path: RimRoll.Path, end: RimRoll.Station): List<Edge> {
        val (wall, round) = rim.last.wall to rim.last.round
        val foot = body.shared(round, wall).single()
        val at = foot.ends.minBy { it.position.distanceTo(end.thin.position) }
        val onward = straightOn(foot, at, roll.reach)
        val corner = runs.contacts(onward.curve, path.surface, end.thin.position).filter { roll.angle(it) < roll.angle(end.thin.position) }
            .minByOrNull { it.distanceTo(end.thin.position) }?.let(::Vertex) ?: unmet()
        anew[foot] = listOf(runs.ended(onward, at, corner) ?: unmet())
        val rimTop = body.shared(round, path.top).single()
        val far = rimTop.ends.maxBy { it.position.distanceTo(end.top.position) }
        anew[rimTop] = listOf(edge(joining(roll.met, path.top.surface, far, end.top), far, end.top))
        return listOf(
            add(edge(joining(path.surface, wall.surface, end.thin, corner), end.thin, corner), wall),
            add(edge(joining(path.surface, roll.met, corner, end.top), corner, end.top), round),
        )
    }

    /** The curve [one] and [other] meet in from [from] to [to]. */
    private fun joining(one: Surface, other: Surface, from: Vertex, to: Vertex): Curve {
        val ends = listOf(from.position, to.position)
        val searched by lazy {
            (intersect(one, other, tolerance, Aabb.of(ends).grown(roll.reach)) as? SurfaceIntersection.Curves)?.curves.orEmpty()
        }
        val through = { curve: Curve -> ends.all { curve.point(curve.parameter(it)).distanceTo(it) <= tolerance.linear } }
        return borders.crossing(one, other, from, to) ?: searched.singleOrNull(through) ?: unmet()
    }

    /** The surface of the rim round of [side] run on to where the ball leaves the wall, its edges with the wall and the face above too. */
    private fun smoothOn(side: RimSide): Surface {
        val first = side === rim.first
        val (station, top) = if (first) roll.stations.first() to roll.paths.first().top else roll.stations.last() to roll.paths.last().top
        val (arc, circle) = (side.arc ?: unmet()) to (side.section ?: unmet())
        val section = add(section(if (first) 0 else roll.stations.lastIndex), side.round)
        body.looseness[arc]?.let { carried[section] = it }
        val was = listOf(top to station.top, side.wall to station.thin).map { (face, to) ->
            val edge = body.shared(side.round, face).single()
            edge.ends.single { it in arc.ends }.also { at -> anew[edge] = listOf(lengthened(edge, at, to)) }.position
        }
        val centre = circle.frame.origin
        val old = (was[0] - centre).let { out -> Frame.fromZ(centre, (out cross (was[1] - centre)).normalized(), out) }
        val spline = side.round.surface as? BSplineSurface ?: return side.round.surface
        return spline.runOnTo(was) { station.section.toWorld(old.toLocal(it)) } ?: unmet()
    }

    private fun lengthened(edge: Edge, at: Vertex, to: Vertex): Edge {
        val curve = edge.curve as? BSplineCurve
        return runs.ended(if (curve == null) edge else joinedTo(edge, curve, at, to.position), at, to) ?: unmet()
    }

    /** [edge] run on past its end [at] by [reach], straight on the way it ends. */
    private fun straightOn(edge: Edge, at: Vertex, reach: Double): Edge {
        val curve = edge.curve as? BSplineCurve ?: return edge
        val ahead = if (at === edge.startVertex) curve.derivative(edge.start) * -1.0 else curve.derivative(edge.end)
        return joinedTo(edge, curve, at, at.position + ahead.normalized() * reach)
    }

    /** [edge] on its [curve] with a straight piece laid on from its end [at] to [to]. */
    private fun joinedTo(edge: Edge, curve: BSplineCurve, at: Vertex, to: Vec3): Edge {
        val own = curve.between(edge.start, edge.end)
        val span = { t: Double -> own.point(t).distanceTo(to) / own.derivative(t).length }
        val joined = if (at === edge.startVertex) {
            val from = edge.start - span(edge.start)
            joinedEnds(BSplineCurve(1, listOf(from, from, edge.start, edge.start), listOf(to, own.points.first())), own, null)
        } else {
            val until = edge.end + span(edge.end)
            joinedEnds(null, own, BSplineCurve(1, listOf(edge.end, edge.end, until, until), listOf(own.points.last(), to)))
        }
        return Edge(joined ?: unmet(), edge.start, edge.end, edge.startVertex, edge.endVertex)
    }

    private fun parted(edge: Edge, at: Vertex): List<Edge> {
        val t = edge.curve.parameter(at.position)
        return listOf(Edge(edge.curve, edge.start, t, edge.startVertex, at), Edge(edge.curve, t, edge.end, at, edge.endVertex))
    }

    private fun edge(curve: Curve, from: Vertex, to: Vertex): Edge = borders.between(curve, from, to)?.edge ?: unmet()

    private fun add(edge: Edge, vararg faces: Face): Edge = edge.also { faces.forEach { added.getOrPut(it) { ArrayList() } += edge } }

    /** The rail of the fillet along the wall of [side], from its foot below to where the ball touches at [station]. */
    private fun rail(side: RimSide, station: RimRoll.Station) {
        val low = thin.edges.single { below.across(it, thin)?.name == side.wall.name }
        add(edge(low.curve, low.ends.single { at -> thin.edges.none { onCut(it) && at in it.ends } }, station.thin), rim.fillet, side.wall)
    }

    private fun upright(foot: Map<FaceName, Face>): Face {
        val uses = thin.loops.single().coedges.filter { below.across(it.edge, thin)?.name in foot }
        val loop = if (uses.isEmpty()) unmet() else runs.joined(uses, added.getValue(rim.fillet)) ?: unmet()
        return Face(thin.surface, thin.forward, listOf(loop), rim.fillet.name, rim.fillet.origins)
    }

    /** [face] cut back or run on to the ball: the loop from [over], or from an edge run on to it, round to where it began. */
    private fun trimmed(face: Face, over: Coedge?): Face {
        val loop = face.loops.single { loop -> loop.coedges.any { it.edge in anew } }
        val uses = loop.coedges.filter { it.edge !in rim.round.edges }.flatMap(::remade)
        return face.withLoops(face.loops.map { if (it === loop) walked(over ?: remadeOf(uses), uses, added[face].orEmpty()) else it })
    }

    /** [face], a wall beside the fillet: its edges with the [foot] as made below, the others its own. */
    private fun walled(face: Face, foot: Map<FaceName, Face>): Face {
        val low = below.faceCalled(face.name) ?: unmet()
        val made = low.loops.flatMap { it.coedges }.filter { below.across(it.edge, low)?.name in foot }
        val loop = face.loops.single { loop -> loop.coedges.any { it.edge in rim.fillet.edges } }
        val gone = foot.keys + rim.fillet.name + rim.round.name
        val uses = loop.coedges.filter { body.across(it.edge, face)?.name !in gone }.flatMap(::remade) + made
        return face.withLoops(face.loops.map { if (it === loop) walked(remadeOf(uses), uses, added[face].orEmpty()) else it })
    }

    private fun remadeOf(uses: List<Coedge>): Coedge = anew.values.flatten().toSet().let { edges -> uses.first { it.edge in edges } }

    /** The uses of the edges made in place of the one [use] is of, the same way round. */
    private fun remade(use: Coedge): List<Coedge> = anew[use.edge]?.map { edge ->
        val at = use.edge.midpoint
        val along = { curve: Curve -> curve.derivative(curve.parameter(at)) }
        Coedge(edge, use.forward == (along(use.edge.curve) dot along(edge.curve) > 0.0))
    } ?: listOf(use)

    /** The loop from [start] over [uses], and [spare] where none of them goes on. */
    private fun walked(start: Coedge, uses: List<Coedge>, spare: List<Edge>): Loop {
        val from = uses.associateBy { it.startVertex }
        val onward = { at: Vertex, use: Coedge ->
            from[at] ?: spare.singleOrNull { it !== use.edge && at in it.ends }?.let { Coedge(it, it.startVertex === at) } ?: unmet()
        }
        val loop = generateSequence(start) { use -> use.endVertex.takeIf { it !== start.startVertex }?.let { onward(it, use) } }
            .take(uses.size + spare.size + 1).toList()
        return if (loop.last().endVertex === start.startVertex) Loop(loop) else unmet()
    }

    companion object {
        const val CUT = "rim.below"
    }
}
