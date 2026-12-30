package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.hermitesThrough
import dittocad.kernel.geometry.monotoneRoot
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A stretch of a [BevelLine] between two [faces]: along [edge], [forward] or not, or straight on past the last edge. */
internal class BevelStretch(val faces: List<Face>, val from: Double, val to: Double, val edge: Edge? = null, val forward: Boolean = true)

/** Where a side of a bevel passes to the next face, [at] along its line, over [border], which leaves the line at its [corner]. */
internal class BevelPassing(val at: Double, val border: Edge, val corner: Int)

/**
 * The line the chamfer of one edge follows from its first vertex to its last and on past both, measured in lengths from the
 * first. Where the edges it runs on into smoothly are shorter in all than the chamfer is wide, it cannot narrow to nothing
 * beside them: it goes on along them, and past the last along the line the faces there share until others have ended it.
 */
internal class BevelLine private constructor(val ctx: CarriedChamferContext, val stretches: List<BevelStretch>) {
    private val fit = ctx.fit
    private val distances = listOf(ctx.d1, ctx.d2)

    // To the angle the kernel tells apart across the chamfer: a side read only to its length tolerance and then fitted strays past that.
    private val setback = Setback(fit.copy(linear = fit.angular * ctx.size))
    private val shared = stretches.map { EdgeRunOn(it.faces[0].surface, it.faces[1].surface, fit) }
    private val otherFaces: List<Map<Face, List<Face>>> = listOf(0, 1).map { i ->
        val all = stretches.map { it.faces[i] }.distinct()
        all.associateWith { face -> all - face }
    }
    private val atCache = LinkedHashMap<Double, Pair<Vec3, Vec3>>()
    private val own = stretches.indexOfFirst { it.edge === ctx.edge }
    private val middle = stretches[own].let { (it.from + it.to) / 2 }

    /** How far the line reaches before the edge's first vertex, and to where past its last. */
    val from: Double = stretches.first().from
    val to: Double = stretches.last().to

    /** Where one stretch goes on into the next. */
    val joints: List<Double> = stretches.drop(1).map { it.from }

    /** How far apart to read what runs along the line for the way it runs. */
    val step: Double = EdgeTurns(ctx).step(to - from, 1.0)

    private fun stretchAt(u: Double): Int = joints.count { it < u }

    /** The line's point at [u], and the way it runs there. */
    fun at(u: Double): Pair<Vec3, Vec3> = atCache.getOrPut(u) {
        val k = stretchAt(u)
        val (near, way) = near(k, u)
        val point = shared[k].pointBy(near, way)
            ?: fail(FailureKind.UNSUPPORTED_GEOMETRY, "the faces beside an edge part past its end", listOf(near))
        point to shared[k].travel(point, way)
    }

    private fun near(k: Int, u: Double): Pair<Vec3, Vec3> {
        val stretch = stretches[k]
        val edge = stretch.edge
        if (edge == null) {
            val (last, joint) = if (k == 0) 1 to stretch.to else k - 1 to stretch.from
            return near(last, joint).let { (at, way) -> at + way * (u - joint) to way }
        }
        val share = (u - stretch.from) / (stretch.to - stretch.from)
        val t = edge.start + (edge.end - edge.start) * (if (stretch.forward) share else 1.0 - share)
        val ahead = if ((edge.end >= edge.start) == stretch.forward) 1.0 else -1.0
        return edge.curve.point(t) to edge.curve.derivative(t).normalized() * ahead
    }

    /** The way out of the body at [u], between the faces' own there. */
    fun outward(u: Double): Vec3 = at(u).first.let { p -> stretches[stretchAt(u)].faces.map { it.normalAt(p) }.reduce { a, b -> a + b } }

    /** Where the bevel's side [i] lies at [u], or a [share] of the way there: on the next face where it has passed over to that. */
    fun foot(i: Int, u: Double, share: Double = 1.0): Vec3 {
        val (point, travel) = at(u)
        val face = stretches[stretchAt(u)].faces[i]
        val normal = face.normalAt(point)
        val into = if (i == 0) normal cross travel else travel cross normal
        return setback.at(face, point, travel, into.normalized(), distances[i] * share, otherFaces[i].getValue(face))
    }

    /** Whether side [inner] can turn back against the line: false on straight planar lines or coaxial circles wider than its setback. */
    fun canTurnBack(inner: Int): Boolean {
        val owned = stretches.filter { it.edge != null }
        if (owned.isEmpty() || owned.all { stretch -> stretch.faces.all { it.surface is Plane } }) return false
        val circles = owned.mapNotNull { it.edge?.curve as? Circle }
        if (circles.size != owned.size) return true
        val lead = circles.first().frame
        val margin = distances[inner] + fit.linear
        val wideCoaxial = circles.all { circle ->
            circle.radius > margin &&
                (circle.frame.z cross lead.z).length <= fit.angular &&
                lead.offAxis(circle.frame.origin) <= fit.linear
        } && owned.all { stretch -> stretch.faces.all { face -> isCoaxial(face.surface, lead) } }
        return !wideCoaxial
    }

    private fun isCoaxial(surface: Surface, axis: Frame): Boolean = when (surface) {
        is Plane -> (surface.frame.z cross axis.z).length <= fit.angular
        is Cylinder -> (surface.frame.z cross axis.z).length <= fit.angular && axis.offAxis(surface.frame.origin) <= fit.linear
        is Cone -> (surface.frame.z cross axis.z).length <= fit.angular && axis.offAxis(surface.frame.origin) <= fit.linear
        is Sphere -> axis.offAxis(surface.frame.origin) <= fit.linear
        is Torus -> (surface.frame.z cross axis.z).length <= fit.angular && axis.offAxis(surface.frame.origin) <= fit.linear
        else -> false
    }

    /** Where the bevel's side on side [i] passes from face to face before the edge's middle, or after it. */
    fun passings(i: Int, after: Boolean): List<BevelPassing> = stretches.zipWithNext().withIndex()
        .filter { (k, two) -> (k >= own) == after && two.first.faces[i] !== two.second.faces[i] }
        .map { (k, two) ->
            val border = borderOf(two, i)
            val (at, out) = near(k, two.second.from)
            val past = { u: Double ->
                val foot = foot(i, u)
                val t = border.curve.parameter(foot)
                val along = border.curve.derivative(t).normalized()
                (foot - border.curve.point(t)) dot (out - along * (along dot out))
            }
            BevelPassing(monotoneRoot({ past(it) }, middle, if (after) to else from), border, k + 1)
                .takeIf { at.distanceTo(border.curve.point(border.curve.parameter(at))) <= max(fit.linear, ctx.body.fit) }
                ?: failApart(at)
        }

    private fun borderOf(two: Pair<BevelStretch, BevelStretch>, i: Int): Edge = two.toList().map { it.faces[i].edges }
        .let { (one, other) -> one.filter { it in other } }.minByOrNull { edge -> edge.midpoint.distanceTo(at(two.second.from).first) }
        ?: failApart(at(two.second.from).first)

    private fun failApart(at: Vec3): Nothing =
        fail(FailureKind.UNSUPPORTED_GEOMETRY, "the faces beside an edge do not go on into each other at its end", listOf(at))

    /** The way from the line at [u] to the bevel's side [i], square to the line. */
    fun across(i: Int, u: Double): BSplineCurve {
        val at = { share: Double -> foot(i, u, share) }
        return smoothBetween(listOf(at), listOf(0.0, 1.0), step / distances[i], fit.linear).single()
    }

    /** Each of [points] along the line from [low] to [high] as a curve, the way they run changing at the line's joints and at [breaks]. */
    fun curves(points: List<(Double) -> Vec3>, low: Double, high: Double, breaks: List<Double> = emptyList()): List<BSplineCurve> =
        smoothBetween(points, listOf(low, high) + (joints + breaks).filter { it > low && it < high }, step, fit.linear)

    /** An edge the line goes on along from the vertex before [end], between [faces]. */
    private class Onward(val edge: Edge, val end: Vertex, val faces: List<Face>)

    companion object {
        /** The line of the edge of [ctx]; null where it does not go on past an end to faces that end it. */
        fun of(ctx: CarriedChamferContext): BevelLine? {
            val low = past(ctx, ctx.edge.startVertex) ?: return null
            val high = past(ctx, ctx.edge.endVertex) ?: return null
            val own = BevelStretch(listOf(ctx.first, ctx.second), 0.0, lengthOf(ctx.edge), ctx.edge)
            val before = low.map { BevelStretch(it.faces, -it.to, -it.from, it.edge, !it.forward) }.reversed()
            val after = high.map { BevelStretch(it.faces, own.to + it.from, own.to + it.to, it.edge, it.forward) }
            return BevelLine(ctx, before + own + after)
        }

        private fun lengthOf(edge: Edge): Double = abs(edge.end - edge.start) * edge.curve.derivative((edge.start + edge.end) / 2).length

        /** The stretches past the end [at] of the edge, measured from there on; null where they are too long or nothing ends them. */
        private fun past(ctx: CarriedChamferContext, at: Vertex): List<BevelStretch>? {
            val edge = Onward(ctx.edge, at, listOf(ctx.first, ctx.second))
            val onward = generateSequence(edge) { last -> onwardFrom(ctx, last) }
            val ways = onward.runningFold(0.0) { gone, next -> if (next === edge) gone else gone + lengthOf(next.edge) }.drop(1)
            val walked = onward.zip(ways).takeWhile { (_, gone) -> gone <= ctx.size }.toList()
            val (last, gone) = walked.last()
            // A B-spline's surface stops at its borders.
            val stops = walked.any { (it, _) -> it.faces.any { face -> face.surface is BSplineSurface } } || onwardFrom(ctx, last) != null
            val length = if (stops) null else ctx.pastFaces(last.edge, last.end)
            return length?.let { far ->
                val along = walked.drop(1).map { (it, to) ->
                    BevelStretch(it.faces, to - lengthOf(it.edge), to, it.edge, it.edge.endVertex === it.end)
                }
                along + BevelStretch(last.faces, gone, gone + far)
            }
        }

        private fun onwardFrom(ctx: CarriedChamferContext, last: Onward): Onward? = ctx.onwardFrom(last.edge, last.end)?.let { next ->
            val end = if (next.startVertex === last.end) next.endVertex else next.startVertex
            pairedWith(last.faces, ctx.body, next)?.let { Onward(next, end, it) }
        }

        /** The faces beside [next], each on the side of the one of [faces] it is; null where neither is one of those. */
        private fun pairedWith(faces: List<Face>, body: Body, next: Edge): List<Face>? {
            val (first, second) = faces
            val (one, other) = body.facesOn(next).takeIf { it.size == 2 } ?: return null
            return when {
                first === one || second === other -> listOf(one, other)
                first === other || second === one -> listOf(other, one)
                else -> null
            }
        }
    }
}

/** How far past the [end] of [edge] a face leaning as one there runs across the chamfer, and its size over; null for one facing back. */
internal fun CarriedChamferContext.pastFaces(edge: Edge, end: Vertex): Double? {
    val out = -edge.awayFrom(end)
    val ending = body.facesAt[end].orEmpty().filter { it !in body.facesOn(edge) }
    val facing = ending.minOfOrNull { (it.normalAt(end.position) dot out) * (if (convex) 1.0 else -1.0) }
    return facing?.takeIf { it > fit.angular }?.let { size * (1.0 + sqrt(1.0 - it * it) / it) }
}

/** Each of [points] as a curve that runs smoothly between [stations] and may turn at them, its way read [step] either side. */
internal fun smoothBetween(points: List<(Double) -> Vec3>, stations: List<Double>, step: Double, tolerance: Double): List<BSplineCurve> {
    val ends = stations.min() to stations.max()
    val inner = stations.sorted().fold(listOf(ends.first)) { kept, at ->
        if (at - kept.last() > tolerance && ends.second - at > tolerance) kept + at else kept
    }
    return (inner + ends.second).zipWithNext { low, high ->
        val slope = { point: (Double) -> Vec3 ->
            { u: Double -> (max(low, u - step) to min(high, u + step)).let { (a, b) -> (point(b) - point(a)) / (b - a) } }
        }
        hermitesThrough(points.map { it to slope(it) }, low, high, tolerance)
    }.reduce { before, after -> before.zip(after) { a, b -> a.joinedTo(b) } }
}

private fun BSplineCurve.joinedTo(next: BSplineCurve): BSplineCurve =
    BSplineCurve(degree, knots.dropLast(1) + next.knots.drop(degree + 1), points + next.points.drop(1))
