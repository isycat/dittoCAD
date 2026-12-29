package dittocad.kernel.blend

import dittocad.kernel.construct.creasesSince
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.withLoops

/**
 * The fillets of [edges] of this body cut away or filled in between the faces their balls touch ([CarriedCut]), the one to
 * take first; none where they cannot be cut so, with [trimmed] unless the part's own walls end them. Where such a fillet
 * meets a face at a slight angle, one whose balls roll onto the next face beside an end ([rolledOffAtEnds]), or past it
 * ([rolledOverPastEnds]), comes before it if, with the ends of their cutters taken off ([MadeUpEnds]), it is the smoother one
 * ([smootherThan]).
 */
internal fun Body.carriedCuts(edges: List<Edge>, radius: Double, name: String, tolerance: Tolerance, trimmed: Boolean): List<Body> {
    val plain = outcomeOf { CarriedCut.of(this, edges, Section.Round(radius), name, tolerance, trimmed = trimmed) }.orNull()
        ?: return emptyList()
    if (plain.creasesSince(this).isEmpty() && !plain.foldsCutter(this, name)) return listOf(plain)
    val rolledOff = rolledOffAtEnds(edges, radius, name, tolerance) ?: rolledOverPastEnds(edges, radius, name, tolerance)
        ?: return listOf(plain)
    val ends = MadeUpEnds(this, edges, radius, name, tolerance)
    val (plainClosed, rolledClosed) = ends.off(plain) to ends.off(rolledOff)
    val (plainFolds, rolledFolds) = plainClosed.foldsCutter(this, name) to rolledClosed.foldsCutter(this, name)
    val better = (plainFolds && !rolledFolds) || ((plainFolds || !rolledFolds) && rolledClosed.smootherThan(plainClosed, this, name))
    return if (better) listOf(rolledOff, plain) else listOf(plain, rolledOff)
}

/** Whether this fillet of [body] meets its faces at fewer slight angles than [other], with none of its cutter standing where that has none. */
private fun Body.smootherThan(other: Body, body: Body, name: String): Boolean =
    creasesSince(body).size < other.creasesSince(body).size && (other.showsCutter(body, name) || !showsCutter(body, name))

/**
 * [made], a fillet of [edges] of this body, or where it meets a face at a slight angle the one whose balls roll on over the next
 * face past an end ([rolledOverPastEnds]), if that is the smoother one ([smootherThan]).
 */
internal fun Body.rolledOver(made: Body, edges: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body {
    if (made.creasesSince(this).isEmpty()) return made
    val over = rolledOverPastEnds(edges, radius, name, tolerance) ?: return made
    return MadeUpEnds(this, edges, radius, name, tolerance).off(over)
        .takeIf { !it.foldsCutter(this, name) && it.smootherThan(made, this, name) } ?: made
}

/**
 * The fillet of [edges] of this body, one or a run each going on into the next smoothly, where a ball, short of an end of its
 * edge, rolls off a face onto the one that face runs into smoothly across an edge from that same end, as beside a hole
 * whose rim passes from a round onto a flat: made on the body with the next face carried on under the ball there
 * ([SteppedAtEnd]), each part of the edge cut away between the faces its ball touches ([CarriedCut]). Null where no ball does
 * so, or the cut is not sound.
 */
private fun Body.rolledOffAtEnds(edges: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body? {
    val hops = hopsAtEnds(edges, radius, name, tolerance).ifEmpty { return null }
    if (!tangentChains(this, edges.take(1)).containsAll(edges)) return null
    return outcomeOf {
        val stepped = hops.fold(Stepped(this, edges, emptySet())) { on, hop -> SteppedAtEnd(on, hop, tolerance).made }
        CarriedCut.of(stepped.body, stepped.edges, Section.Round(radius), name, tolerance, steps = stepped.steps)
    }.orNull()
}

/**
 * The fillet of [edges] of this body, a run, where past an end of it a ball comes to the border of a face it rolls on and that one
 * bends away smoothly into the next: ended flat there, and carried on over the next face ([RunEnds]). Null where no ball does.
 */
private fun Body.rolledOverPastEnds(edges: List<Edge>, radius: Double, name: String, tolerance: Tolerance): Body? {
    val runEnds = edges.runEnds()
    val past = RunEnds(this, runEnds, radius, name, tolerance).takeIf { it.rollsOver } ?: return null
    return outcomeOf {
        CarriedCut.of(this, edges, Section.Round(radius), name, tolerance, steps = runEnds.keys)?.let(past::goneOn)
    }.orNull()
}

/** A [body] made ready for balls that roll onto the next face, its [edges] to fillet, and the ends they have at the [steps]. */
private class Stepped(val body: Body, val edges: List<Edge>, val steps: Set<Vertex>)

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

    val made = Stepped(
        Body(
            on.body.faces.map { face ->
                if (face.edges.none { it === edge || it === valley }) {
                    face
                } else {
                    face.withLoops(face.loops.map { loop -> Loop(loop.coedges.flatMap { inPlaceOf(face, it) }) })
                }
            } + listOfNotNull(step),
        ),
        on.edges.flatMap { if (it === edge) parts else listOf(it) },
        on.steps + top + low + listOfNotNull(corner.takeIf { goesOn }),
    )
}
