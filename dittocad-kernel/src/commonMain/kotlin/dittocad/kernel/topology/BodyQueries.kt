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
import dittocad.kernel.math.anyHolding
import dittocad.kernel.math.anyMeeting
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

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
 * faces: one that passes near a pipe is met with it by a search that costs thousands of times as much.
 */
internal fun Body.outwardSample(shell: List<Face>, tolerance: Tolerance, single: Boolean = false): Pair<Vec3, Boolean>? {
    // Each face's order found once, not at each comparison of a sort of hundreds of faces.
    val soonestFirst = shell.map { face -> face to face.edges.let { edges -> edges.count { it.curve is BSplineCurve } to edges.size } }
        .sortedWith(compareBy({ it.second.first }, { it.second.second })).map { it.first }
    val formula = soonestFirst.filterNot { it.surface.isSearched }.take(FORMULA_FACES)
    val hold = single && faces is RunFaces
    return sampled(formula, tolerance, byFormula = true, hold = hold)
        ?: sampled(soonestFirst.take(SAMPLED_FACES), tolerance, byFormula = false)
}

private fun Body.sampled(faces: List<Face>, tolerance: Tolerance, byFormula: Boolean, hold: Boolean = false): Pair<Vec3, Boolean>? =
    faces.firstNotNullOfOrNull { face ->
        val points = face.interiorPoints().take(SAMPLED_POINTS)
        points.withIndex().firstNotNullOfOrNull { (index, p) ->
            val first = hold && face === faces.first() && index == 0
            outwardAt(face, p, tolerance, byFormula, first)?.let { p to it }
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
    val crossings = firstRayCrossings(p, tolerance)
        ?: fail(FailureKind.UNCLASSIFIABLE_REGION, "every test ray from the point grazes an edge or a surface", at = listOf(p))
    return if (crossings % 2 == 1) Containment.INSIDE else Containment.OUTSIDE
}

private fun Body.firstRayCrossings(p: Vec3, tolerance: Tolerance): Int? {
    var deferred = 0
    for (i in RAY_DIRECTIONS.indices) {
        val dir = RAY_DIRECTIONS[i]
        if (lineSearches(p, dir, tolerance)) {
            deferred = deferred or (1 shl i)
        } else {
            rayCrossings(p, dir, tolerance)?.let { return it }
        }
    }
    for (i in RAY_DIRECTIONS.indices) {
        if (deferred and (1 shl i) != 0) {
            rayCrossings(p, RAY_DIRECTIONS[i], tolerance)?.let { return it }
        }
    }
    return null
}

/** Whether [p] lies on this solid's boundary, within tolerance. */
internal fun Body.touches(p: Vec3, tolerance: Tolerance): Boolean = holdTree.anyHolding(p, tolerance.linear) { index ->
    val face = faces[index]
    face.holding.contains(p, tolerance.linear) &&
        abs(face.surface.signedDistance(p)) <= tolerance.linear &&
        face.locate(p, tolerance) != Containment.OUTSIDE
}

/**
 * Whether [face] of this solid faces outward at [p], a point of its interior: a ray leaving [p] on the face's outward side
 * crosses the boundary an even number of times. Null when no ray proves it, each grazing an edge or a surface or passing
 * another face within tolerance of [p].
 */
internal fun Body.facesOutwardAt(face: Face, p: Vec3, tolerance: Tolerance, byFormula: Boolean = false): Boolean? =
    outwardAt(face, p, tolerance, byFormula, false)

private fun Body.outwardAt(face: Face, p: Vec3, tolerance: Tolerance, byFormula: Boolean, hold: Boolean): Boolean? {
    val normal = face.normalAt(p)
    val leaving = listOf(normal) + RAY_DIRECTIONS.filter { (it dot normal) > LEAVING }
    // Where asked, only rays that pass near no face whose surface is met by a search: each is asked that as its turn comes.
    val directions = leaving.asSequence().filterNot { byFormula && searches(p, it, tolerance) }
    val crossings = directions.firstNotNullOfOrNull { ray ->
        val count = leavingCrossings(face, p, ray, tolerance)
        if (hold && ray === normal && count == 0) FirstExit(face, p, normal, box, tolerance.apartFromEdit).remember(this)
        count
    } ?: return null
    return crossings % 2 == 0
}

/** Whether the ray from [p] passes near a face whose surface it would be met with by a search. */
private fun Body.searches(p: Vec3, direction: Vec3, tolerance: Tolerance): Boolean {
    val reach = rayReach(box, p)
    val span = DoubleArray(2)
    return holdTree.anyMeeting(p, direction, reach, tolerance.linear) { index ->
        val face = faces[index]
        face.surface.isSearched &&
            face.spanNearInto(p, direction, reach, tolerance, span) &&
            face.mayMeet(p, direction, span[0], span[1], tolerance)
    }
}

/** How many faces the ray from [p] passes through, or null when it grazes an edge or a surface and proves nothing. */
internal fun Body.rayCrossings(p: Vec3, direction: Vec3, tolerance: Tolerance): Int? {
    val hits = collectLineHits(p, direction, tolerance) ?: return null
    return hits.positiveCount().takeIf { hits.throughAndOut() }
}

/**
 * Each face near the ray from [p] with how many times the ray passes through it, or null when the line the ray lies on
 * grazes an edge or a surface, or where its crossings, behind [p] as well as ahead of it, do not pass into the solid as
 * often as out of it ([throughAndOut]).
 */
private fun Body.facesCrossed(p: Vec3, direction: Vec3, tolerance: Tolerance): List<Pair<Face, Int>>? {
    val crossed = lineHits(p, direction, tolerance) ?: return null
    val all = RayHits()
    for ((_, list) in crossed) for (hit in list) all.add(hit.t, hit.leaving)
    if (!all.throughAndOut()) return null
    return crossed.map { (face, hits) -> face to hits.count { it.t > 0.0 } }
}

internal fun Body.insideSpans(p: Vec3, direction: Vec3, tolerance: Tolerance): List<ClosedFloatingPointRange<Double>>? {
    val hits = collectLineHits(p, direction, tolerance) ?: return null
    if (hits.size % 2 != 0) return null
    hits.sort()
    for (i in 0 until hits.size) {
        if (hits.leavingAt(i) != (i % 2 == 1)) return null
    }
    return List(hits.size / 2) { i -> hits.tAt(2 * i)..hits.tAt(2 * i + 1) }
}

private fun Body.collectLineHits(p: Vec3, direction: Vec3, tolerance: Tolerance): RayHits? {
    val reach = rayReach(box, p)
    val from = Vec3(p.x - direction.x * reach, p.y - direction.y * reach, p.z - direction.z * reach)
    val line = Line(from, direction)
    val span = DoubleArray(2)
    val hits = RayHits()
    val failed = holdTree.anyMeeting(from, direction, 2.0 * reach, tolerance.linear) { index ->
        val face = faces[index]
        if (!face.spanNearInto(from, direction, 2.0 * reach, tolerance, span)) {
            false
        } else if (!face.mayMeet(from, direction, span[0], span[1], tolerance)) {
            false
        } else {
            !face.collectRayHits(line, curveSurfaceContact(line, span[0], span[1], face.surface, tolerance), tolerance, hits, reach)
        }
    }
    return if (failed) null else hits
}

private fun Body.lineHits(p: Vec3, direction: Vec3, tolerance: Tolerance): List<Pair<Face, List<RayHit>>>? {
    val reach = rayReach(box, p)
    val from = Vec3(p.x - direction.x * reach, p.y - direction.y * reach, p.z - direction.z * reach)
    val line = Line(from, direction)
    val span = DoubleArray(2)
    return holdTree.meeting(from, direction, 2.0 * reach, tolerance.linear).map(faces::get).map { face ->
        if (!face.spanNearInto(from, direction, 2.0 * reach, tolerance, span)) return@map face to emptyList()
        if (!face.mayMeet(from, direction, span[0], span[1], tolerance)) return@map face to emptyList()
        val found = RayHits()
        val ok = face.collectRayHits(line, curveSurfaceContact(line, span[0], span[1], face.surface, tolerance), tolerance, found, reach)
        if (!ok) return null
        face to List(found.size) { RayHit(found.tAt(it), found.leavingAt(it)) }
    }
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
    val reach = rayReach(box, p)
    val from = Vec3(p.x - direction.x * reach, p.y - direction.y * reach, p.z - direction.z * reach)
    val span = DoubleArray(2)
    return holdTree.anyMeeting(from, direction, 2.0 * reach, tolerance.linear) { index ->
        val face = faces[index]
        face.surface.isSearched &&
            face.spanNearInto(from, direction, 2.0 * reach, tolerance, span) &&
            face.mayMeet(from, direction, span[0], span[1], tolerance)
    }
}

/**
 * How many faces the ray from [p], a point of [start], passes through after leaving it, or null when it grazes, meets
 * another face where it leaves, or its crossings do not alternate ([alternate]).
 */
private fun Body.leavingCrossings(start: Face, p: Vec3, direction: Vec3, tolerance: Tolerance): Int? {
    val reach = rayReach(box, p)
    val ray = Line(p, direction)
    val span = DoubleArray(2)
    val hits = RayHits()
    val failed = holdTree.anyMeeting(p, direction, reach, tolerance.linear) { index ->
        val face = faces[index]
        if (!face.spanNearInto(p, direction, reach, tolerance, span) || !face.mayMeet(p, direction, span[0], span[1], tolerance)) {
            false
        } else {
            val contact = curveSurfaceContact(ray, span[0], span[1], face.surface, tolerance)
            !face.collectLeavingHits(start, ray, contact, tolerance, hits)
        }
    }
    return if (failed || !hits.alternate()) null else hits.size
}

/** Primitive hit buffer along one ray, replacing per-hit objects and intermediate lists. */
private class RayHits {
    private var ts = DoubleArray(RAY_DIRECTIONS.size)
    private var leavings = BooleanArray(RAY_DIRECTIONS.size)
    var size = 0
        private set

    fun tAt(index: Int): Double = ts[index]

    fun leavingAt(index: Int): Boolean = leavings[index]

    fun add(t: Double, leaving: Boolean) {
        if (size == ts.size) {
            ts = ts.copyOf(size * 2)
            leavings = leavings.copyOf(size * 2)
        }
        ts[size] = t
        leavings[size] = leaving
        size++
    }

    fun positiveCount(): Int {
        var count = 0
        for (i in 0 until size) if (ts[i] > 0.0) count++
        return count
    }

    fun sort() {
        for (i in 1 until size) {
            val t = ts[i]
            val leaving = leavings[i]
            var j = i - 1
            while (j >= 0 && ts[j] > t) {
                ts[j + 1] = ts[j]
                leavings[j + 1] = leavings[j]
                j--
            }
            ts[j + 1] = t
            leavings[j + 1] = leaving
        }
    }

    fun alternate(): Boolean {
        sort()
        for (i in 1 until size) if (leavings[i - 1] == leavings[i]) return false
        return true
    }

    fun throughAndOut(): Boolean {
        var leavingCount = 0
        for (i in 0 until size) if (leavings[i]) leavingCount++
        if (leavingCount * 2 != size) return false
        sort()
        var hasPrev = false
        var prevLeaving = false
        for (i in 0 until size) {
            if (ts[i] > 0.0) {
                if (hasPrev && prevLeaving == leavings[i]) return false
                prevLeaving = leavings[i]
                hasPrev = true
            }
        }
        return true
    }
}

/** Where a ray passes through a face: at its parameter [t], [leaving] the solid there or entering it. */
private class RayHit(val t: Double, val leaving: Boolean)

/**
 * Whether the ray from [origin] along [direction] may meet this face's surface between [near] and [far]: false where
 * the surface proves, without a search, that the ray passes clear of it.
 */
private fun Face.mayMeet(origin: Vec3, direction: Vec3, near: Double, far: Double, tolerance: Tolerance): Boolean =
    when (val shape = surface) {
        is BSplineSurface ->
            shape.piecesMet(origin + direction * near, direction, far - near, tolerance.linear).isNotEmpty()
        is OffsetSurface -> shape.mayMeet(origin + direction * near, direction, far - near, tolerance.linear)
        else -> true
    }

/**
 * The stretch of the ray from [origin] along [direction], up to [reach], near this face, written into [out] as
 * `[near, far]`: inside its box grown by its own diagonal, or by the tolerance alone for searched surfaces.
 */
private fun Face.spanNearInto(origin: Vec3, direction: Vec3, reach: Double, tolerance: Tolerance, out: DoubleArray): Boolean {
    val box = holding
    val margin = if (surface.isSearched) tolerance.linear else boxDiagonal(box) + tolerance.linear
    out[0] = 0.0
    out[1] = reach
    val hits = clipSlab(origin.x, direction.x, box.minX - margin, box.maxX + margin, out) &&
        clipSlab(origin.y, direction.y, box.minY - margin, box.maxY + margin, out) &&
        clipSlab(origin.z, direction.z, box.minZ - margin, box.maxZ + margin, out)
    return hits && out[0] <= out[1]
}

private fun boxDiagonal(box: Aabb): Double {
    val dx = box.maxX - box.minX
    val dy = box.maxY - box.minY
    val dz = box.maxZ - box.minZ
    return sqrt(dx * dx + dy * dy + dz * dz)
}

private fun rayReach(box: Aabb, p: Vec3): Double {
    val cx = (box.minX + box.maxX) / 2.0 - p.x
    val cy = (box.minY + box.maxY) / 2.0 - p.y
    val cz = (box.minZ + box.maxZ) / 2.0 - p.z
    return boxDiagonal(box) + sqrt(cx * cx + cy * cy + cz * cz) + 1.0
}

private fun clipSlab(from: Double, along: Double, low: Double, high: Double, out: DoubleArray): Boolean {
    if (along == 0.0) return from in low..high
    val a = (low - from) / along
    val b = (high - from) / along
    out[0] = max(out[0], min(a, b))
    out[1] = min(out[1], max(a, b))
    return true
}

/**
 * Appends where [ray] passes through this face's interior at [contact] into [out], shifting parameters by [shift];
 * false on grazing or boundary.
 */
private fun Face.collectRayHits(ray: Line, contact: CurveContact, tolerance: Tolerance, out: RayHits, shift: Double = 0.0): Boolean {
    if (contact.liesOnSurface) return false
    for (t in contact.parameters) {
        if (!recordHit(ray, t, tolerance, out, shift)) return false
    }
    return true
}

private fun Face.collectLeavingHits(start: Face, ray: Line, contact: CurveContact, tolerance: Tolerance, out: RayHits): Boolean {
    if (contact.liesOnSurface) return false
    for (t in contact.parameters) {
        val ok = if (t <= tolerance.linear) this === start else recordHit(ray, t, tolerance, out)
        if (!ok) return false
    }
    return true
}

private fun Face.recordHit(ray: Line, t: Double, tolerance: Tolerance, out: RayHits, shift: Double = 0.0): Boolean {
    val hit = ray.point(t)
    val side = if (holding.contains(hit, tolerance.linear)) locate(hit, tolerance) else Containment.OUTSIDE
    return when (side) {
        Containment.OUTSIDE -> true
        Containment.BOUNDARY -> false
        Containment.INSIDE -> {
            val across = normalAt(hit) dot ray.direction
            if (abs(across) > GRAZING) {
                out.add(t - shift, across > 0.0)
                true
            } else {
                false
            }
        }
    }
}

private const val GRAZING = 1e-9

/** The least cosine between a face's normal and a ray that leaves the face on its outward side: within 70 degrees of it. */
private const val LEAVING = 0.34
