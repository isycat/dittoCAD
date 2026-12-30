package dittocad.kernel.blend

import dittocad.kernel.construct.creasesSince
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.edgesAround
import dittocad.kernel.topology.withLoops
import kotlin.math.abs

/**
 * The fillets of [edges] of this body cut away or filled in between the faces their balls touch ([CarriedCut]), the one to
 * take first; none where they cannot be cut so, with [trimmed] unless the part's own walls end them. Where such a fillet
 * meets a face at a slight angle, one whose balls roll onto the next face beside an end ([stepsAtEnds]), or past it
 * ([rolledOverPastEnds]), comes before it if, with the ends of their cutters taken off ([MadeUpEnds]), it is the smoother one
 * ([smootherThan]).
 */
internal fun CutterChecks.carriedCuts(edges: List<Edge>, radius: Double, tolerance: Tolerance, trimmed: Boolean): List<Body> {
    val plain = outcomeOf { CarriedCut.of(body, edges, Section.Round(radius), name, tolerance, trimmed = trimmed) }.orNull()
        ?: return emptyList()
    if (plain.creasesSince(body).isEmpty() && !folded(plain)) return listOf(plain)
    val stepped = body.stepsAtEnds(edges, radius, name, tolerance)
    val rolledOff = stepped?.cut(radius, name, tolerance, trimmed = trimmed)
        ?: body.rolledOverPastEnds(edges, radius, name, tolerance, trimmed)
        ?: return listOf(plain)
    val ends = MadeUpEnds(body, edges, radius, name, tolerance)
    if (stepped == null) return ranked(plain, rolledOff, trimmed, ends::off)
    val stop = body.stopAtWall(edges, tolerance) { rolled ->
        val stops = body.overrunEnds(rolled, edges, name, tolerance)
        if (stops.isEmpty()) return@stopAtWall null
        stepped.cut(radius, name, tolerance, stops)?.closedAtStops(body, rolled, name, ends, stops)
            ?.takeIf { body.overrunEnds(it, edges, name, tolerance).isEmpty() }
    }
    return ranked(plain, rolledOff, trimmed, ends::off, stop)
}

// No closure can put a straight rim smoothly against a flat wall where the original run has none.
internal fun Body.stopAtWall(edges: List<Edge>, tolerance: Tolerance = Tolerance.DEFAULT, stop: (Body) -> Body?): ((Body) -> Body?)? =
    stop.takeIf { edges.runEnds().any { (end, edge) -> tangentWallsAt(end, edge, facesOn(edge), tolerance).isNotEmpty() } }

private fun Body.stopWall(rim: Edge, sides: List<Face>): Face? = if (rim.curve is Line) {
    facesOn(rim).singleOrNull { it !in sides }?.takeIf { it.surface is Plane }
} else {
    null
}

// A stepped cut stopped on a tangent wall can qualify even when the cuts it came from do not.
internal fun CutterChecks.ranked(
    plain: Body,
    rolledOff: Body,
    trimmed: Boolean,
    close: (Body) -> Body,
    stop: ((Body) -> Body?)? = null,
): List<Body> {
    val choices = listOf(plain, rolledOff).filterNot { trimmed && shows(it) }
    if (choices.size < 2 && stop == null) return choices
    val rolledClosed = close(rolledOff)
    val rolledFolds = folded(rolledClosed)
    if (choices.isEmpty() && rolledFolds) return emptyList()
    val plainClosed = close(plain)
    val plainFolds = folded(plainClosed)
    return when {
        plainFolds && !rolledFolds -> listOfNotNull(stop?.invoke(rolledClosed)?.takeUnless { trimmed && shows(it) }) + choices.asReversed()
        choices.size == 2 && (plainFolds || !rolledFolds) && rolledClosed.smootherThan(plainClosed, this) -> choices.asReversed()
        else -> choices
    }
}

// A ball that rolls onto the next face at one end may run past a tangent wall at the other.
internal fun Body.overrunEnds(rolled: Body, edges: List<Edge>, name: String, tolerance: Tolerance): Set<Vertex> =
    edges.runEnds().filter { (end, edge) ->
        val sides = facesOn(edge)
        val walls = tangentWallsAt(end, edge, sides, tolerance)
        if (walls.isEmpty()) return@filter false
        val round = sides.map { it.name.value }.sorted().joinToString("|", "$name[", "]")
        val borders = rolled.facesAnswering(FaceName(round)).flatMap { it.edges }
        borders.isNotEmpty() && walls.any { (rim, wallInward) ->
            val (wall, inward) = wallInward
            borders.any { border -> rolled.facesOn(border).any { it.name == wall.name } && border.pastRim(rim, inward, tolerance) }
        }
    }.keys

private fun Body.tangentWallsAt(end: Vertex, edge: Edge, sides: List<Face>, tolerance: Tolerance): List<Pair<Edge, Pair<Face, Vec3>>> =
    edgesAround(end).mapNotNull { rim ->
        val side = facesOn(rim).singleOrNull { it in sides } ?: return@mapNotNull null
        val wall = stopWall(rim, sides) ?: return@mapNotNull null
        if (!smoothAlong(rim, side, wall, tolerance)) return@mapNotNull null
        val across = rim.awayFrom(end) cross wall.normalAt(end.position)
        val along = edge.awayFrom(end) dot across
        if (abs(along) <= tolerance.angular) return@mapNotNull null
        rim to (wall to if (along < 0.0) -across else across)
    }

// A branch tangent at the rim can end well past it, even when its midpoint meets the wall at a steep angle.
private fun Edge.pastRim(rim: Edge, inward: Vec3, tolerance: Tolerance): Boolean {
    val along = (endVertex.position - startVertex.position) dot inward
    val near = if (along < 0.0) startVertex else endVertex
    return abs(along) > tolerance.linear && rim.passing(near.position, tolerance.linear) != null
}

private fun Body.closedAtStops(before: Body, rolled: Body, name: String, ends: MadeUpEnds, stops: Set<Vertex>): Body? {
    val closed = ends.atStops(this, stops) ?: return null
    val kept = rolled.keepsCutter(before, name) || !closed.keepsCutter(before, name)
    return closed.takeIf { kept && !it.foldsCutter(before, name) && it.creasesSince(before).isEmpty() }
}

/** Whether this fillet of [body] meets its faces at fewer slight angles than [other], with none of its cutter standing where that has none. */
private fun Body.smootherThan(other: Body, checks: CutterChecks): Boolean =
    creasesSince(checks.body).size < other.creasesSince(checks.body).size && (checks.shows(other) || !checks.shows(this))

/**
 * [made], a fillet of [edges] of this body, or where it meets a face at a slight angle the one whose balls roll on over the next
 * face past an end ([rolledOverPastEnds]), if that is the smoother one ([smootherThan]).
 */
internal fun CutterChecks.rolledOver(made: Body, edges: List<Edge>, radius: Double, tolerance: Tolerance): Body {
    if (made.creasesSince(body).isEmpty()) return made
    val over = body.rolledOverPastEnds(edges, radius, name, tolerance) ?: return made
    return MadeUpEnds(body, edges, radius, name, tolerance).off(over)
        .takeIf { !folded(it) && it.smootherThan(made, this) } ?: made
}

/**
 * Each ball rolls off its face onto the next beside an end. [SteppedAtEnd] carries that next face on under the ball.
 */
private fun Body.stepsAtEnds(edges: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Stepped? {
    val hops = hopsAtEnds(edges, radius, name, tolerance).ifEmpty { return null }
    if (!tangentChains(this, edges.take(1)).containsAll(edges)) return null
    return outcomeOf {
        hops.fold(Stepped(this, edges, emptySet())) { on, hop -> SteppedAtEnd(on, hop, tolerance).made }
    }.orNull()
}

/**
 * The fillet of [edges] of this body, a run, where past an end of it a ball comes to the border of a face it rolls on and that one
 * bends away smoothly into the next: ended flat there, and carried on over the next face ([RunEnds]). Null where no ball does.
 */
private fun Body.rolledOverPastEnds(
    edges: List<Edge>,
    radius: Double,
    name: String,
    tolerance: Tolerance,
    trimmed: Boolean = false,
): Body? {
    val runEnds = edges.runEnds()
    val past = RunEnds(this, runEnds, radius, name, tolerance).takeIf { it.rollsOver } ?: return null
    return outcomeOf {
        CarriedCut.of(this, edges, Section.Round(radius), name, tolerance, steps = runEnds.keys, trimmed = trimmed)?.let(past::goneOn)
    }.orNull()
}

/** A [body] made ready for balls that roll onto the next face, its [edges] to fillet, and the ends they have at the [steps]. */
private class Stepped(val body: Body, val edges: List<Edge>, val steps: Set<Vertex>) {
    fun cut(radius: Double, name: String, tolerance: Tolerance, stops: Set<Vertex> = emptySet(), trimmed: Boolean = false): Body? =
        outcomeOf { CarriedCut.of(body, edges, Section.Round(radius), name, tolerance, steps = steps + stops, trimmed = trimmed) }.orNull()
}

/**
 * [on] made ready for the ball of [hop], which crosses over between its edge's middle and the end the edge and the valley share:
 * from the ball's section there to that end, the face it rolls onto is carried on, in place of the face it leaves, to the
 * wall, and a step on the section's plane joins the two. All that changes is a corner of the face it leaves between the
 * edge, the valley and the section, which the ball passes over and the fillet takes or fills whole.
 */
private class SteppedAtEnd(on: Stepped, hop: Hop, private val tolerance: Tolerance) {
    private val crossing: Crossing = checkNotNull(hop.crossing)
    private val plane: Plane = crossing.section

    // A crossing made ready before this one may have left its faces with other loops, and the edge shorter.
    private val left: Face = checkNotNull(on.body.faceNamed(hop.left.name))
    private val wall: Face = checkNotNull(on.body.faceNamed(hop.wall.name))
    private val onto: Face = checkNotNull(on.body.faceNamed(hop.onto.name))
    private val edge: Edge = on.edges.single { it.curve === hop.edge.curve && crossing.from > it.start && crossing.from < it.end }
    private val valley: Edge = hop.valley

    private val corner: Vertex = if (crossing.ahead) edge.endVertex else edge.startVertex
    private val top = Vertex(edge.curve.point(crossing.from))
    private val foot = Vertex(crossing.foot)
    private val under = meetingOf(listOf(wall.surface, onto.surface, plane), top.position, tolerance) ?: noStep()

    // A step no higher than the part's own edges stray is none: the two faces share the section's edge there.
    private val low = if (under.distanceTo(top.position) <= tolerance.linear) top else Vertex(under)

    private val kept: Edge = cutBack(edge, crossing.from, top)
    private val valleyKept: Edge = cutBack(valley, valley.curve.parameter(crossing.foot), foot)
    private val chord: Edge = across(left, top, foot)

    // Whether the next face, carried on, lies inside the solid the face left bounds there: the step then looks on along the edge.
    private val stepsDown: Boolean = outward(left, under) < 0.0
    private val side: Edge? = if (low === top) null else across(wall, top, low)
    private val bottom: Edge = if (low === top) chord else across(onto, foot, low)
    private val carried: Edge = meetingCurve(wall.surface, onto.surface, low, corner, tolerance)
        ?.let { along(it, low, corner, edge.midpointTo()) }
        ?: noStep()

    private fun noStep(): Nothing = fail(
        FailureKind.UNSUPPORTED_GEOMETRY,
        "a fillet whose ball rolls onto the next face beside an end of its edge, where that face does not reach the wall, is not built yet",
        listOf(crossing.foot),
    )

    /** The middle of the part of the edge the ball passes over with the next face under it. */
    private fun Edge.midpointTo() = curve.point((crossing.from + (if (crossing.ahead) end else start)) / 2.0)

    /** [whole] without its part from [at] to the corner. */
    private fun cutBack(whole: Edge, at: Double, stop: Vertex): Edge = if (whole.endVertex === corner) {
        Edge(whole.curve, whole.start, at, whole.startVertex, stop)
    } else {
        Edge(whole.curve, at, whole.end, stop, whole.endVertex)
    }

    private fun across(face: Face, from: Vertex, to: Vertex): Edge =
        meetingCurve(face.surface, plane, from, to, tolerance)?.let { along(it, from, to, (from.position + to.position) / 2.0) } ?: noStep()

    private fun from(edge: Edge, start: Vertex) = Coedge(edge, edge.startVertex === start)

    /** What [face] has in place of [gone], the edge or the valley, on the way to the corner. */
    private fun toCorner(face: Face, gone: Edge): List<Coedge> {
        val rest = if (gone === edge) kept to top else valleyKept to foot
        val on = when {
            face !== left -> listOfNotNull(if (gone === edge) side?.let { from(it, top) } else from(bottom, foot), from(carried, low))
            gone === edge -> listOf(from(chord, top))
            else -> emptyList()
        }
        return listOf(from(rest.first, rest.second).reversed()) + on
    }

    private fun inPlaceOf(face: Face, use: Coedge): List<Coedge> {
        if (use.edge !== edge && use.edge !== valley) return listOf(use)
        val path = toCorner(face, use.edge)
        return if (use.endVertex === corner) path else path.asReversed().map(Coedge::reversed)
    }

    private val step: Face? = side?.let { upright ->
        val onward = (plane.frame.z dot (corner.position - top.position)) > 0.0
        val turned = left.loops.flatMap(Loop::coedges).single { it.edge === edge }.endVertex === corner
        val round = listOf(from(upright, top), from(bottom, low), from(chord, foot))
        Face(
            plane,
            onward == stepsDown,
            listOf(Loop(if (turned) round else round.asReversed().map(Coedge::reversed))),
            FaceName("${left.name.value}~step"),
        )
    }

    /** Whether the edge goes on past the corner between the wall and the next face, smoothly, so its own part ends square there. */
    private val goesOn: Boolean = on.body.edgesEnding(corner).any { next -> on.body.facesOn(next).toSet() == setOf(wall, onto) }

    // The part whose cut takes the step's face with it goes first: the other would leave the face standing on its own.
    private val parts: List<Edge> = if (stepsDown) listOf(kept, carried) else listOf(carried, kept)

    private val rebuilt: Body = run {
        val incident = LinkedHashSet<Face>().apply {
            addAll(on.body.facesOn(edge))
            addAll(on.body.facesOn(valley))
        }
        val changed = incident.associateWith { face ->
            listOf(face.withLoops(face.loops.map { loop -> Loop(loop.coedges.flatMap { inPlaceOf(face, it) }) }))
        }
        val added = listOfNotNull(step)
        if (on.body.motion == null) {
            carriedBody(on.body, changed, added)
        } else {
            Body(on.body.faces.flatMap { changed[it] ?: listOf(it) } + added, on.body.motion)
        }
    }

    val made = Stepped(
        rebuilt,
        on.edges.flatMap { if (it === edge) parts else listOf(it) },
        on.steps + top + low + listOfNotNull(corner.takeIf { goesOn }),
    )
}
