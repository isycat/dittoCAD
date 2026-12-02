package dittocad.kernel.topology

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.CurveContact
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.OffsetSurface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.curveSurfaceContact
import dittocad.kernel.geometry.isSearched
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Ray directions with no simple relation to model axes, tried in turn until a ray meets faces only in their interior. */
private val RAY_DIRECTIONS = listOf(
    Vec3(0.5773, 0.2113, 0.7887),
    Vec3(-0.3119, 0.8423, 0.4397),
    Vec3(0.7071, -0.4539, 0.5419),
    Vec3(-0.6389, -0.5413, 0.5463),
    Vec3(0.1537, 0.9221, -0.3551),
    Vec3(0.8831, 0.2711, -0.3827),
    Vec3(-0.2293, -0.7001, -0.6763),
    Vec3(0.4139, -0.2977, -0.8603),
).map(Vec3::normalized)

/**
 * How far a solid's edges may stray from its faces and still be taken as lying on them, in millimetres: a micron, the
 * finest size dittoCAD keeps and shows. A system that fits an edge where two surfaces meet keeps well within it.
 */
const val LOOSEST_FIT = 1e-3

/** A gap is gauged at a few points of each edge: between them, and where an edge is cut, it may be this many times as wide. */
internal const val FIT_MARGIN = 2.0

/**
 * The resolution to work on [bodies] at: this one, or coarser where their own edges stray further from their faces
 * than it allows, as a file's do, so that what the file took for one point is one point. A solid that keeps to this
 * resolution is worked on at it, however nearly it fills it. A solid with an edge beyond [LOOSEST_FIT] is worked on
 * as it is asked, each such edge held as loosely as it lies ([Body.looseness]).
 */
fun Tolerance.over(vararg bodies: Body): Tolerance {
    val fit = bodies.maxOf { it.fit }
    return if (fit > linear && fit <= LOOSEST_FIT) copy(linear = fit * FIT_MARGIN) else this
}

/**
 * The resolution two or more solids meet at: as [over], but a solid with an edge beyond [LOOSEST_FIT] is taken at the
 * accuracy the rest of it holds to ([Body.heldFit]). Within a solid such an edge is held as loosely as it lies, but
 * faces of different solids share no edge to hold them: a file's parts seated one in another are placed no closer than
 * their writer made each part, so what that accuracy takes for touching touches. Directions coarsen with lengths, so
 * that two that part by no more than the resolution across the model stay one.
 */
fun Tolerance.meeting(vararg bodies: Body): Tolerance {
    val fit = bodies.maxOf { it.heldFit }
    val worked = fit * FIT_MARGIN
    return if (fit > linear) copy(linear = worked, angular = angular * (worked / linear)) else this
}

/**
 * The faces of a void's shell facing into the void, the way the solid's material lies: turned where they face out of
 * what they bound, so that they face into it; as they are where that cannot be told.
 */
fun facingIn(faces: List<Face>): List<Face> = if (outward(faces) == true) faces.map(Face::turnedRound) else faces

/** The faces of a solid's own shell facing out of it: turned where they face into what they bound. */
fun facingOut(faces: List<Face>): List<Face> = if (outward(faces) == false) faces.map(Face::turnedRound) else faces

/**
 * Whether [faces], a closed shell, face out of what they bound: told by a ray from a point of one of them, as the
 * structural check tells it, or else by the sign of the volume they bound; null where neither tells. The volume of a
 * file's shell of fitted surfaces is most of the work of reading it; a ray from a plane is a few crossings.
 */
private fun outward(faces: List<Face>): Boolean? {
    val body = Body(faces)
    return outcomeOf { body.outwardSample(faces, Tolerance.DEFAULT) }.orNull()?.second
        ?: outcomeOf { body.properties.volume }.orNull()?.takeIf { it != 0.0 }?.let { it > 0.0 }
}

/**
 * A point of [shell], faces of this body, and whether the shell faces outward there, from the faces soonest sampled
 * first: those with the fewest edges a file fitted, each as long and of as many pieces as its file made it, then those
 * with the fewest edges. A ray that every surface it passes near meets by a formula is looked for first, among more
 * faces: one that passes near a pipe or a set-back corner is met with it by a search that costs thousands of times as much.
 */
internal fun Body.outwardSample(shell: List<Face>, tolerance: Tolerance): Pair<Vec3, Boolean>? {
    // Each face's order found once, not at each comparison of a sort of hundreds of faces.
    val soonestFirst = shell.map { face -> face to face.edges.let { edges -> edges.count { it.curve is BSplineCurve } to edges.size } }
        .sortedWith(compareBy({ it.second.first }, { it.second.second })).map { it.first }
    return sampled(soonestFirst.filterNot { it.surface.isSearched }.take(FORMULA_FACES), tolerance, byFormula = true)
        ?: sampled(soonestFirst.take(SAMPLED_FACES), tolerance, byFormula = false)
}

private fun Body.sampled(faces: List<Face>, tolerance: Tolerance, byFormula: Boolean): Pair<Vec3, Boolean>? =
    faces.firstNotNullOfOrNull { face ->
        face.interiorPoints().take(SAMPLED_POINTS).firstNotNullOfOrNull { p ->
            facesOutwardAt(face, p, tolerance, byFormula)?.let { p to it }
        }
    }

private const val SAMPLED_FACES = 4
private const val FORMULA_FACES = 16
private const val SAMPLED_POINTS = 4

private fun Face.turnedRound() = Face(surface, !forward, loops.map(Loop::reversed), name)

/**
 * [faces] with every edge two of them share used once each way, as a closed shell's are. A file may write a few faces
 * of a shell facing against the rest, each using its edges the way its neighbours do: of the faces joined edge to
 * edge, the fewer that must turn for all to agree are turned, each with its loops. The same list where every edge is
 * used both ways already, or where no turning brings the faces to agree, as round a band with a half twist.
 */
fun facingAlike(faces: List<Face>): List<Face> {
    val uses = faces
        .flatMapIndexed { at, face -> face.loops.flatMap { loop -> loop.coedges.map { it.edge to (at to it.forward) } } }
        .groupBy({ it.first }, { it.second })
    val shared = uses.values.filter { it.size == 2 && it[0].first != it[1].first }
    if (shared.none { (one, other) -> one.second == other.second }) return faces
    val beside = shared
        .flatMap { (one, other) ->
            val against = one.second == other.second
            listOf(Beside(one.first, other.first, against), Beside(other.first, one.first, against))
        }
        .groupBy { it.face }
    val turned = BooleanArray(faces.size)
    val reached = BooleanArray(faces.size)
    val joined = faces.indices.filterNot { reached[it] }.map { first ->
        val group = arrayListOf(first)
        reached[first] = true
        generateSequence(0) { it + 1 }.takeWhile { it < group.size }.forEach { next ->
            beside[group[next]].orEmpty().forEach { link ->
                val turn = turned[link.face] != link.against
                if (reached[link.other] && turned[link.other] != turn) return faces
                if (!reached[link.other]) group += link.other
                reached[link.other] = true
                turned[link.other] = turn
            }
        }
        group
    }
    val turning = joined.flatMap { group ->
        val (turn, keep) = group.partition { turned[it] }
        if (turn.size <= keep.size) turn else keep
    }.toSet()
    return faces.mapIndexed { at, face -> if (at in turning) face.turnedRound() else face }
}

/** The [face] in a list and the [other] it shares an edge with, [against] it where both use the edge in one direction. */
private class Beside(val face: Int, val other: Int, val against: Boolean)

/** Whether [p] lies inside this solid, on its boundary or outside it. */
fun Body.locate(p: Vec3, tolerance: Tolerance): Containment {
    if (isEmpty || !box.contains(p, tolerance.linear)) return Containment.OUTSIDE
    if (touches(p, tolerance)) return Containment.BOUNDARY
    val crossings = raysFrom(p, tolerance).firstNotNullOfOrNull { rayCrossings(p, it, tolerance) }
        ?: fail(FailureKind.UNCLASSIFIABLE_REGION, "every test ray from the point grazes an edge or a surface", at = listOf(p))
    return if (crossings % 2 == 1) Containment.INSIDE else Containment.OUTSIDE
}

/** Whether [p] lies on this solid's boundary, within tolerance. */
internal fun Body.touches(p: Vec3, tolerance: Tolerance): Boolean = holdTree.holding(p, tolerance.linear).map(faces::get).any { face ->
    face.holding.contains(p, tolerance.linear) &&
        abs(face.surface.signedDistance(p)) <= tolerance.linear &&
        face.locate(p, tolerance) != Containment.OUTSIDE
}

/**
 * Whether [face] of this solid faces outward at [p], a point of its interior: a ray leaving [p] on the face's outward side
 * crosses the boundary an even number of times. Null when no ray proves it, each grazing an edge or a surface or passing
 * another face within tolerance of [p].
 */
internal fun Body.facesOutwardAt(face: Face, p: Vec3, tolerance: Tolerance, byFormula: Boolean = false): Boolean? {
    val normal = face.normalAt(p)
    val leaving = listOf(normal) + RAY_DIRECTIONS.filter { (it dot normal) > LEAVING }
    // Where asked, only rays that pass near no face whose surface is met by a search: each is asked that as its turn comes.
    val directions = leaving.asSequence().filterNot { byFormula && searches(p, it, tolerance) }
    val crossings = directions.firstNotNullOfOrNull { leavingCrossings(face, p, it, tolerance) } ?: return null
    return crossings % 2 == 0
}

/** Whether the ray from [p] passes near a face whose surface it would be met with by a search. */
private fun Body.searches(p: Vec3, direction: Vec3, tolerance: Tolerance): Boolean {
    val reach = box.size.length + p.distanceTo(box.center) + 1.0
    return holdTree.meeting(p, direction, reach, tolerance.linear).map(faces::get).any { face ->
        face.surface.isSearched &&
            face.spanNear(p, direction, reach, tolerance)?.let { face.mayMeet(p, direction, it, tolerance) } == true
    }
}

/** How many faces the ray from [p] passes through, or null when it grazes an edge or a surface and proves nothing. */
private fun Body.rayCrossings(p: Vec3, direction: Vec3, tolerance: Tolerance): Int? =
    facesCrossed(p, direction, tolerance)?.sumOf { it.second }

/**
 * Each face near the ray from [p] with how many times the ray passes through it, or null when the line the ray lies on
 * grazes an edge or a surface, or where its crossings, behind [p] as well as ahead of it, do not pass into the solid as
 * often as out of it ([throughAndOut]).
 */
private fun Body.facesCrossed(p: Vec3, direction: Vec3, tolerance: Tolerance): List<Pair<Face, Int>>? {
    val reach = box.size.length + p.distanceTo(box.center) + 1.0
    val from = p - direction * reach
    val line = Line(from, direction)
    val crossed = holdTree.meeting(from, direction, 2.0 * reach, tolerance.linear).map(faces::get).map { face ->
        val (near, far) = face.spanNear(from, direction, 2.0 * reach, tolerance) ?: return@map face to emptyList()
        if (!face.mayMeet(from, direction, near to far, tolerance)) return@map face to emptyList()
        val hits = face.rayHits(line, curveSurfaceContact(line, near, far, face.surface, tolerance), tolerance) ?: return null
        face to hits.map { RayHit(it.t - reach, it.leaving) }
    }
    if (!throughAndOut(crossed.flatMap { it.second })) return null
    return crossed.map { (face, hits) -> face to hits.count { it.t > 0.0 } }
}

/**
 * The faces the ray that says where [p] lies passes through, each with how many times: what [locate] counted, for a
 * failure to say how a point came to lie on the side it was given.
 */
internal fun Body.crossedFrom(p: Vec3, tolerance: Tolerance): List<Pair<Face, Int>> =
    raysFrom(p, tolerance).firstNotNullOfOrNull { facesCrossed(p, it, tolerance) }.orEmpty().filter { it.second > 0 }

/**
 * The test rays' directions from [p] in the order they are tried: first those whose lines pass near no face whose
 * surface a line is met with by a search, then the rest, each in its own order. A line through a solid is met with
 * each face near it; with an offset fillet's or a ruled chamfer's face, by asking its distance every eighth of a
 * millimetre along the stretch near the face, each a search for the nearest point of a spline. Where another ray
 * proves the point's side, none of that is asked.
 */
private fun Body.raysFrom(p: Vec3, tolerance: Tolerance): Sequence<Vec3> {
    val (clear, searching) = RAY_DIRECTIONS.partition { !lineSearches(p, it, tolerance) }
    return (clear + searching).asSequence()
}

/** Whether the whole line through [p] along [direction], as [facesCrossed] meets it, passes near a face met by a search. */
private fun Body.lineSearches(p: Vec3, direction: Vec3, tolerance: Tolerance): Boolean {
    val reach = box.size.length + p.distanceTo(box.center) + 1.0
    val from = p - direction * reach
    return holdTree.meeting(from, direction, 2.0 * reach, tolerance.linear).map(faces::get).any { face ->
        face.surface.isSearched &&
            face.spanNear(from, direction, 2.0 * reach, tolerance)?.let { face.mayMeet(from, direction, it, tolerance) } == true
    }
}

/**
 * How many faces the ray from [p], a point of [start], passes through after leaving it, or null when it grazes, meets
 * another face where it leaves, or its crossings do not alternate ([alternate]).
 */
private fun Body.leavingCrossings(start: Face, p: Vec3, direction: Vec3, tolerance: Tolerance): Int? {
    val reach = box.size.length + p.distanceTo(box.center) + 1.0
    val ray = Line(p, direction)
    val hits = holdTree.meeting(p, direction, reach, tolerance.linear).map(faces::get).flatMap { face ->
        val (from, to) = face.spanNear(p, direction, reach, tolerance) ?: return@flatMap emptyList()
        if (!face.mayMeet(p, direction, from to to, tolerance)) return@flatMap emptyList()
        val contact = curveSurfaceContact(ray, from, to, face.surface, tolerance)
        val (leaving, beyond) = contact.parameters.partition { it <= tolerance.linear }
        if (leaving.isNotEmpty() && face !== start) return null
        face.rayHits(ray, CurveContact(beyond, contact.liesOnSurface), tolerance) ?: return null
    }
    return hits.size.takeIf { alternate(hits) }
}

/**
 * Whether [hits] along a ray, each where it passes through a face with whether it leaves the solid there, alternate
 * between entering and leaving: a ray passes into a solid's every shell as often as out of it, one after the other,
 * whichever way the shell faces. A file's faces meet along their edges only as nearly as it fits them, and a ray
 * through the crack where two of them part passes through neither: one through a coupler's thread left its core at a
 * thread's root and left again through the next flank, having passed into the tooth between them through no face, and
 * a point of the core was taken to lie outside it. Such a ray proves nothing and another is tried.
 */
private fun alternate(hits: List<RayHit>): Boolean {
    val inOrder = hits.sortedBy { it.t }
    return inOrder.zipWithNext().all { (one, next) -> one.leaving != next.leaving }
}

/**
 * Whether [hits] along a whole line, from beyond every face to beyond them again, pass into the solid's closed shells as
 * often as out of them, and those ahead of [p], at positive distances, by turns ([alternate]). A crack the line passes
 * through is seen wherever along it the crack lies: a crossing missed among the line's first or last is no less missed
 * than one between, and leaves the line passing in once more than out, or out once more than in. A ray from a point beside
 * a coupler passed into it through the crack between two thread faces and out through the flank beyond, and so seemed to
 * start inside: a fifth of the points sampled in its overlap with a cowling's thread were taken to lie in the overlap.
 * Behind [p] crossings need not alternate: a line through a body whose moved face has passed through another passes in
 * twice before it passes out, and a point beside that face is still told by the ray ahead of it.
 */
private fun throughAndOut(hits: List<RayHit>): Boolean = hits.count { it.leaving } * 2 == hits.size && alternate(hits.filter { it.t > 0.0 })

/** Where a ray passes through a face: at its parameter [t], [leaving] the solid there or entering it. */
private class RayHit(val t: Double, val leaving: Boolean)

/**
 * Whether the ray from [origin] along [direction] may meet this face's surface within [span] of it: false where the
 * surface proves, without a search, that the ray passes clear of it.
 */
private fun Face.mayMeet(origin: Vec3, direction: Vec3, span: Pair<Double, Double>, tolerance: Tolerance): Boolean =
    when (val shape = surface) {
        is BSplineSurface ->
            shape.piecesMet(origin + direction * span.first, direction, span.second - span.first, tolerance.linear).isNotEmpty()
        is OffsetSurface -> shape.mayMeet(origin + direction * span.first, direction, span.second - span.first, tolerance.linear)
        else -> true
    }

/**
 * The stretch of the ray from [origin] along [direction], up to [reach], near this face: inside its box grown by its own
 * diagonal, so a flat face's box still holds a stretch well off its plane. A face is met only there, and its surface is
 * asked about no point far from it, where a patch located by its parameters has no defined side. A face met by a search
 * is met within its box, grown by the tolerance alone: each place along the stretch is a search, and a stretch three
 * times the face's size asked that along most of its length.
 */
private fun Face.spanNear(origin: Vec3, direction: Vec3, reach: Double, tolerance: Tolerance): Pair<Double, Double>? {
    val box = holding
    val margin = if (surface.isSearched) tolerance.linear else box.size.length + tolerance.linear
    return spanWithin(box, origin, direction, reach, margin)
}

/** The stretch of the ray from [origin] along [direction], up to [reach], inside [box] grown by [margin]; null where it misses. */
private fun spanWithin(box: Aabb, origin: Vec3, direction: Vec3, reach: Double, margin: Double): Pair<Double, Double>? {
    val slabs = listOf(
        Triple(origin.x, direction.x, box.min.x to box.max.x),
        Triple(origin.y, direction.y, box.min.y to box.max.y),
        Triple(origin.z, direction.z, box.min.z to box.max.z),
    )
    val (near, far) = slabs.fold(0.0 to reach) { (near, far), (from, along, slab) ->
        val (low, high) = slab.first - margin to slab.second + margin
        when {
            along != 0.0 -> {
                val (a, b) = (low - from) / along to (high - from) / along
                max(near, min(a, b)) to min(far, max(a, b))
            }
            from in low..high -> near to far
            else -> return null
        }
    }
    return (near to far).takeIf { near <= far }
}

/** Where [ray] passes through this face's interior at [contact], or null when it touches the boundary or grazes. */
private fun Face.rayHits(ray: Line, contact: CurveContact, tolerance: Tolerance): List<RayHit>? {
    if (contact.liesOnSurface) return null
    val hits = contact.parameters.map { it to ray.point(it) }
        .filter { (_, hit) -> holding.contains(hit, tolerance.linear) }
        .map { (t, hit) -> Triple(t, hit, locate(hit, tolerance)) }
        .filter { it.third != Containment.OUTSIDE }
    if (hits.any { it.third == Containment.BOUNDARY }) return null
    return hits.map { (t, hit, _) ->
        val across = normalAt(hit) dot ray.direction
        if (abs(across) <= GRAZING) return null
        RayHit(t, across > 0.0)
    }
}

private const val GRAZING = 1e-9

/** The least cosine between a face's normal and a ray that leaves the face on its outward side: within 70 degrees of it. */
private const val LEAVING = 0.34
