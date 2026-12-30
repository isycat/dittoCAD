package dittocad.kernel.boolean

import dittocad.kernel.construct.smoothAlong
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Laying
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.clamped
import dittocad.kernel.geometry.followedBy
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.geometry.screwedOnPast
import dittocad.kernel.geometry.smoothAcross
import dittocad.kernel.geometry.turnedOnPast
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.BoxTree
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedWith
import dittocad.kernel.topology.over
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.roundToInt

/** Work done checking whether B-spline wall pieces overlap: counted, never timed. */
internal object SplineWallsWork {
    @Volatile
    var overlapChecks = 0L
        internal set
}

/** Faces, some laid on [walls]: surfaces each made of pieces a file wrote apart and that close on themselves together. */
internal class SplineWalls(val faces: List<Face>, val walls: Set<Surface>)

/**
 * [faces] with each ring of B-spline faces that are pieces of one wall closing on itself, as a revolved B-spline's
 * wall a file writes in two halves, laid on the one surface the pieces make together. Pieces join where they share an
 * edge and the net's last row of one is the first of the next, and they carry on smoothly across it: the same normal
 * and the same bend. Walls that only touch, as a flat beside a round, bend apart there and stay as they are, and so
 * does any ring whose pieces do not close or face apart.
 */
internal fun splineWalls(faces: List<Face>, tolerance: Tolerance): SplineWalls {
    val splines = faces.filter { it.surface is BSplineSurface }
    if (splines.size < 2) return SplineWalls(faces, emptySet())
    // In the faces' own order, so a wall is laid from the same piece every time it is read.
    val links = LinkedHashMap<Face, MutableSet<Face>>()
    val joinedPairs = LinkedHashMap<Pair<Face, Face>, Joining>()
    usesOf(splines).values.forEach { users ->
        val (a, b) = users.map { it.first }.distinct().takeIf { it.size == 2 } ?: return@forEach
        if (b !in links[a].orEmpty()) {
            joining(a.surface as BSplineSurface, b.surface as BSplineSurface, tolerance)?.let { joined ->
                links.getOrPut(a) { LinkedHashSet() } += b
                links.getOrPut(b) { LinkedHashSet() } += a
                joinedPairs[a to b] = joined
            }
        }
    }
    if (links.isEmpty()) return SplineWalls(faces, emptySet())
    val laid = LinkedHashMap<Face, Face>()
    val walls = LinkedHashSet<Surface>()
    rings(links).forEach { ring ->
        wallOf(ring, tolerance, joinedPairs[ring[0] to ring[1]])?.let { pieces ->
            laid += ring.zip(pieces)
            walls += pieces.first().surface
        }
    }
    return SplineWalls(faces.map { laid[it] ?: it }, walls)
}

/** Each set of linked faces that runs round in a ring, in its order round: every face linked to two others, or two linked to each other alone. */
private fun rings(links: Map<Face, Set<Face>>): List<List<Face>> {
    val seen = LinkedHashSet<Face>()
    return links.keys.mapNotNull { start ->
        if (start in seen) return@mapNotNull null
        val order = mutableListOf(start)
        seen += start
        var current = start
        while (true) {
            val next = links.getValue(current).firstOrNull { it !in seen } ?: break
            order += next
            seen += next
            current = next
        }
        val round = if (order.size == 2) order.all { links.getValue(it).size == 1 } else order.all { links.getValue(it).size == 2 }
        order.takeIf { round && links.getValue(order.last()).contains(start) }
    }
}

/**
 * The faces of [ring], in order round, each laid on the one surface they make together and facing as it did; null
 * where the pieces do not join into a surface that closes smoothly on itself, would face apart on it, close round
 * both ways, as a ring's tube does: no one face goes all the way round both ways, or lie over each other, so they
 * stay as they are.
 */
private fun wallOf(ring: List<Face>, tolerance: Tolerance, firstJoined: Joining? = null): List<Face>? {
    if (piecesOverlap(ring, tolerance)) return null
    val initial = firstJoined ?: joining(ring[0].surface as BSplineSurface, ring[1].surface as BSplineSurface, tolerance)
    val start = initial?.let { it.surface to listOf(it.firstTurned, it.nextTurned) }
    val (surface, turned) = ring.drop(2).fold(start) { joined, face -> joined?.let { laidOn(it, face, tolerance) } } ?: return null
    val closed = closedOf(surface, tolerance)
        ?.takeIf { it.periodV == null && it.smoothAcross(it.knotsU.last(), tolerance, after = it.knotsU.first()) }
    val forward = ring.indices.map { ring[it].forward != turned[it] }
    return closed?.takeIf { forward.distinct().size == 1 }
        ?.let { wall -> ring.mapIndexed { i, face -> Face(wall, forward[i], face.loops, face.name, face.origins) } }
}

/**
 * Whether a piece of [ring] lies over another: a point well inside one is on another's surface too. A file may write
 * a revolved wall's faces each on a whole turn of its own surface; laid end to end those go round twice, and a point
 * of the wall answers to two places on it (Wabeco: a thread's faces on two whole turns traced as a ring wound -4).
 * Pieces of one wall only meet along their seams.
 */
private fun piecesOverlap(ring: List<Face>, tolerance: Tolerance): Boolean {
    val boxes = ring.map { netBox(it.surface as BSplineSurface) }
    val allBoxed = boxes.all { it != null }
    val tree = if (allBoxed) BoxTree(boxes.map { checkNotNull(it) }) else null
    return ring.indices.any { i ->
        val piece = ring[i].surface as BSplineSurface
        val inside = INSIDE.flatMap { u ->
            INSIDE.map { v -> piece.point(Vec2(piece.spanU.at(u), piece.spanV.at(v))) }
        }
        val candidates = if (tree != null) tree.overlapping(checkNotNull(boxes[i]), tolerance.linear) else ring.indices.toList()
        candidates.any { j ->
            j != i && overlapsPiece(inside, ring[j].surface as BSplineSurface, boxes[j], tolerance.linear)
        }
    }
}

private fun overlapsPiece(inside: List<Vec3>, on: BSplineSurface, onBox: Aabb?, linear: Double): Boolean = inside.any { p ->
    if (onBox != null && !onBox.contains(p, linear)) {
        false
    } else {
        SplineWallsWork.overlapChecks++
        on.point(on.parameters(p)).distanceTo(p) <= linear
    }
}

private fun netBox(surface: BSplineSurface): Aabb? {
    if (surface.weights?.any { row -> row.any { it <= 0.0 } } == true) return null
    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var minZ = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    var maxZ = Double.NEGATIVE_INFINITY
    for (row in surface.net) {
        for (p in row) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.z < minZ) minZ = p.z
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
            if (p.z > maxZ) maxZ = p.z
        }
    }
    return Aabb(minX, minY, minZ, maxX, maxY, maxZ)
}

private fun ClosedFloatingPointRange<Double>.at(share: Double): Double = start + (endInclusive - start) * share

/** Where across each piece, as a share of its parameters each way, its points are taken to look for another piece over it. */
private val INSIDE = listOf(0.25, 0.5, 0.75)

/** The surface of [joined] with [face]'s laid on after it, and whether each piece was turned to lie so; null where it does not join. */
private fun laidOn(joined: Pair<BSplineSurface, List<Boolean>>, face: Face, tolerance: Tolerance): Pair<BSplineSurface, List<Boolean>>? =
    laidAfter(joined.first, face, tolerance)?.let { (next, turns) -> next to joined.second + turns }

/** [surface] with [face]'s surface laid on after it, whichever way it joins smoothly, and whether it was turned so; null where it does not. */
private fun laidAfter(surface: BSplineSurface, face: Face, tolerance: Tolerance): Pair<BSplineSurface, Boolean>? {
    val next = (face.surface as BSplineSurface).clamped()
    return Laying.ALL.firstNotNullOfOrNull { laying ->
        laying.takeIf { AS_WRITTEN.meets(surface, it, next, tolerance) }?.let { surface.followedBy(it.of(next), tolerance) }
            ?.takeIf { it.smoothAcross(surface.knotsU.last(), tolerance) }?.let { it to laying.turns }
    }
}

/** [surface] with its last row along u laid on its first exactly, so that it closes on itself; null where the two lie apart. */
private fun closedOf(surface: BSplineSurface, tolerance: Tolerance): BSplineSurface? {
    val (start, end) = surface.net.first() to surface.net.last()
    if (start.indices.any { start[it].distanceTo(end[it]) > tolerance.linear }) return null
    val weights = surface.weights?.let { w ->
        if (w.first().indices.any { abs(w.first()[it] - w.last()[it]) > WEIGHT_CLOSE * w.first()[it] }) return null
        w.dropLast(1) + listOf(w.first())
    }
    return surface.copy(net = surface.net.dropLast(1) + listOf(start), weights = weights)
}

/** Two pieces laid end to end as one surface, with whether each was turned to lie so. */
private class Joining(val surface: BSplineSurface, val firstTurned: Boolean, val nextTurned: Boolean)

/** [a] followed by [b] as one surface, each laid whichever way they join smoothly; null where they do not. */
private fun joining(a: BSplineSurface, b: BSplineSurface, tolerance: Tolerance): Joining? {
    val (aClamped, bClamped) = a.clamped() to b.clamped()
    return Laying.ALL.firstNotNullOfOrNull { aLaying ->
        val first = lazy { aLaying.of(aClamped) }
        Laying.ALL.firstNotNullOfOrNull { bLaying ->
            bLaying.takeIf { aLaying.meets(aClamped, it, bClamped, tolerance) }
                ?.let { first.value.followedBy(it.of(bClamped), tolerance) }
                ?.takeIf { it.smoothAcross(first.value.knotsU.last(), tolerance) }
                ?.let { Joining(it, aLaying.turns, bLaying.turns) }
        }
    }
}

/** A surface laid as it is written. */
private val AS_WRITTEN = Laying.ALL.first()

/** The share a closing row's weights may differ from the first row's by. */
private const val WEIGHT_CLOSE = 1e-9

/**
 * This solid with [face] and each B-spline face beside it, or at a corner of it where it meets a face sharply, run on past its borders
 * ([runOnPastBorders]), straight the way it leaves them, as far as [reach]: a file ends a B-spline wall where its face
 * ends, and [face] moved out past there found no wall to meet, or met a wrong one; the corners of [face] moved may slide
 * past where its own surface ends. The faces stay where they are; a solid with no such face is this very solid. A
 * file's own surfaces are run on only when a face beside them moves, or they do, so a solid read and written again is
 * written as it was read.
 */
fun Body.withWallsRunOnBeside(face: FaceName, tolerance: Tolerance, reach: Double = runOnReach(Double.POSITIVE_INFINITY)): Body =
    runOnAmong.of(Triple(face, tolerance, reach)) { wallsRunOnBeside(face, tolerance, reach) }

private fun Body.wallsRunOnBeside(face: FaceName, tolerance: Tolerance, reach: Double): Body {
    val moved = faceCalled(face) ?: return this
    val adjacent = moved.edges.associateWith(::facesOn)
    // Only the ends of sharp edges can split and bring a face across the corner into the move.
    val corners = adjacent.filter { (edge, users) ->
        users.any { other -> other !== moved && !smoothAlong(edge, moved, other, tolerance) }
    }.keys.flatMap { listOf(it.startVertex, it.endVertex) }.toSet()
    val beside = corners.flatMapTo(linkedSetOf(moved)) { facesAt.getValue(it) }
    val walls = (beside + adjacent.values.flatten()).filter { it.surface is BSplineSurface }
    if (walls.isEmpty()) return this
    // A file's wall repeats as nearly as the file was written: its rows are held to the solid's own resolution.
    val fit = tolerance.over(this)
    val run = walls.sortedWith(inBodyOrder).mapNotNull { other ->
        val wall = other.surface as BSplineSurface
        val on = (wall.screwedOnPast(reach, fit) ?: wall.turnedOnPast(fit))?.takeIf { other.liesAlike(wall, it, fit) }
            ?: wall.runOnPastBorders(reach, tolerance)
        if (on === wall) null else other to listOf(Face(on, other.forward, other.loops, other.name, other.origins))
    }.toMap()
    return if (run.isEmpty()) this else carriedWith(this, run, emptyList()).first
}

/**
 * How far a B-spline wall runs on for a face beside it moved [distance]: [RUN_PAST] times the move, so a wall the face
 * meets at a slant still reaches it, halved down from [RUN_ON] times the solid's size, the most, to no less than that
 * over [RUN_LEAST]. A wall run on much further than a move reaches is a far larger surface to search, every trial move
 * of a range slowed by it; held to halvings, one wall serves every move of about one length.
 */
fun Body.runOnReach(distance: Double): Double {
    val most = box.size.length * RUN_ON
    var reach = most
    while (reach / 2 >= abs(distance) * RUN_PAST && reach / 2 >= most / RUN_LEAST) reach /= 2
    return reach
}

/**
 * How far a move goes, the way [distance] goes, before a move past it runs the B-spline walls beside its face on further
 * than [distance]'s does ([runOnReach]): every move up to there moves the face on the same walls, and shares what is
 * worked out of them; a move past there works it out anew. Without end where the walls run on the most already.
 */
fun Body.runOnFurtherPast(distance: Double): Double {
    val reach = runOnReach(distance)
    val way = if (distance < 0.0) -1.0 else 1.0
    return way * if (reach >= box.size.length * RUN_ON) Double.POSITIVE_INFINITY else reach / RUN_PAST
}

/** How many reaches a B-spline wall may run on to ([runOnReach]): the most, and each halving of it down to the least. */
internal val RUN_ON_REACHES = log2(RUN_LEAST).roundToInt() + 1

/** How many times a solid's size a B-spline wall runs on past where its file ends it, at most. */
private const val RUN_ON = 4.0

/**
 * How many times a move's length a B-spline wall runs on past where its file ends it, at least: a wall met at 83
 * degrees still reaches, and a corner that slides along it eight times as far as the move, as at a twisted bar's
 * slanted edge.
 */
private const val RUN_PAST = 8.0

/** How many times shorter than the most a B-spline wall may run on. */
private const val RUN_LEAST = 256.0

/**
 * Whether this face lies on [run] as it lies on [wall]: its edges, at their ends and between, as far from the one as
 * from the other, within the tolerance. A wall run on by the motion its net repeats by leaves out the pieces a file's
 * clamped ends bend in by; a face that reaches into those is not on it.
 */
private fun Face.liesAlike(wall: Surface, run: Surface, tolerance: Tolerance): Boolean = edges.all { edge ->
    (0..ALIKE_POINTS).all { k ->
        val p = edge.curve.point(edge.start + (edge.end - edge.start) * k / ALIKE_POINTS)
        abs(run.signedDistance(p) - wall.signedDistance(p)) <= tolerance.linear
    }
}

/** The pieces each edge of a face is checked in, at their ends, for lying on a wall run on as on the wall. */
private const val ALIKE_POINTS = 8
