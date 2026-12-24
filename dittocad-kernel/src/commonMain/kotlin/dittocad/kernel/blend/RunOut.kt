package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.tried
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.liesOnSurface
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate

/**
 * A blend whose edge runs on smoothly at [vertex] into an edge not blended, where the third face [z] only touches the
 * blend's face [smooth], as a slot's flat wall does its round end. The ball rolls on past the corner over [smooth]'s
 * surface, which there leaves [z], so [z] cuts the blend off along a curve from the edge the two touch along towards the
 * edge the blend's own runs on into. Where the blend's contact on its other face comes to that edge the blend has
 * narrowed to nothing, and its one face ends there on the part's own faces. Where that edge ends first, the blend covers
 * it whole and the face past it cuts the blend on from there, and so on over as many faces as it reaches. Null where it
 * does not come to such an end.
 */
internal fun Corners.runOut(vertex: Vertex, ending: Ending, turns: List<Turn>, z: Face): Joint? = tried {
    val smooth = smoothInto(z, vertex, ending, fit) ?: return@tried null
    val seam = between(turns, smooth, z)
    val from = Vertex(meetingNear(ending.contactOn(smooth), seam.curve, vertex.position, fit))
    val other = if (smooth === ending.first) ending.second else ending.first
    val steps = RunOut(this, ending, other).steps(vertex, z, between(turns, other, z), from)
    val out = steps?.last()?.to
    if (steps == null || out == null || seam.distanceTo(from.position) > fit.linear) return@tried null
    Joint(
        ends = mapOf(seam to from) + if (steps.size == 1) mapOf(steps.single().border to out) else emptyMap(),
        contacts = mapOf((ending.edge to smooth) to from, (ending.edge to other) to out),
        links = mapOf(z to listOf(steps.first().cut)),
        blendEnds = mapOf(ending.edge to steps.map { it.cut }),
        past = passed(steps),
    )
}

/**
 * A blend ([runOut]) both of whose faces run on smoothly at [vertex], each across its border into the face beyond it
 * ([onward]), which meet along [edge], the blend's own running on into it: the ball rolls on past the corner over both
 * its faces' surfaces, and each face beyond cuts it off, from the border its contact ends on up to where the blend's
 * surface comes out through [edge]. Null where it does not come out there.
 */
internal fun Corners.runOutBetween(vertex: Vertex, ending: Ending, onward: List<Triple<Face, Edge, Face>>, edge: Edge): Joint? = tried {
    val at = vertex.position
    val out = crossingOn(edge, ending, vertex)?.let(::Vertex) ?: return@tried null
    val feet = onward.map { (face, border, _) -> Vertex(meetingNear(ending.contactOn(face), border.curve, at, fit)) }
    if (onward.zip(feet).any { (step, foot) -> step.second.distanceTo(foot.position) > fit.linear }) return@tried null
    val cuts = onward.zip(feet) { (_, _, beyond), foot -> cutBy(beyond, ending, foot, out, at) }
    if (onward.zip(cuts).any { (step, cut) -> step.third.locate(cut.midpoint, fit) == Containment.OUTSIDE }) return@tried null
    Joint(
        ends = onward.map { it.second }.zip(feet).toMap() + (edge to out),
        contacts = onward.map { ending.edge to it.first }.zip(feet).toMap(),
        links = onward.map { it.third }.zip(cuts.map { listOf(it) }).toMap(),
        blendEnds = mapOf(ending.edge to cuts),
    )
}

/**
 * [face]'s cut of the blend. It is followed along the surfaces' meeting where it can be: it leaves the edge the ball
 * rolled off over nearly along the blend, where a section laid by its place round the ball has hardly a slope to go by.
 * Where the blend has narrowed to nothing the meeting is hard to follow in its turn, and the section holds. Fails where
 * neither lies on both surfaces.
 */
internal fun Corners.cutBy(face: Face, ending: Ending, from: Vertex, to: Vertex, near: Vec3): Edge {
    val ends = from.position to to.position
    val ways = listOf<() -> Curve>(
        { sectionNear(ending.surface, face.surface, ends.first, ending.size, tolerance, ends.toList()) },
        { capCurve(ending, face, ends, tolerance) },
    )
    return ways.firstNotNullOfOrNull { way -> tried { along(way(), from, to, near) }?.takeIf { liesOnBoth(it, face, ending) } }
        ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "a blend surface does not cross the face at its corner", listOf(near), listOf(face.name))
}

private fun Corners.liesOnBoth(cut: Edge, face: Face, ending: Ending): Boolean {
    val within = maxOf(tolerance.linear, fit.linear)
    val met = listOf(cut.start to cut.startVertex, cut.end to cut.endVertex)
        .all { (t, end) -> cut.curve.point(t).distanceTo(end.position) <= within }
    return met && listOf(face.surface, ending.surface).all { surface ->
        liesOnSurface(cut.curve, cut.start, cut.end, surface, tolerance.copy(linear = within))
    }
}

/** Where the blend's surface crosses [edge] nearest its end [at], within the edge and off that end; null where it does not. */
private fun Corners.crossingOn(edge: Edge, ending: Ending, at: Vertex): Vec3? =
    tried { curveSurfaceContact(edge.curve, edge.start, edge.end, ending.surface, tolerance) }?.parameters.orEmpty()
        .map(edge.curve::point).filter { it.distanceTo(at.position) > fit.linear }.minByOrNull { it.distanceTo(at.position) }

/** What the blend does past each of [steps]' borders it covers whole, [last] the links past the last; null where it covers none. */
internal fun passed(steps: List<RunOut.Step>, last: Map<Face, List<Edge>> = emptyMap()): Past? =
    steps.zipWithNext().foldRight(null as Past?) { (here, next), onward ->
        val crossed = checkNotNull(here.crossed)
        val ends = mapOf(crossed to here.to)
        val ending = next.crossed == null
        Past(
            at = checkNotNull(here.border.otherVertex(here.at)),
            gone = setOf(here.border),
            ends = if (ending) ends + (next.border to next.to) else ends,
            links = mapOf(here.face to listOf(here.cut), next.face to listOf(next.cut)) + last.takeIf { ending }.orEmpty(),
            onward = onward,
        )
    }

/** The faces a blend running out ([runOut]) is cut by in turn, along its [other] face's border. */
internal class RunOut(
    private val corners: Corners,
    private val ending: Ending,
    private val other: Face,
    private val cutBy: (Face, Vertex, Vertex, Vec3) -> Edge = { face, from, to, near -> corners.cutBy(face, ending, from, to, near) },
) {
    /**
     * [face]'s [cut] of the blend, which came along [border], [face]'s edge with the blend's other face, from [at]: up to
     * [to] on the edge [crossed] into the next face, or, where that is null, at its end on [border].
     */
    class Step(val face: Face, val at: Vertex, val border: Edge, val cut: Edge, val to: Vertex, val crossed: Edge?)

    /** Every step from [face] at [vertex], entered at [from], to the blend's end; null where it does not end. */
    fun steps(vertex: Vertex, face: Face, border: Edge, from: Vertex): List<Step>? {
        val made = mutableListOf<Step>()
        var here: Next? = Next(vertex, border, face, border)
        while (here != null && made.none { it.face === here?.face }) {
            val (step, next) = step(here, made.lastOrNull()?.to ?: from) ?: return null
            made += step
            if (next == null) return made
            here = next
        }
        return null
    }

    /** The blend's step over the face at [here], entered at [from], and where it runs on to from there; null where it comes to neither end. */
    private fun step(here: Next, from: Vertex): Pair<Step, Next?>? {
        val out = outOn(here.at, here.face, here.border)?.let(::Vertex)
        if (out != null) return Step(here.face, here.at, here.border, cut(here.face, from, out, here.at), out, null) to null
        return across(here.at, here.face, here.border)?.let { next ->
            corners.crossingOn(next.edge, ending, next.at)?.let(::Vertex)?.let { onto ->
                Step(here.face, here.at, here.border, cut(here.face, from, onto, next.at), onto, next.edge) to next
            }
        }
    }

    private fun cut(face: Face, from: Vertex, to: Vertex, near: Vertex): Edge = cutBy(face, from, to, near.position)

    /** Where the blend's contact on its other face leaves it over [border], ahead of [at]; null where it does not. */
    private fun outOn(at: Vertex, face: Face, border: Edge): Vec3? {
        val near = at.position
        val onBorder = maxOf(corners.fit.linear, corners.stray(border))
        return tried { crossings(ending.contactOn(other), face.surface, near, ending.size, corners.tolerance) }.orEmpty()
            .filter { border.distanceTo(it) <= onBorder && it.distanceTo(near) > corners.fit.linear }
            .minByOrNull { it.distanceTo(near) }
    }

    /** The [edge] at the far end [at] of a border, into the [face] past it, and that face's own [border] with the blend's other face. */
    private class Next(val at: Vertex, val edge: Edge, val face: Face, val border: Edge)

    private fun across(at: Vertex, face: Face, border: Edge): Next? {
        val far = border.otherVertex(at) ?: return null
        val turns = corners.turnsAt(far)
        val faces = turns.map(Turn::face).distinct()
        val next = faces.takeIf { it.size == CORNER_FACES && turns.size == CORNER_FACES }?.singleOrNull { it !== face && it !== other }
        return next?.let { Next(far, between(turns, face, it), it, between(turns, other, it)) }
            ?.takeUnless { corners.isBlended(it.edge) || corners.isBlended(it.border) || corners.isBlended(border) }
    }
}
