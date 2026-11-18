package dittocad.kernel.boolean

import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.followedBy
import dittocad.kernel.geometry.layings
import dittocad.kernel.geometry.runOnPastBorders
import dittocad.kernel.geometry.smoothAcross
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.abs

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
    usesOf(splines).values.forEach { users ->
        val (a, b) = users.map { it.first }.distinct().takeIf { it.size == 2 } ?: return@forEach
        if (b !in links[a].orEmpty() && joining(a.surface as BSplineSurface, b.surface as BSplineSurface, tolerance) != null) {
            links.getOrPut(a) { LinkedHashSet() } += b
            links.getOrPut(b) { LinkedHashSet() } += a
        }
    }
    if (links.isEmpty()) return SplineWalls(faces, emptySet())
    val laid = HashMap<Face, Face>()
    val walls = HashSet<Surface>()
    rings(links).forEach { ring ->
        (if (ring.closes) wallOf(ring.faces, tolerance) else stretchOf(ring.faces, tolerance))?.let { pieces ->
            laid += ring.faces.zip(pieces)
            walls += pieces.first().surface
        }
    }
    return SplineWalls(faces.map { laid[it] ?: it }, walls)
}

/** Linked faces in their order along, and whether the last is linked back to the first: a ring round, or a stretch with two ends. */
private class Run(val faces: List<Face>, val closes: Boolean)

/**
 * Each set of linked faces that runs in one line, in its order along: a ring round, every face linked to two others or
 * two linked to each other alone, or a stretch from an end linked to one to the other end. A set that branches, as
 * pieces joined both ways across do, is neither.
 */
private fun rings(links: Map<Face, Set<Face>>): List<Run> {
    val seen = HashSet<Face>()
    val ends = links.keys.filter { links.getValue(it).size == 1 }
    return (ends + links.keys).mapNotNull { start ->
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
        // Two pieces that share an edge at both ends go round; two that share one are a stretch.
        val round = if (order.size ==
            2
        ) {
            order[0].edges.count { e -> order[1].edges.any { it === e } } >= 2
        } else {
            order.all { links.getValue(it).size == 2 }
        }
        val line = !round && order.size > 1 && links.getValue(order.first()).size == 1 && links.getValue(order.last()).size == 1 &&
            order.drop(1).dropLast(1).all { links.getValue(it).size == 2 }
        when {
            round && links.getValue(order.last()).contains(start) -> Run(order, closes = true)
            line -> Run(order, closes = false)
            else -> null
        }
    }
}

/**
 * The faces of [ring], in order round, each laid on the one surface they make together and facing as it did; null
 * where the pieces do not join into a surface that closes smoothly on itself, would face apart on it, close round
 * both ways, as a ring's tube does: no one face goes all the way round both ways, or lie over each other, so they
 * stay as they are.
 */
private fun wallOf(ring: List<Face>, tolerance: Tolerance): List<Face>? {
    if (piecesOverlap(ring, tolerance)) return null
    val start = joining(ring[0].surface as BSplineSurface, ring[1].surface as BSplineSurface, tolerance)
        ?.let { it.surface to listOf(it.firstTurned, it.nextTurned) }
    val (surface, turned) = ring.drop(2).fold(start) { joined, face -> joined?.let { laidOn(it, face, tolerance) } } ?: return null
    val closed = closedOf(surface, tolerance)
        ?.takeIf { it.periodV == null && it.smoothAcross(it.knotsU.last(), tolerance, after = it.knotsU.first()) }
    val forward = ring.indices.map { ring[it].forward != turned[it] }
    return closed?.takeIf { forward.distinct().size == 1 }
        ?.let { wall -> ring.mapIndexed { i, face -> Face(wall, forward[i], face.loops, face.name, face.origins) } }
}

/**
 * The faces of [stretch], in order along, each laid on the one surface they make together and facing as it did, as a
 * twisted side a file wrote in bands, each band a face; null where the pieces do not join into one surface, would face
 * apart on it, or lie over each other, so they stay as they are.
 */
private fun stretchOf(stretch: List<Face>, tolerance: Tolerance): List<Face>? {
    if (piecesOverlap(stretch, tolerance)) return null
    val start = joining(stretch[0].surface as BSplineSurface, stretch[1].surface as BSplineSurface, tolerance)
        ?.let { it.surface to listOf(it.firstTurned, it.nextTurned) }
    val (surface, turned) = stretch.drop(2).fold(start) { joined, face -> joined?.let { laidOn(it, face, tolerance) } } ?: return null
    val forward = stretch.indices.map { stretch[it].forward != turned[it] }
    return surface.takeIf { forward.distinct().size == 1 }
        ?.let { wall -> stretch.mapIndexed { i, face -> Face(wall, forward[i], face.loops, face.name, face.origins) } }
}

/**
 * Whether a piece of [ring] lies over another: a point well inside one is on another's surface too. A file may write
 * a revolved wall's faces each on a whole turn of its own surface; laid end to end those go round twice, and a point
 * of the wall answers to two places on it (Wabeco: a thread's faces on two whole turns traced as a ring wound -4).
 * Pieces of one wall only meet along their seams.
 */
private fun piecesOverlap(ring: List<Face>, tolerance: Tolerance): Boolean = ring.any { face ->
    val piece = face.surface as BSplineSurface
    val inside = INSIDE.flatMap { u ->
        INSIDE.map { v -> piece.point(Vec2(piece.spanU.at(u), piece.spanV.at(v))) }
    }
    ring.any { other ->
        val on = other.surface as BSplineSurface
        other !== face && inside.any { p -> on.point(on.parameters(p)).distanceTo(p) <= tolerance.linear }
    }
}

private fun ClosedFloatingPointRange<Double>.at(share: Double): Double = start + (endInclusive - start) * share

/** Where across each piece, as a share of its parameters each way, its points are taken to look for another piece over it. */
private val INSIDE = listOf(0.25, 0.5, 0.75)

/** The surface of [joined] with [face]'s laid on after it, and whether each piece was turned to lie so; null where it does not join. */
private fun laidOn(joined: Pair<BSplineSurface, List<Boolean>>, face: Face, tolerance: Tolerance): Pair<BSplineSurface, List<Boolean>>? =
    laidAfter(joined.first, face, tolerance)?.let { (next, turns) -> next to joined.second + turns }

/** [surface] with [face]'s surface laid on after it, whichever way it joins smoothly, and whether it was turned so; null where it does not. */
private fun laidAfter(surface: BSplineSurface, face: Face, tolerance: Tolerance): Pair<BSplineSurface, Boolean>? =
    (face.surface as BSplineSurface).layings().firstNotNullOfOrNull { (laying, turns) ->
        surface.followedBy(laying, tolerance)?.takeIf { it.smoothAcross(surface.knotsU.last(), tolerance) }?.let { it to turns }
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
    val (aLayings, bLayings) = a.layings() to b.layings()
    return aLayings.firstNotNullOfOrNull { (first, firstTurned) ->
        bLayings.firstNotNullOfOrNull { (next, nextTurned) ->
            first.followedBy(next, tolerance)?.takeIf { it.smoothAcross(first.knotsU.last(), tolerance) }
                ?.let { Joining(it, firstTurned, nextTurned) }
        }
    }
}

/** The share a closing row's weights may differ from the first row's by. */
private const val WEIGHT_CLOSE = 1e-9

/**
 * This solid with each B-spline face beside [face] run on past its borders ([runOnPastBorders]), straight the way it
 * leaves them, as far as [reach]: a file ends a B-spline wall where its face ends, and [face] moved out past there
 * found no wall to meet, or met a wrong one. The faces stay where they are; a solid with no such face is this very
 * solid. A file's own surfaces are run on only when a face beside them moves, so a solid read and written again is
 * written as it was read.
 */
fun Body.withWallsRunOnBeside(face: FaceName, tolerance: Tolerance, reach: Double = runOnReach(Double.POSITIVE_INFINITY)): Body {
    val moved = faces.firstOrNull { it.name == face } ?: return this
    val edges = moved.edges.toSet()
    val run = faces.map { other ->
        val surface = other.surface as? BSplineSurface
        val on = surface?.takeIf { other !== moved && other.edges.any { it in edges } }?.runOnPastBorders(reach, tolerance)
        if (on == null || on === surface) other else Face(on, other.forward, other.loops, other.name, other.origins)
    }
    return if (run.indices.all { run[it] === faces[it] }) this else Body(run)
}

/**
 * How far a B-spline wall runs on for a face beside it moved [distance]: [RUN_PAST] times the move, so a wall the face
 * meets at a slant still reaches it, halved down from [RUN_ON] times the solid's size, the most, to no less than that
 * over [RUN_LEAST]. A wall run on much further than a move reaches is a far larger surface to search, every trial move
 * of a range slowed by it; held to halvings, one wall serves every move of about one length.
 */
fun Body.runOnReach(distance: Double): Double {
    val most = bounds.size.length * RUN_ON
    var reach = most
    while (reach / 2 >= abs(distance) * RUN_PAST && reach / 2 >= most / RUN_LEAST) reach /= 2
    return reach
}

/** How many times a solid's size a B-spline wall runs on past where its file ends it, at most. */
private const val RUN_ON = 4.0

/** How many times a move's length a B-spline wall runs on past where its file ends it, at least: a wall met at 75 degrees still reaches. */
private const val RUN_PAST = 4.0

/** How many times shorter than the most a B-spline wall may run on. */
private const val RUN_LEAST = 256.0
