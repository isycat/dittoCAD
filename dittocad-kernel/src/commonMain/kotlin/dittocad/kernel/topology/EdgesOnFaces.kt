package dittocad.kernel.topology

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.diagnostics.stillWanted
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.SurfaceIntersection
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TouchingBranch
import dittocad.kernel.geometry.branchNear
import dittocad.kernel.geometry.intersect
import dittocad.kernel.geometry.splineBase
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

/** How many pieces a written edge is gauged in, to tell which branch of its faces' meeting it follows. */
private const val GAUGES = 8

/** The box a meeting is sought in reaches past the edge's own by this share of its size, and by [REACH] at least. */
private const val PAST = 0.1

/** The least reach of that box past the edge's, in millimetres. */
private const val REACH = 1.0

/**
 * This solid with each edge that a writer fitted as a B-spline between two faces on surfaces of closed form, and that
 * strays from them further than [LOOSEST_FIT], laid on the curve where the two surfaces meet: the branch through its
 * vertices that the B-spline follows, kept within twice as far of it as the B-spline strays from its faces. A writer's
 * coarse fit is so read as the edge it stands for, on both faces exactly, and the solid is worked on at the model's resolution like one dittoCAD made. An edge no branch
 * follows is kept as it is written, and the check says how far off it lies. One that strays less is kept too, till an
 * edit changes a face near it ([laidBeside]).
 */
fun Body.withEdgesOnTheirFaces(tolerance: Tolerance): Body {
    val strays = LinkedHashMap<Edge, Double>()
    facesOf.keys.filter { it.curve is BSplineCurve }.forEach { edge -> strayOf(edge)?.let { if (it > LOOSEST_FIT) strays[edge] = it } }
    return withEdges(laidOf(strays, tolerance))
}

// A loose trim can move a crossing onto the wrong branch of two touching cones.
internal fun Body.refitConeTrims(other: Body, tolerance: Tolerance): Body {
    if (fit <= tolerance.linear) return this
    val candidates = facesMeeting(other.bounds, fit).filter { it.surface is Cone }.flatMap { face ->
        face.edgeTree.overlapping(other.bounds, fit).map(face.edges::get)
    }.distinct()
    val changed = candidates.mapNotNull { edge ->
        stillWanted()
        if (edge.curve !is BSplineCurve) return@mapNotNull null
        val stray = looseness[edge]?.takeIf { it > tolerance.linear } ?: return@mapNotNull null
        val walls = facesOn(edge).map(Face::surface)
        if (walls.size != 2 || walls.none { it.splineBase != null }) return@mapNotNull null
        val gap = FIT_MARGIN * stray + tolerance.linear
        val region = edge.bounds.grown(gap)
        if (!other.anyFaceMeeting(region, tolerance.linear)) return@mapNotNull null
        val laid = outcomeOf {
            val path = branchNear(walls[0], walls[1], edge.midpoint, region, past = gap) ?: return@outcomeOf null
            stretch(edge, path, edge.gauges(), gap)
        }.orNull() ?: return@mapNotNull null
        if (laid.first.endGap > minOf(LOOSEST_FIT, stray)) return@mapNotNull null
        edge to laid
    }.toMap()
    if (changed.isEmpty()) return this
    val revised = changed.keys.flatMapTo(LinkedHashSet(), ::facesOn).associateWith { listOf(it.withEdges(changed)) }
    return carriedBody(this, revised, emptyList())
}

private fun Edge.gauges(): List<Vec3> = (0..GAUGES).map { curve.point(start + (end - start) * it / GAUGES) }

/** This solid with each of its edges in [changed] become the edge there, told whether that runs against the one it was. */
private fun Body.withEdges(changed: Map<Edge, Pair<Edge, Boolean>>): Body {
    if (changed.isEmpty()) return this
    val revised = changed.keys.flatMapTo(LinkedHashSet(), ::facesOn).associateWith { listOf(it.withEdges(changed)) }
    return carriedBody(this, revised, emptyList())
}

/** This face with each of its edges in [changed] become the edge there, told whether that runs against the one it was. */
internal fun Face.withEdges(changed: Map<Edge, Pair<Edge, Boolean>>): Face {
    val remade = loops.map { loop ->
        Loop(loop.coedges.map { use -> changed[use.edge]?.let { (edge, turned) -> Coedge(edge, use.forward != turned) } ?: use })
    }
    return Face(surface, forward, remade, name, origins)
}

/** How far [edge] strays from the two faces it bounds, both on surfaces of closed form; null for any other edge. */
internal fun Body.strayOf(edge: Edge): Double? {
    val on = facesOf.getValue(edge).map(Face::surface)
    val laid = on.size == 2 && on[0] !== on[1] && on.none { it.splineBase != null }
    return if (laid) on.maxOf { strayOf(edge, it) } else null
}

/**
 * Those of the edges in [strays], each with how far it strays from its two faces, that a branch of its faces' meeting
 * follows: each laid on it between the vertices it has, and whether it then runs against the written one.
 */
internal fun Body.laidOf(strays: Map<Edge, Double>, tolerance: Tolerance): Map<Edge, Pair<Edge, Boolean>> {
    val met = LinkedHashMap<Unordered, Met>()
    return strays.mapNotNull { (edge, stray) ->
        val (a, b) = facesOf.getValue(edge).map(Face::surface)
        laidOn(edge, a to b, stray, tolerance, met.getOrPut(Unordered(a, b), ::Met))?.let { edge to it }
    }.toMap()
}

/**
 * How far [edge] strays from [surface]: at the middle of each piece of a B-spline, where a fit lies furthest off, and
 * along any other curve.
 */
private fun strayOf(edge: Edge, surface: Surface): Double {
    val curve = edge.curve
    val at = if (curve is BSplineCurve) {
        curve.pieces(edge.start, edge.end).zipWithNext { a, b -> (a + b) / 2 }
    } else {
        (0..GAUGES).map { edge.start + (edge.end - edge.start) * it / GAUGES }
    }
    return at.maxOfOrNull { abs(surface.signedDistance(curve.point(it))) } ?: 0.0
}

/**
 * [edge] laid on the branch of the curve where the two surfaces [on] meet that it follows within twice its [stray], and
 * whether the branch runs against it; null where none does. A pair is asked both ways round: a closed form may part
 * branches where the surfaces touch from one side and not from the other. [met] holds what the pair gave its edges so far.
 */
private fun laidOn(edge: Edge, on: Pair<Surface, Surface>, stray: Double, tolerance: Tolerance, met: Met): Pair<Edge, Boolean>? {
    val (a, b) = on
    val gauges = edge.gauges()
    val box = edge.bounds
    val within = 2 * stray + tolerance.linear
    // An edge within the loosest fit is sought no further past its own box than it may move: its branch is followed
    // along its own length, where a longer reach followed it far past both ends.
    val past = Vec3(1.0, 1.0, 1.0) * maxOf(box.size.length * PAST, if (stray > LOOSEST_FIT) REACH else within)
    val region = Aabb(box.min - past, box.max + past)
    val fitted = edge.curve is BSplineCurve
    val kept = { curve: Curve -> fitted || (curve !is IntersectionCurve && curve !is TouchingBranch) }
    val laid = { curves: List<Curve> ->
        curves.filter(kept).firstNotNullOfOrNull { curve -> outcomeOf { stretch(edge, curve, gauges, within) }.orNull() }
    }
    val taken = { curves: List<Curve> -> curves.firstNotNullOfOrNull { curve -> laid(listOf(curve))?.also { met.followed.add(curve) } } }
    laid(met.followed)?.let { return it }
    return listOf(a to b, b to a).firstNotNullOfOrNull { (first, second) ->
        // A pair that meets in closed form, and one whose edge strays past the loosest fit, is met whole, once for all
        // its edges. Any other edge is followed from its middle along the branch there, and only one past the loosest fit
        // that does not follow that has its region covered for every branch.
        val whole = if (stray <= LOOSEST_FIT && !meetsInClosedForm(first, second)) {
            null
        } else {
            met.whole.getOrPut(first to second) {
                (outcomeOf { intersect(first, second, tolerance) }.orNull() as? SurfaceIntersection.Curves)?.curves
            }
        }
        whole?.let(laid) ?: if (whole != null || !fitted) {
            null
        } else {
            taken(listOfNotNull(outcomeOf { branchNear(first, second, gauges[GAUGES / 2], region) }.orNull()))
                ?: if (stray <= LOOSEST_FIT) {
                    null
                } else {
                    val covered = outcomeOf { intersect(first, second, tolerance, region) }.orNull() as? SurfaceIntersection.Curves
                    taken(covered?.curves.orEmpty())
                }
        }
    }
}

/**
 * Whether [a] and [b] meet in closed form wherever they lie: a plane and a quadric or a torus, and the pairs of spheres
 * and cylinders.
 */
private fun meetsInClosedForm(a: Surface, b: Surface): Boolean {
    val quadric = { s: Surface -> s is Plane || s is Cylinder || s is Sphere || s is Cone || s is Torus }
    return (a is Plane && quadric(b)) || (b is Plane && quadric(a)) || (a is Sphere && (b is Sphere || b is Cylinder)) ||
        (a is Cylinder && b is Sphere)
}

/** Two surfaces as a pair either way round. */
private class Unordered(val a: Surface, val b: Surface) {
    override fun equals(other: Any?) = other is Unordered && ((a === other.a && b === other.b) || (a === other.b && b === other.a))

    override fun hashCode() = a.hashCode() + b.hashCode()
}

/** What one pair of surfaces gave for its edges so far: met whole either way round, and the branches followed. */
private class Met {
    val whole = LinkedHashMap<Pair<Surface, Surface>, List<Curve>?>()
    val followed = ArrayList<Curve>()
}

/**
 * The stretch of [curve] that [gauges], points along [edge] from its start to its end, follow within [within], as an
 * edge between the same vertices, and whether it runs against [edge]; null where the curve strays from a gauge, or
 * the gauges do not run one way along it, or it passes no nearer either vertex.
 */
private fun stretch(edge: Edge, curve: Curve, gauges: List<Vec3>, within: Double): Pair<Edge, Boolean>? {
    val along = alongOf(curve, gauges.subList(1, gauges.size - 1), within) ?: return null
    val period = curve.period
    val rising = along.last() > along.first()
    val ends = endsOf(curve)
    // The parameter of a vertex on the side of the gauges it lies past: before the first going up, after the last coming back.
    val at = { vertex: Vertex, beside: Double, before: Boolean ->
        val t = curve.parameter(vertex.position)
        if (period != null) {
            t + period * if (before) floor((beside - t) / period) else ceil((beside - t) / period)
        } else {
            val candidates = listOf(t) + ends.filter { curve.point(it).distanceTo(vertex.position) <= within }
            if (before) candidates.filter { it <= beside }.maxOrNull() else candidates.filter { it >= beside }.minOrNull()
        }
    }
    val from = at(edge.startVertex, along.first(), rising) ?: return null
    val to = at(edge.endVertex, along.last(), !rising) ?: return null
    val meets =
        curve.point(from).distanceTo(edge.startVertex.position) <= within && curve.point(to).distanceTo(edge.endVertex.position) <= within
    return when {
        !meets -> null
        rising -> Edge(curve, from, to, edge.startVertex, edge.endVertex) to false
        else -> Edge(curve, to, from, edge.endVertex, edge.startVertex) to true
    }
}

/**
 * The parameters of [curve] at [points], taken on round its period where it has one, where it passes within [within] of
 * each and they run one way along it; null where it does not or they do not.
 */
private fun alongOf(curve: Curve, points: List<Vec3>, within: Double): List<Double>? {
    val raw = ArrayList<Double>(points.size)
    for (point in points) {
        val t = curve.parameter(point)
        if (point.distanceTo(curve.point(t)) > within) return null
        raw += t
    }
    val along =
        curve.period?.let { period -> raw.drop(1).runningFold(raw.first()) { last, t -> t + period * round((last - t) / period) } } ?: raw
    val steps = along.zipWithNext { p, q -> q - p }
    return along.takeIf { steps.all { it > 0.0 } || steps.all { it < 0.0 } }
}

/** The parameters a branch of a meeting starts and ends at, where it does: one that touches the other surface may end where it began. */
internal fun endsOf(curve: Curve): List<Double> = when (curve) {
    is TouchingBranch -> listOf(0.0, curve.span)
    is IntersectionCurve -> if (curve.period == null) listOf(0.0, curve.knots.last()) else emptyList()
    else -> emptyList()
}
