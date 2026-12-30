package dittocad.kernel.blend

import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.crossingsAlong
import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.locate
import kotlin.math.abs

/**
 * A step a straight convex blend's contact passes over along part of its edge: the flat [face] beyond, and the stretch
 * [from] to [to] along the edge's line ([along]), measured from the edge's start, over which the cut takes nothing
 * behind it; [start], the edge's start.
 */
internal class Step(val face: Face, val along: Vec3, val from: Double, val to: Double, val start: Vec3) {
    /** The stretch as a slab square to the edge, reaching across all of [body], its faces named after [name]. */
    fun slab(body: Body, name: String, tolerance: Tolerance): Outcome<Body> {
        val reach = (body.bounds.center - start).length + body.bounds.size.length
        val frame = Frame.fromZ(start + along * from, along)
        val corner = Frame(frame.origin - (frame.x + frame.y) * reach, frame.x, frame.y)
        return Solids.box(Vec3(2 * reach, 2 * reach, to - from), name, corner, tolerance)
    }
}

/**
 * Where a convex straight [wedge]'s contact passes off one of its flat faces over part of the edge only, as onto a step
 * along it lower than the blend: for each flat face the contact lies behind across an edge of that face, between the
 * edge blended and the contact, the stretch that edge spans where the contact lies off the face. The cut takes nothing
 * behind such a face within its stretch, so the blend keeps its surface and ends on that face, as other modellers'
 * keep-surface does, and runs on whole beside it. The stretches are found exactly, where the contact's line crosses the
 * face's edges; a face run on into smoothly, as a round, carries the contact on and is no step; a face in [whole], which
 * the whole cut is kept to already, is left to that. A stretch reaching an end of the edge runs on past it twice as far
 * as the cut does (the blend's size), so that it shares no wall with the cut's own end.
 */
internal fun stepsPassed(body: Body, wedge: Wedge, whole: Set<Face>, tolerance: Tolerance): List<Step> {
    val direction = (wedge.edge.curve as? Line)?.direction?.normalized() ?: return emptyList()
    if (wedge.concave || listOf(wedge.first, wedge.second).any { it.surface !is Plane }) return emptyList()
    val span = listOf(wedge.edge.startVertex, wedge.edge.endVertex).map { (it.position - wedge.start) dot direction }.sorted()
    return listOf(wedge.first to wedge.onFirst, wedge.second to wedge.onSecond).flatMap { (face, on) ->
        val passing = Passing(body, wedge, face, on, direction, tolerance)
        passing.stretches(span.first(), span.last()).flatMap { (a, b) ->
            passing.beyond(a, b).filterKeys { it !in whole }.map { (beyond, edges) ->
                val reached = edges.flatMap(passing::over)
                val low = maxOf(reached.min(), a).takeIf { it > span.first() } ?: (span.first() - 2 * wedge.size)
                val high = minOf(reached.max(), b).takeIf { it < span.last() } ?: (span.last() + 2 * wedge.size)
                Step(beyond, direction, low, high, wedge.start)
            }
        }
    }
}

/** [wedge]'s contact [on] its flat [face] at the edge's start, carried along the edge's line [direction]. */
private class Passing(val body: Body, val wedge: Wedge, val face: Face, val on: Vec3, val direction: Vec3, val tolerance: Tolerance) {
    /** From the edge towards the contact, square to the edge in the face, and how far the contact lies that way. */
    private val toward = (on - wedge.start).let { it - direction * (it dot direction) }
    private val reach = toward.length
    private val inward = toward.normalized()

    /** How far along the edge's line, from its start, [edge]'s point at [t] lies. */
    private fun at(edge: Edge, t: Double): Double = (edge.curve.point(t) - wedge.start) dot direction

    /** [edge]'s ends and middle, measured along the edge's line. */
    fun over(edge: Edge): List<Double> = listOf(edge.start, (edge.start + edge.end) / 2, edge.end).map { at(edge, it) }

    /** The stretches of [from] to [to] along which the contact lies off the face, between the contact line's crossings with its edges. */
    fun stretches(from: Double, to: Double): List<Pair<Double, Double>> {
        val across = Plane(Frame.fromZ(on, (outwardNormal(face) cross direction).normalized()))
        val marks = ArrayList<Double>()
        marks.add(from)
        marks.add(to)
        for (edge in face.edges) {
            if (edge === wedge.edge) continue
            for (t in crossingsAlong(edge, across, tolerance)) {
                val pos = at(edge, t)
                if (pos > from + tolerance.linear && pos < to - tolerance.linear) marks.add(pos)
            }
        }
        marks.sort()
        val runs = ArrayList<Pair<Double, Double>>()
        for (i in 0 until marks.size - 1) {
            val a = marks[i]
            val b = marks[i + 1]
            val offFace = b - a > tolerance.linear &&
                face.locate(on + direction * ((a + b) / 2), tolerance) == Containment.OUTSIDE
            if (!offFace) continue
            val last = runs.lastOrNull()
            if (last != null && abs(a - last.second) <= tolerance.linear) {
                runs[runs.lastIndex] = last.first to b
            } else {
                runs.add(a to b)
            }
        }
        return runs
    }

    /**
     * The flat faces across the face's edges that run into the stretch [a] to [b] between the edge blended and the
     * contact, met at a crease, the contact lying behind each; each with those edges.
     */
    fun beyond(a: Double, b: Double): Map<Face, List<Edge>> {
        val contact = on + direction * ((a + b) / 2)
        val result = LinkedHashMap<Face, ArrayList<Edge>>()
        for (edge in face.edges) {
            if (edge === wedge.edge || !reachesStretch(edge, a, b)) continue
            for (beyond in body.facesOn(edge)) {
                val other = beyond !== face && beyond !== wedge.first && beyond !== wedge.second
                if (other && !smoothAlong(edge, face, beyond, tolerance) && behind(beyond, contact)) {
                    result.getOrPut(beyond) { ArrayList(2) }.add(edge)
                }
            }
        }
        return result
    }

    private fun reachesStretch(edge: Edge, a: Double, b: Double): Boolean {
        val p0 = edge.curve.point(edge.start)
        val p1 = edge.curve.point((edge.start + edge.end) / 2)
        val p2 = edge.curve.point(edge.end)
        val a0 = (p0 - wedge.start) dot direction
        val a1 = (p1 - wedge.start) dot direction
        val a2 = (p2 - wedge.start) dot direction
        val minAlong = minOf(a0, minOf(a1, a2))
        val maxAlong = maxOf(a0, maxOf(a1, a2))
        if (minAlong >= b - tolerance.linear || maxAlong <= a + tolerance.linear) return false
        val limit = reach + tolerance.linear
        return ((p0 - wedge.start) dot inward) <= limit ||
            ((p1 - wedge.start) dot inward) <= limit ||
            ((p2 - wedge.start) dot inward) <= limit
    }

    private fun behind(beyond: Face, contact: Vec3): Boolean =
        beyond.surface is Plane && -((contact - planeOf(beyond).frame.origin) dot outwardNormal(beyond)) > tolerance.linear
}
